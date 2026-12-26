package com.workcamera.app.telegram

import com.workcamera.app.queue.Batch
import com.workcamera.app.queue.Courier
import com.workcamera.app.queue.Delivery
import com.workcamera.app.queue.Failure
import com.workcamera.app.queue.Failure.Reason
import com.workcamera.app.queue.Shot
import com.workcamera.app.settings.SecretStore
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Файл снимка и то, что о нём надо сообщить Telegram. */
data class Media(
    val file: File,
    val width: Int,
    val height: Int,
    val seconds: Int = 0,
    val cover: Cover? = null,
) {
    data class Cover(val file: File, val width: Int, val height: Int)
}

/**
 * Отправляет снимки от имени пользователя через TDLib.
 *
 * TDLib сама режет большой файл на части, повторяет сбойные и после обрыва продолжает
 * с того места, где остановилась. Здесь остаётся дождаться её ответа о каждом сообщении.
 */
class TdCourier(
    private val td: TdClient,
    private val account: Account,
    private val groups: Groups,
    private val secrets: SecretStore,
    private val read: (Shot) -> Media,
    private val stallMillis: Long = 3 * 60_000,
) : Courier {

    /** Пачка, которую TDLib уже взяла. Переживает остановку фонового задания, но не процесса. */
    private class Flight(val chatId: Long, val shots: Map<Long, Shot>, val files: Map<Int, Long>, val refused: TdError?) {
        private val total = files.values.sum().coerceAtLeast(1)
        fun bytes(uploaded: Map<Int, Long>): Long = files.keys.sumOf { uploaded[it] ?: 0L }
        fun percent(bytes: Long): Int = (bytes * 100 / total).toInt().coerceIn(0, 100)
    }

    private class Outcome(val error: TdError?, val retryAfterSeconds: Int)

    private val flights = ConcurrentHashMap<String, Flight>()
    private val outcomes = MutableStateFlow<Map<Long, Outcome>>(emptyMap())
    private val uploaded = MutableStateFlow<Map<Int, Long>>(emptyMap())

    init {
        td.on("updateAuthorizationState") { update ->
            // Сеанс закончился — вместе с ним пропало и всё, что TDLib не успела отправить.
            if (update.obj("authorization_state")?.type != "authorizationStateReady") flights.clear()
        }
        td.on("updateMessageSendSucceeded") { update ->
            outcomes.update { it + (update.long("old_message_id") to Outcome(null, 0)) }
        }
        td.on("updateMessageSendFailed") { update ->
            val error = update.obj("error")
            val wait = (update.obj("message")?.obj("sending_state")?.get("retry_after") as? JsonPrimitive)
                ?.content?.toDoubleOrNull()?.toInt() ?: 0
            val outcome = Outcome(TdError(error?.long("code")?.toInt() ?: 0, error?.string("message").orEmpty()), wait)
            outcomes.update { it + (update.long("old_message_id") to outcome) }
        }
        td.on("updateFile") { update ->
            val file = update.obj("file") ?: return@on
            val id = file.long("id").toInt()
            if (flights.values.any { id in it.files }) {
                uploaded.update { it + (id to (file.obj("remote")?.long("uploaded_size") ?: 0L)) }
            }
        }
    }

    override suspend fun deliver(batch: Batch, caption: String, onProgress: (Int) -> Unit): Delivery {
        val chatId = try {
            readyChat()
        } catch (e: Refusal) {
            return Delivery(emptySet(), e.failure)
        }
        val flight = flights[batch.id] ?: try {
            // Если задание остановят посреди запроса, пачка всё равно должна остаться на учёте.
            withContext(NonCancellable) { send(batch, chatId, caption).also { flights[batch.id] = it } }
        } catch (e: TdError) {
            return Delivery(emptySet(), failureOf(e))
        }

        // Если ответа пока нет, пачка остаётся у TDLib: следующая попытка продолжит ждать её же.
        if (!await(flight, onProgress)) return Delivery(emptySet(), Failure(Reason.NETWORK))
        return land(batch, flight)
    }

    /** Короткое сообщение для проверки связи. */
    suspend fun sendText(text: String): Failure? {
        val chatId = try {
            readyChat()
        } catch (e: Refusal) {
            return e.failure
        }
        return try {
            val message = td.call("sendMessage") {
                put("chat_id", chatId)
                putTyped("input_message_content", "inputMessageText") {
                    putTyped("text", "formattedText") { put("text", text) }
                }
            }
            val id = message.long("id")
            val outcome = withTimeoutOrNull(TEXT_TIMEOUT_MILLIS) { outcomes.first { id in it }[id] }
                ?: return Failure(Reason.NETWORK)
            outcomes.update { it - id }
            outcome.error?.let { failureOf(it, outcome.retryAfterSeconds) }
        } catch (e: TdError) {
            failureOf(e)
        }
    }

    private class Refusal(val failure: Failure) : Exception()

    private suspend fun readyChat(): Long {
        val settings = secrets.current()
        if (!settings.hasKeys || settings.chatId == null) throw Refusal(Failure(Reason.NOT_CONFIGURED))
        val state = withTimeoutOrNull(START_TIMEOUT_MILLIS) { account.state.first { it !is SignIn.Loading } }
            ?: throw Refusal(Failure(Reason.NETWORK))
        if (state !is SignIn.Ready) throw Refusal(Failure(Reason.SIGNED_OUT))
        return try {
            groups.resolve() ?: throw Refusal(Failure(Reason.NO_GROUP))
        } catch (e: TdError) {
            throw Refusal(failureOf(e))
        }
    }

    private suspend fun send(batch: Batch, chatId: Long, caption: String): Flight {
        val media = batch.shots.map { it to read(it) }
        val messages = if (media.size == 1) {
            listOf(
                td.call("sendMessage") {
                    put("chat_id", chatId)
                    val (shot, item) = media.single()
                    putTyped("input_message_content", contentType(shot)) { content(shot, item, caption) }
                },
            )
        } else {
            td.call("sendMessageAlbum") {
                put("chat_id", chatId)
                putJsonArray("input_message_contents") {
                    media.forEachIndexed { index, (shot, item) ->
                        addJsonObject {
                            put("@type", contentType(shot))
                            // Подпись только у первого снимка: тогда Telegram показывает её под всем альбомом.
                            content(shot, item, if (index == 0) caption else "")
                        }
                    }
                }
            }.list("messages")
        }
        return Flight(
            chatId = chatId,
            shots = messages.mapIndexed { index, message -> message.long("id") to batch.shots[index] }.toMap(),
            files = messages.mapIndexed { index, message -> fileId(message) to media[index].second.file.length() }.toMap(),
            refused = TdError(0, "Telegram принял не все снимки").takeIf { messages.size < batch.shots.size },
        )
    }

    /** Ждёт ответа обо всех сообщениях. False — связь пропала надолго или пользователь вышел из аккаунта. */
    private suspend fun await(flight: Flight, onProgress: (Int) -> Unit): Boolean {
        while (true) {
            val seen = flight.bytes(uploaded.value)
            onProgress(flight.percent(seen))
            val event = withTimeoutOrNull(stallMillis) {
                combine(outcomes, uploaded, account.state) { results, bytes, state ->
                    when {
                        results.keys.containsAll(flight.shots.keys) -> Event.LANDED
                        state !is SignIn.Ready -> Event.LOST
                        flight.bytes(bytes) != seen -> Event.MOVED
                        else -> null
                    }
                }.filterNotNull().first()
            }
            when (event) {
                Event.LANDED -> return true
                Event.MOVED -> continue
                Event.LOST, null -> return false
            }
        }
    }

    private enum class Event { LANDED, MOVED, LOST }

    private suspend fun land(batch: Batch, flight: Flight): Delivery {
        val results = outcomes.value
        flights.remove(batch.id)
        outcomes.update { it - flight.shots.keys }
        uploaded.update { it - flight.files.keys }

        val failed = flight.shots.filterKeys { results.getValue(it).error != null }
        val sent = (flight.shots - failed.keys).values.mapTo(HashSet()) { it.id }
        val first = failed.keys.firstOrNull()?.let(results::getValue)
        if (failed.isNotEmpty()) forget(flight.chatId, failed.keys)
        val error = first?.error ?: flight.refused
        return Delivery(sent, error?.let { failureOf(it, first?.retryAfterSeconds ?: 0) })
    }

    /** Неотправленные сообщения TDLib держит у себя. Повтором ведает наша очередь, поэтому убираем их. */
    private suspend fun forget(chatId: Long, messages: Set<Long>) {
        try {
            td.call("deleteMessages") {
                put("chat_id", chatId)
                putJsonArray("message_ids") { messages.forEach { add(it) } }
            }
        } catch (_: TdError) {
        }
    }

    private fun contentType(shot: Shot) = if (shot.video) "inputMessageVideo" else "inputMessagePhoto"

    private fun JsonObjectBuilder.content(shot: Shot, media: Media, caption: String) {
        val kind = if (shot.video) "video" else "photo"
        putTyped(kind, if (shot.video) "inputVideo" else "inputPhoto") {
            localFile(kind, media.file)
            media.cover?.let { cover ->
                putTyped("thumbnail", "inputThumbnail") {
                    localFile("thumbnail", cover.file)
                    put("width", cover.width)
                    put("height", cover.height)
                }
            }
            put("width", media.width)
            put("height", media.height)
            if (shot.video) {
                put("duration", media.seconds)
                put("supports_streaming", true)
            }
        }
        if (caption.isNotEmpty()) putTyped("caption", "formattedText") { put("text", caption) }
    }

    private fun JsonObjectBuilder.localFile(name: String, file: File) =
        putTyped(name, "inputFileLocal") { put("path", file.path) }

    private fun fileId(message: JsonObject): Int {
        val content = message.obj("content")
        val file = when (content?.type) {
            "messagePhoto" -> content.obj("photo")?.list("sizes")?.lastOrNull()?.obj("photo")
            "messageVideo" -> content.obj("video")?.obj("video")
            else -> null
        }
        return file?.long("id")?.toInt() ?: 0
    }

    private companion object {
        const val START_TIMEOUT_MILLIS = 60_000L
        const val TEXT_TIMEOUT_MILLIS = 30_000L
    }
}

private val RETRY_AFTER = Regex("""retry after (\d+)|FLOOD_WAIT_(\d+)""")
private val NO_RIGHTS_MARKS = listOf(
    "write access", "not enough rights", "have no rights", "chat_write_forbidden", "send_photos_forbidden",
    "send_videos_forbidden", "send_media_forbidden", "chat_restricted", "topic_closed", "chat_admin_required",
)
private val NO_GROUP_MARKS = listOf("chat not found", "chat_id_invalid", "channel_private", "channel_invalid", "peer_id_invalid", "deactivated")

fun failureOf(error: TdError, retryAfterSeconds: Int = 0): Failure {
    val text = error.message.orEmpty()
    val lower = text.lowercase()
    val wait = RETRY_AFTER.find(text)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toInt() ?: retryAfterSeconds
    val reason = when {
        error.code == 429 || wait > 0 -> Reason.BUSY
        error.code == 401 || "authorization" in lower -> Reason.SIGNED_OUT
        NO_RIGHTS_MARKS.any { it in lower } -> Reason.NO_RIGHTS
        NO_GROUP_MARKS.any { it in lower } -> Reason.NO_GROUP
        error.code >= 500 || error.code < 0 -> Reason.NETWORK
        else -> Reason.REJECTED
    }
    return Failure(reason, text, wait)
}
