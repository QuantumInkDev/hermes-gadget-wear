package dev.quantumink.hermesgadget.mobile.chat

import dev.quantumink.hermesgadget.protocol.Conversation
import dev.quantumink.hermesgadget.protocol.ConversationState
import dev.quantumink.hermesgadget.protocol.Message
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Drives a real stock [Conversation] the way the server does, so tests see the states the phone sees: a new turn keeps
 * the old reply on screen (marked `replyCarriedOver`) until its own content arrives.
 */
internal class StockScript {
    private val conversation = Conversation().also { it.setPaired(true) }
    private var now = 0L
    private var turns = 0

    val state: ConversationState get() = conversation.state.copy(busy = conversation.busy)

    /** You type [text]; the turn starts. Returns the state while it works on the answer. */
    fun send(text: String): ConversationState {
        conversation.sendText(text, ++now)
        receive("turn.start")
        return state
    }

    /** The server starts a turn the phone did not (a scheduled task, another device). */
    fun serverTurn(): ConversationState {
        receive("turn.start")
        return state
    }

    /** The server echoes your words, answers with [reply] and ends the turn. */
    fun answer(transcript: String, reply: String): ConversationState {
        receive("transcript", transcript)
        receive("reply", reply)
        receive("turn.end")
        return state
    }

    /** The turn ends in failure, with no reply of its own. */
    fun fail(transcript: String? = null): ConversationState {
        if (transcript != null) receive("transcript", transcript)
        receive("turn.end", outcome = "failure")
        return state
    }

    private fun receive(type: String, text: String? = null, outcome: String? = null) {
        if (type == "turn.start") turns++
        val message = Message.create(
            type,
            buildJsonObject {
                put("turn", "t$turns")
                if (text != null) put("text", text)
                if (outcome != null) put("outcome", outcome)
            }
        )
        // Through the wire format, as the socket does.
        conversation.receive(requireNotNull(Message.parse(message.encode())), ++now)
    }
}
