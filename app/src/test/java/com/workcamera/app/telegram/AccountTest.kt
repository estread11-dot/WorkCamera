package com.workcamera.app.telegram

import com.workcamera.app.ui.cleanHash
import com.workcamera.app.ui.findKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AccountTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val library = FakeTdlib()
    private val file = MemoryFile()
    private val secrets = memorySecrets(file)
    private val directory by lazy { File(folder.root, "telegram") }
    private val account by lazy {
        Account(TdClient(library), secrets, directory, DeviceInfo("Рабочая камера", "Android 14", "2.0"), scope)
    }

    /** Как после первого запроса ведёт себя новый экземпляр TDLib. */
    private fun freshLibrary(afterParameters: String = PHONE) {
        library.on("getAuthorizationState") {
            library.state("""{"@type":"authorizationStateWaitTdlibParameters"}""")
            null
        }
        library.on("setTdlibParameters") {
            library.state(afterParameters)
            OK
        }
        library.on("getMe") { """{"@type":"user","first_name":"Иван","last_name":"Петров","is_premium":true}""" }
    }

    @After
    fun tearDown() {
        scope.cancel()
        library.mismatch?.let { throw it }
    }

    @Test
    fun `without keys nothing is started`() = runBlocking {
        account.start()
        account.state.awaitIs<SignIn.NeedKeys>()
        assertTrue(library.requests.isEmpty())
    }

    @Test
    fun `full sign in with keys, phone, code and password`(): Unit = runBlocking {
        freshLibrary()
        library.on("setAuthenticationPhoneNumber") {
            library.state(
                """{"@type":"authorizationStateWaitCode","code_info":{"phone_number":"79001234567",
                    "type":{"@type":"authenticationCodeTypeTelegramMessage","length":5}}}""",
            )
            OK
        }
        library.on("checkAuthenticationCode") {
            library.state("""{"@type":"authorizationStateWaitPassword","password_hint":"кличка"}""")
            OK
        }
        library.on("checkAuthenticationPassword") {
            library.state(READY)
            OK
        }

        account.start()
        account.useKeys(12345, HASH)
        account.state.awaitIs<SignIn.NeedPhone>()
        account.sendPhone("+79001234567")
        assertEquals(SignIn.NeedCode("79001234567", CodeSentTo.TELEGRAM_APP), account.state.awaitIs<SignIn.NeedCode>())
        account.sendCode("12345")
        assertEquals("кличка", account.state.awaitIs<SignIn.NeedPassword>().hint)
        account.sendPassword("секрет")
        assertEquals(SignIn.Ready("Иван Петров", premium = true), account.state.awaitIs<SignIn.Ready>())

        val parameters = library.asked("setTdlibParameters").single()
        assertEquals(12345L, parameters.long("api_id"))
        assertEquals(HASH, parameters.string("api_hash"))
        assertEquals(44, parameters.string("database_encryption_key").length)
        assertFalse(parameters.bool("use_message_database"))
        assertFalse(parameters.bool("use_test_dc"))
    }

    @Test
    fun `keys are stored encrypted and password and code are not stored at all`(): Unit = runBlocking {
        freshLibrary()
        account.start()
        account.useKeys(12345, HASH)
        account.state.awaitIs<SignIn.NeedPhone>()
        account.sendCode("54321")
        account.sendPassword("секрет")

        assertFalse(HASH in file.text!!)
        val open = ReversingCipher.decrypt(file.text!!)
        assertTrue(HASH in open)
        assertFalse("54321" in open || "секрет" in open)
    }

    @Test
    fun `next start signs in by itself`(): Unit = runBlocking {
        secrets.update { it.copy(apiId = 1, apiHash = HASH) }
        freshLibrary(afterParameters = READY)
        account.start()
        account.state.awaitIs<SignIn.Ready>()
        assertFalse(account.start())
    }

    @Test
    fun `refusal is reported and keys can be replaced`(): Unit = runBlocking {
        freshLibrary()
        library.on("setAuthenticationPhoneNumber") { """{"@type":"error","code":400,"message":"API_ID_INVALID"}""" }
        library.on("destroy") {
            library.state("""{"@type":"authorizationStateClosed"}""")
            OK
        }
        account.start()
        account.useKeys(1, HASH)
        account.state.awaitIs<SignIn.NeedPhone>()
        try {
            account.sendPhone("+79001234567")
            fail("ошибка потерялась")
        } catch (e: TdError) {
            assertEquals("API_ID_INVALID", e.message)
        }

        account.useKeys(2, OTHER_HASH)

        withTimeout(5_000) { while (library.asked("setTdlibParameters").size < 2) delay(10) }
        account.state.awaitIs<SignIn.NeedPhone>()
        assertEquals(2L, library.asked("setTdlibParameters").last().long("api_id"))
        assertEquals(2, library.client)
    }

    @Test
    fun `damaged session is erased and sign in starts over`(): Unit = runBlocking {
        secrets.update { it.copy(apiId = 1, apiHash = HASH) }
        val old = File(directory, "db/td.binlog").apply { parentFile!!.mkdirs(); writeText("старый сеанс") }
        freshLibrary()
        library.on("setTdlibParameters") {
            if (old.exists()) {
                """{"@type":"error","code":401,"message":"Wrong database encryption key"}"""
            } else {
                library.state(PHONE)
                OK
            }
        }
        account.start()
        account.state.awaitIs<SignIn.NeedPhone>()
        assertFalse(old.exists())
    }

    @Test
    fun `pressing the button twice does not disturb the connection`(): Unit = runBlocking {
        freshLibrary()
        // Библиотека отвечает не сразу, как на медленном телефоне.
        library.on("setTdlibParameters") {
            Thread.sleep(100)
            library.state(PHONE)
            OK
        }
        account.start()
        val presses = List(3) { launch(Dispatchers.IO) { account.useKeys(1, HASH) } }
        presses.forEach { it.join() }
        account.state.awaitIs<SignIn.NeedPhone>()
        account.useKeys(1, HASH)
        delay(300)

        assertEquals(SignIn.NeedPhone, account.state.value)
        assertEquals(1, library.asked("setTdlibParameters").size)
        assertEquals(1, library.client)
        assertTrue(library.asked("destroy").isEmpty())
    }

    @Test
    fun `busy session is not erased`(): Unit = runBlocking {
        secrets.update { it.copy(apiId = 1, apiHash = HASH) }
        val session = File(directory, "db/td.binlog").apply { parentFile!!.mkdirs(); writeText("сеанс") }
        freshLibrary()
        library.on("setTdlibParameters") {
            """{"@type":"error","code":400,"message":"Can't lock file, because it is already in use by current program"}"""
        }
        account.start()
        withTimeout(5_000) { account.state.first { it is SignIn.NeedKeys && it.refusal != null } }
        assertTrue(session.exists())
    }

    @Test
    fun `reason is told when the session can not be started at all`(): Unit = runBlocking {
        freshLibrary()
        library.on("setTdlibParameters") { """{"@type":"error","code":400,"message":"Can't open database"}""" }
        account.start()
        account.useKeys(1, HASH)
        withTimeout(5_000) { account.state.first { it is SignIn.NeedKeys && it.refusal?.message == "Can't open database" } }
    }

    @Test
    fun `sign out forgets the group but keeps the keys`(): Unit = runBlocking {
        secrets.update { it.copy(apiId = 1, apiHash = HASH, chatId = -5, chatTitle = "Фото") }
        freshLibrary(afterParameters = READY)
        library.on("logOut") {
            freshLibrary()
            library.state("""{"@type":"authorizationStateClosed"}""")
            OK
        }
        account.start()
        account.state.awaitIs<SignIn.Ready>()

        account.signOut()

        account.state.awaitIs<SignIn.NeedPhone>()
        assertNull(secrets.current().chatId)
        assertEquals(HASH, secrets.current().apiHash)
    }

    @Test
    fun `session ended from another device asks to sign in again`(): Unit = runBlocking {
        secrets.update { it.copy(apiId = 1, apiHash = HASH, chatId = -5) }
        freshLibrary(afterParameters = READY)
        account.start()
        account.state.awaitIs<SignIn.Ready>()

        freshLibrary()
        library.state("""{"@type":"authorizationStateLoggingOut"}""")
        library.state("""{"@type":"authorizationStateClosed"}""")

        account.state.awaitIs<SignIn.NeedPhone>()
        assertNotNull(secrets.current().chatId)
    }

    @Test
    fun `no copies stay in the library folder, and the session is not touched`() {
        val copy = File(directory, "files/photos/copy.jpg").apply { parentFile!!.mkdirs(); writeText("фото") }
        val session = File(directory, "db/td.binlog").apply { parentFile!!.mkdirs(); writeText("сеанс") }

        account.eraseCache()

        assertFalse(copy.exists())
        assertTrue(session.exists())
    }

    @Test
    fun `connection state is visible`(): Unit = runBlocking {
        freshLibrary()
        account.start()
        account.useKeys(1, HASH)
        account.state.awaitIs<SignIn.NeedPhone>()
        library.update("""{"@type":"updateConnectionState","state":{"@type":"connectionStateReady"}}""")
        withTimeout(5_000) { account.online.first { it } }
        library.update("""{"@type":"updateConnectionState","state":{"@type":"connectionStateWaitingForNetwork"}}""")
        withTimeout(5_000) { account.online.first { !it } }
    }

    @Test
    fun `unreadable settings are not overwritten`() = runBlocking {
        val broken = MemoryFile("не расшифровать")
        val store = memorySecrets(broken)
        assertFalse(store.current().hasKeys)
        assertEquals("не расшифровать", broken.text)
    }

    @Test
    fun `hash typed by hand is cleaned but never guessed`() {
        assertEquals(HASH, cleanHash("0123 4567 89AB cdef 0123-4567-89ab-cdef"))
        // Русские а, с, е и буквы, похожие на ноль и единицу.
        assertEquals("ace010", cleanHash("асеоlO"))
        // Чужие буквы не превращаются в другие, лишнее в конце отбрасывается.
        assertEquals("12", cleanHash("1xyz2щ"))
        assertEquals(HASH, cleanHash(HASH + "ffff"))
    }

    @Test
    fun `keys are found in a copied page`() {
        val page = "App configuration\nApp api_id:\n1234567\nApp api_hash:\n$HASH\nApp title: Cleaner 2"
        assertEquals("1234567" to HASH, findKeys(page))
        assertEquals("1234567" to null, findKeys(" 1234567 "))
        assertEquals(null to HASH, findKeys(HASH))
        assertEquals(null to null, findKeys("просто текст 12 и 149.154.167.50:443"))
    }

    private companion object {
        const val OK = """{"@type":"ok"}"""
        const val PHONE = """{"@type":"authorizationStateWaitPhoneNumber"}"""
        const val READY = """{"@type":"authorizationStateReady"}"""
        const val HASH = "0123456789abcdef0123456789abcdef"
        const val OTHER_HASH = "fedcba9876543210fedcba9876543210"
    }
}
