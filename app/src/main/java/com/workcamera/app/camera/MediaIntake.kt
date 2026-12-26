package com.workcamera.app.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import com.workcamera.app.queue.QueueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.max

/** Файл, который камера записывает сейчас или уже дописала. */
class Frame(val file: File, val takenAt: Long, val video: Boolean)

/** Принимает фото и видео от камеры, готовит их для Telegram и кладёт к ещё не отправленным снимкам. */
class MediaIntake(private val queue: QueueStore, private val reader: MediaReader, private val scope: CoroutineScope) {

    // По одному за раз: порядок сохраняется, а в памяти не бывает двух больших картинок сразу.
    private val oneByOne = Dispatchers.IO.limitedParallelism(1)

    // Список составляется до первого снимка, поэтому файлы работающей камеры сюда не попадут.
    private val leftovers = queue.leftoverIncoming()
        .map { (file, takenAt) -> Frame(file, takenAt, video = file.extension == "mp4") }

    private val _pending = MutableStateFlow(leftovers)

    /** Кадры, которые ещё записываются или обрабатываются. */
    val pending: StateFlow<List<Frame>> = _pending.asStateFlow()

    init {
        // Кадры, которые прошлый запуск снял, но не успел обработать.
        leftovers.forEach { captured(it, onError = {}) }
    }

    fun beginPhoto(): Frame = newFrame(video = false).also { frame -> _pending.update { it + frame } }

    /** Ролик попадёт в [pending], только когда запись закончится: см. [recorded]. */
    fun beginVideo(): Frame = newFrame(video = true)

    fun recorded(frame: Frame, onError: () -> Unit) {
        _pending.update { it + frame }
        captured(frame, onError)
    }

    private fun newFrame(video: Boolean): Frame {
        val now = System.currentTimeMillis()
        return Frame(queue.newIncomingFile(now, video), now, video)
    }

    /** Ждёт, пока станут готовы все кадры, снятые до указанного момента. */
    suspend fun awaitTakenBy(time: Long) {
        withTimeoutOrNull(MAX_WAIT_MILLIS) {
            _pending.first { frames -> frames.none { it.takenAt <= time } }
        }
    }

    fun captured(frame: Frame, onError: () -> Unit) {
        scope.launch(oneByOne) {
            try {
                if (frame.video) acceptVideo(frame) else acceptPhoto(frame)
            } catch (_: IOException) {
                // Обычно нет места. Сырой кадр остаётся на диске, обработаем при следующем запуске.
                onError()
            } finally {
                _pending.update { it - frame }
            }
        }
    }

    fun failed(frame: Frame) {
        frame.file.delete()
        _pending.update { it - frame }
    }

    private fun acceptPhoto(frame: Frame) {
        val shot = queue.newShot(frame.takenAt, video = false)
        val target = queue.fileOf(shot)
        val temp = File(target.path + ".tmp")
        if (!prepare(frame.file, temp)) frame.file.copyTo(temp, overwrite = true)
        if (!temp.renameTo(target)) throw IOException("rename failed")
        queue.addToDraft(shot)
        frame.file.delete()
    }

    private fun acceptVideo(frame: Frame) {
        if (!reader.playable(frame.file)) {
            // Запись оборвалась раньше, чем файл дописался. Восстановить его нельзя.
            frame.file.delete()
            throw IOException("broken video")
        }
        val shot = queue.newShot(frame.takenAt, video = true)
        if (!frame.file.renameTo(queue.fileOf(shot))) throw IOException("rename failed")
        reader.makeCover(shot)
        queue.addToDraft(shot)
    }

    /**
     * Уменьшает до размера, который Telegram всё равно хранит, и поворачивает как надо.
     * Так файл в несколько раз легче — на слабой связи это главное, — и в нём нет данных о телефоне.
     */
    private fun prepare(raw: File, target: File): Boolean = try {
        val exif = ExifInterface(raw)
        decode(raw)?.let { source ->
            val scale = MAX_SIDE.toFloat() / max(source.width, source.height)
            val matrix = Matrix().apply {
                if (scale < 1) postScale(scale, scale)
                if (exif.isFlipped) postScale(-1f, 1f)
                postRotate(exif.rotationDegrees.toFloat())
            }
            val ready = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            if (ready !== source) source.recycle()
            FileOutputStream(target).use { stream ->
                ready.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, stream).also { stream.fd.sync() }
            }.also { ready.recycle() }
        } ?: false
    } catch (_: OutOfMemoryError) {
        false
    }

    private fun decode(file: File): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        options.inJustDecodeBounds = false
        options.inSampleSize = sampleSize(options.outWidth, options.outHeight, MAX_SIDE)
        return BitmapFactory.decodeFile(file.path, options)
    }

    companion object {
        /** Самая большая сторона фото, которую хранит Telegram. */
        const val MAX_SIDE = 2560
        private const val JPEG_QUALITY = 90
        private const val MAX_WAIT_MILLIS = 15_000L
    }
}

/** Во сколько раз можно огрубить картинку при чтении, чтобы она осталась не меньше [side]. */
fun sampleSize(width: Int, height: Int, side: Int): Int {
    var sample = 1
    while (max(width, height) / (sample * 2) >= side) sample *= 2
    return sample
}
