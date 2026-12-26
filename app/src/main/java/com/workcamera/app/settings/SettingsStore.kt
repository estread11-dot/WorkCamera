package com.workcamera.app.settings

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class Connection(
    val token: String,
    val botName: String,
    val chatId: Long? = null,
    val chatTitle: String = "",
)

data class SettingsState(val loaded: Boolean = false, val connection: Connection? = null) {
    val ready: Boolean get() = connection?.chatId != null
}

/** Бот и группа. На диске лежат только в зашифрованном виде, ключ хранит сам Android. */
class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences("connection", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(SettingsState())
    val state: StateFlow<SettingsState> = _state.asStateFlow()

    suspend fun current(): Connection? = withContext(Dispatchers.IO) {
        load()
        _state.value.connection
    }

    suspend fun save(connection: Connection) = withContext(Dispatchers.IO) { store(connection) }

    @Synchronized
    private fun load() {
        if (_state.value.loaded) return
        val connection = prefs.getString(KEY, null)?.let {
            try {
                Json.decodeFromString<Connection>(decrypt(it))
            } catch (_: GeneralSecurityException) {
                null // Ключ недоступен: придётся ввести токен заново.
            } catch (_: IllegalArgumentException) {
                null
            }
        }
        _state.value = SettingsState(loaded = true, connection)
    }

    @Synchronized
    private fun store(connection: Connection) {
        val text = Json.encodeToString(connection)
        val encrypted = try {
            encrypt(text)
        } catch (_: GeneralSecurityException) {
            // Испорченный ключ бесполезен: создаём новый.
            keyStore().deleteEntry(KEY_ALIAS)
            encrypt(text)
        }
        prefs.edit().putString(KEY, encrypted).commit()
        _state.value = SettingsState(loaded = true, connection)
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(text: String): String {
        val bytes = Base64.decode(text, Base64.NO_WRAP)
        val parameters = GCMParameterSpec(128, bytes, 0, IV_SIZE)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key(), parameters) }
        return String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE))
    }

    private fun key(): SecretKey {
        (keyStore().getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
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
        const val KEY = "encrypted"
        const val KEY_ALIAS = "connection"
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
