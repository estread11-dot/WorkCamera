package com.workcamera.app.telegram

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Учебный Telegram для проверки экранов без аккаунта: `gradlew assembleDebug -Pdemo`.
 * Подходит любой номер и любой код, кроме 00000. Облачный пароль тоже любой.
 * Отправка идёт со скоростью [SPEED]. Файл `offline` в папке сеанса ставит её на паузу.
 */
class DemoTelegram : TdTransport {

    private val inbox = LinkedBlockingQueue<String>()
    private val lastId = AtomicInteger(1000)
    private var client = 0
    private var session = File("")
    private val groups = linkedMapOf(
        11L to """"title":"Соседи по дому","open":true,"members":214""",
        12L to """"title":"Семья","open":false,"members":5""",
    )

    override fun open(): Int = ++client

    override fun receive(timeoutSeconds: Double): String? =
        inbox.poll((timeoutSeconds * 1000).toLong(), TimeUnit.MILLISECONDS)

    override fun send(client: Int, request: String) {
        val message = Json.parseToJsonElement(request).jsonObject
        val answer = answer(message) ?: return
        push(JsonObject(Json.parseToJsonElement(answer).jsonObject + listOfNotNull(message["@extra"]?.let { "@extra" to it })))
    }

    private fun answer(message: JsonObject): String? {
        when (message.type) {
            "getAuthorizationState" -> return null.also { state("WaitTdlibParameters") }
            "setTdlibParameters" -> {
                session = File(message.string("database_directory")).apply { mkdirs() }
                state(if (File(session, "signed").exists()) "Ready" else "WaitPhoneNumber")
                update("""{"@type":"updateConnectionState","state":{"@type":"connectionStateReady"}}""")
            }
            "setAuthenticationPhoneNumber" -> state(
                "WaitCode",
                ""","code_info":{"phone_number":"${message.string("phone_number")}","type":{"@type":"authenticationCodeTypeTelegramMessage"}}""",
            )
            "checkAuthenticationCode" -> {
                if (message.string("code") == "00000") return error("PHONE_CODE_INVALID")
                state("WaitPassword", ""","password_hint":"любимый город"""")
            }
            "checkAuthenticationPassword" -> {
                File(session, "signed").createNewFile()
                state("Ready")
            }
            "logOut", "destroy" -> {
                session.deleteRecursively()
                state("Closed")
            }
            "getMe" -> return """{"@type":"user","first_name":"Иван","last_name":"Петров","is_premium":true}"""
            "loadChats" -> {
                groups.keys.forEach(::announce)
                return error("Not Found", 404)
            }
            "createNewSupergroupChat" -> {
                groups[13] = """"title":"${message.string("title")}","open":false,"members":1"""
                File(session, "group").writeText(message.string("title"))
                announce(13)
                return chat(13)
            }
            "getChat" -> {
                val id = -message.long("chat_id")
                if (id == 13L && File(session, "group").exists()) {
                    groups[13] = """"title":"${File(session, "group").readText()}","open":false,"members":1"""
                }
                if (id !in groups) return error("Chat not found")
                announce(id)
                return chat(id)
            }
            "getSupergroup" -> return supergroup(message.long("supergroup_id"))
            "sendMessage" -> return upload(listOf(message.obj("input_message_content")!!)).single()
            "sendMessageAlbum" -> {
                val sent = upload(message.list("input_message_contents"))
                return """{"@type":"messages","messages":[${sent.joinToString()}]}"""
            }
        }
        return """{"@type":"ok"}"""
    }

    private fun upload(contents: List<JsonObject>): List<String> {
        val parts = contents.map { content ->
            val kind = if (content.type == "inputMessageVideo") "video" else "photo"
            val path = content.obj(kind)?.obj(kind)?.string("path")
            Triple(lastId.incrementAndGet(), kind, path?.let(::File)?.length() ?: 0L)
        }
        thread {
            for ((id, _, size) in parts) {
                var done = 0L
                while (done < size) {
                    Thread.sleep(200)
                    if (File(session, "offline").exists()) continue
                    done = minOf(size, done + SPEED / 5)
                    update("""{"@type":"updateFile","file":{"id":$id,"remote":{"uploaded_size":$done}}}""")
                }
            }
            Thread.sleep(600)
            for ((id, _, _) in parts) update("""{"@type":"updateMessageSendSucceeded","old_message_id":$id,"message":{"id":${id + 1}}}""")
        }
        return parts.map { (id, kind, _) ->
            val file = """{"id":$id}"""
            val content = if (kind == "video") {
                """{"@type":"messageVideo","video":{"video":$file}}"""
            } else {
                """{"@type":"messagePhoto","photo":{"sizes":[{"photo":$file}]}}"""
            }
            """{"@type":"message","id":$id,"content":$content}"""
        }
    }

    private fun announce(id: Long) {
        update("""{"@type":"updateSupergroup","supergroup":${supergroup(id)}}""")
        update("""{"@type":"updateNewChat","chat":${chat(id)}}""")
    }

    private fun chat(id: Long): String {
        val about = about(id)
        return """{"@type":"chat","id":-$id,"title":"${about.string("title")}","permissions":{"can_send_photos":true},
            "type":{"@type":"chatTypeSupergroup","supergroup_id":$id,"is_channel":false}}"""
    }

    private fun supergroup(id: Long): String {
        val about = about(id)
        val address = if (about.bool("open")) "\"adres\"" else ""
        val status = if (id == 13L) "chatMemberStatusCreator" else "chatMemberStatusMember"
        return """{"@type":"supergroup","id":$id,"member_count":${about.long("members")},
            "usernames":{"active_usernames":[$address]},"status":{"@type":"$status"}}"""
    }

    private fun about(id: Long) = Json.parseToJsonElement("{${groups.getValue(id)}}").jsonObject

    private fun state(name: String, more: String = "") =
        update("""{"@type":"updateAuthorizationState","authorization_state":{"@type":"authorizationState$name"$more}}""")

    private fun error(text: String, code: Int = 400) = """{"@type":"error","code":$code,"message":"$text"}"""

    private fun update(json: String) = push(Json.parseToJsonElement(json).jsonObject)

    private fun push(message: JsonObject) {
        val ordered = LinkedHashMap<String, JsonElement>()
        ordered["@type"] = message.getValue("@type")
        ordered.putAll(message)
        ordered["@client_id"] = JsonPrimitive(client)
        inbox += JsonObject(ordered).toString()
    }

    private companion object {
        /** Байт в секунду. */
        const val SPEED = 60_000L
    }
}
