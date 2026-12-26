package com.workcamera.app.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import com.workcamera.app.queue.QueueStore
import com.workcamera.app.queue.Shot
import com.workcamera.app.telegram.Media
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

/** Узнаёт размеры и длительность снимков и готовит обложки для видео. */
class MediaReader(private val queue: QueueStore) {

    fun read(shot: Shot): Media {
        val file = queue.fileOf(shot)
        if (!shot.video) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            return Media(file, bounds.outWidth.coerceAtLeast(0), bounds.outHeight.coerceAtLeast(0))
        }
        if (!queue.coverOf(shot).exists()) makeCover(shot)
        return retrieve(file) { video ->
            val upright = video.number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 == 0
            val width = video.number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val height = video.number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            Media(
                file = file,
                width = if (upright) width else height,
                height = if (upright) height else width,
                seconds = seconds(video),
                cover = coverOf(shot),
            )
        } ?: Media(file, 0, 0)
    }

    fun seconds(shot: Shot): Int = if (shot.video) retrieve(queue.fileOf(shot), ::seconds) ?: 0 else 0

    fun playable(video: File): Boolean =
        retrieve(video) { it.number(MediaMetadataRetriever.METADATA_KEY_DURATION) > 0 } ?: false

    /** Кадр из начала ролика не крупнее 320 точек: таких обложек просит Telegram. */
    fun makeCover(shot: Shot) {
        val frame = retrieve(queue.fileOf(shot)) { it.getFrameAtTime(0) } ?: return
        val scale = COVER_SIDE / max(frame.width, frame.height)
        val small = Bitmap.createScaledBitmap(
            frame,
            (frame.width * scale).roundToInt().coerceAtLeast(1),
            (frame.height * scale).roundToInt().coerceAtLeast(1),
            true,
        )
        try {
            FileOutputStream(queue.coverOf(shot)).use { small.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        } catch (_: IOException) {
            // Ролик уйдёт и без обложки.
            queue.coverOf(shot).delete()
        }
    }

    private fun coverOf(shot: Shot): Media.Cover? {
        val file = queue.coverOf(shot)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        return if (bounds.outWidth > 0) Media.Cover(file, bounds.outWidth, bounds.outHeight) else null
    }

    private fun seconds(video: MediaMetadataRetriever): Int =
        (video.number(MediaMetadataRetriever.METADATA_KEY_DURATION) / 1000.0).roundToInt().coerceAtLeast(1)

    private fun MediaMetadataRetriever.number(key: Int): Int = extractMetadata(key)?.toIntOrNull() ?: 0

    private fun <T> retrieve(file: File, action: (MediaMetadataRetriever) -> T): T? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.path)
            action(retriever)
        } catch (_: RuntimeException) {
            // Так Android отвечает на повреждённый или недописанный файл.
            null
        } finally {
            retriever.release()
        }
    }

    private companion object {
        const val COVER_SIDE = 320f
    }
}
