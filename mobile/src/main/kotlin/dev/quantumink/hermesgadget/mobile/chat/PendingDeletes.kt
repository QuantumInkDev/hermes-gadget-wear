package dev.quantumink.hermesgadget.mobile.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private const val MIN_UNDO_WINDOW_MS = 5_000L

/** The Undo window lasts at least 5 seconds, longer when accessibility settings recommend it. */
internal fun undoWindowMs(recommendedMs: Int): Long = maxOf(MIN_UNDO_WINDOW_MS, recommendedMs.toLong())

internal fun deletedText(titles: List<String?>): String =
    if (titles.size == 1) "Deleted '${titles[0] ?: "Untitled"}'" else "Deleted ${titles.size}"

/**
 * Memory-only holder for the delete Undo window. Deletes are permanent on the server, so ids are
 * hidden here first and only sent when the window ends. Committed ids leave [hidden] so the
 * controller's list filter owns them and a failed delete can show its error. Nothing is persisted.
 */
internal class PendingDeletes(private val clock: () -> Long) {
    data class Batch(val ids: List<String>, val titles: List<String?>, val deadlineMs: Long) {
        override fun toString(): String = "Batch(${ids.size}, redacted)"
    }

    private class Active(val batch: Batch, val send: (List<String>) -> Unit)

    private val lock = Any()
    private var active: Active? = null

    private val _batch = MutableStateFlow<Batch?>(null)
    val batch: StateFlow<Batch?> = _batch

    private val _hidden = MutableStateFlow<Set<String>>(emptySet())
    val hidden: StateFlow<Set<String>> = _hidden

    fun start(ids: List<String>, titles: List<String?>, windowMs: Long, send: (List<String>) -> Unit) {
        val previous: Active?
        synchronized(lock) {
            previous = finish(commit = true)
            val batch = Batch(ids.toList(), titles.toList(), clock() + windowMs)
            active = Active(batch, send)
            _batch.value = batch
            publishHidden()
        }
        previous?.let { it.send(it.batch.ids) }
    }

    fun undo() {
        synchronized(lock) { finish(commit = false) }
    }

    fun commitNow() {
        val done = synchronized(lock) { finish(commit = true) }
        done?.let { it.send(it.batch.ids) }
    }

    fun tick() {
        val done = synchronized(lock) {
            val current = active
            if (current != null && clock() >= current.batch.deadlineMs) finish(commit = true) else null
        }
        done?.let { it.send(it.batch.ids) }
    }

    /** Must be called with [lock] held. Returns the batch to send, if committing. */
    private fun finish(commit: Boolean): Active? {
        val current = active ?: return null
        active = null
        _batch.value = null
        publishHidden()
        return if (commit) current else null
    }

    private fun publishHidden() {
        _hidden.value = active?.batch?.ids?.toSet() ?: emptySet()
    }
}
