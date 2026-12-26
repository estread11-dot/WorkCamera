package com.workcamera.app.queue

import com.workcamera.app.queue.Failure.Reason
import com.workcamera.app.queue.UploadEngine.Outcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UploadEngineTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** Отвечает по списку, а когда он кончился — принимает всё. */
    private class ScriptedCourier : Courier {
        val script = ArrayDeque<(Batch) -> Delivery>()
        val asked = mutableListOf<Pair<List<String>, String>>()

        fun fail(reason: Reason, text: String = "", wait: Int = 0) =
            script.add { Delivery(emptySet(), Failure(reason, text, wait)) }

        override suspend fun deliver(batch: Batch, caption: String, onProgress: (Int) -> Unit): Delivery {
            asked += batch.shots.map { it.id } to caption
            onProgress(50)
            return script.removeFirstOrNull()?.invoke(batch) ?: Delivery(batch.shots.map { it.id }.toSet())
        }
    }

    private val courier = ScriptedCourier()
    private val pauses = mutableListOf<Long>()
    private lateinit var queue: QueueStore
    private lateinit var engine: UploadEngine

    @Before
    fun openApp() {
        queue = QueueStore(folder.root)
        engine = UploadEngine(queue, courier, pause = { pauses += it })
    }

    private fun drain() = runBlocking { engine.drain() }
    private fun photosOnDisk() = File(folder.root, "photos").list().orEmpty().size

    @Test
    fun `everything is delivered in order and erased from the phone`() {
        val album = queue.shoot(3)
        queue.setNote("Участок 7")
        queue.enqueueDraft(together = true)
        val single = queue.shoot(2)
        queue.enqueueDraft(together = false)

        assertEquals(Outcome.DONE, drain())

        assertEquals(listOf(album.map { it.id }, listOf(single[0].id), listOf(single[1].id)), courier.asked.map { it.first })
        assertTrue(courier.asked[0].second.startsWith("Участок 7\n"))
        assertEquals(0, photosOnDisk())
        assertEquals(QueueData(), queue.state.value)
    }

    @Test
    fun `nothing is erased while there is no confirmation`() {
        queue.shoot(2)
        queue.enqueueDraft(together = true)
        courier.fail(Reason.NETWORK)
        courier.fail(Reason.BUSY)
        courier.fail(Reason.BUSY, wait = 600)

        repeat(3) {
            assertEquals(Outcome.RETRY, drain())
            assertEquals(2, photosOnDisk())
        }
        assertTrue(pauses.isEmpty())

        assertEquals(Outcome.DONE, drain())
        assertEquals(0, photosOnDisk())
    }

    @Test
    fun `sending continues after the app was closed`() {
        queue.shoot(2)
        queue.enqueueDraft(together = false)
        courier.script.add { batch -> Delivery(batch.shots.map { it.id }.toSet()) }
        courier.fail(Reason.NETWORK)
        assertEquals(Outcome.RETRY, drain())

        openApp()

        assertEquals(1, queue.state.value.waiting.size)
        assertEquals(Outcome.DONE, drain())
        assertEquals(0, photosOnDisk())
    }

    @Test
    fun `partly accepted album is finished without repeats`() {
        val shots = queue.shoot(3)
        queue.enqueueDraft(together = true)
        courier.script.add { Delivery(setOf(shots[0].id, shots[2].id), Failure(Reason.NETWORK)) }

        assertEquals(Outcome.RETRY, drain())
        assertEquals(1, photosOnDisk())

        assertEquals(Outcome.DONE, drain())
        assertEquals(listOf(shots.map { it.id }, listOf(shots[1].id)), courier.asked.map { it.first })
    }

    @Test
    fun `waits as long as telegram asks, but not forever`() {
        queue.shoot(1)
        queue.enqueueDraft(together = true)
        courier.fail(Reason.BUSY, wait = 17)
        assertEquals(Outcome.DONE, drain())
        assertEquals(listOf(17_000L), pauses)

        pauses.clear()
        queue.shoot(1)
        queue.enqueueDraft(together = true)
        repeat(10) { courier.fail(Reason.BUSY, wait = 1) }
        assertEquals(Outcome.RETRY, drain())
        assertEquals(5, pauses.size)
    }

    @Test
    fun `problems that need the user stop the queue and keep everything`() {
        queue.shoot(2)
        queue.enqueueDraft(together = false)
        val cases = mapOf(
            Reason.NOT_CONFIGURED to Problem.NOT_CONFIGURED,
            Reason.SIGNED_OUT to Problem.SIGNED_OUT,
            Reason.NO_GROUP to Problem.NO_GROUP,
            Reason.NO_RIGHTS to Problem.NO_RIGHTS,
        )
        for ((reason, problem) in cases) {
            courier.fail(reason)
            assertEquals(Outcome.BLOCKED, drain())
            assertEquals(problem, queue.state.value.problem)
        }
        assertEquals(2, photosOnDisk())

        assertEquals(Outcome.DONE, drain())
        assertNull(queue.state.value.problem)
    }

    @Test
    fun `one refused shot does not hold the others`() {
        queue.shoot(3)
        queue.enqueueDraft(together = false)
        courier.script.add { batch -> Delivery(batch.shots.map { it.id }.toSet()) }
        courier.fail(Reason.REJECTED, "MEDIA_INVALID")

        assertEquals(Outcome.DONE, drain())

        assertEquals("MEDIA_INVALID", queue.state.value.failed.single().error)
        assertEquals(1, photosOnDisk())
    }

    @Test
    fun `file that vanished from disk does not jam the queue`() {
        val shots = queue.shoot(2)
        queue.enqueueDraft(together = false)
        queue.fileOf(shots[0]).delete()

        assertEquals(Outcome.DONE, drain())
        assertEquals(listOf(listOf(shots[1].id)), courier.asked.map { it.first })
    }

    @Test
    fun `progress is shown only while sending`() {
        queue.shoot(1)
        queue.enqueueDraft(together = true)
        var seen: Sending? = null
        courier.script.add { batch ->
            seen = engine.sending.value
            Delivery(batch.shots.map { it.id }.toSet())
        }
        drain()
        assertEquals(50, seen!!.percent)
        assertNull(engine.sending.value)
    }
}
