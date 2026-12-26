package com.workcamera.app.telegram

import com.workcamera.app.settings.SecretStore
import com.workcamera.app.settings.TextCipher
import com.workcamera.app.settings.TextFile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Поддельная TDLib: запоминает запросы и отвечает так, как велит тест. По умолчанию — «ok». */
class FakeTdlib : TdTransport {

    val requests = CopyOnWriteArrayList<JsonObject>()
    private val inbox = LinkedBlockingQueue<String>()
    private val rules = ConcurrentHashMap<String, (JsonObject) -> String?>()

    @Volatile
    var client = 0
        private set

    /** [reply] возвращает JSON ответа или null, если ответа не будет. */
    fun on(function: String, reply: (JsonObject) -> String?) {
        rules[function] = reply
    }

    /** Первое расхождение с официальным описанием TDLib. Тест обязан убедиться, что его нет. */
    @Volatile
    var mismatch: Throwable? = null
        private set

    fun update(json: String) {
        val message = Json.parseToJsonElement(json).jsonObject
        verify { TdScheme.checkUpdate(message) }
        push(client, message)
    }

    private fun verify(check: () -> Unit) {
        try {
            check()
        } catch (e: AssertionError) {
            if (mismatch == null) mismatch = e
        }
    }

    fun state(json: String) = update("""{"@type":"updateAuthorizationState","authorization_state":$json}""")

    fun asked(function: String): List<JsonObject> = requests.filter { it.type == function }

    override fun open(): Int = ++client

    override fun send(client: Int, request: String) {
        val message = Json.parseToJsonElement(request).jsonObject
        requests += message
        verify { TdScheme.checkRequest(message) }
        val rule = rules[message.type]
        val reply = if (rule == null) """{"@type":"ok"}""" else rule(message) ?: return
        val extra = message["@extra"]
        val answer = Json.parseToJsonElement(reply).jsonObject
        // Простое «ok» по умолчанию тесты подставляют и там, где ответ им не важен.
        if (rule != null) verify { TdScheme.checkAnswer(message.type, answer) }
        push(client, if (extra == null) answer else JsonObject(answer + ("@extra" to extra)))
    }

    override fun receive(timeoutSeconds: Double): String? =
        inbox.poll((timeoutSeconds * 1000).toLong(), TimeUnit.MILLISECONDS)

    private fun push(client: Int, message: JsonObject) {
        // Как у настоящей TDLib, @type стоит первым.
        val ordered = LinkedHashMap<String, JsonElement>()
        ordered["@type"] = message.getValue("@type")
        ordered.putAll(message)
        ordered["@client_id"] = JsonPrimitive(client)
        inbox += JsonObject(ordered).toString()
    }
}

class MemoryFile(var text: String? = null) : TextFile {
    override fun read() = text
    override fun write(text: String) {
        this.text = text
    }
}

/** Вместо шифрования переворачивает строку: видно, что открытым текстом ничего не пишется. */
object ReversingCipher : TextCipher {
    override fun encrypt(text: String) = text.reversed()
    override fun decrypt(text: String) = text.reversed()
}

fun memorySecrets(file: TextFile = MemoryFile()) = SecretStore(file, ReversingCipher)

suspend inline fun <reified T> Flow<Any?>.awaitIs(): T = withTimeout(5_000) { first { it is T } } as T
