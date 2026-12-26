package com.workcamera.app.telegram

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TelegramApiTest {

    private val server = MockWebServer()
    private lateinit var api: TelegramApi

    @Before
    fun setUp() {
        server.start()
        api = TelegramApi(server.url("/").toString().trimEnd('/'))
    }

    @After
    fun tearDown() = server.close()

    private fun answer(body: String, code: Int = 200) = server.enqueue(MockResponse(code, body = body))
    private fun groups(updates: String): List<ChatInfo> {
        answer("""{"ok":true,"result":[$updates]}""")
        return (runBlocking { api.findGroups(TOKEN) } as TgResult.Ok).value
    }

    @Test
    fun `reads the bot name`() {
        answer("""{"ok":true,"result":{"id":1,"is_bot":true,"first_name":"Камера","username":"my_work_bot"}}""")
        assertEquals(TgResult.Ok(BotInfo("my_work_bot")), runBlocking { api.getMe(TOKEN) })
        assertEquals("/bot$TOKEN/getMe", server.takeRequest().target)
    }

    @Test
    fun `wrong token is recognised`() {
        answer("""{"ok":false,"error_code":401,"description":"Unauthorized"}""", 401)
        val result = runBlocking { api.getMe(TOKEN) } as TgResult.Fail
        assertEquals(FailReason.BAD_TOKEN, result.reason)
    }

    @Test
    fun `finds groups and channels, newest first, private chats excluded`() {
        val found = groups(
            """
            {"update_id":1,"message":{"message_id":1,"chat":{"id":55,"type":"private","first_name":"Я"},"text":"/start"}},
            {"update_id":2,"my_chat_member":{"chat":{"id":-1,"type":"group","title":"Старая"},"new_chat_member":{"status":"member"}}},
            {"update_id":3,"channel_post":{"message_id":1,"chat":{"id":-3,"type":"channel","title":"Канал"}}},
            {"update_id":4,"message":{"message_id":2,"chat":{"id":-2,"type":"supergroup","title":"Рабочие фото"},"text":"/start@b connect"}}
            """,
        )
        assertEquals(listOf("Рабочие фото", "Канал", "Старая"), found.map { it.title })
    }

    @Test
    fun `groups the bot has left are not offered`() {
        val found = groups(
            """
            {"update_id":1,"my_chat_member":{"chat":{"id":-1,"type":"group","title":"А"},"new_chat_member":{"status":"member"}}},
            {"update_id":2,"my_chat_member":{"chat":{"id":-1,"type":"group","title":"А"},"new_chat_member":{"status":"kicked"}}}
            """,
        )
        assertTrue(found.isEmpty())
    }

    @Test
    fun `upgraded group is offered once, under its new number`() {
        val found = groups(
            """
            {"update_id":1,"my_chat_member":{"chat":{"id":-1,"type":"group","title":"Фото"},"new_chat_member":{"status":"member"}}},
            {"update_id":2,"message":{"message_id":2,"chat":{"id":-1,"type":"group","title":"Фото"},"migrate_to_chat_id":-1001}},
            {"update_id":3,"message":{"message_id":1,"chat":{"id":-1001,"type":"supergroup","title":"Фото"},"migrate_from_chat_id":-1}}
            """,
        )
        assertEquals(listOf(-1001L), found.map { it.id })
    }

    @Test
    fun `token is found inside the whole BotFather message`() {
        val message = "Done! Congratulations on your new bot.\n\nUse this token to access the HTTP API:\n" +
            "$TOKEN\nKeep your token secure and store it safely."
        assertEquals(TOKEN, extractToken(message))
        assertEquals(TOKEN, extractToken("  $TOKEN\n"))
        assertNull(extractToken("просто текст 12345"))
        assertNull(extractToken("123456789:short"))
    }

    private companion object {
        const val TOKEN = "123456789:test_token_test_token_test_token_123"
    }
}
