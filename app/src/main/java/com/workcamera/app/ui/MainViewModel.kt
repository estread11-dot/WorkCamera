package com.workcamera.app.ui

import android.app.Application
import android.content.Context
import androidx.camera.core.ImageCapture
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.workcamera.app.App
import com.workcamera.app.camera.Frame
import com.workcamera.app.queue.Batch
import com.workcamera.app.queue.Shot
import com.workcamera.app.telegram.SignIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as App
    private val prefs = app.getSharedPreferences("camera", Context.MODE_PRIVATE)

    // Действия выполняются строго по порядку: сначала заметка, потом отправка с этой заметкой.
    private val disk = Dispatchers.IO.limitedParallelism(1)

    val queue = app.queue.state
    val sending = app.engine.sending
    val signIn = app.account.state
    val secrets = app.secrets.state
    val pending = app.intake.pending

    /** Со времени последнего снимка прошло много времени: спросить, не смешать ли его с новыми. */
    var oldDraftFound by mutableStateOf(false)
        private set

    /** Кнопка отправки нажата, но последние кадры ещё сохраняются. */
    var finishingDraft by mutableStateOf(false)
        private set

    var notice by mutableStateOf<String?>(null)
        private set

    var flash by mutableIntStateOf(prefs.getInt(FLASH, ImageCapture.FLASH_MODE_AUTO))
        private set

    var videoMode by mutableStateOf(false)
        private set

    var quality by mutableStateOf(VideoQuality.entries.firstOrNull { it.name == prefs.getString(QUALITY, null) } ?: VideoQuality.FHD)
        private set

    /** Больше этого Telegram в одном файле не примет: 2 ГБ, а с Премиумом — 4 ГБ. */
    val videoLimitBytes: Long
        get() = if (prefs.getBoolean(PREMIUM, false)) 3_900L * MEGABYTE else 1_950L * MEGABYTE

    init {
        app.connect()
        viewModelScope.launch {
            signIn.collect { if (it is SignIn.Ready) prefs.edit().putBoolean(PREMIUM, it.premium).apply() }
        }
    }

    fun onAppOpened() {
        val last = queue.value.draft.lastOrNull()
        oldDraftFound = last != null && System.currentTimeMillis() - last.takenAt > OLD_DRAFT_MILLIS
        if (queue.value.waiting.isNotEmpty()) app.uploads.kick()
    }

    /** Картинка, которой снимок представлен на экране. */
    fun pictureOf(shot: Shot): File = if (shot.video) app.queue.coverOf(shot) else app.queue.fileOf(shot)

    fun fileOf(shot: Shot): File = app.queue.fileOf(shot)

    /** Сколько места занимает всё, что ещё лежит на телефоне. */
    suspend fun bytesOnPhone(shots: List<Shot>): Long = withContext(Dispatchers.IO) {
        shots.sumOf { app.queue.fileOf(it).length() }
    }

    suspend fun secondsOf(shot: Shot): Int = withContext(Dispatchers.IO) { app.media.seconds(shot) }

    fun nextFlash() {
        flash = when (flash) {
            ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
            ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_OFF
            else -> ImageCapture.FLASH_MODE_AUTO
        }
        prefs.edit().putInt(FLASH, flash).apply()
    }

    fun switchMode() {
        videoMode = !videoMode
        notice = null
    }

    fun nextQuality(available: List<VideoQuality>) {
        if (available.isEmpty()) return
        quality = available[(available.indexOf(quality) + 1) % available.size]
        prefs.edit().putString(QUALITY, quality.name).apply()
    }

    fun beginPhoto(): Frame {
        notice = null
        return app.intake.beginPhoto()
    }

    fun captured(frame: Frame) = app.intake.captured(frame) {
        notice = "Не удалось сохранить снимок. Проверьте, есть ли на телефоне свободное место."
    }

    fun captureFailed(frame: Frame) {
        app.intake.failed(frame)
        notice = "Камера не смогла сделать снимок. Попробуйте ещё раз."
    }

    fun beginVideo(sound: Boolean): Frame {
        notice = if (sound) null else "Звук не записывается: приложению не разрешён микрофон."
        return app.intake.beginVideo()
    }

    fun recorded(frame: Frame) = app.intake.recorded(frame) {
        notice = "Видео не сохранилось. Проверьте, есть ли на телефоне свободное место."
    }

    fun recordingFailed(frame: Frame) {
        frame.file.delete()
        notice = "Камера не смогла записать видео. Попробуйте ещё раз."
    }

    fun setNote(note: String) = onDisk { app.queue.setNote(note) }

    fun deleteShot(shot: Shot) = onDisk { app.queue.removeFromDraft(shot.id) }

    fun send(together: Boolean) {
        oldDraftFound = false
        if (finishingDraft) return
        finishingDraft = true
        val pressedAt = System.currentTimeMillis()
        onDisk {
            app.intake.awaitTakenBy(pressedAt)
            app.queue.enqueueDraft(together, takenBy = pressedAt)
            app.uploads.kick()
            finishingDraft = false
        }
    }

    fun keepOldDraft() {
        oldDraftFound = false
    }

    fun sendNow() {
        app.uploads.kick()
    }

    fun retry(batch: Batch) = onDisk {
        app.queue.retryFailed(batch.id)
        app.uploads.kick()
    }

    fun delete(batch: Batch) = onDisk { app.queue.deleteBatch(batch.id) }

    private fun onDisk(action: suspend () -> Unit) {
        app.scope.launch(disk) { action() }
    }

    private companion object {
        const val FLASH = "flash"
        const val QUALITY = "quality"
        const val PREMIUM = "premium"
        const val MEGABYTE = 1024L * 1024L
        const val OLD_DRAFT_MILLIS = 10 * 60 * 1000L
    }
}
