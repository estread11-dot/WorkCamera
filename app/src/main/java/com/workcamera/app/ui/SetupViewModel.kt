package com.workcamera.app.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.workcamera.app.App
import com.workcamera.app.telegram.Group
import com.workcamera.app.telegram.TdError
import kotlinx.coroutines.launch

/** Подключение к Telegram: ключи, вход, группа, проверка связи. */
class SetupViewModel(application: Application) : AndroidViewModel(application) {

    enum class Step { KEYS, SIGN_IN, GROUP, CHECK }

    /** Итог последнего действия, показывается под кнопками своего шага. */
    data class Note(val step: Step, val text: String, val good: Boolean = false)

    private val app = application as App
    val signIn = app.account.state
    val online = app.account.online
    val secrets = app.secrets.state

    var busy by mutableStateOf<Step?>(null)
        private set
    var note by mutableStateOf<Note?>(null)
        private set

    /** Null, пока список не загружен. */
    var groups by mutableStateOf<List<Group>?>(null)
        private set
    var chosen by mutableStateOf<Group?>(null)
        private set

    fun useKeys(apiId: String, apiHash: String) = run(Step.KEYS) {
        val id = apiId.trim().toIntOrNull()
        val hash = apiHash.trim().lowercase()
        if (id == null || !Regex("[0-9a-f]{32}").matches(hash)) {
            return@run Note(Step.KEYS, "Проверьте ключи: api_id — это число, api_hash — 32 знака, цифры и буквы от a до f.")
        }
        app.account.useKeys(id, hash)
        null
    }

    fun sendPhone(phone: String) = run(Step.SIGN_IN) {
        app.account.sendPhone("+" + phone.filter { it.isDigit() })
        null
    }

    fun sendCode(code: String) = run(Step.SIGN_IN) {
        app.account.sendCode(code.filter { it.isLetterOrDigit() })
        null
    }

    fun resendCode() = run(Step.SIGN_IN) {
        app.account.resendCode()
        Note(Step.SIGN_IN, "Telegram отправил код ещё раз.", good = true)
    }

    fun sendEmail(email: String) = run(Step.SIGN_IN) {
        app.account.sendEmail(email.trim())
        null
    }

    fun sendEmailCode(code: String) = run(Step.SIGN_IN) {
        app.account.sendEmailCode(code.trim())
        null
    }

    fun sendPassword(password: String) = run(Step.SIGN_IN) {
        app.account.sendPassword(password)
        null
    }

    fun signOut() = run(Step.SIGN_IN) {
        groups = null
        chosen = null
        app.account.signOut()
        null
    }

    fun loadGroups() = run(Step.GROUP) {
        groups = app.groups.list()
        null
    }

    fun createGroup(title: String) = run(Step.GROUP) {
        chosen = app.groups.create(title.trim())
        resume()
        null
    }

    fun choose(group: Group) = run(Step.GROUP) {
        app.groups.choose(group)
        chosen = group
        resume()
        null
    }

    /** Обновляет сведения о выбранной группе: закрыта ли она и сколько в ней людей. */
    fun refreshChosen() = run(Step.GROUP) {
        chosen = app.groups.chosen()
        if (chosen == null && secrets.value?.chatId != null) {
            Note(Step.GROUP, "Группа недоступна: её удалили или вы из неё вышли. Выберите другую.")
        } else {
            null
        }
    }

    fun check() = run(Step.CHECK) {
        val failure = app.courier.sendText("Проверка связи: всё работает. Сюда будут приходить фото и видео из «Рабочей камеры».")
        if (failure != null) return@run Note(Step.CHECK, failure.message)
        resume()
        Note(Step.CHECK, "Всё работает. В группе появилось проверочное сообщение.", good = true)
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
            } catch (e: TdError) {
                note = Note(step, signInText(e))
            } finally {
                busy = null
            }
        }
    }
}
