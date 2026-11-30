package dev.quantumink.hermesgadget.mobile.chat

import dev.quantumink.hermesgadget.protocol.Conversation
import dev.quantumink.hermesgadget.protocol.ConversationState
import dev.quantumink.hermesgadget.protocol.Message
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Drives a real stock [Conversation] the way the server does, so tests see the exact objects the phone sees: parsed
 * replies are new strings, and a new turn keeps the old reply on screen while it starts a new reply revision.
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
        // Through the wire format, as the socket does: every received string is a new object.
        conversation.receive(requireNotNull(Message.parse(message.encode())), ++now)
    }
}
