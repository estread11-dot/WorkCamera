package com.workcamera.app.ui

import com.workcamera.app.queue.Problem
import com.workcamera.app.telegram.FailReason
import com.workcamera.app.telegram.TgResult

private const val BAD_TOKEN = "Токен бота не подходит. Скопируйте его из BotFather ещё раз."
private const val NO_GROUP = "Бот не видит группу. Проверьте, что он в ней есть, и выберите группу заново."
private const val NO_RIGHTS = "В группе боту запрещено отправлять фото. Сделайте бота администратором группы."

val Problem.text: String
    get() = when (this) {
        Problem.NOT_CONFIGURED -> "Сначала подключите бота и группу."
        Problem.BAD_TOKEN -> BAD_TOKEN
        Problem.NO_GROUP -> NO_GROUP
        Problem.NO_RIGHTS -> NO_RIGHTS
    }

val TgResult.Fail.text: String
    get() = when (reason) {
        FailReason.NETWORK ->
            "Нет связи с Telegram. Проверьте интернет. Если Telegram у вас работает только через VPN, включите VPN."
        FailReason.BUSY -> "Telegram просит подождать. Попробуйте через минуту."
        FailReason.BAD_TOKEN -> BAD_TOKEN
        FailReason.NO_GROUP, FailReason.GROUP_MOVED -> NO_GROUP
        FailReason.NO_RIGHTS -> NO_RIGHTS
        FailReason.REJECTED -> "Telegram не принял сообщение: $description"
    }
