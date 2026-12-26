package com.workcamera.app

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import com.workcamera.app.camera.MediaIntake
import com.workcamera.app.camera.MediaReader
import com.workcamera.app.queue.QueueStore
import com.workcamera.app.queue.UploadEngine
import com.workcamera.app.settings.KeystoreCipher
import com.workcamera.app.settings.PreferencesFile
import com.workcamera.app.settings.SecretStore
import com.workcamera.app.telegram.Account
import com.workcamera.app.telegram.DeviceInfo
import com.workcamera.app.telegram.Groups
import com.workcamera.app.telegram.SignIn
import com.workcamera.app.telegram.TdClient
import com.workcamera.app.telegram.TdCourier
import com.workcamera.app.telegram.TdError
import com.workcamera.app.telegram.putTyped
import com.workcamera.app.telegram.telegramTransport
import com.workcamera.app.upload.Notifier
import com.workcamera.app.upload.UploadScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class App : Application() {

    /** Живёт дольше экранов: обработка снимка не должна прерваться, если приложение свернули. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Внутренняя память приложения: галерея, Google Фото и резервные копии сюда не заглядывают. */
    val queue by lazy { QueueStore(File(noBackupFilesDir, "outbox")) }
    val media by lazy { MediaReader(queue) }
    val intake by lazy { MediaIntake(queue, media, scope) }
    val uploads by lazy { UploadScheduler(this, scope) }
    val notifier by lazy { Notifier(this) }
    val secrets by lazy { SecretStore(PreferencesFile(this), KeystoreCipher("account")) }

    private val td by lazy { TdClient(telegramTransport()) }
    val account by lazy {
        Account(
            td = td,
            secrets = secrets,
            directory = File(noBackupFilesDir, "telegram"),
            device = DeviceInfo(
                model = "Рабочая камера, ${Build.MANUFACTURER} ${Build.MODEL}",
                system = "Android ${Build.VERSION.RELEASE}",
                appVersion = BuildConfig.VERSION_NAME,
            ),
            scope = scope,
            testServers = BuildConfig.TEST_SERVERS,
        )
    }
    val groups by lazy { Groups(td, secrets) }
    val courier by lazy { TdCourier(td, account, groups, secrets, media::read) }
    val engine by lazy { UploadEngine(queue, courier) }

    /** Подключается к Telegram. Повторные вызовы ничего не делают. */
    fun connect() {
        // Подписки на события TDLib должны появиться раньше первого события.
        groups
        courier
        if (account.start()) watchNetwork()
    }

    /** Подсказывает TDLib, что сеть сменилась, чтобы она не ждала ответа по старому соединению. */
    private fun watchNetwork() {
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = report("networkTypeOther")
                override fun onLost(network: Network) = report("networkTypeNone")
            },
        )
    }

    private fun report(network: String) {
        if (account.state.value is SignIn.NeedKeys) return
        scope.launch {
            try {
                td.call("setNetworkType") { putTyped("type", network) }
            } catch (_: TdError) {
            }
        }
    }
}
