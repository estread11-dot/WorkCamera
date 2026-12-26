package com.workcamera.app.queue

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Доставляет снимки в группу. */
interface Courier {
    /** [onProgress] получает проценты от 0 до 100. */
    suspend fun deliver(batch: Batch, caption: String, onProgress: (Int) -> Unit): Delivery
}

/** Итог попытки. В альбоме часть снимков может дойти, а часть — нет. */
data class Delivery(val sent: Set<String>, val failure: Failure? = null)

data class Failure(val reason: Reason, val text: String = "", val retryAfterSeconds: Int = 0) {
    enum class Reason {
        /** Нет связи с Telegram. */
        NETWORK,

        /** Telegram просит подождать. */
        BUSY,

        /** Стоит вся очередь, пока пользователь не вмешается: см. [Problem]. */
        NOT_CONFIGURED,
        SIGNED_OUT,
        NO_GROUP,
        NO_RIGHTS,

        /** Telegram отказался принять именно эти снимки. */
        REJECTED,
    }
}

data class Sending(val batchId: String, val percent: Int)

/** Отправляет очередь по порядку, пока она не опустеет или пока не случится сбой. */
class UploadEngine(
    private val queue: QueueStore,
    private val courier: Courier,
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
            if (batch.shots.any { !queue.fileOf(it).exists() }) {
                queue.dropMissingFiles()
                continue
            }

            _sending.value = Sending(batch.id, 0)
            val delivery = courier.deliver(batch, captionOf(batch)) { _sending.value = Sending(batch.id, it) }
            if (delivery.sent.isNotEmpty()) {
                queue.markSent(batch.id, delivery.sent)
                stalls = 0
            }

            val failure = delivery.failure ?: continue
            when (failure.reason) {
                Failure.Reason.NETWORK -> return Outcome.RETRY
                Failure.Reason.BUSY -> {
                    if (failure.retryAfterSeconds !in 1..MAX_PAUSE_SECONDS || ++stalls > MAX_STALLS) {
                        return Outcome.RETRY
                    }
                    pause(failure.retryAfterSeconds * 1000L)
                }
                Failure.Reason.NOT_CONFIGURED -> return blocked(Problem.NOT_CONFIGURED)
                Failure.Reason.SIGNED_OUT -> return blocked(Problem.SIGNED_OUT)
                Failure.Reason.NO_GROUP -> return blocked(Problem.NO_GROUP)
                Failure.Reason.NO_RIGHTS -> return blocked(Problem.NO_RIGHTS)
                Failure.Reason.REJECTED -> queue.markFailed(batch.id, failure.text)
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
