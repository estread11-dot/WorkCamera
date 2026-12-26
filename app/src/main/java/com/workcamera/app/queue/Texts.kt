package com.workcamera.app.queue

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private val DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy")
private val TIME = DateTimeFormatter.ofPattern("HH:mm")

/** Telegram принимает подпись до 1024 знаков; здесь остаётся запас на дату. */
const val NOTE_MAX = 900

/** Подпись в группе: заметка, если она есть, и время съёмки. */
fun captionOf(batch: Batch, zone: ZoneId = ZoneId.systemDefault()): String = buildString {
    if (batch.note.isNotBlank()) appendLine(batch.note.trim().take(NOTE_MAX))
    append(takenText(batch.shots, zone))
    if (batch.parts > 1) append(" · часть ${batch.part} из ${batch.parts}")
}

fun takenText(shots: List<Shot>, zone: ZoneId = ZoneId.systemDefault()): String {
    val first = shots.minOf { it.takenAt }.toMinute(zone)
    val last = shots.maxOf { it.takenAt }.toMinute(zone)
    val start = "${DATE.format(first)}, ${TIME.format(first)}"
    return when {
        first == last -> start
        first.toLocalDate() == last.toLocalDate() -> "$start–${TIME.format(last)}"
        else -> "$start – ${DATE.format(last)}, ${TIME.format(last)}"
    }
}

private fun Long.toMinute(zone: ZoneId): ZonedDateTime =
    Instant.ofEpochMilli(this).atZone(zone).truncatedTo(ChronoUnit.MINUTES)

/** «1 снимок», «3 снимка», «11 снимков». */
fun shotsText(count: Int): String {
    val word = when {
        count % 100 in 11..14 -> "снимков"
        count % 10 == 1 -> "снимок"
        count % 10 in 2..4 -> "снимка"
        else -> "снимков"
    }
    return "$count $word"
}
