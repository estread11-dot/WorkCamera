package com.workcamera.app.ui

import com.workcamera.app.queue.Failure
import com.workcamera.app.queue.Failure.Reason
import com.workcamera.app.queue.Problem
import com.workcamera.app.telegram.TdError

private const val SIGNED_OUT = "Вход в Telegram завершён. Войдите в настройках ещё раз."
private const val NO_GROUP = "Группа недоступна: её удалили или вы из неё вышли. Выберите другую в настройках."
private const val NO_RIGHTS = "В этой группе вам запрещено отправлять фото и видео."
private const val OFFLINE =
    "Нет связи с Telegram. Проверьте интернет. Если Telegram у вас работает только через VPN, включите VPN."

val Problem.text: String
    get() = when (this) {
        Problem.NOT_CONFIGURED -> "Сначала войдите в Telegram и выберите группу."
        Problem.SIGNED_OUT -> SIGNED_OUT
        Problem.NO_GROUP -> NO_GROUP
        Problem.NO_RIGHTS -> NO_RIGHTS
    }

val Failure.message: String
    get() = when (reason) {
        Reason.NETWORK -> OFFLINE
        Reason.BUSY -> "Telegram просит подождать. Попробуйте через ${waitText(retryAfterSeconds)}."
        Reason.NOT_CONFIGURED -> Problem.NOT_CONFIGURED.text
        Reason.SIGNED_OUT -> SIGNED_OUT
        Reason.NO_GROUP -> NO_GROUP
        Reason.NO_RIGHTS -> NO_RIGHTS
        Reason.REJECTED -> "Telegram не принял сообщение: $text"
    }

/** Отказ во время входа в аккаунт — словами. */
fun signInText(error: TdError): String {
    val message = error.message.orEmpty()
    return when {
        "API_ID_INVALID" in message || "api_id" in message ->
            "api_id или api_hash не подходят. Сверьте их с my.telegram.org."
        "API_ID_PUBLISHED_FLOOD" in message ->
            "Telegram ограничил вход с этими ключами. Проверьте, что api_id и api_hash ваши собственные."
        "PHONE_NUMBER_INVALID" in message -> "Номер не подходит. Напишите его целиком, с плюсом и кодом страны."
        "PHONE_NUMBER_BANNED" in message -> "Этот номер заблокирован в Telegram."
        "PHONE_CODE_INVALID" in message || "PHONE_CODE_EMPTY" in message -> "Код не подошёл. Проверьте цифры."
        "PHONE_CODE_EXPIRED" in message -> "Код устарел. Запросите новый."
        "PASSWORD_HASH_INVALID" in message -> "Пароль не подошёл."
        "CODE_INVALID" in message -> "Код из письма не подошёл."
        "UPDATE_APP_TO_LOGIN" in message -> "Telegram требует более новую версию приложения."
        error.code == 429 -> {
            val seconds = message.filter { it.isDigit() }.toIntOrNull() ?: 60
            "Слишком много попыток. Telegram просит подождать ${waitText(seconds)}."
        }
        else -> "Telegram ответил: $message"
    }
}

private fun waitText(seconds: Int): String = when {
    seconds <= 60 -> "минуту"
    seconds < 3600 -> "${seconds / 60 + 1} мин"
    else -> "${seconds / 3600 + 1} ч"
}

private val API_HASH = Regex("""(?<![0-9a-fA-F])[0-9a-fA-F]{32}(?![0-9a-fA-F])""")
private val API_ID = Regex("""(?<![0-9a-zA-Z.])\d{4,10}(?![0-9a-zA-Z.])""")

const val API_HASH_LENGTH = 32

/** Так путают при наборе вручную. В api_hash бывают только цифры и буквы от a до f, поэтому замена однозначна. */
private val LOOKALIKES = mapOf('а' to 'a', 'с' to 'c', 'е' to 'e', 'о' to '0', 'o' to '0', 'l' to '1', 'i' to '1')

/** Оставляет в набранном только то, что бывает в api_hash. */
fun cleanHash(typed: String): String = typed.lowercase()
    .map { LOOKALIKES[it] ?: it }
    .filter { it in '0'..'9' || it in 'a'..'f' }
    .take(API_HASH_LENGTH)
    .joinToString("")

/** Находит api_id и api_hash в скопированном тексте. Можно вставить кусок страницы my.telegram.org. */
fun findKeys(text: String): Pair<String?, String?> =
    API_ID.find(API_HASH.replace(text, " "))?.value to API_HASH.find(text)?.value
