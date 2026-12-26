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

/** «3 фото», «1 видео», «2 фото и 1 видео». */
fun mediaText(shots: List<Shot>): String {
    val videos = shots.count { it.video }
    val photos = shots.size - videos
    return listOfNotNull("$photos фото".takeIf { photos > 0 }, "$videos видео".takeIf { videos > 0 })
        .joinToString(" и ")
}

/** «0:07», «12:40», «1:02:03». */
fun durationText(seconds: Int): String {
    val minutes = seconds / 60
    val tail = "%02d:%02d".format(minutes % 60, seconds % 60)
    return if (minutes >= 60) "${minutes / 60}:$tail" else tail.removePrefix("0")
}

/** «640 КБ», «85 МБ», «1,9 ГБ». Число и единица всегда на одной строке. */
fun sizeText(bytes: Long): String {
    val megabytes = bytes / (1024.0 * 1024.0)
    return when {
        megabytes < 1 -> "${bytes / 1024}\u00A0КБ"
        megabytes < 1000 -> "${megabytes.toInt()}\u00A0МБ"
        else -> "%.1f\u00A0ГБ".format(java.util.Locale.ROOT, megabytes / 1024).replace('.', ',')
    }
}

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
