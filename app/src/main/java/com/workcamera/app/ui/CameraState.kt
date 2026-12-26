package com.workcamera.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.util.Size
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.DynamicRange
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.video.AudioConfig
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.workcamera.app.camera.MediaIntake
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

enum class VideoQuality(val label: String, val value: Quality) {
    HD("HD", Quality.HD),
    FHD("Full HD", Quality.FHD),
    UHD("4K", Quality.UHD),
}

/** Сколько уже записано. */
data class Recorded(val seconds: Int, val bytes: Long)

/** Камера экрана: съёмка фото, запись видео, переключение камер. */
@Stable
class CameraState(context: Context, private val vm: MainViewModel) {

    val controller = LifecycleCameraController(context)
    private val main = ContextCompat.getMainExecutor(context)
    private var recording: Recording? = null

    var ready by mutableStateOf(false)
        private set
    var hasFront by mutableStateOf(false)
        private set
    var qualities by mutableStateOf(emptyList<VideoQuality>())
        private set
    var torch by mutableStateOf(false)
        private set

    /** Null, если запись не идёт. */
    var recorded by mutableStateOf<Recorded?>(null)
        private set

    fun bind(owner: LifecycleOwner) {
        controller.setEnabledUseCases(CameraController.IMAGE_CAPTURE)
        // Важнее чёткость надписей, чем доли секунды: камера успевает навестись на резкость.
        controller.imageCaptureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
        controller.imageCaptureResolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(shape(AspectRatio.RATIO_4_3))
            .setResolutionStrategy(
                ResolutionStrategy(
                    Size(MediaIntake.MAX_SIDE, MediaIntake.MAX_SIDE * 3 / 4),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                ),
            )
            .build()
        controller.bindToLifecycle(owner)
        controller.initializationFuture.addListener({
            hasFront = controller.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
            ready = true
        }, main)
    }

    fun unbind() {
        stopRecording()
        controller.unbind()
    }

    /** Настраивает камеру на фото или видео. Вместе они не нужны, а по отдельности качество выше. */
    fun configure(video: Boolean, quality: VideoQuality) {
        torch = false
        controller.previewResolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(shape(if (video) AspectRatio.RATIO_16_9 else AspectRatio.RATIO_4_3))
            .build()
        if (video) {
            controller.videoCaptureQualitySelector =
                QualitySelector.from(quality.value, FallbackStrategy.lowerQualityOrHigherThan(quality.value))
        }
        controller.setEnabledUseCases(if (video) CameraController.VIDEO_CAPTURE else CameraController.IMAGE_CAPTURE)
        qualities = controller.cameraInfo?.let { camera ->
            val supported = Recorder.getVideoCapabilities(camera).getSupportedQualities(DynamicRange.SDR)
            VideoQuality.entries.filter { it.value in supported }
        }.orEmpty()
    }

    fun switchCamera() {
        torch = false
        controller.cameraSelector = if (controller.cameraSelector == CameraSelector.DEFAULT_BACK_CAMERA) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }
    }

    fun switchTorch() {
        torch = !torch
        controller.enableTorch(torch)
    }

    fun shoot() {
        val frame = vm.beginPhoto()
        val callback = object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(results: ImageCapture.OutputFileResults) = vm.captured(frame)
            override fun onError(exception: ImageCaptureException) = vm.captureFailed(frame)
        }
        try {
            val output = ImageCapture.OutputFileOptions.Builder(frame.file).build()
            controller.takePicture(output, Dispatchers.IO.asExecutor(), callback)
        } catch (_: IllegalStateException) {
            vm.captureFailed(frame)
        }
    }

    /** [sound] можно включать, только если микрофон разрешён. */
    @SuppressLint("MissingPermission")
    fun startRecording(sound: Boolean) {
        val frame = vm.beginVideo(sound)
        val output = FileOutputOptions.Builder(frame.file).setFileSizeLimit(vm.videoLimitBytes).build()
        recorded = Recorded(0, 0)
        try {
            recording = controller.startRecording(output, AudioConfig.create(sound), main) { event ->
                val stats = event.recordingStats
                recorded = Recorded((stats.recordedDurationNanos / 1_000_000_000).toInt(), stats.numBytesRecorded)
                if (event !is VideoRecordEvent.Finalize) return@startRecording
                recording = null
                recorded = null
                if (event.error == VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA || frame.file.length() == 0L) {
                    vm.recordingFailed(frame)
                } else {
                    vm.recorded(frame)
                }
                // Файл дорос до предела Telegram: продолжаем в следующий.
                if (event.error == VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED) startRecording(sound)
            }
        } catch (_: IllegalStateException) {
            recorded = null
            vm.recordingFailed(frame)
        }
    }

    fun stopRecording() {
        recording?.stop()
    }

    private fun shape(ratio: Int) = AspectRatioStrategy(ratio, AspectRatioStrategy.FALLBACK_RULE_AUTO)
}
