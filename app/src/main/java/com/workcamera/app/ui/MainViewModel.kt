package com.workcamera.app.ui

import android.app.Application
import android.content.Context
import androidx.camera.core.ImageCapture
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.workcamera.app.App
import com.workcamera.app.camera.Frame
import com.workcamera.app.queue.Batch
import com.workcamera.app.queue.Shot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as App
    private val prefs = app.getSharedPreferences("camera", Context.MODE_PRIVATE)

    // Действия выполняются строго по порядку: сначала заметка, потом отправка с этой заметкой.
    private val disk = Dispatchers.IO.limitedParallelism(1)

    val queue = app.queue.state
    val sending = app.engine.sending
    val settings = app.settings.state
    val pending = app.intake.pending

    /** Со времени последнего снимка прошло много времени: спросить, не смешать ли его с новыми. */
    var oldDraftFound by mutableStateOf(false)
        private set

    /** Кнопка отправки нажата, но последние кадры ещё сохраняются. */
    var finishingDraft by mutableStateOf(false)
        private set

    var captureError by mutableStateOf<String?>(null)
        private set

    var flash by mutableIntStateOf(prefs.getInt(FLASH, ImageCapture.FLASH_MODE_AUTO))
        private set

    init {
        app.scope.launch { app.settings.current() }
    }

    fun onAppOpened() {
        val last = queue.value.draft.lastOrNull()
        oldDraftFound = last != null && System.currentTimeMillis() - last.takenAt > OLD_DRAFT_MILLIS
        if (queue.value.waiting.isNotEmpty()) app.uploads.kick()
    }

    fun fileOf(shot: Shot): File = app.queue.fileOf(shot)

    fun nextFlash() {
        flash = when (flash) {
            ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
            ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_OFF
            else -> ImageCapture.FLASH_MODE_AUTO
        }
        prefs.edit().putInt(FLASH, flash).apply()
    }

    fun beginCapture(): Frame {
        captureError = null
        return app.intake.begin()
    }

    fun captured(frame: Frame) = app.intake.captured(frame) {
        captureError = "Не удалось сохранить снимок. Проверьте, есть ли на телефоне свободное место."
    }

    fun captureFailed(frame: Frame) {
        app.intake.failed(frame)
        captureError = "Камера не смогла сделать снимок. Попробуйте ещё раз."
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
        const val OLD_DRAFT_MILLIS = 10 * 60 * 1000L
    }
}
