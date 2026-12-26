package com.workcamera.app.queue

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class QueueStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun open() = QueueStore(folder.root)

    private val stateFile get() = File(folder.root, "queue.json")
    private fun photosOnDisk() = File(folder.root, "photos").list().orEmpty().size

    @Test
    fun `queue survives an app restart`() {
        val store = open()
        store.shoot(3)
        store.setNote("Участок 12")
        store.enqueueDraft(together = true)
        store.shoot(1)

        val reopened = open()

        assertEquals(store.state.value, reopened.state.value)
        assertEquals("Участок 12", reopened.nextWaiting()!!.note)
        assertEquals(1, reopened.state.value.draft.size)
        assertEquals(4, photosOnDisk())
    }

    @Test
    fun `together makes one album and clears draft and note`() {
        val store = open()
        store.shoot(3)
        store.setNote("  Участок 12 ")

        store.enqueueDraft(together = true)

        val batch = store.state.value.batches.single()
        assertEquals(3, batch.shots.size)
        assertEquals("Участок 12", batch.note)
        assertTrue(store.state.value.draft.isEmpty())
        assertEquals("", store.state.value.note)
    }

    @Test
    fun `separately makes one message per shot in shooting order`() {
        val store = open()
        val shots = store.shoot(3)

        store.enqueueDraft(together = false)

        assertEquals(shots.map { listOf(it) }, store.state.value.batches.map { it.shots })
        assertTrue(store.state.value.batches.all { it.parts == 1 })
    }

    @Test
    fun `shots taken after the button was pressed wait for the next sending`() {
        val store = open()
        val shots = store.shoot(3)
        store.setNote("Участок 12")

        store.enqueueDraft(together = true, takenBy = shots[1].takenAt)

        assertEquals(shots.take(2), store.nextWaiting()!!.shots)
        assertEquals(listOf(shots[2]), store.state.value.draft)
    }

    @Test
    fun `pressing the button with nothing to send changes nothing`() {
        val store = open()
        store.setNote("Участок 12")

        store.enqueueDraft(together = true)

        assertEquals(QueueData(note = "Участок 12"), store.state.value)
    }

    @Test
    fun `more than ten shots are split into numbered albums`() {
        val store = open()
        store.shoot(11)

        store.enqueueDraft(together = true)

        val batches = store.state.value.batches
        assertEquals(listOf(9, 2), batches.map { it.shots.size })
        assertEquals(listOf(1 to 2, 2 to 2), batches.map { it.part to it.parts })
    }

    @Test
    fun `files are deleted after a confirmed send`() {
        val store = open()
        val shots = store.shoot(2)
        store.enqueueDraft(together = true)

        store.markAllSent()

        assertTrue(shots.none { store.fileOf(it).exists() })
        assertTrue(store.state.value.batches.isEmpty())
        assertTrue(open().state.value.batches.isEmpty())
    }

    @Test
    fun `crash between confirmation and deletion does not send again and does not keep files`() {
        val store = open()
        val shots = store.shoot(2)
        store.enqueueDraft(together = true)
        val saved = Json.decodeFromString<QueueData>(stateFile.readText())
        stateFile.writeText(Json.encodeToString(saved.copy(batches = emptyList(), sent = shots)))

        val reopened = open()

        assertEquals(QueueData(), reopened.state.value)
        assertEquals(0, photosOnDisk())
    }

    @Test
    fun `partly accepted album keeps only what was not accepted`() {
        val store = open()
        val shots = store.shoot(3)
        store.enqueueDraft(together = true)
        val batch = store.nextWaiting()!!

        store.markSent(batch.id, setOf(shots[0].id, shots[2].id))

        assertEquals(listOf(shots[1]), store.nextWaiting()!!.shots)
        assertEquals(batch.id, store.nextWaiting()!!.id)
        assertEquals(1, photosOnDisk())
        assertEquals(store.state.value, open().state.value)
    }

    @Test
    fun `video and its cover live and die together`() {
        val store = open()
        val video = store.newShot(takenAt = 5, video = true)
        store.fileOf(video).writeText("video")
        store.coverOf(video).writeText("cover")
        store.addToDraft(video)

        assertTrue(store.fileOf(video).name.endsWith(".mp4"))
        assertEquals(listOf(video), open().state.value.draft)
        assertEquals(2, photosOnDisk())

        store.enqueueDraft(together = true)
        store.markAllSent()
        assertEquals(0, photosOnDisk())
    }

    @Test
    fun `lost video returns as a video and stray covers are removed`() {
        val store = open()
        val video = store.newShot(takenAt = 5, video = true)
        store.fileOf(video).writeText("video")
        store.coverOf(video).writeText("cover")
        File(folder.root, "photos/stray.cover").writeText("cover")

        val found = open().state.value.draft.single()

        assertEquals(video.id, found.id)
        assertTrue(found.video)
        assertEquals(2, photosOnDisk())
    }

    @Test
    fun `queue of the first version is understood`() {
        val store = open()
        val shot = store.shoot(1).single()
        stateFile.writeText(
            """{"draft":[{"id":"${shot.id}","takenAt":1000}],"note":"Участок 12","problem":"BAD_TOKEN"}""",
        )

        val data = open().state.value

        assertEquals(listOf(Shot(shot.id, 1000)), data.draft)
        assertEquals("Участок 12", data.note)
        assertNull(data.problem)
    }

    @Test
    fun `failed batch keeps its files, steps aside and can be retried`() {
        val store = open()
        val shots = store.shoot(2)
        store.enqueueDraft(together = false)
        val first = store.nextWaiting()!!

        store.markFailed(first.id, "too big")

        assertEquals(listOf(shots[1]), store.nextWaiting()!!.shots)
        assertTrue(store.fileOf(shots[0]).exists())
        assertEquals("too big", open().state.value.failed.single().error)

        store.retryFailed(first.id)
        assertEquals(first.id, store.nextWaiting()!!.id)
        assertNull(store.nextWaiting()!!.error)
    }

    @Test
    fun `photo saved without a queue record returns to the camera screen`() {
        val store = open()
        val shot = store.newShot(takenAt = 5, video = false)
        store.fileOf(shot).writeText("photo")

        assertEquals(listOf(shot.id), open().state.value.draft.map { it.id })
    }

    @Test
    fun `damaged queue file loses no photos`() {
        val store = open()
        val shots = store.shoot(3)
        store.enqueueDraft(together = true)
        stateFile.writeText("{\"draft\": [ обрыв")

        val reopened = open()

        assertEquals(shots.map { it.id }.toSet(), reopened.state.value.draft.map { it.id }.toSet())
        assertEquals(3, photosOnDisk())
    }

    @Test
    fun `records without files are dropped`() {
        val store = open()
        val shots = store.shoot(3)
        store.enqueueDraft(together = true)
        store.fileOf(shots[1]).delete()

        assertEquals(listOf(shots[0], shots[2]), open().nextWaiting()!!.shots)
    }

    @Test
    fun `deleting by the user removes file and record`() {
        val store = open()
        val shots = store.shoot(3)
        store.removeFromDraft(shots[0].id)
        assertFalse(store.fileOf(shots[0]).exists())
        assertEquals(2, store.state.value.draft.size)

        store.enqueueDraft(together = true)
        store.deleteBatch(store.nextWaiting()!!.id)
        assertNull(store.nextWaiting())
        assertEquals(0, photosOnDisk())
    }

    @Test
    fun `raw frames left by a crash are found with their shooting time`() {
        val store = open()
        store.newIncomingFile(takenAt = 2000, video = true).writeText("second")
        store.newIncomingFile(takenAt = 1000, video = false).writeText("first")
        File(folder.root, "incoming/CameraX0b1c-22.jpg").writeText("half")
        store.newIncomingFile(takenAt = 3000, video = true).writeText("")

        val leftovers = open().leftoverIncoming()

        assertEquals(listOf(1000L, 2000L), leftovers.map { it.second })
        assertEquals(listOf("first", "second"), leftovers.map { it.first.readText() })
        assertEquals(2, File(folder.root, "incoming").list()!!.size)
    }

    @Test
    fun `failure to write the queue file does not stop the queue`() {
        val store = open()
        store.shoot(1)
        // Каталог на месте временного файла: любая запись на диск будет завершаться ошибкой.
        File(folder.root, "queue.json.tmp").mkdir()

        store.enqueueDraft(together = true)
        store.markAllSent()

        assertNull(store.nextWaiting())
        assertEquals(0, photosOnDisk())
        File(folder.root, "queue.json.tmp").delete()
        assertEquals(QueueData(), open().state.value)
    }
}

fun QueueStore.shoot(count: Int): List<Shot> = (1..count).map { number ->
    newShot(takenAt = 1_000L * (state.value.draft.size + 1), video = false).also {
        fileOf(it).writeText("photo $number")
        addToDraft(it)
    }
}

fun QueueStore.markAllSent() = nextWaiting()!!.let { batch -> markSent(batch.id, batch.shots.map { it.id }.toSet()) }
