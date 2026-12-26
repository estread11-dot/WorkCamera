package com.workcamera.app.queue

import com.workcamera.app.telegram.FailReason
import com.workcamera.app.telegram.TelegramApi
import com.workcamera.app.telegram.TgResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Куда отправлять. */
data class Destination(val token: String, val chatId: Long)

data class Sending(val batchId: String, val percent: Int)

/** Отправляет очередь по порядку, пока она не опустеет или пока не случится сбой. */
class UploadEngine(
    private val queue: QueueStore,
    private val api: TelegramApi,
    private val destination: suspend () -> Destination?,
    private val onGroupMoved: suspend (newChatId: Long) -> Unit,
    private val pause: suspend (millis: Long) -> Unit = { delay(it) },
) {
    enum class Outcome {
        /** Отправлять больше нечего. */
        DONE,

        /** Сеть или Telegram подвели, надо попробовать позже. */
        RETRY,

        /** Без пользователя не обойтись: причина в [QueueData.problem]. */
        BLOCKED,
    }

    private val running = Mutex()
    private val _sending = MutableStateFlow<Sending?>(null)
    val sending: StateFlow<Sending?> = _sending.asStateFlow()

    suspend fun drain(): Outcome = running.withLock {
        try {
            sendAll()
        } finally {
            _sending.value = null
        }
    }

    private suspend fun sendAll(): Outcome {
        var stalls = 0
        while (true) {
            val batch = queue.nextWaiting() ?: return Outcome.DONE
            val target = destination() ?: return blocked(Problem.NOT_CONFIGURED)
            val files = batch.shots.map(queue::fileOf)
            if (files.any { !it.exists() }) {
                queue.dropMissingFiles()
                continue
            }

            _sending.value = Sending(batch.id, 0)
            val result = api.sendPhotos(target.token, target.chatId, files, captionOf(batch)) { sent, total ->
                _sending.value = Sending(batch.id, if (total > 0) (sent * 100 / total).toInt() else 0)
            }
            when (result) {
                is TgResult.Ok -> {
                    queue.markSent(batch.id)
                    stalls = 0
                }

                is TgResult.Fail -> when (result.reason) {
                    FailReason.NETWORK -> return Outcome.RETRY
                    FailReason.BUSY -> {
                        if (result.retryAfterSeconds !in 1..MAX_PAUSE_SECONDS || ++stalls > MAX_STALLS) {
                            return Outcome.RETRY
                        }
                        pause(result.retryAfterSeconds * 1000L)
                    }

                    FailReason.GROUP_MOVED -> {
                        if (++stalls > MAX_STALLS) return Outcome.RETRY
                        onGroupMoved(checkNotNull(result.newChatId))
                    }

                    FailReason.BAD_TOKEN -> return blocked(Problem.BAD_TOKEN)
                    FailReason.NO_GROUP -> return blocked(Problem.NO_GROUP)
                    FailReason.NO_RIGHTS -> return blocked(Problem.NO_RIGHTS)
                    FailReason.REJECTED -> queue.markFailed(batch.id, result.description)
                }
            }
        }
    }

    private fun blocked(problem: Problem): Outcome {
        queue.setProblem(problem)
        return Outcome.BLOCKED
    }

    private companion object {
        const val MAX_PAUSE_SECONDS = 60
        const val MAX_STALLS = 5
    }
}
