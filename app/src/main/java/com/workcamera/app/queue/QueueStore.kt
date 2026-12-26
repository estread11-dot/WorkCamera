package com.workcamera.app.queue

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Снимки и очередь отправки на диске.
 *
 * Снимок удаляется только в двух случаях: Telegram подтвердил приём ([markSent]) или его удалил
 * сам пользователь. Если приложение оборвалось на полуслове, при следующем запуске всё лишнее
 * убирается, а снимки без записи в очереди возвращаются на экран камеры.
 */
class QueueStore(private val root: File) {

    private val photos = File(root, "photos")
    private val incoming = File(root, "incoming")
    private val stateFile = File(root, "queue.json")
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }
    private val lock = Any()

    private val _state = MutableStateFlow(load())
    val state: StateFlow<QueueData> = _state.asStateFlow()

    fun fileOf(shot: Shot): File = File(photos, "${shot.id}.${if (shot.video) VIDEO else PHOTO}")

    /** Маленькая картинка для видео: её видно на экране и в группе до начала просмотра. */
    fun coverOf(shot: Shot): File = File(photos, "${shot.id}.$COVER")

    /** Сюда камера пишет сырой кадр или ролик, до обработки. Время съёмки хранится в имени файла. */
    fun newIncomingFile(takenAt: Long, video: Boolean): File =
        File(incoming, "$takenAt-${newId()}.${if (video) VIDEO else PHOTO}")

    /** Сырые кадры, которые не успели обработать до закрытия приложения. */
    fun leftoverIncoming(): List<Pair<File, Long>> {
        // Кадр получает имя с временем съёмки, только когда камера дописала его до конца.
        val (complete, broken) = incoming.listFiles().orEmpty()
            .map { it to it.name.substringBefore('-').toLongOrNull() }
            .partition { (file, takenAt) -> takenAt != null && file.length() > 0 }
        broken.forEach { (file, _) -> file.delete() }
        return complete.map { (file, takenAt) -> file to takenAt!! }.sortedBy { it.second }
    }

    fun newShot(takenAt: Long, video: Boolean) = Shot(newId(), takenAt, video)

    fun addToDraft(shot: Shot) = update { data ->
        data.copy(draft = (data.draft + shot).sortedBy { it.takenAt })
    }

    fun removeFromDraft(shotId: String) {
        val shot = _state.value.draft.find { it.id == shotId } ?: return
        erase(shot)
        update { data -> data.copy(draft = data.draft.filter { it.id != shotId }) }
    }

    fun setNote(note: String) = update { it.copy(note = note) }

    /**
     * Ставит снимки в очередь: [together] — альбомом, иначе каждый отдельным сообщением.
     * Снятое позже [takenBy] остаётся на экране камеры: это уже следующий альбом.
     */
    fun enqueueDraft(together: Boolean, takenBy: Long = Long.MAX_VALUE) = update { data ->
        val (ready, later) = data.draft.partition { it.takenAt <= takenBy }
        if (ready.isEmpty()) return@update data
        val groups = if (together) splitForAlbums(ready) else ready.map(::listOf)
        val batches = groups.mapIndexed { index, shots ->
            Batch(
                id = newId(),
                shots = shots,
                note = data.note.trim(),
                part = if (together) index + 1 else 1,
                parts = if (together) groups.size else 1,
            )
        }
        data.copy(draft = later, note = "", batches = data.batches + batches)
    }

    fun nextWaiting(): Batch? = _state.value.batches.firstOrNull { it.status == BatchStatus.WAITING }

    /** Telegram подтвердил приём этих снимков: теперь файлы можно и нужно стереть. */
    fun markSent(batchId: String, shotIds: Set<String>) {
        // Сначала отметка на диске: если приложение оборвётся здесь, повторной отправки не будет.
        update { data ->
            val (sent, left) = data.batches.find { it.id == batchId }?.shots.orEmpty().partition { it.id in shotIds }
            data.copy(
                batches = data.batches
                    .map { if (it.id == batchId) it.copy(shots = left) else it }
                    .filter { it.shots.isNotEmpty() },
                sent = data.sent + sent,
                problem = null,
            )
        }
        _state.value.sent.forEach(::erase)
        update { it.copy(sent = emptyList()) }
    }

    fun markFailed(batchId: String, error: String) =
        replace(batchId) { it.copy(status = BatchStatus.FAILED, error = error) }

    fun setProblem(problem: Problem?) {
        if (_state.value.problem != problem) update { it.copy(problem = problem) }
    }

    fun retryFailed(batchId: String) =
        replace(batchId) { it.copy(status = BatchStatus.WAITING, error = null) }

    /** Удаление по решению пользователя: снимки пропадут, в Telegram они не попали. */
    fun deleteBatch(batchId: String) {
        val batch = _state.value.batches.find { it.id == batchId } ?: return
        batch.shots.forEach(::erase)
        update { data -> data.copy(batches = data.batches.filter { it.id != batchId }) }
    }

    fun dropMissingFiles() = update(::withoutMissingFiles)

    private fun replace(batchId: String, change: (Batch) -> Batch) = update { data ->
        data.copy(batches = data.batches.map { if (it.id == batchId) change(it) else it })
    }

    private fun update(change: (QueueData) -> QueueData) {
        synchronized(lock) {
            val next = change(_state.value)
            _state.value = next
            try {
                write(next)
            } catch (_: IOException) {
                // Обычно это нехватка места. Очередь работает дальше из памяти, а после
                // перезапуска recover() восстановит её по файлам: ни один снимок не пропадёт.
            }
        }
    }

    private fun load(): QueueData {
        photos.mkdirs()
        incoming.mkdirs()
        return recover(read())
    }

    private fun read(): QueueData {
        if (!stateFile.exists()) return QueueData()
        return try {
            json.decodeFromString<QueueData>(stateFile.readText())
        } catch (_: SerializationException) {
            // Запись повреждена. Снимки целы, recover() вернёт их на экран камеры.
            QueueData()
        }
    }

    private fun write(data: QueueData) {
        val temp = File(root, "queue.json.tmp")
        FileOutputStream(temp).use {
            it.write(json.encodeToString(data).toByteArray())
            it.fd.sync()
        }
        Files.move(
            temp.toPath(),
            stateFile.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
    }

    private fun recover(saved: QueueData): QueueData {
        saved.sent.forEach(::erase)
        val data = withoutMissingFiles(saved.copy(sent = emptyList()))

        val known = (data.draft + data.batches.flatMap { it.shots }).mapTo(HashSet()) { it.id }
        val (media, other) = photos.listFiles().orEmpty().partition { it.extension == PHOTO || it.extension == VIDEO }
        val lost = media
            .filter { it.nameWithoutExtension !in known }
            .map { Shot(it.nameWithoutExtension, it.lastModified(), video = it.extension == VIDEO) }
        val alive = known + lost.map { it.id }
        other.filter { it.extension != COVER || it.nameWithoutExtension !in alive }.forEach { it.delete() }
        if (lost.isEmpty()) return data
        return data.copy(draft = (data.draft + lost).sortedBy { it.takenAt })
    }

    private fun erase(shot: Shot) {
        fileOf(shot).delete()
        coverOf(shot).delete()
    }

    private fun withoutMissingFiles(data: QueueData): QueueData {
        fun List<Shot>.existing() = filter { fileOf(it).exists() }
        return data.copy(
            draft = data.draft.existing(),
            batches = data.batches
                .map { it.copy(shots = it.shots.existing()) }
                .filter { it.shots.isNotEmpty() },
        )
    }

    private fun newId() = UUID.randomUUID().toString()

    private companion object {
        const val PHOTO = "jpg"
        const val VIDEO = "mp4"
        const val COVER = "cover"
    }
}
