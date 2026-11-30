package dev.quantumink.hermesgadget.mobile.chat

import dev.quantumink.hermesgadget.mobile.commitDeletesThenClose
import dev.quantumink.hermesgadget.mobile.relayNoticeText
import dev.quantumink.hermesgadget.mobile.relayReasonText
import dev.quantumink.hermesgadget.protocol.relay.ConversationId
import dev.quantumink.hermesgadget.protocol.relay.RequestId
import dev.quantumink.hermesgadget.protocol.relay.session.ConversationItem
import dev.quantumink.hermesgadget.protocol.relay.session.DeleteBlock
import dev.quantumink.hermesgadget.protocol.relay.session.EnrollmentRecord
import dev.quantumink.hermesgadget.protocol.relay.session.HistoryNamespace
import dev.quantumink.hermesgadget.protocol.relay.session.MetadataIntent
import dev.quantumink.hermesgadget.protocol.relay.session.MetadataStatus
import dev.quantumink.hermesgadget.protocol.relay.session.RelayPhase
import dev.quantumink.hermesgadget.protocol.relay.session.RelayNotice
import dev.quantumink.hermesgadget.protocol.relay.session.RelayReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationListModelTest {
    private val url = "wss://box.example.test/gadget"
    private val owner = HistoryNamespace(
        EnrollmentRecord.endpointKey(url),
        url,
        "phone:example",
        "0190a000-0000-7000-8000-000000000001",
        0
    )

    private fun conversation(n: Int) = "0190a000-0000-7000-8000-00000000010$n"

    private fun item(
        n: Int,
        updated: Long,
        bookmarked: Boolean = false,
        block: DeleteBlock = DeleteBlock.NONE
    ) = ConversationItem(conversation(n), "Title $n", updated, true, 3, bookmarked, deleteBlock = block)

    private fun intent(
        status: MetadataStatus,
        delete: Boolean = true,
        n: Int = 1,
        request: Int = n
    ) = MetadataIntent(
        owner,
        ConversationId.of(conversation(n))!!,
        RequestId.of("01a14d67-a300-7000-8000-00000000000$request")!!,
        2,
        if (delete) null else "New name",
        null,
        1_000L,
        status,
        delete = delete
    )

    @Test
    fun bookmarkedFirstThenRecentByTime() {
        val sections = conversationSections(
            listOf(item(1, 100), item(2, 300, bookmarked = true), item(3, 200), item(4, 50, bookmarked = true)),
            emptySet()
        )
        assertEquals(listOf(conversation(2), conversation(4)), sections.bookmarked.map { it.id })
        assertEquals(listOf(conversation(3), conversation(1)), sections.recent.map { it.id })
        assertFalse(sections.toString().contains("Title"))
    }

    @Test
    fun hiddenIdsDropped() {
        val sections = conversationSections(
            listOf(item(1, 100), item(2, 300, bookmarked = true), item(3, 200)),
            setOf(conversation(2), conversation(3))
        )
        assertTrue(sections.bookmarked.isEmpty())
        assertEquals(listOf(conversation(1)), sections.recent.map { it.id })
    }

    @Test
    fun relativeTimeBuckets() {
        val now = 10L * 24 * 60 * 60 * 1000
        assertEquals("Just now", relativeTime(now, now - 30_000))
        assertEquals("10 min ago", relativeTime(now, now - 10 * 60_000))
        assertEquals("2 h ago", relativeTime(now, now - 2 * 3_600_000))
        assertEquals("Yesterday", relativeTime(now, now - 30 * 3_600_000L))
        val older = relativeTime(now, now - 5 * 24 * 3_600_000L)
        assertTrue(older, Regex("[A-Z][a-z]{2} \\d{1,2}").matches(older))
    }

    @Test
    fun deleteLineForEachStatus() {
        val bot = "Kitana"
        assertNull(deleteLine(intent(MetadataStatus.PENDING), bot))
        val changed = DeleteLine("Not deleted: it changed on another device", DeleteFix.DELETE_AGAIN_FRESH)
        assertEquals(changed, deleteLine(intent(MetadataStatus.STALE_SNAPSHOT), bot))
        assertEquals(changed, deleteLine(intent(MetadataStatus.UNAVAILABLE), bot))
        assertEquals(
            DeleteLine(
                "Not deleted: Kitana is still working in it. Try again when it's done.",
                DeleteFix.DELETE_AGAIN_SAME
            ),
            deleteLine(intent(MetadataStatus.BUSY), bot)
        )
        assertEquals(
            DeleteLine("This phone isn't allowed to delete here.", null),
            deleteLine(intent(MetadataStatus.REFUSED), bot)
        )
        val lost = DeleteLine("Delete not confirmed", DeleteFix.DELETE_AGAIN_SAME)
        assertEquals(lost, deleteLine(intent(MetadataStatus.UNKNOWN), bot))
        assertEquals(lost, deleteLine(intent(MetadataStatus.TRANSIENT), bot))
        assertEquals(lost, deleteLine(intent(MetadataStatus.EXPIRED), bot))
        assertEquals(
            "Delete again (it may already be deleted)",
            deleteFixLabel(intent(MetadataStatus.UNKNOWN))
        )
        assertEquals("Delete again", deleteFixLabel(intent(MetadataStatus.STALE_SNAPSHOT)))
        assertEquals("Delete again", deleteFixLabel(intent(MetadataStatus.BUSY)))
        assertFalse(deleteLine(intent(MetadataStatus.BUSY), bot).toString().contains(bot))
    }

    @Test
    fun nonDeleteIntentHasNoDeleteLine() {
        for (status in MetadataStatus.entries) {
            assertNull(status.name, deleteLine(intent(status, delete = false), "Kitana"))
        }
    }

    @Test
    fun deleteBlockTexts() {
        assertEquals("Refresh the list first", deleteBlockText(DeleteBlock.REFRESH_FIRST))
        assertEquals("Wait for the reply first", deleteBlockText(DeleteBlock.TURN_RUNNING))
        assertEquals("Delete isn't available right now", deleteBlockText(DeleteBlock.UNAVAILABLE))
        assertNull(deleteBlockText(DeleteBlock.NONE))
    }

    /** The Undo window ends before the relay session and the socket close, so its deletes reach the controller. */
    @Test
    fun hideCommitsPendingDeletesBeforeClosing() {
        val calls = ArrayList<String>()
        val pending = PendingDeletes { 1_000L }
        pending.start(listOf("a", "b"), listOf("One", null), 5_000L) { calls += "deleteConversations$it" }
        // Titles are conversation content: never in a log line.
        assertFalse(pending.batch.value.toString().contains("One"))
        commitDeletesThenClose(pending) { calls += "close" }
        assertEquals(listOf("deleteConversations[a, b]", "close"), calls)
        assertNull(pending.batch.value)
        assertTrue(pending.hidden.value.isEmpty())
        // Nothing pending: it only closes.
        commitDeletesThenClose(pending) { calls += "close" }
        assertEquals(listOf("deleteConversations[a, b]", "close", "close"), calls)
    }

    /** A listed row is never the delete in flight (the controller hides that one), so a PENDING one lost its answer. */
    @Test
    fun aListedPendingDeleteIsNotConfirmed() {
        assertEquals(
            DeleteLine("Delete not confirmed", DeleteFix.DELETE_AGAIN_SAME),
            shownDeleteLine(intent(MetadataStatus.PENDING), "Kitana", inFlight = false)
        )
        assertNull(shownDeleteLine(intent(MetadataStatus.PENDING), "Kitana", inFlight = true))
        assertEquals(
            deleteLine(intent(MetadataStatus.BUSY), "Kitana"),
            shownDeleteLine(intent(MetadataStatus.BUSY), "Kitana", inFlight = false)
        )
    }

    /** A button is only shown when it would act: the same id only while the controller may resend it. */
    @Test
    fun fixButtonsOnlyWhereTheyAct() {
        fun shown(status: MetadataStatus, listed: Boolean) =
            intent(status).let { deleteFixShown(deleteLine(it, "Kitana")!!, it, listed) }
        assertEquals(DeleteFix.DELETE_AGAIN_SAME, shown(MetadataStatus.UNKNOWN, listed = false))
        assertEquals(DeleteFix.DELETE_AGAIN_SAME, shown(MetadataStatus.BUSY, listed = true))
        // An expired request id is never resent by the controller.
        assertNull(shown(MetadataStatus.EXPIRED, listed = true))
        assertNull(shown(MetadataStatus.REFUSED, listed = true))
        // A fresh delete needs the refreshed row.
        assertEquals(DeleteFix.DELETE_AGAIN_FRESH, shown(MetadataStatus.STALE_SNAPSHOT, listed = true))
        assertNull(shown(MetadataStatus.STALE_SNAPSHOT, listed = false))
    }

    @Test
    fun orphanIntentsAreTheOnesWithoutALoadedRow() {
        val listed = setOf(conversation(1))
        val intents = listOf(
            intent(MetadataStatus.UNKNOWN, n = 1),
            intent(MetadataStatus.UNKNOWN, n = 2),
            intent(MetadataStatus.PENDING, n = 3),
            intent(MetadataStatus.ACCEPTED, delete = false, n = 4),
            intent(MetadataStatus.PENDING, delete = false, n = 1, request = 5)
        )
        val idle = orphanIntents(intents, listed, maybeInFlight = false)
        assertEquals(listOf(conversation(2), conversation(3)), idle.deletes.map { it.conversationId.value })
        assertEquals(listOf(conversation(4)), idle.edits.map { it.conversationId.value })
        // While something may be in flight, a PENDING delete without a row is that delete: it stays hidden.
        val busy = orphanIntents(intents, listed, maybeInFlight = true)
        assertEquals(listOf(conversation(2)), busy.deletes.map { it.conversationId.value })
        assertFalse(idle.toString().contains("conversation"))
    }

    @Test
    fun failedDeletesCountOnlyFailures() {
        val intents = MetadataStatus.entries.map { intent(it) } +
            intent(MetadataStatus.UNKNOWN, delete = false)
        assertEquals(7, failedDeleteCount(intents))
    }

    @Test
    fun deleteTargetsAreTheSelectedVisibleDeletableRows() {
        val visible = listOf(item(1, 1), item(2, 2, block = DeleteBlock.TURN_RUNNING), item(3, 3))
        val chosen = setOf(conversation(1), conversation(2), conversation(9))
        assertEquals(listOf(conversation(1)), deleteTargets(chosen, visible).map { it.id })
        assertEquals(listOf(conversation(1), conversation(3)), selectAll(visible).toList())
    }

    @Test
    fun listFilterMapsTheBookmarkFilter() {
        assertNull(ListFilter.ALL.bookmarked)
        assertEquals(true, ListFilter.BOOKMARKED.bookmarked)
        assertEquals(false, ListFilter.NOT_BOOKMARKED.bookmarked)
        assertNull(ListFilter.ON_THIS_PHONE.bookmarked)
        assertEquals(ListFilter.ALL, ListFilter.of(null))
        assertEquals(ListFilter.BOOKMARKED, ListFilter.of(true))
        assertEquals(ListFilter.NOT_BOOKMARKED, ListFilter.of(false))
    }

    @Test
    fun unavailableCountLine() {
        assertNull(unavailableText(0))
        assertEquals("1 conversation views are pending or unavailable.", unavailableText(1))
        assertEquals("2 conversation views are pending or unavailable.", unavailableText(2))
    }

    @Test
    fun intentGroupsVisibleWhenConnectingOrUnavailableOrOnPhoneCopies() {
        assertTrue(intentGroupsVisible(true, RelayPhase.CONNECTING))
        assertTrue(intentGroupsVisible(true, RelayPhase.UNAVAILABLE))
        assertTrue(intentGroupsVisible(true, RelayPhase.READY))
        assertTrue(intentGroupsVisible(true, RelayPhase.SELECTED))
        assertFalse(intentGroupsVisible(true, RelayPhase.STOPPED))
        assertFalse(intentGroupsVisible(true, RelayPhase.REVIEW_REQUIRED))
        assertFalse(intentGroupsVisible(false, RelayPhase.READY))
    }

    /** Today's rename status wording, moved under each row, word for word. */
    @Test
    fun editStatusWordingIsKept() {
        assertEquals("Edit unconfirmed; it may have applied.", editStatusText(MetadataStatus.PENDING))
        assertEquals("Edit unconfirmed; it may have applied.", editStatusText(MetadataStatus.UNKNOWN))
        assertEquals("Stale revision. Refresh; no automatic rebase.", editStatusText(MetadataStatus.STALE_SNAPSHOT))
        assertEquals("Hermes refused this edit.", editStatusText(MetadataStatus.REFUSED))
        for (status in MetadataStatus.entries) assertTrue(status.name, editStatusText(status).isNotBlank())
    }

    @Test
    fun copyChanges() {
        assertEquals(
            "This phone already uses saved conversations with 16 profiles.",
            relayReasonText(RelayReason.TOO_MANY_ENROLLMENTS)
        )
        val full = relayNoticeText(RelayNotice.STORAGE_FULL_PENDING_ITEMS)
        assertTrue(full, full.contains("messages") && full.contains("deletes") && full.contains("stop tracking"))
    }

    /** "Delete again" goes through the Undo window like every delete: only the window's end sends it. */
    @Test
    fun deleteAgainIsSentOnlyWhenItsUndoWindowEnds() {
        var now = 0L
        val pending = PendingDeletes { now }
        val fresh = ArrayList<String>()
        val same = ArrayList<String>()
        val send = { fix: DeleteFix -> deleteAgainSend(fix, "request-1", { fresh += it }, { same += it }) }
        pending.start(listOf(conversation(1)), listOf("Title 1"), 5_000L, send(DeleteFix.DELETE_AGAIN_FRESH))
        assertEquals(setOf(conversation(1)), pending.hidden.value)
        now = 4_999L
        pending.tick()
        assertTrue(fresh.isEmpty())
        pending.undo()
        now = 10_000L
        pending.tick()
        assertTrue(fresh.isEmpty() && same.isEmpty())
        pending.start(listOf(conversation(1)), listOf("Title 1"), 5_000L, send(DeleteFix.DELETE_AGAIN_FRESH))
        now = 15_000L
        pending.tick()
        assertEquals(listOf(conversation(1)), fresh)
        pending.start(listOf(conversation(2)), listOf("Title 2"), 5_000L, send(DeleteFix.DELETE_AGAIN_SAME))
        now = 20_000L
        pending.tick()
        assertEquals(listOf("request-1"), same)
        assertEquals(listOf(conversation(1)), fresh)
    }

    /** Retention and the cache review show only where the old Relay page showed them. */
    @Test
    fun phoneCopiesControlsShowOnlyWhileRelayIsOnAndNotStoppedOrInReview() {
        assertTrue(phoneCopiesControlsShown(true, RelayPhase.READY))
        assertTrue(phoneCopiesControlsShown(true, RelayPhase.SELECTED))
        assertTrue(phoneCopiesControlsShown(true, RelayPhase.CONNECTING))
        assertFalse(phoneCopiesControlsShown(true, RelayPhase.STOPPED))
        assertFalse(phoneCopiesControlsShown(true, RelayPhase.REVIEW_REQUIRED))
        assertFalse(phoneCopiesControlsShown(false, RelayPhase.READY))
        assertFalse(phoneCopiesControlsShown(false, RelayPhase.OFF))
    }
}
