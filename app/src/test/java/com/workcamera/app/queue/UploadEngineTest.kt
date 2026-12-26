package com.workcamera.app.queue

import com.workcamera.app.queue.UploadEngine.Outcome
import com.workcamera.app.telegram.TelegramApi
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

/** Очередь вместе с настоящим сетевым кодом; вместо Telegram отвечает местный сервер. */
class UploadEngineTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val server = MockWebServer()
    private lateinit var queue: QueueStore
    private lateinit var engine: UploadEngine
    private var destination: Destination? = Destination(TOKEN, -100L)
    private val pauses = mutableListOf<Long>()

    @Before
    fun setUp() {
        server.start()
        openApp()
    }

    @After
    fun tearDown() = server.close()

    private fun openApp() {
        val client = OkHttpClient.Builder()
            .readTimeout(500, TimeUnit.MILLISECONDS)
            .build()
        queue = QueueStore(folder.root)
        engine = UploadEngine(
            queue = queue,
            api = TelegramApi(server.url("/").toString().trimEnd('/'), client),
            destination = { destination },
            onGroupMoved = { destination = destination!!.copy(chatId = it) },
            pause = { pauses += it },
        )
    }

    private fun drain() = runBlocking { engine.drain() }
    private fun photosOnDisk() = File(folder.root, "photos").list().orEmpty().size

    private fun answer(code: Int, body: String) = server.enqueue(MockResponse(code, body = body))
    private fun accepted() = answer(200, """{"ok":true,"result":{"message_id":1}}""")
    private fun acceptedAlbum() = answer(200, """{"ok":true,"result":[{"message_id":1},{"message_id":2}]}""")
    private fun refused(code: Int, description: String, parameters: String = "{}") = answer(
        code,
        """{"ok":false,"error_code":$code,"description":"$description","parameters":$parameters}""",
    )

    private fun RecordedRequest.method() = target.substringAfterLast('/')
    private fun RecordedRequest.text() = body!!.utf8()
    private fun RecordedRequest.field(name: String) =
        text().substringAfter("name=\"$name\"").substringAfter("\r\n\r\n").substringBefore("\r\n--")

    @Test
    fun `single photo is sent and deleted`() {
        queue.shoot(1)
        queue.setNote("Участок 7")
        queue.enqueueDraft(together = true)
        accepted()

        assertEquals(Outcome.DONE, drain())

        val request = server.takeRequest()
        assertEquals("/bot$TOKEN/sendPhoto", request.target)
        assertEquals("-100", request.field("chat_id"))
        assertTrue(request.field("caption").startsWith("Участок 7\n"))
        assertEquals("photo 1", request.field("photo"))
        assertEquals(0, photosOnDisk())
        assertNull(queue.nextWaiting())
    }

    @Test
    fun `photos sent together form one album with one caption`() {
        queue.shoot(3)
        queue.setNote("Участок \"7\"")
        queue.enqueueDraft(together = true)
        acceptedAlbum()

        assertEquals(Outcome.DONE, drain())

        val request = server.takeRequest()
        assertEquals("sendMediaGroup", request.method())
        val media = request.field("media")
        assertEquals(1, Regex("\"caption\"").findAll(media).count())
        assertTrue(media, "Участок \\\"7\\\"" in media)
        (0..2).forEach {
            assertTrue("attach://photo$it" in media)
            assertEquals("photo ${it + 1}", request.field("photo$it"))
        }
        assertEquals(1, server.requestCount)
        assertEquals(0, photosOnDisk())
    }

    @Test
    fun `photos sent separately are separate messages in order`() {
        queue.shoot(3)
        queue.enqueueDraft(together = false)
        repeat(3) { accepted() }

        assertEquals(Outcome.DONE, drain())

        val requests = List(3) { server.takeRequest() }
        assertTrue(requests.all { it.method() == "sendPhoto" })
        assertEquals(listOf("photo 1", "photo 2", "photo 3"), requests.map { it.field("photo") })
    }

    @Test
    fun `nothing is deleted while telegram has not confirmed`() {
        val problems = listOf<() -> Unit>(
            { answer(500, """{"ok":false,"error_code":500,"description":"Internal"}""") },
            { answer(502, "<html>Bad Gateway</html>") },
            { answer(200, "<html>Войдите в Wi-Fi</html>") },
            { answer(200, """{"ok":true}""") },
            { answer(200, "") },
            { server.enqueue(MockResponse.Builder().onRequestStart(SocketEffect.ShutdownConnection).build()) },
            { server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build()) },
        )
        queue.shoot(2)
        queue.enqueueDraft(together = true)

        problems.forEachIndexed { index, problem ->
            problem()
            assertEquals("случай $index", Outcome.RETRY, drain())
            assertEquals("случай $index", 2, photosOnDisk())
        }

        acceptedAlbum()
        assertEquals(Outcome.DONE, drain())
        assertEquals(0, photosOnDisk())
    }

    @Test
    fun `sending continues after the app was closed`() {
        queue.shoot(2)
        queue.enqueueDraft(together = false)
        accepted()
        answer(502, "")
        assertEquals(Outcome.RETRY, drain())
        assertEquals(1, photosOnDisk())

        openApp()
        accepted()

        assertEquals(Outcome.DONE, drain())
        val sent = List(3) { server.takeRequest().field("photo") }
        assertEquals(listOf("photo 1", "photo 2", "photo 2"), sent)
        assertEquals(0, photosOnDisk())
    }

    @Test
    fun `waits as long as telegram asks`() {
        queue.shoot(1)
        queue.enqueueDraft(together = true)
        refused(429, "Too Many Requests: retry after 17", """{"retry_after":17}""")
        accepted()

        assertEquals(Outcome.DONE, drain())
        assertEquals(listOf(17_000L), pauses)
    }

    @Test
    fun `long or endless flood control is left for later`() {
        queue.shoot(1)
        queue.enqueueDraft(together = true)
        refused(429, "Too Many Requests", """{"retry_after":600}""")
        assertEquals(Outcome.RETRY, drain())
        assertTrue(pauses.isEmpty())

        repeat(10) { refused(429, "Too Many Requests", """{"retry_after":1}""") }
        assertEquals(Outcome.RETRY, drain())
        assertEquals(5, pauses.size)
        assertEquals(1, photosOnDisk())
    }

    @Test
    fun `follows the group when it becomes a supergroup`() {
        queue.shoot(1)
        queue.enqueueDraft(together = true)
        refused(400, "Bad Request: group chat was upgraded to a supergroup chat", """{"migrate_to_chat_id":-1009}""")
        accepted()

        assertEquals(Outcome.DONE, drain())
        assertEquals(-1009L, destination!!.chatId)
        server.takeRequest()
        assertEquals("-1009", server.takeRequest().field("chat_id"))
    }

    @Test
    fun `setup problems stop the queue and keep everything`() {
        queue.shoot(2)
        queue.enqueueDraft(together = false)
        val cases = listOf(
            Triple(401, "Unauthorized", Problem.BAD_TOKEN),
            Triple(404, "Not Found", Problem.BAD_TOKEN),
            Triple(403, "Forbidden: bot was kicked from the supergroup chat", Problem.NO_GROUP),
            Triple(400, "Bad Request: chat not found", Problem.NO_GROUP),
            Triple(400, "Bad Request: not enough rights to send photos to the chat", Problem.NO_RIGHTS),
            Triple(400, "Bad Request: CHAT_SEND_PHOTOS_FORBIDDEN", Problem.NO_RIGHTS),
        )
        for ((code, description, problem) in cases) {
            refused(code, description)
            assertEquals(description, Outcome.BLOCKED, drain())
            assertEquals(description, problem, queue.state.value.problem)
        }
        assertEquals(2, queue.state.value.waiting.size)
        assertEquals(2, photosOnDisk())

        accepted()
        accepted()
        assertEquals(Outcome.DONE, drain())
        assertNull(queue.state.value.problem)
    }

    @Test
    fun `without settings photos wait`() {
        destination = null
        queue.shoot(1)
        queue.enqueueDraft(together = true)

        assertEquals(Outcome.BLOCKED, drain())
        assertEquals(Problem.NOT_CONFIGURED, queue.state.value.problem)
        assertEquals(0, server.requestCount)
        assertEquals(1, photosOnDisk())
    }

    @Test
    fun `one refused photo does not hold the others`() {
        queue.shoot(3)
        queue.enqueueDraft(together = false)
        accepted()
        refused(400, "Bad Request: IMAGE_PROCESS_FAILED")
        accepted()

        assertEquals(Outcome.DONE, drain())

        assertEquals("Bad Request: IMAGE_PROCESS_FAILED", queue.state.value.failed.single().error)
        assertEquals(1, photosOnDisk())
    }

    @Test
    fun `photo that vanished from disk does not jam the queue`() {
        val shots = queue.shoot(2)
        queue.enqueueDraft(together = false)
        queue.fileOf(shots[0]).delete()
        accepted()

        assertEquals(Outcome.DONE, drain())
        assertEquals("photo 2", server.takeRequest().field("photo"))
    }

    @Test
    fun `sending state is cleared when the run ends`() {
        queue.shoot(1)
        queue.enqueueDraft(together = true)
        answer(502, "")
        drain()
        assertNull(engine.sending.value)
    }

    private companion object {
        const val TOKEN = "123456789:test_token_test_token_test_token_123"
    }
}
