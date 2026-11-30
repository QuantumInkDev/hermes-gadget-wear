package dev.quantumink.hermesgadget.mobile

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import dev.quantumink.hermesgadget.client.Cue
import dev.quantumink.hermesgadget.client.OpusSupport
import dev.quantumink.hermesgadget.client.PcmCapture
import dev.quantumink.hermesgadget.client.PcmPlayback
import dev.quantumink.hermesgadget.client.PlaybackOutput
import dev.quantumink.hermesgadget.client.PlaybackRoute
import dev.quantumink.hermesgadget.client.PlaybackStop
import dev.quantumink.hermesgadget.client.RecordingCues
import dev.quantumink.hermesgadget.client.ReplayClip
import dev.quantumink.hermesgadget.client.ReplayRecorder
import dev.quantumink.hermesgadget.client.WalkingPreferences
import dev.quantumink.hermesgadget.client.WalkingReply
import dev.quantumink.hermesgadget.client.WalkingSpeech
import dev.quantumink.hermesgadget.mobile.chat.DELETE_GRACE_MS
import dev.quantumink.hermesgadget.mobile.chat.DeleteDrain
import dev.quantumink.hermesgadget.mobile.chat.StockObservation
import dev.quantumink.hermesgadget.mobile.chat.PendingDeletes
import dev.quantumink.hermesgadget.mobile.chat.QuickChatHistory
import dev.quantumink.hermesgadget.mobile.chat.deletesCanFinish
import dev.quantumink.hermesgadget.mobile.chat.drainOnLeave
import dev.quantumink.hermesgadget.mobile.chat.stockObservation
import dev.quantumink.hermesgadget.protocol.CatalogPage
import dev.quantumink.hermesgadget.protocol.ClientSpeech
import dev.quantumink.hermesgadget.protocol.ConnectionObserver
import dev.quantumink.hermesgadget.protocol.ConnectionState
import dev.quantumink.hermesgadget.protocol.ConnectionStatus
import dev.quantumink.hermesgadget.protocol.ConversationEffect
import dev.quantumink.hermesgadget.protocol.ConversationMode
import dev.quantumink.hermesgadget.protocol.ConversationState
import dev.quantumink.hermesgadget.protocol.DeviceIdentity
import dev.quantumink.hermesgadget.protocol.DirectConnection
import dev.quantumink.hermesgadget.protocol.EndpointProfile
import dev.quantumink.hermesgadget.protocol.Protocol
import dev.quantumink.hermesgadget.protocol.RecordingFeedback
import dev.quantumink.hermesgadget.protocol.SpeechRequest
import dev.quantumink.hermesgadget.protocol.relay.PromptAnswer
import dev.quantumink.hermesgadget.protocol.relay.session.EnrollmentIdentity
import dev.quantumink.hermesgadget.protocol.relay.session.InboxInput
import dev.quantumink.hermesgadget.protocol.relay.session.RelayController
import dev.quantumink.hermesgadget.protocol.relay.session.RelayPhase
import dev.quantumink.hermesgadget.protocol.relay.session.RelayReason
import dev.quantumink.hermesgadget.protocol.relay.session.RelayUiState
import dev.quantumink.hermesgadget.protocol.relay.session.VoiceNotice
import dev.quantumink.hermesgadget.protocol.relay.session.VoiceSpeaker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

data class PhoneConversationState(
    val sessionVersion: Long = 0,
    val playbackVersion: Long = 0,
    val profile: EndpointProfile? = null,
    val page: CatalogPage? = null,
    val connection: ConnectionState = ConnectionState(),
    val draft: String = "",
    val sending: Boolean = false,
    val speaking: Boolean = false,
    val preparingSpeech: Boolean = false,
    val playbackLevel: Float = 0f,
    val recordingStartedAt: Long? = null,
    val recordingEndVersion: Long = 0,
    val mediaMuted: Boolean = false,
    val visible: Boolean = false,
    val error: String = "",
    /** Relay mode (off by default): the typed controller's view. Stock chat is unchanged while it is off. */
    val relay: RelayUiState = RelayUiState(),
    /** The user asked for Relay before this phone had an identity: it starts at the next connect. */
    val relayRequested: Boolean = false,
    /** Walking mode only: a completed received clip can be replayed / more client speech remains. */
    val replayReady: Boolean = false,
    val moreReady: Boolean = false,
    /** Observed output of the current response playback; never a preference or device identity. */
    val output: PlaybackOutput = PlaybackOutput.UNKNOWN,
    /** Microphone level of a Relay hold-to-talk (its frames go to the controller, not to [connection]). */
    val relayLevel: Float = 0f,
    /**
     * The Relay composer's own draft (typed text and transcripts handed back unsent). Never [draft]: nothing of a Relay
     * conversation can be sent to the stock chat.
     */
    val relayDraft: String = "",
    /** Why the last spoken reply stopped by itself; cleared when the next playback starts, on a new session and on hide. */
    val playbackStop: PlaybackStop? = null,
    val playbackStopAtMs: Long = 0,
    /** Earlier stock Quick chat turns of this visit, oldest first. Memory only; cleared on hide, new session, profile change. */
    val visitTurns: List<ConversationState> = emptyList(),
    /**
     * The stock message typed on this phone, until words from the server replace it (the server echoes only voice).
     * Memory only; cleared on recording start, hide, new session and profile change. Never in [toString].
     */
    val typedEcho: String = "",
    /** [typedEcho] belongs to a turn this phone is starting, not to the exchange held now. */
    val typedEchoFresh: Boolean = false
) {
    override fun toString(): String = "PhoneConversationState(content=redacted)"
}

/**
 * Leaving the chat (Profiles, the app going to the background, another profile) ends the delete Undo window early: its
 * batch goes to the controller through the send it was started with, under that lease, before [close] runs (it tears the
 * relay session and the socket down, or keeps only the socket while those deletes are sent). A delete is still never
 * sent before the user's Undo window ends.
 */
internal inline fun commitDeletesThenClose(pendingDeletes: PendingDeletes, close: () -> Unit) {
    pendingDeletes.commitNow()
    close()
}

/** A foreground phone client with its own socket and identities, independent of RelayService. */
class PhoneConversation @JvmOverloads constructor(
    application: Application,
    private val vault: ConversationVault = ConversationVault(application),
    private val httpClient: OkHttpClient? = null,
    private val playbackFactory: (
        android.content.Context,
        (PlaybackStop) -> Unit,
        (Float) -> Unit,
        () -> Unit
    ) -> PcmPlayback =
        { context, interrupted, level, finished ->
            PcmPlayback(
                context,
                onInterrupted = interrupted,
                onLevel = level,
                onFinished = finished
            )
        },
    private val opusProbe: () -> Boolean = OpusSupport::probe,
    private val selectedSpeech: (String) -> SpeechSettings = { TtsVault(application).selected(it) },
    private val speechApi: () -> ElevenLabsApi = { ElevenLabsApi() },
    private val relayFactory: (Application, (RelayUiState) -> Unit) -> RelayController =
        PhoneRelay::controller
) : AndroidViewModel(application) {
    /** Internal so a test can substitute an in-memory store. */
    internal var relayDefaults: RelayDefaults = RelayDefaults(SharedPrefsRelayDefaultsStore(application))
    private class Saved(
        var draft: String = "",
        var reply: String = "",
        val relay: RelayDraft = RelayDraft()
    )
    private val saved = LinkedHashMap<String, Saved>()

    /**
     * The delete Undo window: memory only. A batch never outlives the visit it was started in ([hide] commits it). Its
     * clock is monotonic: a wall-clock change never ends the window early or stretches it.
     */
    internal val pendingDeletes = PendingDeletes(SystemClock::elapsedRealtime)

    /**
     * After [hide], while committed deletes are still being sent: only the socket and the Relay session stay, until the
     * work is done or [DELETE_GRACE_MS] passed. Main thread, under this lock. [drainSerial] fences a previous drain's
     * answer and timer; [drainSettled] is set once the controller answered after the leave's own commit.
     */
    private val deleteDrain = DeleteDrain(SystemClock::elapsedRealtime)
    private var drainSerial = 0L

    /** Newest stock state seen while draining; never shown or saved until the same chat returns. Under this lock. */
    private var drainLatest: ConnectionState? = null
    private var drainSettled = false
    private var drainTimer: Runnable? = null
    private val mutable = MutableStateFlow(PhoneConversationState())
    val state = mutable.asStateFlow()
    private var epoch = 0L
    private var playbackVersion = 0L
    private val preparation = java.util.concurrent.ThreadPoolExecutor(
        1,
        1,
        0,
        java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.ArrayBlockingQueue(1)
    ) { Thread(it, "phone-connect-prepare").apply { isDaemon = true } }
    private var preparing: java.util.concurrent.Future<*>? = null
    private var speech: PhoneClientSpeech? = null
    private var clientAudio = false
    private var connection: DirectConnection? = null
    private var capture: PcmCapture? = null
    private var playback: PcmPlayback? = null
    private var recordingFeedback: RecordingFeedback? = null
    private var recordingToken: String? = null
    private var recordingRequested = false
    private val cues = RecordingCues(application)
    private val walking by lazy { WalkingPreferences(application) }

    /** The microphone side of a Relay hold-to-talk; the controller owns the capture (design §11 "Hold"). */
    private val relayHold = RelayHold(
        object : RelayHold.Port {
            override fun startMic(recording: RelayHold.Recording, id: String) =
                startRelayMic(recording, id)
            override fun stopMic() {
                capture?.stop()
            }
            override fun finishMic(): Boolean = capture?.finish() == true
            override fun cue(cue: Cue) = cues.play(cue)
            override fun cancel(id: String, why: VoiceNotice) = relayCancel(id, why)
            override fun started() {
                mutable.update { it.copy(recordingStartedAt = SystemClock.uptimeMillis()) }
            }
            override fun ended() = endRecordingAttempt()
        }
    )

    /** Which Relay speech generation owns [playback]; null when the stock path does. */
    private val relaySpeech = RelaySpeechOwner(
        object : RelaySpeechOwner.Port {
            override fun start() {
                stopPlayback()
                clearWalking()
                startPlayback(epoch, 16000, null)
            }
            override fun offer(pcm: ByteArray) {
                playback?.offer(pcm)
            }
            override fun finish() {
                playback?.finish()
            }
            override fun stop() = stopPlayback()

            // Generation-checked in the controller: it only ends that speech.
            override fun decline(speech: Long) = relay.voiceStopSpeech(speech)
        }
    )
    private var relayNoticeSerial = 0L
    private var relayDraftTaken: String? = null
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    // Walking mode: the current reply's spoken progress and its last received clip, memory only.
    private val replayRecorder = ReplayRecorder()
    private var walkingReply: WalkingReply? = null

    /** Built on first use: construction opens no key, store or socket. */
    private val relaySession =
        PhoneRelaySession({ listener -> relayFactory(application, listener) }) { ui ->
            val pending = inboxPending
            if (pending != null && ui.foregroundSession == relayForeground &&
                ui.phase in
                setOf(
                    RelayPhase.READY,
                    RelayPhase.SELECTED
                )
            ) {
                inboxPending = null
                if (pending.second) {
                    relay.continueInbox(pending.first)
                } else {
                    relay.getInboxInput(pending.first) { input -> inboxInputResult?.invoke(input) }
                }
            }
            mutable.update { if (it.visible) it.copy(relay = ui) else it }
            noteRelayDefault(ui)
            // The session lock is held here: the microphone owner reacts on the main thread, never under it.
            main.post {
                relayDrainChanged(ui)
                relayVoiceChanged(ui)
            }
        }.apply { setLeaseGuard { PhoneRelay.current(application, relayForeground) } }
    private var inboxPending: Pair<String, Boolean>? = null
    private var inboxInputResult: (
        (InboxInput?) -> Unit
    )? = null

    @Synchronized fun inboxAction(
        handle: String,
        continueTarget: Boolean,
        done: (InboxInput?) -> Unit = {
        }
    ) {
        inboxPending = handle to continueTarget
        inboxInputResult = done
        val ui = relay.currentState
        if (ui.foregroundSession == relayForeground && ui.phase in setOf(
                RelayPhase.READY,
                RelayPhase.SELECTED
            )
        ) {
            inboxPending = null
            if (continueTarget) relay.continueInbox(handle) else relay.getInboxInput(handle, done)
        }
    }
    fun inboxAnswer(token: InboxInput, answer: PromptAnswer, done: (Boolean) -> Unit) {
        // Only while the chat is shown: a socket kept open for deletes after leaving takes nothing new.
        if (!state.value.visible) return
        relaySession.perform(state.value.profile?.endpoint?.url ?: return, relayForeground) {
            it.answerInboxInput(token, answer, done)
        }
    }
    private var relayForeground = 0L
    private val relay: RelayController get() = relaySession.controller
    private val relayPrepare = java.util.concurrent.Executors.newSingleThreadExecutor {
        Thread(it, "phone-relay-prepare").apply { isDaemon = true }
    }

    @Synchronized fun open(profile: EndpointProfile, page: CatalogPage? = null) {
        // The same chat shown again while its deletes are still being sent carries on: no reconnect, nothing reset.
        if (resumeDrain(profile, page)) return
        // The old profile's Undo batch commits here, through its own send, before the switch. A drain of the old
        // connection ends here too: whatever it had not sent is counted as not sent for that profile (the controller
        // keeps the count per profile and shows it again when that chat returns).
        closeNow()
        if (profile.endpoint.url !in saved && saved.size >= 32) saved.remove(saved.keys.first())
        val previous = saved.getOrPut(profile.endpoint.url) { Saved() }
        mutable.value = PhoneConversationState(
            sessionVersion = epoch,
            profile = profile,
            page = page,
            draft = previous.draft,
            relayDraft = previous.relay.text,
            visible = true,
            mediaMuted = mediaMuted(),
            connection = ConnectionState(conversation = ConversationState(reply = previous.reply)),
            relayRequested = false
        )
        // A withdrawn lease takes the controller's transport with it: nothing is left to drain, so it closes at once.
        relayForeground = PhoneRelay.foreground(getApplication()) { closeNow() }
        relaySession.open(profile.endpoint.url, relayForeground)
        // An enrolled phone shows its saved Relay setting right away. Nothing is enrolled or created here; only a known
        // identity reconnects (reconnectKnown).
        if (PhoneRelay.hasState(getApplication())) {
            val version = epoch
            val foreground = relayForeground
            relayPrepare.execute {
                val known = runCatching {
                    SetupTransferGate.ensureRecovered()
                    (vault.lookup(profile.endpoint) as? PhoneIdentityLookup.Known)?.identity
                }.getOrNull()
                if (known != null && profile.endpoint.isTls) {
                    synchronized(this) { if (!active(version)) return@execute }
                    relaySession.prepare(
                        profile.endpoint.url,
                        foreground,
                        relayIdentity(profile, known)
                    )
                }
            }
        }
        reconnectKnown(profile)
        applyRelayDefault(profile, page)
    }

    /**
     * A profile first seen after the 0.2.8 upgrade asks for saved conversations once, the first time its chat opens
     * (RelayDefaults). Only for a wss endpoint; a user's later choice is never overridden. At the enrollment cap the
     * controller reports the usual reason and the switch stays off.
     */
    private fun applyRelayDefault(profile: EndpointProfile, page: CatalogPage?) {
        // The live-restart in requestRelay re-enters open(): that open must not issue a second enable.
        if (reopeningForRelay) return
        val key = page?.key ?: return
        val action = relayDefaultAction(
            shouldDefault = relayDefaults.shouldDefaultOn(key),
            tls = profile.endpoint.isTls,
            enabledNow = false,
            capRefused = false,
            userChose = false
        )
        // Not marked here: a profile that never connects keeps asking on later opens (noteRelayDefault marks it).
        if (action == RelayDefaultAction.ENABLE) requestRelay(true)
    }

    /** Marks the current profile's default as settled once Relay is on for it or the cap refused it. Session lock held. */
    private fun noteRelayDefault(ui: RelayUiState) {
        val current = mutable.value
        val key = current.page?.key ?: return
        if (!current.visible || ui.foregroundSession != relayForeground) return
        val action = relayDefaultAction(
            shouldDefault = relayDefaults.shouldDefaultOn(key),
            tls = current.profile?.endpoint?.isTls == true,
            enabledNow = ui.enabled,
            capRefused = ui.reason == RelayReason.TOO_MANY_ENROLLMENTS,
            userChose = false
        )
        if (action == RelayDefaultAction.MARK) relayDefaults.markDefaulted(key)
    }

    /**
     * Like the watch, a chat this phone already paired with (or asked to) reconnects when it opens or the app returns, so
     * hold-to-talk works without tapping Connect again. The lookup is read-only: a new endpoint still waits for Connect.
     */
    private fun reconnectKnown(profile: EndpointProfile) {
        if (!profile.endpoint.isTls) return
        val version = epoch
        relayPrepare.execute {
            val known = runCatching {
                vault.lookup(profile.endpoint) is PhoneIdentityLookup.Known
            }.getOrDefault(false)
            synchronized(this) {
                val current = mutable.value
                if (PhoneReconnect.onOpen(
                        known,
                        active(version) && current.profile == profile,
                        current.connection.status,
                        localNetworkPermitted()
                    )
                ) {
                    connect()
                }
            }
        }
    }

    private fun localNetworkPermitted(): Boolean =
        Build.VERSION.SDK_INT < 37 ||
            getApplication<Application>().checkSelfPermission(
                Manifest.permission.ACCESS_LOCAL_NETWORK
            ) == PackageManager.PERMISSION_GRANTED

    private fun relayIdentity(profile: EndpointProfile, identity: DeviceIdentity) =
        EnrollmentIdentity(profile.endpoint.url, "phone:" + identity.deviceId)

    @Synchronized fun draft(value: String) {
        val profile = mutable.value.profile ?: return
        val bounded = value.take(8192)
        saved.getValue(profile.endpoint.url).draft = bounded
        mutable.update { it.copy(draft = bounded) }
    }

    /** The Relay composer's text field: only ever the Relay draft. */
    @Synchronized fun relayDraft(value: String) = editRelayDraft { it.edit(value) }

    private fun editRelayDraft(change: (RelayDraft) -> Unit) {
        val profile = mutable.value.profile ?: return
        val box = saved.getValue(profile.endpoint.url).relay
        change(box)
        mutable.update { it.copy(relayDraft = box.text) }
    }

    /** Called only by the reviewed endpoint's Connect control. No discovery enrollment. */
    @Synchronized fun connect() {
        val current = mutable.value
        val profile = current.profile ?: return
        if (!current.visible) return
        if (connection != null) {
            if (current.connection.status !in
                setOf(ConnectionStatus.ERROR, ConnectionStatus.OFFLINE)
            ) {
                return
            }
            open(profile, current.page)
        }
        if (!profile.endpoint.isTls) {
            mutable.value = current.copy(error = "Phone Talk/Chat requires TLS (wss).")
            return
        }
        val relayVersion = relayForeground
        val version = ++epoch
        preparing?.cancel(true)
        preparation.queue.clear()
        mutable.update {
            it.copy(
                error = "",
                sessionVersion = version,
                connection = ConnectionState(
                    status = ConnectionStatus.CONNECTING,
                    conversation = it.connection.conversation
                )
            )
        }
        preparing = preparation.submit {
            val opus = runCatching { opusProbe() }.getOrDefault(false)
            var notice = ""
            val clientSpeech = runCatching {
                val selected = selectedSpeech(ClientSpeech.endpointId(profile.endpoint))
                selected.mode != SpeechMode.SERVER && selected.key.isNotEmpty()
            }.getOrElse {
                notice =
                    "Speech settings unavailable. Using server speech; saved settings preserved."
                false
            }
            // Hide/replacement can invalidate expensive preparation without waiting for it.
            synchronized(this) {
                if (!active(version) || mutable.value.profile != profile) return@submit
            }
            val identity = runCatching { vault.identity(profile.endpoint, create = true) }
            // Relay is a deliberate, per-profile opt-in: it is advertised on this socket only when the saved setting is on.
            val relayAttempt = runCatching {
                identity.getOrNull()?.let { prepareRelay(profile, relayVersion, it) } ?: false
            }
            if (relayAttempt.isFailure) {
                synchronized(this) {
                    if (active(version)) {
                        mutable.update {
                            it.copy(
                                connection = ConnectionState(),
                                error = "Profile handover deferred. " +
                                    "Unsaved Relay state is retained."
                            )
                        }
                    }
                }
                return@submit
            }
            val relayOn = relayAttempt.getOrThrow()
            synchronized(this) {
                if (!active(version) || mutable.value.profile != profile ||
                    !PhoneRelay.current(getApplication(), relayVersion)
                ) {
                    return@submit
                }
                identity.fold({
                    startConnection(profile, version, it, opus, clientSpeech, notice, relayOn)
                }, {
                    mutable.update { current ->
                        current.copy(
                            connection = ConnectionState(),
                            error = "Phone identity could not be read. Enrollment was preserved."
                        )
                    }
                })
            }
        }
    }

    /** Off the main thread and outside the lock: loads the saved setting and applies a pending request. */
    private fun prepareRelay(
        profile: EndpointProfile,
        version: Long,
        identity: DeviceIdentity
    ): Boolean {
        if (!profile.endpoint.isTls) return false
        val page = mutable.value.page
        relay.inboxTarget(
            page?.key ?: "manual:" + ClientSpeech.endpointId(profile.endpoint),
            profile.label,
            page?.sourceLabel ?: "Saved on phone"
        )
        check(
            (getApplication<Application>() as? CompanionApplication)?.inbox?.current(version) !=
                false
        ) {
            "Foreground lease replaced"
        }
        val on = relaySession.prepare(
            profile.endpoint.url,
            version,
            relayIdentity(profile, identity)
        )
        check(PhoneRelay.current(getApplication(), version)) { "Foreground lease replaced" }
        return on
    }

    private fun startConnection(
        profile: EndpointProfile,
        version: Long,
        identity: DeviceIdentity,
        opus: Boolean,
        clientSpeech: Boolean,
        notice: String,
        relayOn: Boolean = false
    ) {
        val microphone = PcmCapture(getApplication())
        capture = microphone
        val feedback = RecordingFeedback { finished ->
            synchronized(this) {
                if (active(version)) cues.play(if (finished) Cue.FINISH else Cue.CANCEL)
            }
        }
        recordingFeedback = feedback
        val observer = object : ConnectionObserver {
            override fun stateChanged(state: ConnectionState) =
                synchronized(this@PhoneConversation) {
                    val live = active(version)
                    // Left with deletes still being sent: the chat you left is not touched (no reply, no visit
                    // history). Only the newest state is held, for the same chat shown again.
                    if (stockObservation(live, drainingSocket(version)) == StockObservation.HOLD) drainLatest = state
                    if (live) {
                        val previous = mutable.value.connection
                        if (live && state.conversation.mode == ConversationMode.THINKING &&
                            previous.conversation.mode != ConversationMode.THINKING
                        ) {
                            clearWalking() // A new turn supersedes Replay and Tell me more.
                        }
                        if (live && (
                                (
                                    clientAudio &&
                                        state.conversation.reply != previous.conversation.reply
                                    ) ||
                                    (
                                        state.conversation.mode == ConversationMode.THINKING &&
                                            previous.conversation.mode != ConversationMode.THINKING
                                        ) ||
                                    state.status in
                                    setOf(
                                        ConnectionStatus.OFFLINE,
                                        ConnectionStatus.RETRYING,
                                        ConnectionStatus.ERROR
                                    )
                                )
                        ) {
                            stopPlayback()
                        }
                        saved.getValue(profile.endpoint.url).reply =
                            state.conversation.reply.take(32768)
                        mutable.update {
                            val visit = QuickChatHistory.observe(
                                QuickChatHistory.Visit(it.visitTurns, it.typedEcho, it.typedEchoFresh),
                                it.connection.conversation,
                                state.conversation
                            )
                            it.copy(
                                connection = state,
                                visitTurns = visit.turns,
                                typedEcho = visit.typedEcho,
                                typedEchoFresh = visit.echoFresh
                            )
                        }
                    }
                }
            override fun effect(effect: ConversationEffect, generation: Long) =
                synchronized(this@PhoneConversation) {
                    if (!active(version)) return@synchronized
                    val socket = connection ?: return@synchronized
                    when (effect) {
                        is ConversationEffect.CaptureStart -> {
                            if (!recordingRequested) {
                                socket.cancelRecording()
                                return@synchronized
                            }
                            stopPlayback()
                            recordingToken = effect.token
                            mutable.update { it.copy(recordingStartedAt = null) }
                            feedback.begin(effect.token)
                            microphone.start(
                                onFrame = { bytes ->
                                    synchronized(this@PhoneConversation) {
                                        if (active(version)) {
                                            if (effect.format ==
                                                "opus"
                                            ) {
                                                socket.capturedOpus(effect.token, bytes)
                                            } else {
                                                socket.captured(effect.token, bytes)
                                            }
                                        }
                                    }
                                },
                                format = effect.format,
                                onHeader = { bytes ->
                                    synchronized(this@PhoneConversation) {
                                        if (active(version)) socket.codecHeader(effect.token, bytes)
                                    }
                                },
                                onLevel = { bytes ->
                                    synchronized(this@PhoneConversation) {
                                        if (active(
                                                version
                                            )
                                        ) {
                                            socket.captureLevel(effect.token, bytes)
                                        }
                                    }
                                },
                                onFailure = {
                                    synchronized(this@PhoneConversation) {
                                        if (active(
                                                version
                                            )
                                        ) {
                                            endRecordingAttempt()
                                            socket.captureFailed(
                                                effect.token,
                                                "Microphone unavailable."
                                            )
                                        }
                                    }
                                },
                                onStarted = {
                                    synchronized(this@PhoneConversation) {
                                        if (active(version) && recordingToken == effect.token) {
                                            mutable.update {
                                                it.copy(
                                                    recordingStartedAt = SystemClock.uptimeMillis()
                                                )
                                            }
                                            cues.play(Cue.START)
                                        }
                                    }
                                },
                                onStopped = {
                                    synchronized(this@PhoneConversation) {
                                        if (active(version)) {
                                            if (recordingToken == effect.token) {
                                                recordingToken = null
                                                mutable.update {
                                                    it.copy(recordingStartedAt = null)
                                                }
                                            }
                                            feedback.stopped(effect.token)
                                        }
                                    }
                                },
                                onFinished = {
                                    synchronized(this@PhoneConversation) {
                                        if (active(version)) socket.finishRecording(effect.token)
                                    }
                                }
                            )
                        }
                        is ConversationEffect.RecordingOutcome ->
                            feedback.outcome(effect.token, effect.finished)
                        ConversationEffect.CaptureStop -> {
                            endRecordingAttempt()
                            microphone.stop()
                        }
                        is ConversationEffect.PlaybackStart -> {
                            stopPlayback()
                            startPlayback(version, effect.rate, effect.opusHeader)
                        }
                        is ConversationEffect.ClientSpeak -> {
                            if (!mutable.value.connection.clientSpeech) return@synchronized
                            if (!walking.enabled.value) {
                                walkingReply = null
                                speakClient(
                                    version,
                                    profile,
                                    effect.id,
                                    effect.text,
                                    effect.voice,
                                    effect.model
                                )
                                return@synchronized
                            }
                            // Walking speaks a short extract; the full reply text stays on screen.
                            val reply = WalkingReply(
                                effect.id,
                                effect.voice,
                                WalkingSpeech.parts(effect.text),
                                effect.model
                            )
                            walkingReply = reply
                            val part = reply.next()
                            if (part == null) {
                                stopPlayback()
                                notice("Nothing to read aloud. The full answer is on screen.")
                            } else {
                                speakClient(
                                    version,
                                    profile,
                                    part.first,
                                    part.second,
                                    reply.voice,
                                    reply.model
                                )
                            }
                            publishWalking()
                        }
                        is ConversationEffect.PlaybackData -> {
                            // Server voice keeps arriving after Stop, so Replay can still use it.
                            replayRecorder.offer(effect.bytes)
                            playback?.offer(effect.bytes)
                        }
                        ConversationEffect.PlaybackFinish -> {
                            replayRecorder.finish()
                            publishWalking()
                            playback?.finish()
                        }
                        ConversationEffect.PlaybackStop -> stopPlayback()
                        else -> Unit // Phone actions stay independent of the watch.
                    }
                }
        }
        val foreground = relayForeground
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val relayHandoff = PhoneRelayChannelHandoff(
            this,
            { handler.post(it) },
            // While deletes drain the controller must still see the channel: a drop ends the drain instead of a retry.
            { (active(version) || drainingSocket(version)) && relayForeground == foreground },
            { state, generation ->
                relaySession.perform(profile.endpoint.url, foreground) {
                    it.onChannel(state, generation)
                }
            }
        )
        connection = DirectConnection(
            profile.endpoint,
            identity,
            observer,
            accessToken = profile.accessToken.takeIf { it.isNotBlank() },
            availableActions = emptySet(),
            capabilities = JsonObject(
                audioCapabilities(opus, clientSpeech) + buildJsonObject {
                    put(
                        "display",
                        buildJsonObject {
                            put("width", 320)
                            put("height", 320)
                            put("charset", "utf8")
                            put("color", true)
                            put("text_cols", 32)
                            put("text_rows", 12)
                            put(
                                "image",
                                buildJsonObject {
                                    put("width", 320)
                                    put("height", 320)
                                    put("format", "rgb565")
                                }
                            )
                        }
                    )
                    put("inputs", JsonArray(listOf("talk", "cancel").map(::JsonPrimitive)))
                }
            ),
            httpClient = httpClient,
            previousReply = saved.getValue(profile.endpoint.url).reply,
            relay = PhoneRelay.optIn(relayOn) { state, generation ->
                relayHandoff.relayState(state, generation)
            }
        )
        relaySession.perform(profile.endpoint.url, relayForeground) {
            it.attachTransport(connection?.relayTransport)
            // Walking mode is read at each reply, so a change while connected applies to the next one.
            if (relayOn) it.voiceSpeaker(relaySpeaker(version)) { walking.enabled.value }
        }
        mutable.update { it.copy(error = notice, sessionVersion = version, relayRequested = false) }
        connection?.connect()
    }

    private fun speakClient(
        version: Long,
        profile: EndpointProfile,
        id: String,
        text: String,
        voice: String,
        model: String
    ) {
        val engine = speech ?: PhoneClientSpeech(speechApi()).also { speech = it }
        stopPlayback()
        val stream = playbackVersion
        val request = SpeechRequest(
            ClientSpeech.endpointId(profile.endpoint),
            id,
            text,
            voice,
            mutable.value.connection.conversation.speakerFormat,
            model
        )
        fun live() = active(version) && playbackVersion == stream
        val accepted = engine.speak(
            request,
            {
                selectedSpeech(request.endpointId)
            },
            object : SpeechSink {
                override fun start(format: String, header: ByteArray?) {
                    synchronized(this@PhoneConversation) {
                        if (live()) {
                            startPlayback(
                                version,
                                16000,
                                header,
                                stream
                            )
                        }
                    }
                }
                override fun packet(bytes: ByteArray) {
                    synchronized(this@PhoneConversation) {
                        if (live()) {
                            replayRecorder.offer(bytes)
                            playback?.offer(bytes)
                        }
                    }
                }
                override fun finish() {
                    synchronized(this@PhoneConversation) {
                        if (live()) {
                            replayRecorder.finish()
                            publishWalking()
                            playback?.finish()
                        }
                    }
                }
            },
            { reason ->
                synchronized(this@PhoneConversation) {
                    if (live()) {
                        stopPlayback()
                        notice(reason)
                    }
                }
            }
        )
        if (accepted) {
            clientAudio = true
            mutable.update { it.copy(preparingSpeech = true) }
        }
    }

    private fun startPlayback(
        version: Long,
        rate: Int,
        header: ByteArray?,
        speechStream: Long? = null,
        replay: ReplayClip? = null
    ) {
        val walkingOn = walking.enabled.value
        when {
            replay != null -> Unit
            walkingOn -> replayRecorder.start(rate, header)
            else -> replayRecorder.clear()
        }
        val stream = speechStream ?: ++playbackVersion
        val speaker = playbackFactory(
            getApplication(),
            { reason ->
                // Native callbacks may hold the playback lock. Re-enter the owner
                // asynchronously, then revalidate before cancelling any newer work.
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    synchronized(this@PhoneConversation) {
                        if (active(version) && playbackVersion == stream) {
                            stopPlayback()
                            mutable.update {
                                it.copy(playbackStop = reason, playbackStopAtMs = System.currentTimeMillis())
                            }
                        }
                    }
                }
            },
            { level ->
                mutable.update { current ->
                    if (current.sessionVersion == version && current.visible &&
                        current.playbackVersion == stream && current.speaking
                    ) {
                        current.copy(
                            playbackLevel = if (level.isFinite()) {
                                level.coerceIn(
                                    0f,
                                    1f
                                )
                            } else {
                                0f
                            }
                        )
                    } else {
                        current
                    }
                }
            },
            {
                mutable.update { current ->
                    if (current.sessionVersion == version && current.visible &&
                        current.playbackVersion == stream
                    ) {
                        current.copy(speaking = false, playbackLevel = 0f)
                    } else {
                        current
                    }
                }
            }
        )
        playback = speaker
        speaker.route = if (walkingOn) PlaybackRoute.HEADPHONES_FIRST else PlaybackRoute.SYSTEM
        speaker.outputObserver = { output ->
            mutable.update { current ->
                if (current.sessionVersion == version && current.playbackVersion == stream) {
                    current.copy(output = output)
                } else {
                    current
                }
            }
        }
        mutable.update {
            it.copy(
                speaking = true,
                preparingSpeech = false,
                playbackVersion = stream,
                playbackLevel = 0f,
                mediaMuted = mediaMuted(),
                replayReady = walkingOn && replayRecorder.clip != null,
                output = PlaybackOutput.UNKNOWN,
                playbackStop = null,
                playbackStopAtMs = 0
            )
        }
        if (replay == null) speaker.start(rate, header) else speaker.replay(replay)
    }

    /** Walking mode: replays the last received clip exactly, with no synthesis or agent turn. */
    @Synchronized fun replay() {
        val current = mutable.value
        val clip = replayRecorder.clip ?: return
        if (!walking.enabled.value || !active(epoch) || recordingRequested ||
            current.connection.conversation.mode == ConversationMode.LISTENING
        ) {
            return
        }
        stopPlayback()
        startPlayback(epoch, clip.rate, clip.header, replay = clip)
    }

    /** Walking mode: deliberately speaks the next part of the same client-speech reply. */
    @Synchronized fun tellMore() {
        val current = mutable.value
        val profile = current.profile ?: return
        val reply = walkingReply ?: return
        if (!walking.enabled.value || !active(epoch) || !current.connection.clientSpeech ||
            recordingRequested || current.connection.conversation.busy
        ) {
            return
        }
        val part = reply.next() ?: return
        speakClient(epoch, profile, part.first, part.second, reply.voice, reply.model)
        publishWalking()
    }

    private fun publishWalking() {
        val on = walking.enabled.value
        val replayReady = on && replayRecorder.clip != null
        val moreReady = on && walkingReply?.hasMore == true
        mutable.update { it.copy(replayReady = replayReady, moreReady = moreReady) }
    }

    private fun clearWalking() {
        replayRecorder.clear()
        walkingReply = null
        publishWalking()
    }

    internal companion object {
        fun audioCapabilities(opus: Boolean, clientSpeech: Boolean): JsonObject {
            val caps = Protocol.pcmCapabilities().toMutableMap()
            run {
                val formats =
                    JsonArray(
                        (
                            if (opus) {
                                listOf(
                                    "opus",
                                    "pcm16"
                                )
                            } else {
                                listOf("pcm16")
                            }
                            ).map(::JsonPrimitive)
                    )
                listOf("mic", "speaker").forEach { name ->
                    caps[name] =
                        JsonObject((caps.getValue(name) as JsonObject) + ("formats" to formats))
                }
            }
            if (clientSpeech) caps["tts"] = JsonPrimitive("client")
            return JsonObject(caps)
        }
    }

    @Synchronized fun send() {
        val current = mutable.value
        if (PhoneRelay.typedRoute(current.relay) == InputRoute.UNAVAILABLE) return
        if (PhoneRelay.typedRoute(current.relay) == InputRoute.RELAY) return sendRelay(current)
        val socket = connection ?: return
        val text = PhoneRelay.sendable(current)
        if (!current.visible || current.sending || text.isBlank() ||
            current.connection.status != ConnectionStatus.PAIRED ||
            current.connection.conversation.busy
        ) {
            return
        }
        val version = epoch
        mutable.update {
            it.copy(
                sending = true,
                error = "",
                visitTurns = QuickChatHistory.archiveLive(it.visitTurns, it.connection.conversation, it.typedEcho),
                typedEcho = text,
                typedEchoFresh = true
            )
        }
        socket.text(text).whenComplete { accepted, failure ->
            synchronized(this) {
                if (active(version)) {
                    if (accepted == true && failure == null &&
                        mutable.value.draft == text
                    ) {
                        draft("")
                    }
                    mutable.update {
                        it.copy(
                            sending = false,
                            typedEcho = if (accepted == true && failure == null) it.typedEcho else "",
                            typedEchoFresh = it.typedEchoFresh && accepted == true && failure == null,
                            error = if (accepted == true &&
                                failure == null
                            ) {
                                ""
                            } else {
                                "Message was not sent. Draft retained."
                            }
                        )
                    }
                }
            }
        }
    }

    /** A typed message into the SELECTED Relay conversation: stored first, then written; never the stock chat. */
    private fun sendRelay(current: PhoneConversationState) {
        val text = PhoneRelay.sendable(current)
        if (!current.visible || current.sending || text.isBlank() || !current.relay.canSend) return
        val version = epoch
        mutable.update { it.copy(sending = true, error = "") }
        relay.send(text) { accepted ->
            synchronized(this) {
                if (active(version)) {
                    if (accepted) editRelayDraft { it.sent(text) }
                    mutable.update {
                        it.copy(
                            sending = false,
                            error = if (accepted) "" else "Message was not sent. Draft retained."
                        )
                    }
                }
            }
        }
    }

    @Synchronized fun startRecording() {
        val current = mutable.value
        when (PhoneRelay.voiceRoute(current.relay)) {
            InputRoute.UNAVAILABLE -> {
                // Never routed to the physical-device stock chat: inside a Relay conversation only canonical voice records.
                endRecordingAttempt()
                notice(VOICE_TYPE_INSTEAD)
                return
            }
            InputRoute.RELAY -> return startRelayRecording(current)
            InputRoute.STOCK -> Unit
        }
        if (recordingRequested) return
        if (current.visible && !current.sending &&
            current.connection.status == ConnectionStatus.PAIRED &&
            !current.connection.conversation.busy &&
            current.connection.conversation.mode != ConversationMode.LISTENING
        ) {
            recordingRequested = true
            mutable.update {
                it.copy(
                    error = "",
                    visitTurns = QuickChatHistory.archiveLive(it.visitTurns, it.connection.conversation, it.typedEcho),
                    typedEcho = "",
                    typedEchoFresh = false
                )
            }
            connection?.startRecording()
        } else {
            endRecordingAttempt()
        }
    }

    @Synchronized fun finishRecording() {
        if (relayHold.release()) return
        endRecordingAttempt()
        if (mutable.value.visible && capture?.finish() != true) connection?.finishRecording()
    }

    @Synchronized fun cancelRecording() {
        if (relayHold.cancel()) return
        endRecordingAttempt()
        capture?.stop()
        if (mutable.value.visible) connection?.cancelRecording()
    }

    // -- Relay hold-to-talk (canonical voice): the microphone is here, everything else is the controller's ---------------

    private fun startRelayRecording(current: PhoneConversationState) {
        val profile = current.profile
        if (relayHold.current != null || recordingRequested || profile == null || capture == null ||
            !current.visible || current.sending
        ) {
            if (relayHold.current == null) endRecordingAttempt()
            return
        }
        stopPlayback() // a new capture stops speech first
        val recording = relayHold.press(epoch) ?: return
        recordingRequested = true
        mutable.update { it.copy(error = "", recordingStartedAt = null, relayLevel = 0f) }
        val delivered = relaySession.perform(profile.endpoint.url, relayForeground) { controller ->
            controller.voicePress { id ->
                main.post {
                    synchronized(this) {
                        relayHold.answered(recording, id, active(recording.version))
                    }
                }
            }
        }
        // No session took the press: nothing will answer it.
        if (!delivered) relayHold.abandon(recording)
    }

    /** The controller accepted the press as [id]: the microphone runs; its frames go to the controller only. */
    private fun startRelayMic(recording: RelayHold.Recording, id: String) {
        val microphone = capture ?: run {
            relayHold.cancel(VoiceNotice.MIC_FAILED)
            return
        }
        val controller = relay
        val version = recording.version
        microphone.start(
            onFrame = { bytes ->
                controller.voiceAudio(id, bytes)
                val level = dev.quantumink.hermesgadget.protocol.pcmLevel(bytes)
                mutable.update {
                    if (it.sessionVersion == version) it.copy(relayLevel = level) else it
                }
            },
            onFailure = {
                main.post { synchronized(this) { relayHold.micFailed(recording) } }
            },
            format = "pcm16",
            onStarted = {
                main.post { synchronized(this) { relayHold.micStarted(recording, active(version)) } }
            },
            // After the last frame: the controller sends `finish` (or discards a too-short one).
            onFinished = { controller.voiceRelease(id) }
        )
    }

    private fun relayCancel(id: String, why: VoiceNotice) {
        val endpoint = mutable.value.profile?.endpoint?.url ?: return
        relaySession.perform(endpoint, relayForeground) { it.voiceCancel(id, why) }
    }

    /** The controller's view changed: follow it with the microphone, take a draft, show a notice. Main thread. */
    @Synchronized private fun relayVoiceChanged(ui: RelayUiState) {
        if (!mutable.value.visible || ui.foregroundSession != relayForeground) return
        val voice = ui.voice
        relayHold.follow(voice)
        // The Relay draft belongs to the selected conversation: another selection drops it.
        ui.selected?.let { selected -> editRelayDraft { it.follow(selected.id) } }
        voice.draft?.let { draft ->
            if (draft.id != relayDraftTaken) {
                relayDraftTaken = draft.id
                editRelayDraft { it.transcript(draft.text) }
                mutable.value.profile?.endpoint?.url?.let { endpoint ->
                    relaySession.perform(endpoint, relayForeground) { it.voiceDraftTaken(draft.id) }
                }
            }
        }
        if (voice.noticeSerial != relayNoticeSerial) {
            relayNoticeSerial = voice.noticeSerial
            if (voice.notice != VoiceNotice.NONE) notice(voiceNoticeText(voice.notice))
        }
    }

    /** Relay server speech of a reply plays through the same playback path as stock voice. Calls arrive on the controller thread. */
    private fun relaySpeaker(version: Long) = object : VoiceSpeaker {
        override fun begin(speech: Long) = onMain {
            relaySpeech.begin(speech, active(version) && relayHold.current == null)
        }
        override fun audio(speech: Long, pcm: ByteArray) = onMain {
            relaySpeech.audio(speech, pcm, active(version))
        }
        override fun end(speech: Long) = onMain { relaySpeech.end(speech, active(version)) }
        override fun stop(speech: Long) = onMain { relaySpeech.stop(speech) }
    }

    private fun onMain(block: () -> Unit) {
        main.post { synchronized(this) { block() } }
    }

    /** Permission never auto-starts a stale press; the UI receives a terminal attempt signal. */
    @Synchronized fun recordingUnavailable(reason: String) {
        cancelRecording()
        notice(reason)
    }

    private fun endRecordingAttempt() {
        recordingRequested = false
        recordingToken = null
        mutable.update {
            it.copy(recordingStartedAt = null, recordingEndVersion = it.recordingEndVersion + 1)
        }
    }

    @Synchronized fun answer(id: String, yes: Boolean) {
        if (mutable.value.visible) connection?.answer(id, yes)
    }

    @Synchronized fun cancel(newSession: Boolean = false) {
        if (!mutable.value.visible) return // a socket kept open for deletes after leaving takes nothing new
        connection?.cancel(newSession)
        if (newSession) mutable.update { it.copy(visitTurns = emptyList(), typedEcho = "", typedEchoFresh = false) }
    }

    @Synchronized fun stopPlayback() {
        // Invalidate synthesis, interruption, level and drain callbacks before stopping adapters.
        ++playbackVersion
        relaySpeech.released()?.let { speech ->
            mutable.value.profile?.endpoint?.url?.let { endpoint ->
                relaySession.perform(endpoint, relayForeground) { it.voiceStopSpeech(speech) }
            }
        }
        speech?.cancel()
        clientAudio = false
        val previous = playback
        playback = null
        mutable.update {
            it.copy(
                preparingSpeech = false,
                speaking = false,
                playbackLevel = 0f,
                playbackVersion = playbackVersion
            )
        }
        previous?.stop()
    }

    @Synchronized fun notice(value: String) {
        if (mutable.value.visible) mutable.update { it.copy(error = value.take(256)) }
    }

    /**
     * Leaving the chat. The Undo window ends first: its deletes reach the controller before anything closes. Audio, the
     * microphone and the stock chat stop now. While the controller still has delete work, only the socket and the Relay
     * session stay ([drainDeletes]) and close by themselves; otherwise the visit closes at once, exactly as before.
     */
    @Synchronized fun hide() {
        if (deleteDrain.draining) return // already left: the drain closes the socket by itself
        val committed = pendingDeletes.batch.value != null
        commitDeletesThenClose(pendingDeletes) { if (!drainDeletes(committed)) closeVisit() }
    }

    /** Every other ending (another profile, a reconnect, a withdrawn lease): commit, then close at once. */
    @Synchronized private fun closeNow() = commitDeletesThenClose(pendingDeletes) { closeVisit() }

    /**
     * Starts a drain when deletes still need this connection: false when nothing does (the caller closes now). Its end
     * is decided by [DeleteDrain] on the controller's views, and by a timer at [DELETE_GRACE_MS]; the close itself is
     * [closeVisit], the same close as always.
     */
    private fun drainDeletes(committed: Boolean): Boolean {
        val current = mutable.value
        val endpoint = current.profile?.endpoint?.url ?: return false
        val recording = relayHold.current != null || recordingRequested ||
            current.connection.conversation.mode == ConversationMode.LISTENING
        if (!current.visible ||
            !drainOnLeave(committed, current.relay, connection?.relayTransport != null, recording)
        ) {
            return false
        }
        val drain = ++drainSerial
        // Posted after the batch just committed, so the answer counts it. Relay speech ends: nothing may speak now.
        val asked = relaySession.perform(endpoint, relayForeground) { controller ->
            controller.voiceSpeaker(null)
            controller.deleteWork { pending -> main.post { drainAnswered(drain, pending) } }
        }
        if (!asked) return false
        leaveKeepingSocket()
        deleteDrain.begin()
        drainSettled = false
        val timer = Runnable { drainTimedOut(drain) }
        drainTimer = timer
        main.postDelayed(timer, DELETE_GRACE_MS)
        return true
    }

    /**
     * [closeVisit] without its socket and Relay session. Hidden first, so every callback of the visit is fenced
     * ([active] is false); then the microphone, playback and speech synthesis stop. The epoch stays: the same chat
     * shown again carries on with this connection, and [closeVisit] invalidates everything when the drain ends.
     */
    private fun leaveKeepingSocket() {
        mutable.update { it.copy(visible = false) }
        inboxPending = null
        inboxInputResult = null
        recordingToken = null
        recordingRequested = false
        relayHold.drop()
        recordingFeedback?.invalidate()
        capture?.stop()
        preparing?.cancel(true)
        preparing = null
        preparation.queue.clear()
        stopPlayback()
        speech?.close()
        speech = null
        replayRecorder.clear()
        walkingReply = null
        mutable.update {
            it.copy(
                sending = false,
                speaking = false,
                playbackLevel = 0f,
                recordingStartedAt = null,
                replayReady = false,
                moreReady = false,
                output = PlaybackOutput.UNKNOWN,
                playbackStop = null,
                playbackStopAtMs = 0
            )
        }
    }

    /** The controller answered after the leave's own commit: from now on each of its views may end the drain. */
    @Synchronized private fun drainAnswered(drain: Long, pending: Boolean) {
        if (drain != drainSerial || !deleteDrain.draining) return
        drainSettled = true
        drainProgress(pending && deletesCanFinish(relay.currentState))
    }

    /** A controller view while hidden. Views published before the leave's commit was counted are ignored. */
    @Synchronized private fun relayDrainChanged(ui: RelayUiState) {
        if (!drainSettled || ui.foregroundSession != relayForeground) return
        drainProgress(deletesCanFinish(ui))
    }

    @Synchronized private fun drainTimedOut(drain: Long) {
        if (drain == drainSerial) drainProgress(true)
    }

    private fun drainProgress(pending: Boolean) {
        if (deleteDrain.shouldClose(pending)) closeVisit()
    }

    /** No drain waits any more: its timer and late answers are dropped. */
    private fun endDrain() {
        deleteDrain.cancel()
        drainSettled = false
        drainLatest = null
        drainTimer?.let { main.removeCallbacks(it) }
        drainTimer = null
    }

    /** True while [version]'s socket is kept open after [hide] for deletes: nothing of it is shown. */
    private fun drainingSocket(version: Long): Boolean = epoch == version && deleteDrain.draining

    /**
     * The same profile's chat is shown again during a drain: the close is cancelled and the visit carries on as a
     * normal visible session on the same socket, lease and Relay session. Nothing reconnects and nothing is reset.
     */
    private fun resumeDrain(profile: EndpointProfile, page: CatalogPage?): Boolean {
        val current = mutable.value
        val socket = connection
        if (!deleteDrain.draining || current.visible || current.profile != profile ||
            current.page?.key != page?.key || socket == null ||
            !PhoneRelay.current(getApplication(), relayForeground)
        ) {
            return false
        }
        val held = drainLatest
        endDrain()
        if (held != null) {
            // A fresh snapshot of where the connection is now. The visit history stays: leaving during a drain kept it
            // (only closeVisit clears it), so a quick return to the same chat shows this visit's earlier turns again.
            saved.getValue(profile.endpoint.url).reply = held.conversation.reply.take(32768)
            mutable.update { it.copy(connection = held) }
        }
        val ui = relay.currentState.takeIf { it.foregroundSession == relayForeground } ?: current.relay
        mutable.update { it.copy(page = page, visible = true, mediaMuted = mediaMuted(), relay = ui) }
        // Relay speech was withdrawn on leaving; this socket negotiated Relay, so it returns as startConnection set it.
        if (socket.relayTransport != null) {
            relaySession.perform(profile.endpoint.url, relayForeground) {
                it.voiceSpeaker(relaySpeaker(epoch)) { walking.enabled.value }
            }
        }
        relayVoiceChanged(ui)
        return true
    }

    private fun closeVisit() {
        endDrain()
        inboxPending = null
        inboxInputResult = null
        ++epoch // Invalidate observers before stopping adapters or closing the socket.
        recordingToken = null
        recordingRequested = false
        relayHold.drop()
        recordingFeedback?.invalidate()
        recordingFeedback = null
        capture?.stop()
        preparing?.cancel(true)
        preparing = null
        preparation.queue.clear()
        stopPlayback()
        speech?.close()
        speech = null
        replayRecorder.clear()
        walkingReply = null
        relaySession.hide()
        connection?.relayTransport?.invalidatePending()
        connection?.close()
        PhoneRelay.release(getApplication(), relayForeground)
        capture = null
        playback = null
        connection = null
        val current = mutable.value
        val reply = current.profile?.let { saved[it.endpoint.url]?.reply }.orEmpty()
        mutable.value = current.copy(
            sessionVersion = epoch,
            visible = false,
            sending = false,
            speaking = false,
            playbackLevel = 0f,
            recordingStartedAt = null,
            replayReady = false,
            moreReady = false,
            output = PlaybackOutput.UNKNOWN,
            playbackStop = null,
            playbackStopAtMs = 0,
            visitTurns = emptyList(),
            typedEcho = "",
            typedEchoFresh = false,
            connection = ConnectionState(conversation = ConversationState(reply = reply))
        )
    }
    // -- Relay mode (explicit, per profile; every control below is a deliberate user action) --------------------------

    /** Turns Relay on or off for this profile. The capability is negotiated per socket, so a live connection restarts. */
    @Synchronized fun relayEnable(on: Boolean) {
        // An explicit choice, on or off, settles this profile's default for good.
        mutable.value.page?.key?.let { key ->
            val action = relayDefaultAction(
                shouldDefault = relayDefaults.shouldDefaultOn(key),
                tls = mutable.value.profile?.endpoint?.isTls == true,
                enabledNow = false,
                capRefused = false,
                userChose = true
            )
            if (action == RelayDefaultAction.MARK) relayDefaults.markDefaulted(key)
        }
        requestRelay(on)
    }

    private var reopeningForRelay = false

    private fun requestRelay(on: Boolean) {
        val current = mutable.value
        val profile = current.profile ?: return
        if (on && !profile.endpoint.isTls) {
            notice("Relay conversations require a wss endpoint.")
            return
        }
        if (!current.visible) return
        val foreground = relayForeground
        val version = epoch
        relaySession.enable(on, profile.endpoint.url, foreground)
        val live = connection != null
        mutable.update { it.copy(relayRequested = on && !live) }
        relayPrepare.execute {
            val known = runCatching { vault.identity(profile.endpoint, create = false) }.getOrNull()
            if (known != null) {
                relaySession.prepare(
                    profile.endpoint.url,
                    foreground,
                    relayIdentity(profile, known)
                )
            }
            if (live) {
                synchronized(this) {
                    if (active(version) && relayForeground == foreground &&
                        mutable.value.profile == profile
                    ) {
                        reopeningForRelay = true
                        try {
                            open(profile, current.page)
                        } finally {
                            reopeningForRelay = false
                        }
                        connect()
                    }
                }
            }
        }
    }

    /** Each rendered control captures its foreground lease; stale Compose callbacks cannot act on a replacement. */
    @Synchronized internal fun relayActions(): RelayActions {
        val endpoint = mutable.value.profile?.endpoint?.url ?: return RelayActions.NONE
        val foreground = relayForeground
        // Only while the chat is shown: a socket kept open for deletes after leaving takes nothing new.
        fun run(action: (RelayController) -> Unit) = synchronized(this) {
            mutable.value.visible && relaySession.perform(endpoint, foreground, action)
        }
        return RelayActions(
            enable = { on ->
                synchronized(this) {
                    if (mutable.value.visible && relayForeground == foreground &&
                        mutable.value.profile?.endpoint?.url == endpoint
                    ) {
                        relayEnable(on)
                    }
                }
            },
            refresh = { run { it.refreshConversations() } },
            more = { run { it.loadMoreConversations() } },
            create = { title -> run { it.create(title.ifBlank { null }) } },
            discardCreate = { run { it.discardCreate() } },
            select = { id -> run { it.select(id) } },
            leave = { run { it.leave() } },
            check = { id -> run { it.check(id) } },
            resend = { id -> run { it.resend(id) } },
            abandon = { id -> run { it.abandon(id) } },
            clearSettled = { run { it.clearSettled() } },
            review = { run { it.acceptReview() } },
            reauthorize = { run { it.reauthorize() } },
            retryStorage = { run { it.retryStorage() } },
            searchOnline = { query, filter -> run { it.searchOnline(query, filter) } },
            editMetadata = { id, title, bookmark -> run { it.editMetadata(id, title, bookmark) } },
            retryMetadata = { id -> run { it.retryMetadata(id) } },
            abandonMetadata = { id -> run { it.abandonMetadata(id) } },
            // A committed batch the controller cannot take (the lease went to another owner) is never dropped silently:
            // it counts as not sent for this profile, and nothing is sent.
            deleteConversations = { ids ->
                if (!run { it.deleteConversations(ids) }) relaySession.notSent(endpoint, ids.distinct().size)
            },
            deleteAgain = { id -> run { it.deleteAgain(id) } },
            acknowledgeDeletesNotSent = { run { it.acknowledgeDeletesNotSent() } },
            searchRetained = { query -> run { it.searchRetained(query) } },
            openRetained = { id -> run { it.openRetained(id) } },
            closeRetained = { run { it.closeRetained() } },
            reviewCache = { id -> run { it.reviewCache(id) } },
            confirmCacheReview = { rendered -> run { it.confirmCacheReview(rendered) } },
            cancelCacheReview = { run { it.cancelCacheReview() } },
            retention = { days -> run { it.setHistoryRetention(days) } },
            listWake = { run { it.listWakeTargets() } },
            wake = { id -> run { it.wake(id) } },
            clearVoiceNotes = { run { it.clearVoiceNotes() } },
            // Stop always reaches the controller, even when the phone never started playing that reply.
            stopSpeech = { run { it.voiceStopSpeech(null) } },
            draft = { text ->
                synchronized(this) {
                    if (mutable.value.profile?.endpoint?.url == endpoint) relayDraft(text)
                }
            }
        )
    }

    fun refreshMediaVolume() {
        val muted = mediaMuted()
        mutable.update { if (it.visible) it.copy(mediaMuted = muted) else it }
    }

    private fun mediaMuted(): Boolean {
        val manager = getApplication<Application>().getSystemService(
            android.media.AudioManager::class.java
        )
        return manager.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) == 0 ||
            manager.isStreamMute(android.media.AudioManager.STREAM_MUSIC)
    }

    private fun active(version: Long): Boolean = epoch == version && mutable.value.visible
    override fun onCleared() {
        // A drain under way (the app was closed right after leaving the chat) still closes by itself: work done, its
        // grace, or another owner taking the lease. Anything else closes now.
        synchronized(this) { if (!deleteDrain.draining) closeNow() }
        preparation.shutdownNow()
        relayPrepare.shutdownNow()
        super.onCleared()
    }
}
