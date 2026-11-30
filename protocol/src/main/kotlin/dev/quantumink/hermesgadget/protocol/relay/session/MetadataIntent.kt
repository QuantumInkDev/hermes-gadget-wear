package dev.quantumink.hermesgadget.protocol.relay.session

import dev.quantumink.hermesgadget.protocol.relay.ConversationId
import dev.quantumink.hermesgadget.protocol.relay.ConversationUpdate
import dev.quantumink.hermesgadget.protocol.relay.Deleted
import dev.quantumink.hermesgadget.protocol.relay.RelayCall
import dev.quantumink.hermesgadget.protocol.relay.RelayCalls
import dev.quantumink.hermesgadget.protocol.relay.RequestId

enum class MetadataStatus {
    PENDING,
    UNKNOWN,
    TRANSIENT,
    ACCEPTED,
    SUPERSEDED,
    RETIRED,
    STALE_SNAPSHOT,
    UNAVAILABLE,
    EXPIRED,
    REFUSED,

    /** A delete refused because a turn still runs in that conversation (on any device). Retried only by the user. */
    BUSY
}

/** Immutable operation body; a refreshed public revision never rebases it. Stored only in RelayDocument. */
data class MetadataIntent(
    val namespace: HistoryNamespace,
    val conversationId: ConversationId,
    val requestId: RequestId,
    val expectedRevision: Long,
    val title: String?,
    val bookmarked: Boolean?,
    val preparedAtMs: Long,
    val status: MetadataStatus = MetadataStatus.PENDING,
    val coreCommitted: Boolean? = null,
    /** A canonical delete (`relay.conversation.delete`): it has no title, no bookmark and no core result. */
    val delete: Boolean = false
) {
    init {
        require(preparedAtMs >= 0)
        if (delete) {
            require(title == null && bookmarked == null && coreCommitted == null)
            RelayCalls.delete(conversationId, requestId, expectedRevision)
        } else {
            RelayCalls.update(conversationId, requestId, expectedRevision, title, bookmarked)
        }
    }
    fun call(): RelayCall<ConversationUpdate> {
        check(!delete) { "A delete has no update call." }
        return RelayCalls.update(conversationId, requestId, expectedRevision, title, bookmarked)
    }
    fun deleteCall(): RelayCall<Deleted> {
        check(delete) { "An edit has no delete call." }
        return RelayCalls.delete(conversationId, requestId, expectedRevision)
    }
    val retryable: Boolean get() = status in RETRYABLE
    override fun toString(): String =
        "MetadataIntent($status${if (delete) ", delete" else ""}, redacted)"

    private companion object {
        /** The SAME id may be sent again, deliberately: the server's request journal answers it safely. */
        val RETRYABLE = setOf(
            MetadataStatus.PENDING,
            MetadataStatus.UNKNOWN,
            MetadataStatus.TRANSIENT,
            MetadataStatus.BUSY
        )
    }
}

/** Persist before cache/ledger deletion, clear only after BOTH removals are confirmed. */
enum class EvictionKind { CACHE_ONLY, REVOKED, DELETED }
data class HistoryEviction(
    val namespace: HistoryNamespace,
    val conversationId: String?,
    val kind: EvictionKind = EvictionKind.REVOKED
) {
    override fun toString(): String = "HistoryEviction(redacted)"
}
