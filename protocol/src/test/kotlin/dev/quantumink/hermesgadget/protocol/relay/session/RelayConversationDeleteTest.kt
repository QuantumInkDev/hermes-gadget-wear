package dev.quantumink.hermesgadget.protocol.relay.session

import dev.quantumink.hermesgadget.protocol.relay.ConversationId
import dev.quantumink.hermesgadget.protocol.relay.ConversationSummary
import dev.quantumink.hermesgadget.protocol.relay.Deleted
import dev.quantumink.hermesgadget.protocol.relay.RequestId
import dev.quantumink.hermesgadget.protocol.relay.state.IdAge
import dev.quantumink.hermesgadget.protocol.relay.state.RequestIds
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Canonical conversation delete: a durable intent, written before it is sent, one at a time, never resent by itself. */
class RelayConversationDeleteTest {
    private val methods =
        Dto.ALL_METHODS + "relay.conversation.update" + "relay.conversation.delete"
    private val delete = "relay.conversation.delete"

    /** A second profile on this phone (another endpoint). */
    private val other = EnrollmentIdentity("wss://other.example.invalid/gadget", "phone:hg-8899aabbccddeeff")

    private fun ready(
        store: MemoryStore = MemoryStore(),
        retained: RetainedHistory? = null
    ): ControllerFixture =
        ControllerFixture(store = store, retainedHistory = retained).also {
            it.enable()
            it.connect(Dto.info(methods = methods))
        }

    private fun id(n: Int): ConversationId =
        ConversationId.of("00000000-0000-4000-8000-%012d".format(n))!!

    private fun row(n: Int, revision: Long = 3, title: String = "Row $n") =
        ConversationSummary(id(n), title, revision, false, Dto.SERVER_TIME, true)

    private fun ids(f: ControllerFixture) = f.ui.conversations.map { it.id }

    private fun target(call: ScriptedTransport.Sent) =
        call.params["conversation_id"]!!.jsonPrimitive.content

    private fun requestOf(call: ScriptedTransport.Sent) =
        call.params["request_id"]!!.jsonPrimitive.content

    private fun accept(f: ControllerFixture): ScriptedTransport.Sent =
        f.answer(delete, Deleted.toWire())

    /** A store holding [count] rename intents for other conversations (ids 101 and up). */
    private fun withRenames(count: Int): MemoryStore {
        val identity = ControllerFixture().identity
        val record = Seeds.record(identity)
        val owner = HistoryNamespace.from(record)!!
        val renames = (1..count).map {
            MetadataIntent(
                owner,
                id(100 + it),
                RequestId.of("01a14d67-a300-7000-8000-%012d".format(it))!!,
                1,
                "Renamed $it",
                null,
                Dto.SERVER_TIME,
                MetadataStatus.ACCEPTED
            )
        }
        val store = MemoryStore()
        assertTrue(
            store.commit(Seeds.empty(ControllerSection(listOf(record), renames)), 0) is
                StoreCommit.Committed
        )
        return store
    }

    /** Retained history whose removals can be held (they fail) and are recorded once they succeed. */
    private class Removals : RetainedHistory {
        var hold = false
        val evicted = ArrayList<String?>()
        override fun read(namespace: HistoryNamespace) = RetainedSnapshot(0)
        override fun capture(page: HistoryCapture) = RetainedSnapshot(0)
        override fun evict(namespace: HistoryNamespace, conversationId: String?) {
            if (hold) throw HistoryFailure(HistoryProblem.STORAGE)
            evicted.add(conversationId)
        }
        override fun absent(namespace: HistoryNamespace, conversationId: String?) = true
        override fun review(namespace: HistoryNamespace, conversationId: String?) =
            error("no review")
        override fun reviewRetention(namespace: HistoryNamespace, days: Int) = error("no review")
        override fun erase(review: HistoryEraseReview, namespace: HistoryNamespace) =
            error("no erase")
        override fun retention(namespace: HistoryNamespace, days: Int) = error("no retention")
    }

    @Test fun deleteSendsCanonicalDeleteWithRowRevisionAndFreshRequestId() {
        val f = ready()
        f.listAnd(row(1, revision = 7), row(2))
        assertEquals(DeleteBlock.NONE, f.ui.conversations.first().deleteBlock)
        f.log.clear()
        f.controller.deleteConversations(listOf(id(1).value))
        f.run()
        val call = f.transport.next(delete)
        assertEquals(id(1).value, target(call))
        assertEquals("canonical", call.params["scope"]!!.jsonPrimitive.content)
        assertEquals("7", call.params["expected_revision"]!!.jsonPrimitive.content)
        // Written down before it is sent.
        assertTrue(f.log.indexOf("commit") in 0 until f.log.indexOf("send:$delete"))
        val stored = f.store.reread().section.intents.single()
        assertTrue(stored.delete)
        assertNull(stored.title)
        assertNull(stored.bookmarked)
        assertEquals(7L, stored.expectedRevision)
        assertEquals(MetadataStatus.PENDING, stored.status)
        assertEquals(stored.requestId.value, requestOf(call))
        assertEquals(IdAge.FRESH, RequestIds.checkNew(stored.requestId, Dto.SERVER_TIME))
        // Hidden while it is in flight; the other row stays.
        assertEquals(listOf(id(2).value), ids(f))
        accept(f)
        f.controller.deleteConversations(listOf(id(2).value))
        f.run()
        val second = f.transport.next(delete)
        assertEquals(id(2).value, target(second))
        assertNotEquals(requestOf(call), requestOf(second))
        assertEquals("MetadataIntent(PENDING, delete, redacted)", f.ui.metadataIntents.single().toString())
    }

    @Test fun acceptedDeleteRemovesRowClearsIntentAndOwesDeletedEviction() {
        val removals = Removals().also { it.hold = true }
        val f = ready(retained = removals)
        f.listAnd(row(1), row(2))
        val owner = HistoryNamespace.from(f.store.reread().section.enrollments.single())!!
        f.controller.deleteConversations(listOf(id(1).value))
        f.run()
        accept(f)
        val section = f.store.reread().section
        assertTrue(section.intents.isEmpty())
        assertEquals(
            listOf(HistoryEviction(owner, id(1).value, EvictionKind.DELETED)),
            section.removals
        )
        assertEquals(listOf(id(2).value), ids(f))
        assertTrue(f.ui.metadataIntents.isEmpty())
        // A refresh cannot bring it back while its removal is owed.
        f.listAnd(row(1), row(2))
        assertEquals(listOf(id(2).value), ids(f))
        removals.hold = false
        f.controller.retryStorage()
        f.run()
        assertEquals(listOf<String?>(id(1).value), removals.evicted)
        assertTrue(f.store.reread().section.removals.isEmpty())
        assertEquals(1, f.frames(delete).size)
    }

    @Test fun batchSendsOneAtATimeInOrder() {
        val f = ready()
        f.listAnd(row(1), row(2), row(3), row(4))
        f.controller.deleteConversations(listOf(id(3).value, id(1).value, id(2).value))
        f.run()
        assertEquals(listOf(id(4).value), ids(f))
        val sent = ArrayList<String>()
        repeat(3) {
            assertEquals(1, f.transport.open(delete).size)
            assertEquals(sent.size + 1, f.frames(delete).size)
            sent.add(target(accept(f)))
        }
        assertEquals(listOf(id(3).value, id(1).value, id(2).value), sent)
        assertTrue(f.transport.open(delete).isEmpty())
        assertTrue(f.store.reread().section.intents.isEmpty())
        assertEquals(listOf(id(4).value), ids(f))
    }

    @Test fun batchBeyondFreeIntentSlotsQueuesAndSendsAsSlotsFree() {
        val store = withRenames(14)
        val f = ready(store)
        f.listAnd(row(1), row(2), row(3), row(4), row(5))
        var most = 0
        store.afterCommit = {
            most = maxOf(most, store.lastDocument!!.section.intents.count { it.delete })
        }
        f.controller.deleteConversations((1..5).map { id(it).value })
        f.run()
        // The first answer holds its slot (busy), so the 16th slot is the only one left for the rest.
        f.answerError(delete, "busy")
        repeat(4) { accept(f) }
        assertTrue(f.transport.open(delete).isEmpty())
        assertEquals((1..5).map { id(it).value }, f.frames(delete).map(::target))
        assertEquals(2, most)
        val left = f.store.reread().section.intents
        assertEquals(14, left.count { !it.delete })
        assertEquals(id(1), left.single { it.delete }.conversationId)
        assertEquals(MetadataStatus.BUSY, left.single { it.delete }.status)
        assertEquals(listOf(id(1).value), ids(f))
    }

    @Test fun queueWithAllSlotsHeldByRenamesRestoresRowsAndNotifies() {
        val f = ready(withRenames(16))
        f.listAnd(row(1), row(2))
        assertEquals(DeleteBlock.NONE, f.ui.conversations.first().deleteBlock)
        f.controller.deleteConversations(listOf(id(1).value, id(2).value))
        f.run()
        assertTrue(f.frames(delete).isEmpty())
        assertEquals(listOf(id(1).value, id(2).value), ids(f))
        assertEquals(RelayNotice.STORAGE_FULL_PENDING_ITEMS, f.ui.notice)
        assertEquals(16, f.store.reread().section.intents.count { !it.delete })
        assertTrue(f.ui.conversations.all { it.deleteBlock == DeleteBlock.NONE })
    }

    @Test fun queueNeverWaitsOnAFailedDeleteThatHoldsTheLastSlot() {
        val f = ready(withRenames(15))
        f.listAnd(row(1), row(2), row(3))
        f.controller.deleteConversations(listOf(id(1).value, id(2).value, id(3).value))
        f.run()
        f.answerError(delete, "busy")
        // Nothing in flight can free the slot the busy delete holds: the rest come back instead of waiting hidden.
        assertEquals(1, f.frames(delete).size)
        assertEquals(listOf(id(1).value, id(2).value, id(3).value), ids(f))
        assertEquals(RelayNotice.STORAGE_FULL_PENDING_ITEMS, f.ui.notice)
        f.advanceTime(60_000)
        assertEquals(1, f.frames(delete).size)
    }

    @Test fun queuedDeletesAreNotPersisted() {
        val f = ready()
        f.listAnd(row(1), row(2), row(3))
        f.controller.deleteConversations(listOf(id(1).value, id(2).value, id(3).value))
        f.run()
        assertTrue(ids(f).isEmpty())
        assertEquals(listOf(id(1)), f.store.reread().section.intents.map { it.conversationId })
        // The process dies here; a new one reads the store.
        val restarted = ready(f.store)
        restarted.listAnd(row(1), row(2), row(3))
        assertEquals(listOf(id(1).value, id(2).value, id(3).value), ids(restarted))
        val intents = restarted.store.reread().section.intents
        assertEquals(listOf(id(1)), intents.map { it.conversationId })
        // The one that was written may have been sent: it is never sent again by itself, and never hidden.
        assertEquals(MetadataStatus.PENDING, restarted.ui.metadataIntents.single().status)
        assertEquals(DeleteBlock.UNAVAILABLE, restarted.ui.conversations.first().deleteBlock)
        assertEquals(DeleteBlock.NONE, restarted.ui.conversations.last().deleteBlock)
        restarted.advanceTime(60_000)
        assertTrue(restarted.frames(delete).isEmpty())
    }

    @Test fun lostAnswerIsNeverResentAutomatically() {
        val f = ready()
        f.listAnd(row(1), row(2))
        f.controller.deleteConversations(listOf(id(1).value, id(2).value))
        f.run()
        val first = f.transport.next(delete)
        f.disconnect()
        val lost = f.ui.metadataIntents.single()
        assertEquals(MetadataStatus.UNKNOWN, lost.status)
        assertTrue(lost.retryable)
        f.transport.clear()
        f.connect(Dto.info(methods = methods))
        f.listAnd(row(1), row(2))
        // The queued one was never sent: it goes now. The lost one comes back, unconfirmed, and is not resent.
        val queued = f.transport.next(delete)
        assertEquals(id(2).value, target(queued))
        f.transport.reply(queued, Deleted.toWire())
        f.run()
        f.advanceTime(60_000)
        assertEquals(1, f.frames(delete).size)
        assertEquals(listOf(id(1).value), ids(f))
        assertEquals(MetadataStatus.UNKNOWN, f.ui.metadataIntents.single().status)
        f.controller.retryMetadata(lost.requestId.value)
        f.run()
        val again = f.transport.next(delete)
        assertEquals(first.params, again.params)
        assertEquals(requestOf(first), requestOf(again))
        assertTrue(ids(f).isEmpty())
        f.transport.reply(again, Deleted.toWire())
        f.run()
        assertTrue(f.store.reread().section.intents.isEmpty())
    }

    @Test fun aDroppedAnswerNeverLeavesTheRowHiddenOrTheQueueStuck() {
        val f = ready()
        f.listAnd(row(1), row(2))
        f.controller.deleteConversations(listOf(id(1).value, id(2).value))
        f.run()
        val first = f.transport.next(delete)
        // relay.info is read again on the same socket with a changed grant: answers asked before no longer apply.
        f.ready(Dto.info(methods = methods, grant = 3))
        f.listAnd(row(1), row(2))
        val second = f.transport.open(delete).last()
        assertEquals(id(2).value, target(second))
        assertEquals(listOf(id(1).value), ids(f))
        val unconfirmed = f.ui.metadataIntents.single { it.conversationId == id(1) }
        assertEquals(MetadataStatus.PENDING, unconfirmed.status)
        assertTrue(unconfirmed.retryable)
        // Its late answer is ignored and it is never sent again by itself.
        f.transport.reply(first, Deleted.toWire())
        f.run()
        f.transport.reply(second, Deleted.toWire())
        f.run()
        f.advanceTime(60_000)
        assertEquals(2, f.frames(delete).size)
        assertEquals(listOf(id(1).value), ids(f))
        assertEquals(MetadataStatus.PENDING, f.ui.metadataIntents.single().status)
    }

    @Test fun conflictRowStillListedIsStaleAndDeleteAgainUsesFreshRevisionAndNewId() {
        val f = ready()
        f.listAnd(row(1, revision = 3))
        f.controller.deleteConversations(listOf(id(1).value))
        f.run()
        val first = f.transport.next(delete)
        f.transport.fail(first, "conflict")
        f.run()
        assertEquals(MetadataStatus.STALE_SNAPSHOT, f.ui.metadataIntents.single().status)
        assertFalse(f.ui.metadataIntents.single().retryable)
        // The list is read again; the row changed on another device and is still there.
        f.listAnd(row(1, revision = 5, title = "Changed elsewhere"))
        val shown = f.ui.conversations.single()
        assertEquals(5L, shown.revision)
        assertEquals(DeleteBlock.UNAVAILABLE, shown.deleteBlock)
        assertEquals(MetadataStatus.STALE_SNAPSHOT, f.ui.metadataIntents.single().status)
        f.controller.retryMetadata(f.ui.metadataIntents.single().requestId.value)
        f.run()
        assertEquals(1, f.frames(delete).size)
        f.controller.deleteAgain(id(1).value)
        f.run()
        val again = f.transport.next(delete)
        assertEquals("5", again.params["expected_revision"]!!.jsonPrimitive.content)
        assertNotEquals(requestOf(first), requestOf(again))
        val stored = f.store.reread().section.intents.single()
        assertTrue(stored.delete)
        assertEquals(5L, stored.expectedRevision)
        assertEquals(requestOf(again), stored.requestId.value)
        assertTrue(ids(f).isEmpty())
    }

    @Test fun conflictRowGoneFromRefreshedListClearsIntent() {
        val f = ready()
        f.listAnd(row(1), row(2))
        f.controller.deleteConversations(listOf(id(1).value))
        f.run()
        f.answerError(delete, "not_found")
        assertEquals(MetadataStatus.STALE_SNAPSHOT, f.ui.metadataIntents.single().status)
        // Deleted elsewhere: the refreshed list no longer has it, so the intent just clears.
        f.listAnd(row(2))
        assertTrue(f.store.reread().section.intents.isEmpty())
        assertTrue(f.ui.metadataIntents.isEmpty())
        assertEquals(listOf(id(2).value), ids(f))
        assertEquals(RelayNotice.NONE, f.ui.notice)
    }

    @Test fun busyRefusalIsBusyAndRetryable() {
        val f = ready()
        f.listAnd(row(1))
        f.controller.deleteConversations(listOf(id(1).value))
        f.run()
        val first = f.transport.next(delete)
        f.transport.fail(first, "busy")
        f.run()
        val intent = f.ui.metadataIntents.single()
        assertEquals(MetadataStatus.BUSY, intent.status)
        assertTrue(intent.retryable)
        assertEquals(listOf(id(1).value), ids(f))
        assertEquals(DeleteBlock.UNAVAILABLE, f.ui.conversations.single().deleteBlock)
        assertNotEquals(RelayNotice.BUSY_TRY_AGAIN, f.ui.notice)
        f.advanceTime(60_000)
        assertEquals(1, f.frames(delete).size)
        f.controller.retryMetadata(intent.requestId.value)
        f.run()
        assertEquals(first.params, f.transport.next(delete).params)
        assertTrue(ids(f).isEmpty())
    }

    @Test fun permissionDeniedIsRefused() {
        val f = ready()
        f.listAnd(row(1), row(2))
        val written = ArrayList<MetadataStatus>()
        f.store.afterCommit = {
            f.store.lastDocument!!.section.intents.filter { it.delete }.forEach {
                written.add(it.status)
            }
        }
        f.controller.deleteConversations(listOf(id(1).value, id(2).value))
        f.run()
        f.answerError(delete, "permission_denied")
        assertTrue(written.toString(), MetadataStatus.REFUSED in written)
        assertEquals(RelayPhase.STOPPED, f.ui.phase)
        assertEquals(RelayNotice.PERMISSION_DENIED, f.ui.notice)
        f.advanceTime(60_000)
        assertEquals(listOf(id(1).value), f.frames(delete).map(::target))
    }

    @Test fun refreshWhileDeleteInFlightDoesNotResurrectRow() {
        val f = ready()
        f.listAnd(row(1), row(2), row(3))
        f.controller.deleteConversations(listOf(id(1).value, id(2).value))
        f.run()
        f.controller.refreshConversations()
        f.run()
        f.listAnd(row(1), row(2), row(3))
        assertEquals(listOf(id(3).value), ids(f))
        f.controller.searchOnline("Row", null)
        f.run()
        f.listAnd(row(1), row(2), row(3))
        assertEquals(listOf(id(3).value), ids(f))
        // A list asked before the answer and answered after it is older than the delete: it cannot bring the row back.
        f.controller.refreshConversations()
        f.run()
        val old = f.transport.next("relay.conversations.list")
        accept(f)
        f.transport.reply(old, Dto.page(row(1), row(2), row(3)).toWire())
        f.run()
        assertEquals(listOf(id(3).value), ids(f))
        accept(f)
        assertEquals(listOf(id(3).value), ids(f))
        assertTrue(f.store.reread().section.intents.isEmpty())
    }

    @Test fun deletingSelectedConversationLeavesItFirst() {
        val f = ready()
        f.listAnd(Dto.summary())
        f.controller.select(Dto.conversation.value)
        f.run()
        f.attachTo(Dto.binding(1))
        assertEquals(RelayPhase.SELECTED, f.ui.phase)
        assertEquals(DeleteBlock.NONE, f.ui.selected!!.deleteBlock)
        f.controller.deleteConversations(listOf(Dto.conversation.value))
        f.run()
        val sent = f.transport.methods()
        assertTrue(sent.indexOf("relay.conversation.detach") in 0 until sent.indexOf(delete))
        assertEquals(RelayPhase.READY, f.ui.phase)
        assertNull(f.ui.selected)
        assertNull(f.ui.resumable)
        assertNull(f.store.reread().section.enrollments.single().selectedConversationId)
        assertEquals(Dto.conversation.value, target(accept(f)))
        assertTrue(ids(f).isEmpty())
        assertTrue(f.store.reread().section.intents.isEmpty())
    }

    @Test fun hideMidBatchCountsUnsentDeletes() {
        val f = ready()
        f.listAnd(row(1), row(2), row(3))
        assertEquals(0, f.ui.deletesNotSent)
        f.controller.deleteConversations(listOf(id(1).value, id(2).value, id(3).value))
        f.run()
        assertEquals(1, f.transport.open(delete).size)
        f.controller.hide()
        f.run()
        f.connect()
        f.listAnd(row(1), row(2), row(3))
        // One was in flight; the other two were never sent and are back in the list.
        assertEquals(1, f.frames(delete).size)
        assertEquals(2, f.ui.deletesNotSent)
        assertTrue(ids(f).containsAll(listOf(id(2).value, id(3).value)))
        f.controller.acknowledgeDeletesNotSent()
        f.run()
        assertEquals(0, f.ui.deletesNotSent)
    }

    /** What a leaving screen waits for before it closes the connection (Task 9b). */
    @Test fun deleteWorkPendingTracksQueueAndInFlight() {
        val f = ready()
        f.listAnd(row(1), row(2), row(3), row(4))
        assertFalse(f.ui.deleteWorkPending)
        f.controller.deleteConversations(listOf(id(1).value, id(2).value))
        var asked: Boolean? = null
        // Answered after every call posted before it, so it already counts the batch just asked for.
        f.controller.deleteWork { asked = it }
        assertNull(asked)
        f.run()
        assertEquals(true, asked)
        // One delete in flight, one queued.
        assertEquals(1, f.transport.open(delete).size)
        assertTrue(f.ui.deleteWorkPending)
        accept(f)
        // The queue is empty; the last delete is in flight.
        assertEquals(1, f.transport.open(delete).size)
        assertTrue(f.ui.deleteWorkPending)
        accept(f)
        assertFalse(f.ui.deleteWorkPending)
        f.controller.deleteWork { asked = it }
        f.run()
        assertEquals(false, asked)
        // The batch's closing list read; an edit in flight is not delete work.
        f.listAnd(row(3), row(4))
        f.controller.editMetadata(id(3).value, "Renamed", null)
        f.run()
        val rename = f.transport.next("relay.conversation.update")
        assertFalse(f.ui.deleteWorkPending)
        f.transport.timeout(rename)
        f.run()
        // A lost answer ends the flight: nothing more is waited for; the intent stays unconfirmed.
        f.controller.deleteConversations(listOf(id(4).value))
        f.run()
        assertEquals(1, f.transport.open(delete).size)
        assertTrue(f.ui.deleteWorkPending)
        f.disconnect()
        assertFalse(f.ui.deleteWorkPending)
        assertEquals("RelayUiState(CONNECTING, content=redacted)", f.ui.toString())
    }

    /**
     * A delete names no binding: opening or leaving a conversation while it is on the wire never fences it (production
     * refuses every call of the old conversation scope, written or not). The conversation's own calls still are.
     */
    @Test fun openingAConversationDoesNotFenceAnInFlightDelete() {
        val f = ready()
        f.listAnd(row(1), row(2), Dto.summary())
        f.controller.deleteConversations(listOf(id(1).value))
        f.run()
        assertEquals(id(1).value, target(f.transport.open(delete).single()))
        f.controller.select(Dto.conversation.value)
        f.run()
        assertEquals(RelayPhase.ATTACHING, f.ui.phase)
        f.attachTo(Dto.binding(1))
        assertEquals(RelayPhase.SELECTED, f.ui.phase)
        f.controller.leave()
        f.run()
        assertEquals(RelayPhase.READY, f.ui.phase)
        assertTrue(f.transport.fences >= 2)
        assertFalse(delete in f.transport.refusedInFlight + f.transport.fenced)
        assertEquals(1, f.transport.open(delete).size)
        accept(f)
        assertTrue(f.ui.metadataIntents.isEmpty())
        assertTrue(f.store.reread().section.intents.isEmpty())
        assertFalse(id(1).value in ids(f))
        // The same while a conversation is still loading: leaving refuses its attach, never the delete.
        f.listAnd(row(2), Dto.summary())
        f.controller.deleteConversations(listOf(id(2).value))
        f.run()
        f.controller.select(Dto.conversation.value)
        f.run()
        assertEquals(1, f.transport.open("relay.conversation.attach").size)
        f.controller.leave()
        f.run()
        assertTrue("relay.conversation.attach" in f.transport.refusedInFlight)
        assertFalse(delete in f.transport.refusedInFlight + f.transport.fenced)
        assertEquals(id(2).value, target(accept(f)))
        assertTrue(f.ui.metadataIntents.isEmpty())
        assertEquals(listOf(Dto.conversation.value), ids(f))
    }

    /** Stop tracking a failed row withdraws only that intent: a delete of another row stays on the wire. */
    @Test fun stopTrackingOneRowKeepsOtherDeleteInFlight() {
        val f = ready()
        f.listAnd(row(1), row(2))
        f.controller.deleteConversations(listOf(id(1).value))
        f.run()
        f.answerError(delete, "busy")
        f.listAnd(row(1), row(2)) // the batch's closing list read
        val busy = f.ui.metadataIntents.single()
        assertEquals(MetadataStatus.BUSY, busy.status)
        f.controller.deleteConversations(listOf(id(2).value))
        f.run()
        assertEquals(id(2).value, target(f.transport.open(delete).single()))
        f.controller.abandonMetadata(busy.requestId.value)
        f.run()
        assertTrue(f.transport.refusedInFlight.isEmpty())
        accept(f)
        assertTrue(f.ui.metadataIntents.isEmpty())
        assertTrue(f.store.reread().section.intents.isEmpty())
        assertEquals(listOf(id(1).value), ids(f))
        assertEquals(2, f.frames(delete).size)
    }

    /** Stop tracking the edit in flight withdraws that one call: the fence refuses it and its answer is never used. */
    @Test fun stopTrackingTheEditInFlightWithdrawsOnlyThatCall() {
        val f = ready()
        f.listAnd(row(1))
        f.controller.editMetadata(id(1).value, "Renamed", null)
        f.run()
        val rename = f.transport.next("relay.conversation.update")
        assertFalse(f.ui.canEditMetadata)
        f.controller.abandonMetadata(f.ui.metadataIntents.single().requestId.value)
        f.run()
        assertEquals(listOf("relay.conversation.update"), f.transport.refusedInFlight)
        assertTrue(rename.answered)
        assertTrue(f.ui.metadataIntents.isEmpty())
        assertTrue(f.ui.canEditMetadata)
        assertTrue(f.store.reread().section.intents.isEmpty())
    }

    /** Each profile keeps its own "weren't deleted" count: another profile never shows or clears it. */
    @Test fun deletesNotSentSurvivesProfileSwitchAndShowsOnReturn() {
        val f = ready()
        f.listAnd(row(1), row(2), row(3))
        f.controller.deleteConversations((1..3).map { id(it).value })
        f.run()
        f.controller.hide()
        f.run()
        assertEquals(2, f.ui.deletesNotSent)
        f.controller.prepare(other)
        f.run()
        assertEquals(0, f.ui.deletesNotSent)
        f.controller.acknowledgeDeletesNotSent()
        f.run()
        f.controller.prepare(f.identity)
        f.run()
        assertEquals(2, f.ui.deletesNotSent)
        f.connect(Dto.info(methods = methods))
        f.listAnd(row(1), row(2), row(3))
        assertEquals(2, f.ui.deletesNotSent)
        f.controller.acknowledgeDeletesNotSent()
        f.run()
        assertEquals(0, f.ui.deletesNotSent)
        f.controller.prepare(other)
        f.run()
        f.controller.prepare(f.identity)
        f.run()
        assertEquals(0, f.ui.deletesNotSent)
    }

    /** A committed batch the phone could not hand over, or one with no saved-conversation scope, is told, not dropped. */
    @Test fun deletesThatNeverReachedTheQueueAreCountedForTheirProfile() {
        val f = ready()
        f.listAnd(row(1))
        f.controller.noteDeletesNotSent(other.endpointUrl, 2)
        f.run()
        assertEquals(0, f.ui.deletesNotSent)
        f.controller.noteDeletesNotSent(f.identity.endpointUrl, 1)
        f.run()
        assertEquals(1, f.ui.deletesNotSent)
        f.controller.prepare(other)
        f.run()
        assertEquals(2, f.ui.deletesNotSent)
        // This profile has no saved conversations: nothing can be queued, and the user is told.
        f.controller.deleteConversations(listOf(id(1).value, id(1).value, id(2).value))
        f.run()
        assertEquals(4, f.ui.deletesNotSent)
        assertTrue(f.frames(delete).isEmpty())
    }

    @Test fun selectedThatCannotBeReleasedCountsAsNotSent() {
        val f = ready()
        f.listAnd(Dto.summary())
        f.controller.select(Dto.conversation.value)
        f.run()
        f.attachTo(Dto.binding(1))
        assertEquals(RelayPhase.SELECTED, f.ui.phase)
        f.store.allowCommits = 0 // leaving cannot be written, so the selection stays
        f.controller.deleteConversations(listOf(Dto.conversation.value))
        f.run()
        assertTrue(f.frames(delete).isEmpty())
        assertEquals(1, f.ui.deletesNotSent)
    }

    @Test fun newBatchResetsDeletesNotSent() {
        val f = ready()
        f.listAnd(row(1), row(2), row(3))
        f.controller.deleteConversations(listOf(id(1).value, id(2).value))
        f.run()
        f.controller.hide()
        f.run()
        f.connect()
        f.listAnd(row(1), row(2), row(3))
        assertEquals(1, f.ui.deletesNotSent)
        // The delete lost at hide still blocks every row, so a batch that asks for one would count it as not sent;
        // an empty batch is the clean way to see the count start over.
        f.controller.deleteConversations(emptyList())
        f.run()
        assertEquals(0, f.ui.deletesNotSent)
    }

    @Test fun turnInProgressBlocksDelete() {
        val identity = ControllerFixture().identity
        val stored = Seeds.sentTurn(identity, record = Seeds.record(identity))
        val store = MemoryStore()
        assertTrue(store.commit(stored.document, 0) is StoreCommit.Committed)
        val f = ready(store)
        f.listAnd(Dto.summary(), row(2))
        assertEquals(DeleteBlock.TURN_RUNNING, f.ui.conversations.first().deleteBlock)
        assertEquals(DeleteBlock.NONE, f.ui.conversations.last().deleteBlock)
        f.controller.deleteConversations(listOf(Dto.conversation.value))
        f.run()
        assertTrue(f.frames(delete).isEmpty())
        assertEquals(listOf(Dto.conversation.value, id(2).value), ids(f))
        assertTrue(f.store.reread().section.intents.isEmpty())
    }

    @Test fun blockedIdInBatchCountsAsNotSent() {
        val identity = ControllerFixture().identity
        val stored = Seeds.sentTurn(identity, record = Seeds.record(identity))
        val store = MemoryStore()
        assertTrue(store.commit(stored.document, 0) is StoreCommit.Committed)
        val f = ready(store)
        f.listAnd(Dto.summary(), row(2))
        assertEquals(DeleteBlock.TURN_RUNNING, f.ui.conversations.first().deleteBlock)
        f.controller.deleteConversations(listOf(Dto.conversation.value, id(2).value))
        f.run()
        assertEquals(1, f.frames(delete).size)
        assertEquals(1, f.ui.deletesNotSent)
    }

    @Test fun duplicateRequestIsNotCountedAsNotSent() {
        val f = ready()
        f.listAnd(row(1), row(2))
        f.controller.deleteConversations(listOf(id(1).value, id(1).value))
        f.run()
        assertEquals(1, f.frames(delete).size)
        assertEquals(0, f.ui.deletesNotSent)
        f.controller.deleteConversations(listOf(id(1).value)) // already has an intent
        f.run()
        assertEquals(0, f.ui.deletesNotSent)
    }

    @Test fun revisionBelowOneBlocksDelete() {
        val identity = ControllerFixture().identity
        val store = MemoryStore()
        assertTrue(
            store.commit(
                Seeds.empty(ControllerSection(listOf(Seeds.record(identity, selected = true)))),
                0
            ) is StoreCommit.Committed
        )
        val f = ready(store)
        f.listAnd()
        // The stored selection is not listed: its revision is unknown until a refresh shows it.
        val resumable = f.ui.resumable!!
        assertEquals(0L, resumable.revision)
        assertEquals(DeleteBlock.REFRESH_FIRST, resumable.deleteBlock)
        f.controller.deleteConversations(listOf(resumable.id))
        f.run()
        assertTrue(f.frames(delete).isEmpty())
        assertTrue(f.frames("relay.conversation.detach").isEmpty())
        assertEquals(Dto.conversation, f.store.reread().section.enrollments.single().selectedConversationId)
    }

    @Test fun deleteIsUnavailableWithoutTheMethodOrWhileAnIntentExists() {
        val f = ControllerFixture().also {
            it.enable()
            it.connect(Dto.info(methods = Dto.ALL_METHODS + "relay.conversation.update"))
        }
        f.listAnd(row(1))
        assertEquals(DeleteBlock.UNAVAILABLE, f.ui.conversations.single().deleteBlock)
        f.controller.deleteConversations(listOf(id(1).value))
        f.run()
        assertTrue(f.frames(delete).isEmpty())
        val g = ready()
        g.listAnd(row(1))
        g.controller.editMetadata(id(1).value, "Renamed", null)
        g.run()
        assertEquals(DeleteBlock.UNAVAILABLE, g.ui.conversations.single().deleteBlock)
        g.controller.deleteConversations(listOf(id(1).value))
        g.run()
        assertTrue(g.frames(delete).isEmpty())
        assertFalse(g.store.reread().section.intents.single().delete)
    }

    @Test fun codecRoundTripsDeleteFlagAndDecodesFormat4AsEdit() {
        val record = Seeds.record(ControllerFixture().identity)
        val owner = HistoryNamespace.from(record)!!
        fun intent(delete: Boolean) = MetadataIntent(
            owner,
            Dto.conversation,
            RequestId.of("01a14d67-a300-7000-8000-000000000001")!!,
            2,
            if (delete) null else "Kept name",
            null,
            Dto.SERVER_TIME,
            MetadataStatus.PENDING,
            delete = delete
        )
        fun bytes(section: ControllerSection) =
            (SnapshotCodec.encode(Seeds.empty(section)) as EncodeResult.Encoded).bytes
        fun section(bytes: ByteArray) =
            (SnapshotCodec.decode(bytes) as DecodeResult.Decoded).document.section
        assertEquals(5, SnapshotCodec.FORMAT_VERSION)
        val deleting = ControllerSection(listOf(record), listOf(intent(true)))
        val encoded = bytes(deleting)
        assertEquals(5, encoded[5].toInt())
        assertEquals(deleting, section(encoded))
        assertTrue(section(encoded).intents.single().delete)
        // The delete byte follows the core byte: before the eviction count, the emergency flag, one selection flag, the trailer.
        val at = encoded.size - 4 - 1 - 1 - 2 - 1
        assertEquals(1, encoded[at].toInt())
        val edit = ControllerSection(listOf(record), listOf(intent(false)))
        val current = bytes(edit)
        assertEquals(0, current[current.size - 9].toInt())
        val format4 = (
            current.copyOfRange(0, current.size - 9) +
                current.copyOfRange(current.size - 8, current.size)
            ).also { it[5] = 4 }
        val older = section(format4)
        assertEquals(edit, older)
        assertFalse(older.intents.single().delete)
        // A flag that is not a bool, or a delete that carries a title, fails closed.
        val bad = encoded.copyOf().also { it[at] = 2 }
        assertTrue(SnapshotCodec.decode(bad) is DecodeResult.Rejected)
        val titled = current.copyOf().also { it[current.size - 9] = 1 }
        assertTrue(SnapshotCodec.decode(titled) is DecodeResult.Rejected)
        var refused = false
        try {
            intent(true).copy(title = "Never")
        } catch (_: IllegalArgumentException) {
            refused = true
        }
        assertTrue(refused)
        assertEquals("MetadataIntent(PENDING, delete, redacted)", intent(true).toString())
        assertEquals("MetadataIntent(PENDING, redacted)", intent(false).toString())
    }
}
