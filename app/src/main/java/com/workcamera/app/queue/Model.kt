package com.workcamera.app.queue

import kotlinx.serialization.Serializable

/** Одно фото или видео. Сам файл лежит во внутренней памяти приложения. */
@Serializable
data class Shot(val id: String, val takenAt: Long, val video: Boolean = false)

@Serializable
enum class BatchStatus {
    WAITING,

    /** Telegram отказался принять снимок. Файл сохранён, решение за пользователем. */
    FAILED,
}

/** То, что уходит в группу одним сообщением: один снимок или альбом до 10 фото и видео. */
@Serializable
data class Batch(
    val id: String,
    val shots: List<Shot>,
    val note: String = "",
    val part: Int = 1,
    val parts: Int = 1,
    val status: BatchStatus = BatchStatus.WAITING,
    val error: String? = null,
)

/** Причина, по которой стоит вся очередь: пока её не устранить, пробовать снова бесполезно. */
@Serializable
enum class Problem { NOT_CONFIGURED, SIGNED_OUT, NO_GROUP, NO_RIGHTS }

@Serializable
data class QueueData(
    /** Снято, но кнопка «Отправить» ещё не нажата. */
    val draft: List<Shot> = emptyList(),
    val note: String = "",
    val batches: List<Batch> = emptyList(),

    /** Уже в группе, осталось стереть с телефона. */
    val sent: List<Shot> = emptyList(),
    val problem: Problem? = null,
) {
    val waiting: List<Batch> get() = batches.filter { it.status == BatchStatus.WAITING }
    val failed: List<Batch> get() = batches.filter { it.status == BatchStatus.FAILED }
}

fun List<Batch>.shotCount(): Int = sumOf { it.shots.size }

/** Больше десяти снимков в одном альбоме Telegram не принимает. */
const val ALBUM_MAX = 10

/** Делит снимки на альбомы так, чтобы в хвосте не остался одинокий снимок. */
fun <T> splitForAlbums(items: List<T>): List<List<T>> {
    if (items.isEmpty()) return emptyList()
    val chunks = items.chunked(ALBUM_MAX).toMutableList()
    if (chunks.size > 1 && chunks.last().size == 1) {
        val previous = chunks[chunks.lastIndex - 1]
        chunks[chunks.lastIndex - 1] = previous.dropLast(1)
        chunks[chunks.lastIndex] = listOf(previous.last()) + chunks.last()
    }
    return chunks
}
