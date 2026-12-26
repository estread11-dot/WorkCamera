package com.workcamera.app.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class TextsTest {

    private fun at(text: String) = LocalDateTime.parse(text).toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun batch(vararg times: String, note: String = "", part: Int = 1, parts: Int = 1) =
        Batch("b", times.map { Shot(it, at(it)) }, note, part, parts)

    private fun caption(batch: Batch) = captionOf(batch, ZoneOffset.UTC)

    @Test
    fun `caption has date and time only when there is no note`() {
        assertEquals("26.12.2026, 14:05", caption(batch("2026-12-26T14:05:40")))
    }

    @Test
    fun `caption starts with the note`() {
        assertEquals("Участок 12\n26.12.2026, 14:05", caption(batch("2026-12-26T14:05:40", note = " Участок 12 ")))
    }

    @Test
    fun `album caption shows the time range`() {
        assertEquals(
            "26.12.2026, 14:05",
            caption(batch("2026-12-26T14:05:10", "2026-12-26T14:05:50")),
        )
        assertEquals(
            "26.12.2026, 14:05–14:09",
            caption(batch("2026-12-26T14:09:00", "2026-12-26T14:05:10", "2026-12-26T14:07:00")),
        )
        assertEquals(
            "26.12.2026, 23:58 – 27.12.2026, 00:03",
            caption(batch("2026-12-26T23:58:00", "2026-12-27T00:03:00")),
        )
    }

    @Test
    fun `parts of a long series are numbered`() {
        assertEquals("26.12.2026, 14:05 · часть 2 из 3", caption(batch("2026-12-26T14:05:10", part = 2, parts = 3)))
    }

    @Test
    fun `caption always fits the telegram limit`() {
        val long = batch(
            "2026-12-26T23:58:00", "2026-12-27T00:03:00",
            note = "я".repeat(5000), part = 10, parts = 12,
        )
        assertTrue(caption(long).length <= 1024)
    }

    @Test
    fun `albums hold from two to ten shots and keep the order`() {
        assertEquals(emptyList<List<Int>>(), splitForAlbums(emptyList<Int>()))
        assertEquals(listOf(listOf(1)), splitForAlbums(listOf(1)))
        for (count in 2..60) {
            val items = (1..count).toList()
            val albums = splitForAlbums(items)
            assertEquals(items, albums.flatten())
            assertTrue("count=$count", albums.all { it.size in 2..ALBUM_MAX })
        }
    }

    @Test
    fun `media, duration and size are readable`() {
        val photo = Shot("p", 0)
        val video = Shot("v", 0, video = true)
        assertEquals("3 фото", mediaText(listOf(photo, photo, photo)))
        assertEquals("1 видео", mediaText(listOf(video)))
        assertEquals("2 фото и 1 видео", mediaText(listOf(photo, video, photo)))

        assertEquals(listOf("0:07", "12:40", "1:02:03"), listOf(7, 760, 3723).map(::durationText))
        val megabyte = 1024L * 1024
        assertEquals(
            listOf("640\u00A0КБ", "85\u00A0МБ", "1,9\u00A0ГБ"),
            listOf(640 * 1024L, 85 * megabyte, 1950 * megabyte).map(::sizeText),
        )
    }

    @Test
    fun `russian plural forms`() {
        val expected = mapOf(
            1 to "1 снимок", 2 to "2 снимка", 4 to "4 снимка", 5 to "5 снимков", 11 to "11 снимков",
            12 to "12 снимков", 21 to "21 снимок", 22 to "22 снимка", 111 to "111 снимков",
        )
        expected.forEach { (count, text) -> assertEquals(text, shotsText(count)) }
    }
}
