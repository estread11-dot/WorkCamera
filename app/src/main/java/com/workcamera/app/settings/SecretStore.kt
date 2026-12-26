package com.workcamera.app.settings

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class Secrets(
    val apiId: Int = 0,
    val apiHash: String = "",

    /** Ключ, которым TDLib шифрует сеанс на диске. */
    val databaseKey: String = "",
    val chatId: Long? = null,
    val chatTitle: String = "",
) {
    val hasKeys: Boolean get() = apiId != 0 && apiHash.isNotEmpty()
}

/** Шифрует текст для хранения на диске. */
interface TextCipher {
    fun encrypt(text: String): String

    /** Null, если расшифровать нельзя. */
    fun decrypt(text: String): String?
}

/** Место, где лежит одна зашифрованная строка. */
interface TextFile {
    fun read(): String?
    fun write(text: String)
}

/** api_id, api_hash, ключ сеанса и выбранная группа. */
class SecretStore(private val file: TextFile, private val cipher: TextCipher) {

    private val turn = Mutex()
    private val _state = MutableStateFlow<Secrets?>(null)

    /** Null, пока настройки не прочитаны. */
    val state: StateFlow<Secrets?> = _state.asStateFlow()

    suspend fun current(): Secrets = withContext(Dispatchers.IO) { turn.withLock { load() } }

    suspend fun update(change: (Secrets) -> Secrets) = withContext(Dispatchers.IO) {
        turn.withLock {
            val next = change(load())
            file.write(cipher.encrypt(Json.encodeToString(next)))
            _state.value = next
        }
    }

    private fun load(): Secrets {
        _state.value?.let { return it }
        val text = file.read()
        val saved = text?.let(cipher::decrypt)?.let {
            try {
                Json.decodeFromString<Secrets>(it)
            } catch (_: IllegalArgumentException) {
                null
            }
        }
        val secrets = saved ?: Secrets(databaseKey = newDatabaseKey())
        // Если запись есть, но не расшифровалась, не затираем её: сбой хранилища бывает временным.
        if (text == null) file.write(cipher.encrypt(Json.encodeToString(secrets)))
        return secrets.also { _state.value = it }
    }

    private fun newDatabaseKey(): String {
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        return java.util.Base64.getEncoder().encodeToString(bytes)
    }
}

class PreferencesFile(context: Context) : TextFile {
    private val prefs = context.getSharedPreferences("account", Context.MODE_PRIVATE)
    override fun read(): String? = prefs.getString("encrypted", null)
    override fun write(text: String) {
        prefs.edit().putString("encrypted", text).commit()
    }
}

/** Ключ шифрования лежит в защищённом хранилище Android и не покидает его. */
class KeystoreCipher(private val alias: String) : TextCipher {

    override fun encrypt(text: String): String = try {
        seal(text)
    } catch (_: GeneralSecurityException) {
        // Испорченный ключ бесполезен: создаём новый.
        keyStore().deleteEntry(alias)
        seal(text)
    }

    override fun decrypt(text: String): String? = try {
        val bytes = Base64.decode(text, Base64.NO_WRAP)
        val parameters = GCMParameterSpec(128, bytes, 0, IV_SIZE)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key(), parameters) }
        String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE))
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun seal(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    private fun key(): SecretKey {
        (keyStore().getKey(alias, null) as? SecretKey)?.let { return it }
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        val spec = KeyGenParameterSpec.Builder(alias, purposes)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
            .apply { init(spec) }
            .generateKey()
    }

    private fun keyStore() = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
