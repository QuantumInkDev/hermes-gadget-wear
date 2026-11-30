package dev.quantumink.hermesgadget.mobile.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingDeletesTest {
    private var now = 1_000L
    private val pending = PendingDeletes { now }

    @Test
    fun startHidesIdsAndShowsBatch() {
        pending.start(listOf("a", "b"), listOf("One", null), 5_000L) {}
        val batch = pending.batch.value
        assertNotNull(batch)
        assertEquals(listOf("a", "b"), batch!!.ids)
        assertEquals(listOf<String?>("One", null), batch.titles)
        assertEquals(6_000L, batch.deadlineMs)
        assertEquals(setOf("a", "b"), pending.hidden.value)
    }

    @Test
    fun undoRestoresAndSendsNothing() {
        val sent = mutableListOf<List<String>>()
        pending.start(listOf("a"), listOf("One"), 5_000L) { sent += it }
        pending.undo()
        assertNull(pending.batch.value)
        assertTrue(pending.hidden.value.isEmpty())
        now = 100_000L
        pending.tick()
        assertTrue(sent.isEmpty())
    }

    @Test
    fun tickBeforeDeadlineSendsNothing() {
        val sent = mutableListOf<List<String>>()
        pending.start(listOf("a"), listOf("One"), 5_000L) { sent += it }
        now = 5_999L
        pending.tick()
        assertTrue(sent.isEmpty())
        assertNotNull(pending.batch.value)
    }

    @Test
    fun tickAtDeadlineSendsOnceWithIds() {
        val sent = mutableListOf<List<String>>()
        pending.start(listOf("a", "b"), listOf("One", "Two"), 5_000L) { sent += it }
        now = 6_000L
        pending.tick()
        pending.tick()
        assertEquals(listOf(listOf("a", "b")), sent)
        assertNull(pending.batch.value)
        assertTrue(pending.hidden.value.none { it == "a" || it == "b" })
    }

    @Test
    fun commitNowSendsImmediately() {
        val sent = mutableListOf<List<String>>()
        pending.start(listOf("a"), listOf("One"), 5_000L) { sent += it }
        pending.commitNow()
        pending.commitNow()
        assertEquals(listOf(listOf("a")), sent)
        assertNull(pending.batch.value)
    }

    @Test
    fun newBatchCommitsPreviousFirst() {
        val sent = mutableListOf<List<String>>()
        pending.start(listOf("a"), listOf("One"), 5_000L) { sent += it }
        pending.start(listOf("b"), listOf("Two"), 5_000L) { sent += it }
        assertEquals(listOf(listOf("a")), sent)
        assertEquals(listOf("b"), pending.batch.value!!.ids)
        assertEquals(setOf("b"), pending.hidden.value)
    }

    @Test
    fun commitUsesSendCapturedAtStart() {
        val sentA = mutableListOf<List<String>>()
        val sentB = mutableListOf<List<String>>()
        pending.start(listOf("a"), listOf("One"), 5_000L) { sentA += it }
        pending.start(listOf("b"), listOf("Two"), 5_000L) { sentB += it }
        pending.commitNow()
        assertEquals(listOf(listOf("a")), sentA)
        assertEquals(listOf(listOf("b")), sentB)
    }

    @Test
    fun committedIdsLeaveHiddenSoFailuresCanShow() {
        val hiddenAtSend = mutableListOf<Set<String>>()
        pending.start(listOf("a"), listOf("One"), 5_000L) { hiddenAtSend += pending.hidden.value }
        pending.commitNow()
        assertTrue(pending.hidden.value.isEmpty())
        assertEquals(listOf(emptySet<String>()), hiddenAtSend)
        pending.start(listOf("b"), listOf("Two"), 5_000L) {}
        now = 6_000L
        pending.tick()
        assertTrue(pending.hidden.value.isEmpty())
        assertNull(pending.batch.value)
    }

    @Test
    fun nothingPersisted() {
        pending.start(listOf("a"), listOf("One"), 5_000L) {}
        val fresh = PendingDeletes { now }
        assertNull(fresh.batch.value)
        assertTrue(fresh.hidden.value.isEmpty())
    }

    @Test
    fun undoWindowHonorsLongerRecommendedTimeout() {
        assertEquals(30_000L, undoWindowMs(30_000))
        assertEquals(5_000L, undoWindowMs(1_000))
    }

    @Test
    fun deletedTextWording() {
        assertEquals("Deleted 'Dentist reschedule'", deletedText(listOf("Dentist reschedule")))
        assertEquals("Deleted 'Untitled'", deletedText(listOf(null)))
        assertEquals("Deleted 3", deletedText(listOf("a", "b", "c")))
    }
}
