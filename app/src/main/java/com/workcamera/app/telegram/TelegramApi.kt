package com.workcamera.app.telegram

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import okio.Buffer
import okio.BufferedSink
import okio.ForwardingSink
import okio.buffer
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface TgResult<out T> {
    data class Ok<T>(val value: T) : TgResult<T>

    data class Fail(
        val reason: FailReason,
        val description: String = "",
        val retryAfterSeconds: Int = 0,
        val newChatId: Long? = null,
    ) : TgResult<Nothing>
}

enum class FailReason {
    /** До Telegram не достучались или ответ не дошёл. */
    NETWORK,

    /** Telegram перегружен или просит подождать. */
    BUSY,
    BAD_TOKEN,
    NO_GROUP,
    NO_RIGHTS,

    /** Группа сменила номер (стала супергруппой), новый номер — в newChatId. */
    GROUP_MOVED,

    /** Telegram отказался принять именно это сообщение. */
    REJECTED,
}

@Serializable
data class BotInfo(val username: String)

@Serializable
data class ChatInfo(val id: Long, val title: String = "", val type: String = "")

/**
 * Обращения к Telegram Bot API. Токен стоит прямо в адресе запроса, поэтому адреса
 * и тексты исключений нельзя ни писать в журнал, ни показывать на экране.
 */
class TelegramApi(private val baseUrl: String, private val client: OkHttpClient = defaultClient()) {

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun getMe(token: String): TgResult<BotInfo> =
        call(token, "getMe", FormBody.Builder().build()) { json.decodeFromJsonElement(it) }

    /** Группы и каналы, куда бота добавили за последние сутки (дольше Telegram события не хранит). */
    suspend fun findGroups(token: String): TgResult<List<ChatInfo>> {
        val body = FormBody.Builder()
            .add("offset", "-100")
            .add("allowed_updates", """["message","channel_post","my_chat_member"]""")
            .build()
        return call(token, "getUpdates", body) { groupsFrom(json.decodeFromJsonElement(it)) }
    }

    suspend fun sendText(token: String, chatId: Long, text: String): TgResult<Unit> {
        val body = FormBody.Builder().add("chat_id", chatId.toString()).add("text", text).build()
        return call(token, "sendMessage", body) { }
    }

    /** Одно фото уходит обычным сообщением, от двух до десяти — альбомом с общей подписью. */
    suspend fun sendPhotos(
        token: String,
        chatId: Long,
        photos: List<File>,
        caption: String,
        onProgress: (sent: Long, total: Long) -> Unit = { _, _ -> },
    ): TgResult<Unit> {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId.toString())
        val single = photos.singleOrNull()
        if (single != null) {
            form.addFormDataPart("caption", caption)
            form.addFormDataPart("photo", "photo.jpg", single.asRequestBody(JPEG))
        } else {
            val media = buildJsonArray {
                photos.indices.forEach { index ->
                    addJsonObject {
                        put("type", "photo")
                        put("media", "attach://photo$index")
                        // Подпись только у первого снимка: тогда Telegram показывает её под всем альбомом.
                        if (index == 0) put("caption", caption)
                    }
                }
            }
            form.addFormDataPart("media", media.toString())
            photos.forEachIndexed { index, file ->
                form.addFormDataPart("photo$index", "photo$index.jpg", file.asRequestBody(JPEG))
            }
        }
        val method = if (single != null) "sendPhoto" else "sendMediaGroup"
        return call(token, method, UploadBody(form.build(), onProgress)) { }
    }

    private suspend fun <T> call(
        token: String,
        method: String,
        body: RequestBody,
        parse: (JsonElement) -> T,
    ): TgResult<T> {
        val request = Request.Builder().url("$baseUrl/bot$token/$method").post(body).build()
        val (httpCode, text) = try {
            execute(request)
        } catch (_: IOException) {
            return TgResult.Fail(FailReason.NETWORK)
        }
        return try {
            val reply = json.decodeFromString<Reply>(text)
            if (reply.ok && reply.result != null && reply.result !is JsonNull) {
                TgResult.Ok(parse(reply.result))
            } else {
                failure(reply)
            }
        } catch (_: IllegalArgumentException) {
            // Ответил не Telegram: например, страница входа в чужой Wi-Fi или промежуточный сервер.
            val reason = if (httpCode == 413) FailReason.REJECTED else FailReason.NETWORK
            TgResult.Fail(reason, "HTTP $httpCode")
        }
    }

    private suspend fun execute(request: Request): Pair<Int, String> =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

                override fun onResponse(call: Call, response: Response) {
                    val reply = try {
                        response.use { it.code to it.body.string() }
                    } catch (e: IOException) {
                        return continuation.resumeWithException(e)
                    }
                    continuation.resume(reply)
                }
            })
        }

    private fun failure(reply: Reply): TgResult.Fail {
        val text = reply.description.lowercase()
        val reason = when {
            // У отказа Telegram всегда есть код. Без кода ответил кто-то другой, это не отказ.
            reply.errorCode == 0 -> FailReason.NETWORK
            reply.parameters?.migrateToChatId != null -> FailReason.GROUP_MOVED
            reply.errorCode == 401 || reply.errorCode == 404 -> FailReason.BAD_TOKEN
            reply.errorCode == 429 || reply.errorCode >= 500 -> FailReason.BUSY
            NO_RIGHTS_MARKS.any { it in text } -> FailReason.NO_RIGHTS
            reply.errorCode == 403 || NO_GROUP_MARKS.any { it in text } -> FailReason.NO_GROUP
            else -> FailReason.REJECTED
        }
        return TgResult.Fail(
            reason = reason,
            description = reply.description,
            retryAfterSeconds = reply.parameters?.retryAfter ?: 0,
            newChatId = reply.parameters?.migrateToChatId,
        )
    }

    private fun groupsFrom(updates: List<Update>): List<ChatInfo> {
        val found = LinkedHashMap<Long, ChatInfo>()
        for (update in updates) {
            val message = update.message ?: update.channelPost
            val chat = message?.chat ?: update.myChatMember?.chat ?: continue
            // Удаление и вставка поднимают самую свежую группу в конец списка.
            found.remove(chat.id)
            val gone = update.myChatMember?.newMember?.status in setOf("left", "kicked")
            if (!gone && message?.migrateToChatId == null && chat.type in GROUP_TYPES) found[chat.id] = chat
        }
        return found.values.reversed()
    }

    @Serializable
    private class Reply(
        val ok: Boolean = false,
        val result: JsonElement? = null,
        val description: String = "",
        @SerialName("error_code") val errorCode: Int = 0,
        val parameters: Parameters? = null,
    )

    @Serializable
    private class Parameters(
        @SerialName("migrate_to_chat_id") val migrateToChatId: Long? = null,
        @SerialName("retry_after") val retryAfter: Int? = null,
    )

    @Serializable
    private class Update(
        val message: Message? = null,
        @SerialName("channel_post") val channelPost: Message? = null,
        @SerialName("my_chat_member") val myChatMember: MemberChange? = null,
    )

    @Serializable
    private class Message(
        val chat: ChatInfo,
        @SerialName("migrate_to_chat_id") val migrateToChatId: Long? = null,
    )

    @Serializable
    private class MemberChange(val chat: ChatInfo, @SerialName("new_chat_member") val newMember: Member? = null)

    @Serializable
    private class Member(val status: String = "")

    private companion object {
        val JPEG = "image/jpeg".toMediaType()
        val GROUP_TYPES = setOf("group", "supergroup", "channel")
        val NO_RIGHTS_MARKS = listOf(
            "not enough rights", "have no rights", "need administrator rights",
            "chat_write_forbidden", "send_photos_forbidden", "send_media_forbidden",
            "chat_restricted", "topic_closed",
        )
        val NO_GROUP_MARKS = listOf("chat not found", "chat_id is empty", "peer_id_invalid", "group chat was deleted")

        fun defaultClient() = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .build()
    }
}

/** Считает отправленные байты и запрещает OkHttp молча повторять отправку: повторами ведает очередь. */
private class UploadBody(
    private val body: RequestBody,
    private val onProgress: (Long, Long) -> Unit,
) : RequestBody() {
    override fun contentType() = body.contentType()
    override fun contentLength() = body.contentLength()
    override fun isOneShot() = true

    override fun writeTo(sink: BufferedSink) {
        val total = contentLength()
        var sent = 0L
        val counting = object : ForwardingSink(sink) {
            override fun write(source: Buffer, byteCount: Long) {
                super.write(source, byteCount)
                sent += byteCount
                onProgress(sent, total)
            }
        }.buffer()
        body.writeTo(counting)
        counting.flush()
    }
}

private val TOKEN = Regex("""\d{6,}:[A-Za-z0-9_-]{30,}""")

/** Находит токен в тексте: можно вставить всё сообщение от BotFather целиком. */
fun extractToken(text: String): String? = TOKEN.find(text)?.value
