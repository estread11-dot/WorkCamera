package com.workcamera.app.telegram

import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.drinkless.tdlib.JsonClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** Канал к TDLib, официальной библиотеке Telegram. В тестах вместо неё стоит поддельная. */
interface TdTransport {
    /** Заводит новый экземпляр. Он оживает с первого запроса. */
    fun open(): Int
    fun send(client: Int, request: String)

    /** Следующее сообщение или null, если за отведённое время ничего не пришло. */
    fun receive(timeoutSeconds: Double): String?
}

object TdLibrary : TdTransport {
    init {
        // В журнал библиотеки попадают номера телефонов и названия чатов, поэтому он выключен.
        JsonClient.execute("""{"@type":"setLogStream","log_stream":{"@type":"logStreamEmpty"}}""")
        JsonClient.execute("""{"@type":"setLogVerbosityLevel","new_verbosity_level":0}""")
    }

    override fun open() = JsonClient.createClientId()
    override fun send(client: Int, request: String) = JsonClient.send(client, request)
    override fun receive(timeoutSeconds: Double): String? = JsonClient.receive(timeoutSeconds)
}

/** Отказ Telegram или самой библиотеки. */
class TdError(val code: Int, message: String) : Exception(message)

/** Запросы к TDLib с ответами и подписка на её события. */
class TdClient(private val transport: TdTransport) {

    private val answers = ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()
    private val listeners = ConcurrentHashMap<String, CopyOnWriteArrayList<(JsonObject) -> Unit>>()
    private val lastId = AtomicLong()
    private var receiver: Thread? = null

    @Volatile
    private var client = 0

    /** События приходят по одному и по порядку. Обработчик не должен ждать ответов TDLib. */
    fun on(update: String, listener: (JsonObject) -> Unit) {
        listeners.getOrPut(update) { CopyOnWriteArrayList() } += listener
    }

    @Synchronized
    fun open() {
        client = transport.open()
        if (receiver == null) {
            receiver = thread(isDaemon = true, name = "tdlib") {
                while (true) transport.receive(RECEIVE_SECONDS)?.let(::dispatch)
            }
        }
        transport.send(client, """{"@type":"getAuthorizationState"}""")
    }

    suspend fun call(function: String, fields: JsonObjectBuilder.() -> Unit = {}): JsonObject {
        val id = lastId.incrementAndGet()
        val answer = CompletableDeferred<JsonObject>()
        answers[id] = answer
        val request = buildJsonObject {
            put("@type", function)
            put("@extra", id)
            fields()
        }
        transport.send(client, request.toString())
        val result = try {
            answer.await()
        } finally {
            answers.remove(id)
        }
        if (result.type == "error") throw TdError(result.long("code").toInt(), result.string("message"))
        return result
    }

    private fun dispatch(text: String) {
        // Телеграм присылает события обо всех чатах аккаунта. Ненужные отбрасываем, не разбирая.
        val type = text.substringAfter("\"@type\":\"", "").substringBefore('"')
        val interested = listeners[type]
        if (interested == null && type.startsWith("update")) return

        val message = Json.parseToJsonElement(text).jsonObject
        val id = (message["@extra"] as? JsonPrimitive)?.longOrNull
        if (id != null) {
            answers[id]?.complete(message)
        } else if (message.long("@client_id").toInt() == client) {
            interested?.forEach { it(message) }
        }
    }

    private companion object {
        const val RECEIVE_SECONDS = 10.0
    }
}

val JsonObject.type: String get() = string("@type")
fun JsonObject.string(name: String): String = (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
fun JsonObject.long(name: String): Long = (this[name] as? JsonPrimitive)?.longOrNull ?: 0L
fun JsonObject.bool(name: String): Boolean = (this[name] as? JsonPrimitive)?.booleanOrNull ?: false
fun JsonObject.obj(name: String): JsonObject? = this[name] as? JsonObject
fun JsonObject.list(name: String): List<JsonObject> = (this[name] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

/** Вложенный объект TDLib: `"имя": {"@type": "тип", ...}`. */
fun JsonObjectBuilder.putTyped(name: String, type: String, fields: JsonObjectBuilder.() -> Unit = {}) {
    putJsonObject(name) {
        put("@type", type)
        fields()
    }
}
