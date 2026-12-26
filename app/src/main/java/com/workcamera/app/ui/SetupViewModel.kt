package com.workcamera.app.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.workcamera.app.App
import com.workcamera.app.settings.Connection
import com.workcamera.app.telegram.ChatInfo
import com.workcamera.app.telegram.FailReason
import com.workcamera.app.telegram.TgResult
import com.workcamera.app.telegram.extractToken
import kotlinx.coroutines.launch

/** Три шага подключения: бот, группа, проверка связи. */
class SetupViewModel(application: Application) : AndroidViewModel(application) {

    enum class Step { BOT, GROUP, CHECK }

    /** Итог последнего действия, показывается под кнопками своего шага. */
    data class Note(val step: Step, val text: String, val good: Boolean = false)

    private val app = application as App
    val settings = app.settings.state

    var busy by mutableStateOf<Step?>(null)
        private set
    var note by mutableStateOf<Note?>(null)
        private set
    var groups by mutableStateOf(emptyList<ChatInfo>())
        private set

    fun saveToken(text: String) = run(Step.BOT) {
        val token = extractToken(text) ?: return@run Note(
            Step.BOT,
            "Токен не скопирован. Откройте ответ BotFather, нажмите на токен и вернитесь сюда. " +
                "Он выглядит так: цифры, двоеточие и длинный набор букв.",
        )
        when (val bot = app.telegram.getMe(token)) {
            is TgResult.Fail -> Note(Step.BOT, bot.text)
            is TgResult.Ok -> {
                val old = app.settings.current()
                val same = old?.takeIf { it.token == token }
                app.settings.save(same ?: Connection(token, bot.value.username))
                groups = emptyList()
                resume()
                null
            }
        }
    }

    fun findGroups() = run(Step.GROUP) {
        val connection = app.settings.current() ?: return@run null
        when (val found = app.telegram.findGroups(connection.token)) {
            is TgResult.Fail -> Note(Step.GROUP, found.text)
            is TgResult.Ok -> {
                groups = found.value
                if (groups.isEmpty()) {
                    Note(
                        Step.GROUP,
                        "Группа пока не найдена. Добавьте бота в группу. Если он там уже есть, " +
                            "напишите в группе /start@${connection.botName} и нажмите «Найти группу» ещё раз.",
                    )
                } else {
                    null
                }
            }
        }
    }

    fun chooseGroup(chat: ChatInfo) = run(Step.GROUP) {
        app.settings.current()?.let { app.settings.save(it.copy(chatId = chat.id, chatTitle = chat.title)) }
        groups = emptyList()
        resume()
        null
    }

    fun check() = run(Step.CHECK) {
        val first = sendTest()
        val result = if (first is TgResult.Fail && first.reason == FailReason.GROUP_MOVED) {
            app.settings.current()?.let { app.settings.save(it.copy(chatId = first.newChatId)) }
            sendTest()
        } else {
            first
        }
        when (result) {
            null -> null
            is TgResult.Fail -> Note(Step.CHECK, result.text)
            is TgResult.Ok -> {
                resume()
                Note(
                    Step.CHECK,
                    "Всё работает. В группе «${settings.value.connection?.chatTitle}» появилось проверочное сообщение.",
                    good = true,
                )
            }
        }
    }

    private suspend fun sendTest(): TgResult<Unit>? {
        val connection = app.settings.current() ?: return null
        val chatId = connection.chatId ?: return null
        return app.telegram.sendText(
            connection.token,
            chatId,
            "Проверка связи: всё работает. Сюда будут приходить снимки из «Рабочей камеры».",
        )
    }

    /** Настройки изменились: прошлая ошибка могла исчезнуть, пробуем отправить накопившееся. */
    private fun resume() {
        app.queue.setProblem(null)
        if (app.queue.state.value.waiting.isNotEmpty()) app.uploads.kick()
    }

    private fun run(step: Step, action: suspend () -> Note?) {
        if (busy != null) return
        busy = step
        note = null
        viewModelScope.launch {
            try {
                note = action()
            } finally {
                busy = null
            }
        }
    }
}
