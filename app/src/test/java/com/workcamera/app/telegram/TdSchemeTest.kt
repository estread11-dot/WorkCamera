package com.workcamera.app.telegram

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Проверка самой проверки: ошибки в командах она обязана замечать. */
class TdSchemeTest {

    private fun request(json: String) = TdScheme.checkRequest(Json.parseToJsonElement(json).jsonObject)

    private fun rejected(json: String, reason: String) {
        val error = assertThrows(AssertionError::class.java) { request(json) }
        assertTrue("${error.message} должно содержать «$reason»", reason in error.message!!)
    }

    @Test
    fun `correct request passes`() = request(
        """{"@type":"sendMessage","@extra":7,"chat_id":-100,"input_message_content":{"@type":"inputMessageVideo",
            "video":{"@type":"inputVideo","video":{"@type":"inputFileLocal","path":"a.mp4"},"duration":5,"supports_streaming":true},
            "caption":{"@type":"formattedText","text":"a"}}}""",
    )

    @Test
    fun `mistakes are noticed`() {
        rejected("""{"@type":"sendMessages"}""", "нет команды sendMessages")
        rejected("""{"@type":"sendMessage","chatId":1}""", "нет поля chatId")
        rejected("""{"@type":"sendMessage","chat_id":"1"}""", "не подходит к типу int53")
        rejected("""{"@type":"checkAuthenticationCode","code":12345}""", "не подходит к типу string")
        rejected("""{"@type":"sendMessage","input_message_content":{"@type":"inputMessageFilm"}}""", "нет типа inputMessageFilm")
        rejected("""{"@type":"sendMessage","input_message_content":{"@type":"inputFileLocal"}}""", "вместо InputMessageContent")
        rejected(
            """{"@type":"sendMessageAlbum","input_message_contents":[{"@type":"inputMessagePhoto",
                "photo":{"@type":"inputPhoto","photo":{"@type":"inputFileLocal","file":"a"}}}]}""",
            "нет поля file",
        )
    }
}
