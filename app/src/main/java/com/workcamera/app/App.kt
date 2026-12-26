package com.workcamera.app

import android.app.Application
import com.workcamera.app.camera.PhotoIntake
import com.workcamera.app.queue.Destination
import com.workcamera.app.queue.QueueStore
import com.workcamera.app.queue.UploadEngine
import com.workcamera.app.settings.SettingsStore
import com.workcamera.app.telegram.TelegramApi
import com.workcamera.app.upload.Notifier
import com.workcamera.app.upload.UploadScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

class App : Application() {

    /** Живёт дольше экранов: обработка снимка не должна прерваться, если приложение свернули. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Внутренняя память приложения: галерея, Google Фото и резервные копии сюда не заглядывают. */
    val queue by lazy { QueueStore(File(noBackupFilesDir, "outbox")) }
    val settings by lazy { SettingsStore(this) }
    val telegram by lazy { TelegramApi(BuildConfig.TELEGRAM_URL) }
    val intake by lazy { PhotoIntake(queue, scope) }
    val uploads by lazy { UploadScheduler(this, scope) }
    val notifier by lazy { Notifier(this) }

    val engine by lazy {
        UploadEngine(
            queue = queue,
            api = telegram,
            destination = {
                settings.current()?.let { connection ->
                    connection.chatId?.let { Destination(connection.token, it) }
                }
            },
            onGroupMoved = { newChatId ->
                settings.current()?.let { settings.save(it.copy(chatId = newChatId)) }
            },
        )
    }
}
