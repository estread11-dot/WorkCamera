package com.workcamera.app.telegram

import com.workcamera.app.settings.Secrets
import com.workcamera.app.settings.SecretStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import java.io.File

/** На каком шаге вход в аккаунт Telegram. */
sealed interface SignIn {
    data object Loading : SignIn

    /** Нет api_id и api_hash, или с ними не удалось начать: тогда известна причина. */
    data class NeedKeys(val refusal: TdError? = null) : SignIn
    data object NeedPhone : SignIn
    data class NeedCode(val phone: String, val sentTo: CodeSentTo) : SignIn
    data object NeedEmail : SignIn
    data class NeedEmailCode(val email: String) : SignIn

    /** Облачный пароль. */
    data class NeedPassword(val hint: String) : SignIn

    /** Telegram требует то, что можно сделать только в его собственном приложении. */
    data class NeedOfficialApp(val notRegistered: Boolean) : SignIn
    data class Ready(val name: String, val premium: Boolean) : SignIn
}

enum class CodeSentTo { TELEGRAM_APP, SMS, CALL, OTHER }

/** Как это устройство будет выглядеть в списке «Устройства» в Telegram. */
data class DeviceInfo(val model: String, val system: String, val appVersion: String)

/** Вход в аккаунт пользователя по его api_id и api_hash. Сессию хранит TDLib в зашифрованном виде. */
class Account(
    private val td: TdClient,
    private val secrets: SecretStore,
    private val directory: File,
    private val device: DeviceInfo,
    private val scope: CoroutineScope,
    private val testServers: Boolean = false,
) {
    private val _state = MutableStateFlow<SignIn>(SignIn.Loading)
    val state: StateFlow<SignIn> = _state.asStateFlow()

    private val _online = MutableStateFlow(false)

    /** Есть ли сейчас связь с серверами Telegram. */
    val online: StateFlow<Boolean> = _online.asStateFlow()

    private enum class Stage { CLOSED, OPENING, WAITS_PARAMETERS, WORKING }

    /**
     * Запуск, смена ключей и выход идут строго по очереди. Иначе два нажатия подряд запустили бы
     * TDLib дважды, и второй экземпляр упёрся бы в хранилище, занятое первым.
     */
    private val turn = Mutex()

    @Volatile
    private var stage = Stage.CLOSED
    private var started = false

    init {
        td.on("updateAuthorizationState") { update -> update.obj("authorization_state")?.let(::onState) }
        td.on("updateConnectionState") { update ->
            _online.value = update.obj("state")?.type in ONLINE_STATES
        }
    }

    /** False, если подключение уже запущено раньше. */
    @Synchronized
    fun start(): Boolean {
        if (started) return false
        started = true
        scope.launch {
            turn.withLock {
                if (secrets.current().hasKeys) open() else if (stage == Stage.CLOSED) _state.value = SignIn.NeedKeys()
            }
        }
        return true
    }

    private suspend fun open() {
        if (stage != Stage.CLOSED) return
        stage = Stage.OPENING
        // Здесь впервые загружается большая библиотека, экран ждать её не должен.
        withContext(Dispatchers.IO) { td.open() }
    }

    suspend fun useKeys(apiId: Int, apiHash: String) = turn.withLock {
        val same = secrets.current().let { it.apiId == apiId && it.apiHash == apiHash }
        if (!same) secrets.update { it.copy(apiId = apiId, apiHash = apiHash) }
        when (stage) {
            Stage.CLOSED -> {
                _state.value = SignIn.Loading
                open()
            }
            // Ключи подхватит configure(), когда библиотека запустится.
            Stage.OPENING -> Unit
            Stage.WAITS_PARAMETERS -> {
                _state.value = SignIn.Loading
                configure()
            }
            // Ключи задаются экземпляру один раз: этот закрываем, onState откроет новый.
            Stage.WORKING -> if (!same) {
                _state.value = SignIn.Loading
                td.call("destroy")
            }
        }
    }

    suspend fun sendPhone(phone: String) {
        td.call("setAuthenticationPhoneNumber") { put("phone_number", phone) }
    }

    suspend fun sendCode(code: String) {
        td.call("checkAuthenticationCode") { put("code", code) }
    }

    suspend fun resendCode() {
        td.call("resendAuthenticationCode") { putTyped("reason", "resendCodeReasonUserRequest") }
    }

    suspend fun sendEmail(email: String) {
        td.call("setAuthenticationEmailAddress") { put("email_address", email) }
    }

    suspend fun sendEmailCode(code: String) {
        td.call("checkAuthenticationEmailCode") {
            putTyped("code", "emailAddressAuthenticationCode") { put("code", code) }
        }
    }

    suspend fun sendPassword(password: String) {
        td.call("checkAuthenticationPassword") { put("password", password) }
    }

    /** Завершает сеанс на серверах Telegram и стирает его с телефона. Ключи остаются. */
    suspend fun signOut(): Unit = turn.withLock {
        secrets.update { it.copy(chatId = null, chatTitle = "") }
        _state.value = SignIn.Loading
        td.call("logOut")
    }

    /**
     * Стирает рабочую папку TDLib. Приложение ничего не скачивает, поэтому там может оказаться разве что
     * след отправленного снимка. Вызывать, только когда отправлять больше нечего.
     */
    fun eraseCache() {
        File(directory, FILES).listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    private fun onState(state: JsonObject) {
        when (state.type) {
            "authorizationStateWaitTdlibParameters" -> {
                stage = Stage.WAITS_PARAMETERS
                scope.launch { turn.withLock { configure() } }
            }
            "authorizationStateWaitPhoneNumber" -> _state.value = SignIn.NeedPhone
            "authorizationStateWaitCode" -> {
                val info = state.obj("code_info")
                val sentTo = when (info?.obj("type")?.type) {
                    "authenticationCodeTypeTelegramMessage" -> CodeSentTo.TELEGRAM_APP
                    "authenticationCodeTypeSms", "authenticationCodeTypeSmsWord",
                    "authenticationCodeTypeSmsPhrase" -> CodeSentTo.SMS
                    "authenticationCodeTypeCall", "authenticationCodeTypeFlashCall",
                    "authenticationCodeTypeMissedCall" -> CodeSentTo.CALL
                    else -> CodeSentTo.OTHER
                }
                _state.value = SignIn.NeedCode(info?.string("phone_number").orEmpty(), sentTo)
            }
            "authorizationStateWaitEmailAddress" -> _state.value = SignIn.NeedEmail
            "authorizationStateWaitEmailCode" -> _state.value =
                SignIn.NeedEmailCode(state.obj("code_info")?.string("email_address_pattern").orEmpty())
            "authorizationStateWaitPassword" -> _state.value = SignIn.NeedPassword(state.string("password_hint"))
            "authorizationStateWaitRegistration" -> _state.value = SignIn.NeedOfficialApp(notRegistered = true)
            "authorizationStateWaitPremiumPurchase" -> _state.value = SignIn.NeedOfficialApp(notRegistered = false)
            "authorizationStateReady" -> scope.launch { onReady() }
            "authorizationStateLoggingOut", "authorizationStateClosing" -> _state.value = SignIn.Loading
            "authorizationStateClosed" -> {
                stage = Stage.CLOSED
                scope.launch { turn.withLock { open() } }
            }
        }
    }

    private suspend fun configure() {
        if (stage != Stage.WAITS_PARAMETERS) return
        val keys = secrets.current()
        if (!keys.hasKeys) {
            _state.value = SignIn.NeedKeys()
            return
        }
        stage = Stage.WORKING
        try {
            try {
                sendParameters(keys)
            } catch (e: TdError) {
                if (!spoiled(e)) throw e
                // Хранилище сеанса испорчено. Снимков в нём нет, поэтому начинаем вход заново.
                directory.deleteRecursively()
                sendParameters(keys)
            }
        } catch (e: TdError) {
            stage = Stage.WAITS_PARAMETERS
            _state.value = SignIn.NeedKeys(e)
        }
    }

    /** Занятое хранилище или нехватка места — не повод стирать вход: они пройдут сами. */
    private fun spoiled(error: TdError): Boolean {
        val text = error.message.orEmpty().lowercase()
        return "in use" !in text && "no space" !in text && "api_id" !in text
    }

    private suspend fun sendParameters(keys: Secrets) {
        directory.mkdirs()
        td.call("setTdlibParameters") {
            put("use_test_dc", testServers)
            put("database_directory", File(directory, "db").path)
            put("files_directory", File(directory, FILES).path)
            put("database_encryption_key", keys.databaseKey)
            // Файловая база помнит, какая часть большого видео уже на сервере. Сообщения не храним.
            put("use_file_database", true)
            put("use_chat_info_database", true)
            put("use_message_database", false)
            put("use_secret_chats", false)
            put("api_id", keys.apiId)
            put("api_hash", keys.apiHash)
            put("system_language_code", "ru")
            put("device_model", device.model)
            put("system_version", device.system)
            put("application_version", device.appVersion)
        }
    }

    private suspend fun onReady() {
        _state.value = try {
            val me = td.call("getMe")
            SignIn.Ready("${me.string("first_name")} ${me.string("last_name")}".trim(), me.bool("is_premium"))
        } catch (_: TdError) {
            // Вход выполнен, просто имя сейчас не узнать.
            SignIn.Ready("", premium = false)
        }
    }

    private companion object {
        const val FILES = "files"
        val ONLINE_STATES = setOf("connectionStateReady", "connectionStateUpdating")
    }
}
