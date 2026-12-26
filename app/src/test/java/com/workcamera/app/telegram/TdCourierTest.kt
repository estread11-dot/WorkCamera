package com.workcamera.app.telegram

import com.workcamera.app.queue.Batch
import com.workcamera.app.queue.Delivery
import com.workcamera.app.queue.Failure.Reason
import com.workcamera.app.queue.Shot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Collections

class TdCourierTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val library = FakeTdlib()
    private val secrets = memorySecrets()
    private val td = TdClient(library)
    private lateinit var account: Account
    private lateinit var groups: Groups
    private lateinit var courier: TdCourier

    private val photo1 = Shot("photo1", 1)
    private val photo2 = Shot("photo2", 2)
    private val video = Shot("video", 3, video = true)

    @Before
    fun setUp(): Unit = runBlocking {
        account = Account(td, secrets, folder.newFolder("td"), DeviceInfo("m", "s", "v"), scope)
        groups = Groups(td, secrets)
        courier = TdCourier(td, account, groups, secrets, ::media, stallMillis = 400)
        library.on("getAuthorizationState") {
            library.state("""{"@type":"authorizationStateWaitTdlibParameters"}""")
            null
        }
        library.on("setTdlibParameters") {
            library.state("""{"@type":"authorizationStateReady"}""")
            OK
        }
        library.on("getMe") { """{"@type":"user","first_name":"Иван"}""" }
        library.on("getChat") { supergroupChat(GROUP) }
        library.on("sendMessage") { request -> message(100, request.obj("input_message_content")!!) }
        library.on("sendMessageAlbum") { request ->
            val messages = request.list("input_message_contents").mapIndexed { index, content -> message(100 + index, content) }
            """{"@type":"messages","messages":[${messages.joinToString()}]}"""
        }
        secrets.update { it.copy(apiId = 1, apiHash = "h", chatId = GROUP, chatTitle = "Фото") }
        account.start()
        account.state.awaitIs<SignIn.Ready>()
    }

    @After
    fun tearDown() {
        scope.cancel()
        library.mismatch?.let { throw it }
    }

    private fun media(shot: Shot): Media {
        val file = folder.root.resolve(shot.id).apply { if (!exists()) writeBytes(ByteArray(1000)) }
        return if (shot.video) Media(file, 1080, 1920, 65, Media.Cover(file, 180, 320)) else Media(file, 1920, 2560)
    }

    private fun batch(vararg shots: Shot) = Batch("batch", shots.toList())
    private fun succeeded(id: Int) =
        library.update("""{"@type":"updateMessageSendSucceeded","message":{"id":${id + 5000}},"old_message_id":$id}""")

    private fun failed(id: Int, code: Int, text: String, wait: Double = 0.0) = library.update(
        """{"@type":"updateMessageSendFailed","old_message_id":$id,"error":{"@type":"error","code":$code,"message":"$text"},
            "message":{"id":$id,"sending_state":{"@type":"messageSendingStateFailed","retry_after":$wait}}}""",
    )

    private fun uploaded(file: Int, bytes: Int) =
        library.update("""{"@type":"updateFile","file":{"id":$file,"remote":{"uploaded_size":$bytes}}}""")

    private suspend fun waitFor(function: String, count: Int = 1) =
        withTimeout(5_000) { while (library.asked(function).size < count) delay(5) }

    private fun deliver(batch: Batch, progress: MutableList<Int> = mutableListOf()) =
        scope.async { courier.deliver(batch, "Участок 7") { progress += it } }

    private fun chatOf(request: JsonObject) = request.long("chat_id")

    @Test
    fun `photo goes with its size and caption`(): Unit = runBlocking {
        val result = deliver(batch(photo1))
        waitFor("sendMessage")
        assertFalse(result.isCompleted)
        succeeded(100)

        assertEquals(Delivery(setOf("photo1")), result.await())
        val request = library.asked("sendMessage").single()
        assertEquals(GROUP, chatOf(request))
        val content = request.obj("input_message_content")!!
        assertEquals("inputMessagePhoto", content.type)
        assertEquals("Участок 7", content.obj("caption")!!.string("text"))
        val input = content.obj("photo")!!
        assertEquals("inputPhoto", input.type)
        assertEquals(1920L to 2560L, input.long("width") to input.long("height"))
        assertEquals(folder.root.resolve("photo1").path, input.obj("photo")!!.string("path"))
    }

    @Test
    fun `video goes with duration, cover and streaming`(): Unit = runBlocking {
        val result = deliver(batch(video))
        waitFor("sendMessage")
        succeeded(100)

        assertEquals(Delivery(setOf("video")), result.await())
        val input = library.asked("sendMessage").single().obj("input_message_content")!!.obj("video")!!
        assertEquals("inputVideo", input.type)
        assertEquals(65L, input.long("duration"))
        assertEquals(1080L to 1920L, input.long("width") to input.long("height"))
        assertTrue(input.bool("supports_streaming"))
        assertEquals("inputThumbnail", input.obj("thumbnail")!!.type)
    }

    @Test
    fun `photos and videos share one album with one caption`(): Unit = runBlocking {
        val result = deliver(batch(photo1, video, photo2))
        waitFor("sendMessageAlbum")
        listOf(102, 100, 101).forEach(::succeeded)

        assertEquals(setOf("photo1", "video", "photo2"), result.await().sent)
        val contents = library.asked("sendMessageAlbum").single().list("input_message_contents")
        assertEquals(listOf("inputMessagePhoto", "inputMessageVideo", "inputMessagePhoto"), contents.map { it.type })
        assertEquals(listOf(true, false, false), contents.map { "caption" in it })
        assertTrue(library.asked("sendMessage").isEmpty())
    }

    @Test
    fun `progress follows the uploaded bytes`(): Unit = runBlocking {
        val progress = Collections.synchronizedList(mutableListOf<Int>())
        val result = deliver(batch(photo1, photo2), progress)
        withTimeout(5_000) { while (progress.isEmpty()) delay(5) }
        uploaded(file = 1100, bytes = 1000)
        withTimeout(5_000) { while (50 !in progress) delay(5) }
        uploaded(file = 1101, bytes = 500)
        withTimeout(5_000) { while (75 !in progress) delay(5) }
        succeeded(100)
        succeeded(101)
        result.await()
        assertEquals(progress.sorted(), progress)
    }

    @Test
    fun `partly accepted album reports exactly what has arrived`(): Unit = runBlocking {
        val result = deliver(batch(photo1, video, photo2))
        waitFor("sendMessageAlbum")
        succeeded(100)
        failed(101, 400, "MEDIA_INVALID")
        succeeded(102)

        val delivery = result.await()
        assertEquals(setOf("photo1", "photo2"), delivery.sent)
        assertEquals(Reason.REJECTED, delivery.failure!!.reason)
        assertEquals("MEDIA_INVALID", delivery.failure!!.text)
        // Несостоявшееся сообщение убирается, иначе TDLib держала бы его у себя.
        assertEquals("[101]", (library.asked("deleteMessages").single()["message_ids"] as JsonArray).toString())
    }

    @Test
    fun `flood control passes the waiting time`(): Unit = runBlocking {
        val result = deliver(batch(photo1))
        waitFor("sendMessage")
        failed(100, 429, "Too Many Requests: retry after 23", wait = 23.0)
        val failure = result.await().failure!!
        assertEquals(Reason.BUSY to 23, failure.reason to failure.retryAfterSeconds)
    }

    @Test
    fun `stopped job does not send the same thing twice`(): Unit = runBlocking {
        val first = deliver(batch(video))
        waitFor("sendMessage")
        first.cancelAndJoin()

        val second = deliver(batch(video))
        delay(100)
        succeeded(100)

        assertEquals(Delivery(setOf("video")), second.await())
        assertEquals(1, library.asked("sendMessage").size)
    }

    @Test
    fun `answer that came while nobody was waiting is not lost`(): Unit = runBlocking {
        val first = deliver(batch(video))
        waitFor("sendMessage")
        first.cancelAndJoin()
        succeeded(100)

        assertEquals(Delivery(setOf("video")), deliver(batch(video)).await())
        assertEquals(1, library.asked("sendMessage").size)
    }

    @Test
    fun `silence means bad connection, and the same upload is continued`(): Unit = runBlocking {
        assertEquals(Reason.NETWORK, deliver(batch(video)).await().failure!!.reason)

        val again = deliver(batch(video))
        delay(50)
        succeeded(100)
        assertEquals(setOf("video"), again.await().sent)
        assertEquals(1, library.asked("sendMessage").size)
    }

    @Test
    fun `slow but moving upload is not treated as a dead one`(): Unit = runBlocking {
        val result = deliver(batch(video))
        waitFor("sendMessage")
        // Всего 800 мс — вдвое дольше, чем терпим полную тишину.
        repeat(8) { step ->
            delay(100)
            uploaded(file = 1100, bytes = step + 1)
        }
        succeeded(100)
        assertEquals(Delivery(setOf("video")), result.await())
    }

    @Test
    fun `after signing in again the lost upload starts over`(): Unit = runBlocking {
        val first = deliver(batch(photo1))
        waitFor("sendMessage")
        library.on("setTdlibParameters") {
            library.state("""{"@type":"authorizationStateWaitPhoneNumber"}""")
            OK
        }
        library.state("""{"@type":"authorizationStateClosed"}""")
        assertEquals(Reason.NETWORK, first.await().failure!!.reason)
        account.state.awaitIs<SignIn.NeedPhone>()
        assertEquals(Reason.SIGNED_OUT, deliver(batch(photo1)).await().failure!!.reason)

        library.state("""{"@type":"authorizationStateReady"}""")
        account.state.awaitIs<SignIn.Ready>()
        val second = deliver(batch(photo1))
        waitFor("sendMessage", 2)
        succeeded(100)
        assertEquals(setOf("photo1"), second.await().sent)
    }

    @Test
    fun `refusals are told apart`(): Unit = runBlocking {
        val cases = listOf(
            Triple(400, "Have no write access to the chat", Reason.NO_RIGHTS),
            Triple(400, "Not enough rights to send photos to the chat", Reason.NO_RIGHTS),
            Triple(400, "Chat not found", Reason.NO_GROUP),
            Triple(401, "Unauthorized", Reason.SIGNED_OUT),
            Triple(429, "Too Many Requests: retry after 5", Reason.BUSY),
            Triple(500, "Request aborted", Reason.NETWORK),
            Triple(400, "FILE_PARTS_INVALID", Reason.REJECTED),
        )
        for ((code, text, reason) in cases) {
            library.on("sendMessage") { """{"@type":"error","code":$code,"message":"$text"}""" }
            assertEquals(text, reason, deliver(batch(photo1)).await().failure!!.reason)
        }
    }

    @Test
    fun `without a chosen group nothing is sent`(): Unit = runBlocking {
        secrets.update { it.copy(chatId = null) }
        assertEquals(Reason.NOT_CONFIGURED, deliver(batch(photo1)).await().failure!!.reason)
        assertTrue(library.asked("sendMessage").isEmpty())
    }

    @Test
    fun `missing group is noticed`(): Unit = runBlocking {
        library.on("getChat") { NOT_FOUND }
        library.on("loadChats") { """{"@type":"error","code":404,"message":"Not Found"}""" }
        assertEquals(Reason.NO_GROUP, deliver(batch(photo1)).await().failure!!.reason)
    }

    @Test
    fun `follows the group when it becomes a supergroup`(): Unit = runBlocking {
        library.on("getChat") { """{"@type":"chat","id":$GROUP,"title":"Фото","type":{"@type":"chatTypeBasicGroup","basic_group_id":7}}""" }
        library.on("getBasicGroup") { """{"@type":"basicGroup","id":7,"is_active":false,"upgraded_to_supergroup_id":9}""" }
        library.on("createSupergroupChat") { supergroupChat(-1009) }
        val result = deliver(batch(photo1))
        waitFor("sendMessage")
        succeeded(100)

        assertEquals(setOf("photo1"), result.await().sent)
        assertEquals(-1009L, chatOf(library.asked("sendMessage").single()))
        assertEquals(-1009L, secrets.current().chatId)
    }

    @Test
    fun `test message reports success and failure`(): Unit = runBlocking {
        library.on("sendMessage") { request ->
            succeeded(100)
            message(100, request.obj("input_message_content")!!)
        }
        assertNull(courier.sendText("Проверка"))

        library.on("sendMessage") { request ->
            failed(100, 400, "CHAT_WRITE_FORBIDDEN")
            message(100, request.obj("input_message_content")!!)
        }
        assertEquals(Reason.NO_RIGHTS, courier.sendText("Проверка")!!.reason)
    }

    @Test
    fun `lists groups where one can post, own first, and tells open from closed`(): Unit = runBlocking {
        fun group(id: Int, title: String, status: String, channel: Boolean = false, address: String = "") {
            library.update(
                """{"@type":"updateSupergroup","supergroup":{"@type":"supergroup","id":$id,"is_channel":$channel,"member_count":$id,
                    "usernames":{"active_usernames":[$address]},"status":$status}}""",
            )
            library.update(
                """{"@type":"updateNewChat","chat":{"@type":"chat","id":-$id,"title":"$title","permissions":{"can_send_photos":true},
                    "type":{"@type":"chatTypeSupergroup","supergroup_id":$id,"is_channel":$channel}}}""",
            )
        }
        val member = """{"@type":"chatMemberStatusMember"}"""
        library.on("loadChats") {
            group(1, "Соседи", member, address = "\"sosedi\"")
            group(2, "Рабочие фото", """{"@type":"chatMemberStatusCreator"}""")
            group(3, "Чужой канал", member, channel = true)
            group(4, "Бывшая", """{"@type":"chatMemberStatusLeft"}""")
            library.update("""{"@type":"updateNewChat","chat":{"id":55,"title":"Личный чат","type":{"@type":"chatTypePrivate"}}}""")
            """{"@type":"error","code":404,"message":"Not Found"}"""
        }
        withTimeout(5_000) { while (groups.list().size < 2) delay(20) }

        assertEquals(
            listOf(
                Group(-2, "Рабочие фото", open = false, members = 2, mine = true),
                Group(-1, "Соседи", open = true, members = 1, mine = false),
            ),
            groups.list(),
        )
    }

    @Test
    fun `creates a closed group and chooses it`(): Unit = runBlocking {
        library.on("createNewSupergroupChat") { supergroupChat(-777) }
        val group = groups.create("Рабочие фото")
        assertFalse(group.open)
        assertEquals(-777L, secrets.current().chatId)
        val request = library.asked("createNewSupergroupChat").single()
        assertEquals("Рабочие фото", request.string("title"))
        assertFalse(request.bool("is_channel"))
    }

    private fun message(id: Int, content: JsonObject): String {
        val file = """{"@type":"file","id":${id + 1000}}"""
        val body = when (content.type) {
            "inputMessagePhoto" -> """{"@type":"messagePhoto","photo":{"sizes":[{"photo":{"id":1}},{"photo":$file}]}}"""
            "inputMessageVideo" -> """{"@type":"messageVideo","video":{"video":$file}}"""
            else -> """{"@type":"messageText"}"""
        }
        return """{"@type":"message","id":$id,"content":$body}"""
    }

    private fun supergroupChat(id: Long) =
        """{"@type":"chat","id":$id,"title":"Рабочие фото","type":{"@type":"chatTypeSupergroup","supergroup_id":9,"is_channel":false}}"""

    private companion object {
        const val GROUP = -1005L
        const val OK = """{"@type":"ok"}"""
        const val NOT_FOUND = """{"@type":"error","code":400,"message":"Chat not found"}"""
    }
}
