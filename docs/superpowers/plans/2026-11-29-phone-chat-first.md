# Phone chat-first redesign Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Rebuild the phone's per-profile screen as Layout A "chat first": a full-screen chat thread, a Conversations page with delete/Undo/multi-select, a profile page and a connection sheet. Ship it as 0.2.8-beta.

**Architecture:** The `"conversation"` destination in `MainActivity` stays, so the phone connection keeps its lifetime. Inside it, a new `chat/` package holds three in-chat routes (CHAT, CONVERSATIONS, PROFILE) and a connection bottom sheet. Logic that decides what to show (banner priority, status wording, thread items, list sections, undo window, Relay default) lives in plain Kotlin files with JVM unit tests. Composables only render it. Delete is a durable intent in the protocol module, built on rename's `MetadataIntent` plumbing.

**Tech Stack:** Kotlin, Jetpack Compose with Material 3, JUnit 4 (JVM unit tests), Gradle.

**Spec:** `docs/superpowers/specs/2026-11-29-phone-chat-first-design.md`. Read it fully before any task; every task's requirements include it. The prior proposal is `~/Documents/quantum-relay-design/2026-11-27-profile-redesign/proposal.md`, and `mockup.html` beside it shows the look.

## Global Constraints

- **Colors:** only through `MaterialTheme.colorScheme`. No hex values in new code and no new `AppearanceTokens`. The role table is in the spec, under Constraints.
- **Appearances:** every new screen must work in Light, Dark and Electronic Moonlight. Body text needs at least 4.5:1 contrast.
- **Touch targets:** 48 dp minimum. The approval buttons and the Stop button are 48 dp tall.
- **Accessibility:**
  - Section headings use `Modifier.semantics { heading() }`.
  - Every swipe has a menu equivalent.
  - The status line and voice captions stay live regions.
  - The mic keeps its TalkBack tap-to-record action.
- **Protocol module:** no Android imports in `protocol/`.
- **Relay wording:** the safety texts (profile-changed review, allow again, wake confirm, cache review) keep every word.
- **Relay behavior:** nothing runs by itself. Resume, wake, reviews and sending stay taps.
- **Tests that must keep passing:** protocol 1,035, mobile 273, client 23, wear 18.
  - Run: `./gradlew :protocol:test :client:testDebugUnitTest :mobile:testDebugUnitTest :wear:testDebugUnitTest`
  - Lint: `./gradlew :mobile:lintDebug` must report 0 errors and 0 warnings.
- **Repo rules:** no personal endpoints, names or art in the repo. Test fixtures use made-up names ("Ada", "Example box").
- **Git:** work on branch `relay/delivery`, commit after each task, and never push.
- **Spelling:** American English in all copy.
- **New UI files** go in package `dev.quantumink.hermesgadget.mobile.chat`, under `mobile/src/main/kotlin/dev/quantumink/hermesgadget/mobile/chat/`. Their tests go in `mobile/src/test/kotlin/dev/quantumink/hermesgadget/mobile/chat/`.
- **In-between states:** a task may leave the UI rough. It must still build and pass all tests.

## Review Focus

1. **Leaving the chat, locking the phone or switching profile while "Deleted · Undo" shows.** The batch must be sent, through the actions of the profile it was started on, before the connection closes. It must never go to the next profile. Pinned in Task 8 (`commitUsesSendCapturedAtStart`) and Task 9 (hide ordering).
2. **The process dies inside the Undo window.** Nothing is sent, and the rows return. Pinned in Task 8 (`nothingPersisted`) and Task 7 (`queuedDeletesAreNotPersisted`).
3. **A list refresh or reconnect while a delete is in flight or queued.** The row must not reappear. Pinned in Task 7 (`refreshWhileDeleteInFlightDoesNotResurrectRow`).
4. **The same text sent twice in a saved conversation.** Bubbles must neither duplicate nor vanish. Pinned in Task 5 (`sameTextTwiceMatchesEachLineOnce`).
5. **The first run of 0.2.8 before the catalog loads.** It must not record an empty "known" set and then switch Relay on for every existing profile. Pinned in Task 10 (`seedWaitsForStoredCatalog`).

---

### Task 1: Playback stop reasons

**Files:**
- Modify: `client/src/main/kotlin/dev/quantumink/hermesgadget/client/PcmAudio.kt`. The `PcmPlayback` constructor (line ~171) and every `interrupt(playback)` call (~256, 291, 385, 449, 462).
- Modify: `wear/src/main/kotlin/dev/quantumink/hermesgadget/wear/GadgetService.kt:241`. Adapt the lambda and ignore the reason.
- Modify: `mobile/src/main/kotlin/dev/quantumink/hermesgadget/mobile/PhoneConversation.kt`. The playback factory (~101) and the interruption callback (~795-806).
- Create: `mobile/src/main/kotlin/dev/quantumink/hermesgadget/mobile/chat/ChatText.kt`
- Test: `mobile/src/test/kotlin/dev/quantumink/hermesgadget/mobile/chat/ChatTextTest.kt`

**Interfaces:**
- Produces, in the client module:
  - `enum class PlaybackStop { FOCUS_LOST, HEADPHONES, FELL_BEHIND, ERROR }`
  - `PcmPlayback(..., onInterrupted: (PlaybackStop) -> Unit, ...)`
- Produces, in mobile: `internal fun playbackStopText(stop: PlaybackStop): String`
- Produces two new `PhoneConversationState` fields:
  - `val playbackStop: PlaybackStop? = null`
  - `val playbackStopAtMs: Long = 0`

  They are set when playback interrupts itself. `playbackStop` is cleared when the next playback starts, on a new session, and on hide. The generic `notice("Playback interrupted.")` call is removed.

- [ ] **Step 1: Write the failing test** `ChatTextTest.playbackStopTextNamesEachReason`:

```kotlin
assertEquals("Stopped: another app took the audio.", playbackStopText(PlaybackStop.FOCUS_LOST))
assertEquals("Stopped: headphones or Bluetooth disconnected.", playbackStopText(PlaybackStop.HEADPHONES))
assertEquals("Stopped: the phone couldn't keep up.", playbackStopText(PlaybackStop.FELL_BEHIND))
assertEquals("Stopped: playback error.", playbackStopText(PlaybackStop.ERROR))
```

- [ ] **Step 2: Run it and confirm it fails.** Run `./gradlew :mobile:testDebugUnitTest --tests '*ChatTextTest*'`. Expected: compilation fails, because `PlaybackStop` is unresolved.
- [ ] **Step 3: Implement.**
  - Map each `interrupt` site to a reason:
    - audio-focus loss → `FOCUS_LOST`
    - `ACTION_AUDIO_BECOMING_NOISY` → `HEADPHONES`
    - queue overflow or underrun stall → `FELL_BEHIND`
    - `AudioTrack` write/exception failure → `ERROR`
  - The first reason queued wins. That is the existing `interruptionQueued` guard.
  - `PhoneConversation` stores the reason and `System.currentTimeMillis()` in the new fields.
- [ ] **Step 4: Run it and confirm it passes.** Run the same command, then the full test command from Global Constraints. Expected: all pass.
- [ ] **Step 5: Commit.** `git commit -m "feat(phone): say why playback stopped (focus, headphones, fell behind, error)"`

---

### Task 2: Chat chrome logic (banner, status line, bubble status)

**Files:**
- Create: `mobile/src/main/kotlin/dev/quantumink/hermesgadget/mobile/chat/ChatChrome.kt`
- Test: `mobile/src/test/kotlin/dev/quantumink/hermesgadget/mobile/chat/ChatChromeTest.kt`

**Interfaces:**
- Consumes: the existing text helpers in `RelayPage.kt` (`relayNoticeText`, `relayStorageText`, `relayStoppedText`, `relayReasonText`) and `PhoneConversationState`.
- Produces:

```kotlin
internal enum class BannerKind { PROFILE_CHANGED, ACCESS_REMOVED, OFFLINE, PAIRING, STORAGE, UNSAVED, DELETE_FAILED, NOTICE }
internal enum class BannerAction { REVIEW, ALLOW_AGAIN, CONNECT, CHECK_AGAIN, SAVE_AGAIN, SHOW }
internal data class ChatBanner(val kind: BannerKind, val text: String, val action: BannerAction?)
internal fun chatBanner(state: PhoneConversationState, failedDeletes: Int = 0): ChatBanner?
internal fun chatStatusLine(state: PhoneConversationState): String
internal enum class TurnAction { CHECK, SEND_AGAIN, STOP_TRACKING, CLEAR }
internal data class BubbleStatus(val text: String, val actions: List<TurnAction>)
internal fun bubbleStatus(turn: TurnView): BubbleStatus
```

- **`chatBanner` priority** follows enum order. Sources:

  | Kind | Condition | Action |
  |---|---|---|
  | PROFILE_CHANGED | `relay.phase == REVIEW_REQUIRED` | REVIEW |
  | ACCESS_REMOVED | `STOPPED` | ALLOW_AGAIN |
  | OFFLINE | connection OFFLINE or ERROR | CONNECT (only when `endpoint.isTls`; otherwise null, with the text "Phone conversations require a wss endpoint.") |
  | PAIRING | `pairingCode` not blank | none |
  | STORAGE | `STORAGE_PROBLEM` | CHECK_AGAIN |
  | UNSAVED | `relay.unsaved` | SAVE_AGAIN |
  | DELETE_FAILED | `failedDeletes >= 2` | SHOW |
  | NOTICE | the first non-blank of `relayNoticeText(relay.notice)`, `state.error`, `connection.error`, `conversation.notice` | none |

  The DELETE_FAILED text is "$failedDeletes conversations weren't deleted".

- **`chatStatusLine`**, first match wins:
  1. "Listening…"
  2. "Preparing voice…"
  3. "Speaking…"
  4. "Needs your OK" (when `conversation.prompt != null && canAnswer`)
  5. "Working…" (when `conversation.busy || relay.busy`)
  6. "Offline" (OFFLINE or ERROR)
  7. "Connecting…" (CONNECTING, or not paired)
  8. "Phone copy · read only" (when `retainedSelected != null`)
  9. `relay.selected?.title ?: "Untitled"` (when selected)
  10. "Quick chat"
- **`bubbleStatus`** follows the spec's table exactly. An action appears only when its flag allows it: CHECK needs `canCheck`, SEND_AGAIN needs `canResend`, and STOP_TRACKING needs `canAbandon`. `previousProfile` → `("From an earlier profile", [CLEAR])`.

- [ ] **Step 1: Write the failing tests** in `ChatChromeTest`. Build states with `PhoneConversationState(...)` and `RelayUiState(...)` copies.
  - `profileChangedBeatsOffline`: `chatBanner(...)!!.kind == PROFILE_CHANGED` when phase is REVIEW_REQUIRED and the connection is OFFLINE.
  - `offlineOnTlsOffersConnect`: `action == CONNECT`. `offlineWithoutTlsHasNoActionAndExplains`: `action == null`, text "Phone conversations require a wss endpoint.".
  - `readyHasNoBanner`: `null`.
  - `oneFailedDeleteIsNotABannerTwoAre`: `failedDeletes = 1` → null. `2` → text "2 conversations weren't deleted".
  - `speakingBeatsTitle`: "Speaking…". `promptWaitingSaysNeedsYourOk`: "Needs your OK". `idleSavedShowsTitle`: "Dentist reschedule". `idleQuickChat`: "Quick chat".
  - `uncertainWithAllFlags`: `BubbleStatus("Not confirmed", [CHECK, SEND_AGAIN, STOP_TRACKING])`. `uncertainWithNoFlags`: actions empty.
  - `completedIsAnswered`: `BubbleStatus("Answered", [])`. `previousProfileClears`: `BubbleStatus("From an earlier profile", [CLEAR])`.
  - `everyTurnStatusHasText`: no `TurnStatus` entry maps to blank text.
- [ ] **Step 2: Run them and confirm they fail.** Run `./gradlew :mobile:testDebugUnitTest --tests '*ChatChromeTest*'`. Expected: compilation fails.
- [ ] **Step 3: Implement** the four functions in `ChatChrome.kt`.
- [ ] **Step 4: Run them and confirm they pass.**
- [ ] **Step 5: Commit.** `git commit -m "feat(phone): chat banner priority, status line and bubble status logic"`

---

### Task 3: Shell: top bar, in-chat routes, ⋮ menu, connection sheet, profile page

**Files:**
- Create in `chat/`:
  - `ChatScreen.kt`: `internal enum class ChatRoute { CHAT, CONVERSATIONS, PROFILE }` and the route host.
  - `ChatTopBar.kt`, `ChatMenu.kt`, `BannerSlot.kt`, `ConnectionSheet.kt`, `ProfilePage.kt`
- Modify: `ConversationPage.kt`.
  - `ConversationContent` hosts `ChatScreen`.
  - The old header row, inline error texts and "Phone connection" `AlertDialog` are removed. Their content moves to `ChatTopBar`, `BannerSlot` and `ConnectionSheet`.
- Modify: `ConnectionHealthDialog.kt`. Extract its body as `@Composable internal fun ConnectionHealthContent(snapshot, speaking, preparingSpeech, shareAllowed)`. The dialog keeps using it, and the sheet's "Details" uses it.
- Modify: `MainActivity.kt`.
  - The bottom bar is hidden when `destination == "conversation"`.
  - Pass `openSpeechSettings: () -> Unit` into `ConversationPage`. It reuses the existing per-profile speech navigation (`speechProfileKey`).
- Modify: `RelayPage.kt`. Make `RetainedHistoryControls`' retention and cache-review parts reusable as `internal fun PhoneCopiesControls(relay, actions)`, without changing any words.

**Interfaces:**
- Consumes: `chatBanner`, `chatStatusLine` (Task 2), `WakeControls(relay, actions)`, `DirectoryPortrait`, `speakerName`.
- Produces:

```kotlin
@Composable internal fun ChatScreen(
    state: PhoneConversationState, page: CatalogPage?, actions: ChatActions,
    relayActions: RelayActions, walking: WalkingActions?, setWalking: ((Boolean) -> Unit)?,
    handoff: ((HandoffSource, String) -> Unit)?, openSpeechSettings: () -> Unit,
    chatBody: @Composable (Modifier) -> Unit
)
internal class ChatActions(val connect: () -> Unit, val back: () -> Unit, val newSession: () -> Unit,
    val record: () -> Unit, val finish: () -> Unit, val cancelRecording: () -> Unit, val stopVoice: () -> Unit,
    val cancelTurn: () -> Unit, val draft: (String) -> Unit, val send: () -> Unit, val answer: (String, Boolean) -> Unit)
```

  In this task, `chatBody` is today's content column: transcript, reply, `RelaySection` and composer, minus the moved pieces. Task 6 replaces it.

- **Top bar:**
  - Left to right: back, the square portrait (`DirectoryPortrait`), and the name with `chatStatusLine` under it as a live region.
  - Tapping the portrait or name opens PROFILE. Tapping the status line while it reads "Offline" or "Connecting…" opens the sheet.
  - Icons: Conversations (opens CONVERSATIONS) and ⋮.
  - It collapses when the keyboard is open and `maxHeight < 160.dp`, as today.
- **⋮ menu** items:
  - New conversation (`relayActions.create("")` behind the existing optional-name dialog)
  - Hand off… (today's picker)
  - Walking mode toggle
  - Rename, Bookmark and Delete, only when `relay.selected != null`. Delete is wired in Task 9; until then it is hidden.
  - Clear finished (`clearSettled`)
  - Leave conversation (`leave`)
  - Start over (`newSession`, enabled when `paired && !listening`)
  - Connection & health
- **Connection sheet:** a `ModalBottomSheet` with the spec's order of contents. Details uses `ConnectionHealthContent`. Share a report reuses the dialog's preview/copy/share flow.
- **Profile page:**
  - It follows the spec's sections, with headings.
  - Under the header are four buttons: Chat (back to CHAT), New conversation, Hand off and Wake box. Wake box scrolls to `WakeControls`.
  - The saved-conversations switch calls `relayActions.enable(!on)`, where `on = relay.enabled || relayRequested`.
  - The page also holds `PhoneCopiesControls`, the walking switch, Speech providers (`openSpeechSettings`), the server-voice note, Connection & health, `WakeControls`, Start over, and About (endpoint URL, catalog status).
- **Back handling:** a `BackHandler` inside `ChatScreen` takes PROFILE or CONVERSATIONS back to CHAT, and the sheet back to closed. CHAT back still goes through `MainActivity` to Profiles.
- **Conversations route:** until Task 9, it renders today's `RelaySection` in a scrolling column.

- [ ] **Step 1: Implement** the files above. Move the content; don't change any Relay wording.
- [ ] **Step 2: Build and test.** Run `./gradlew :mobile:assembleDebug :mobile:testDebugUnitTest :mobile:lintDebug`. Expected: BUILD SUCCESSFUL, all tests pass, and lint reports 0 errors and 0 warnings.
- [ ] **Step 3: Check on the emulator** (see "Emulator checks" at the end). From Profiles, opening a profile shows the top bar and no bottom tabs. The name opens the profile page, back returns to the chat, back again goes to Profiles, and ⋮ → Connection & health opens the sheet.
- [ ] **Step 4: Commit.** `git commit -m "feat(phone): chat top bar, menu, connection sheet and profile page"`

---

### Task 4: Quick chat keeps this visit's turns

**Files:**
- Create: `mobile/src/main/kotlin/dev/quantumink/hermesgadget/mobile/chat/QuickChatHistory.kt`
- Modify: `PhoneConversation.kt`. Add `val visitTurns: List<ConversationState> = emptyList()` to `PhoneConversationState`, and archive or clear it at the hooks below.
- Test: `mobile/src/test/kotlin/dev/quantumink/hermesgadget/mobile/chat/QuickChatHistoryTest.kt`

**Interfaces:**

```kotlin
internal object QuickChatHistory {
    const val MAX_TURNS = 30
    const val PICTURES_KEPT = 5
    fun archive(history: List<ConversationState>, current: ConversationState): List<ConversationState>
}
```

- **What `archive` does:**
  - It appends a copy of `current` only when `transcript` or `reply` is not blank.
  - The copy carries `prompt = null` and `canAnswer = false`, because past approvals are never answerable.
  - It keeps the newest `MAX_TURNS`.
  - Only the newest `PICTURES_KEPT` archived turns keep `picture`; older ones get `picture = null`.
- **Hooks:**
  - `PhoneConversation` archives the visible exchange right before a new user turn starts: a typed `send()` and the start of a stock recording. That is, when `visitTurns` gets `archive(visitTurns, connection.conversation)`.
  - It sets `visitTurns = emptyList()` on `hide()`, on a new session (`cancel(true)`), and on a profile change.
  - It is memory only and is never written anywhere.

- [ ] **Step 1: Write the failing tests:**
  - `archivesTranscriptAndReply`: one turn archived, with the same `transcript` and `reply`.
  - `ignoresEmptyCurrent`: the history is unchanged.
  - `archivedPromptIsNotAnswerable`: `prompt == null` and `!canAnswer`.
  - `capsAtThirtyDroppingOldest`: after 31 archives, size is 30, and the first is turn #2.
  - `onlyFiveNewestKeepPictures`: after 7 archives with pictures, `count { it.picture != null } == 5`, and the 5 are the newest.
  - In an existing `PhoneConversation` harness (see `PhoneRelaySessionTest`/`PhoneReconnectTest`): `visitTurnsClearOnHideAndNewSession`.
- [ ] **Step 2: Run them and confirm they fail.** Run `./gradlew :mobile:testDebugUnitTest --tests '*QuickChatHistoryTest*'`.
- [ ] **Step 3: Implement** `archive` and the hooks.
- [ ] **Step 4: Run them and confirm they pass,** then run the full mobile tests.
- [ ] **Step 5: Commit.** `git commit -m "feat(phone): quick chat keeps this visit's turns on screen (memory only)"`

---

### Task 5: Outbox bubbles for saved conversations

**Files:**
- Modify: `protocol/src/main/kotlin/dev/quantumink/hermesgadget/protocol/relay/session/RelayUi.kt`.
  - Add `val text: String` (the full turn text) and `val sentAtMs: Long` (server-time ms when the turn was minted, from its request id's UUIDv7 timestamp) to `TurnView`.
  - `toString` stays redacted.
- Modify: `RelayController.kt` where `TurnView`s are built. Fill both new fields.
- Create: `mobile/src/main/kotlin/dev/quantumink/hermesgadget/mobile/chat/ThreadItems.kt`
- Test: `mobile/src/test/kotlin/dev/quantumink/hermesgadget/mobile/chat/ThreadItemsTest.kt`, plus one protocol test, `turnViewCarriesFullTextAndSentTime`, in an existing turn test file (for example `RelayControllerFlowTest`).

**Interfaces:**

```kotlin
internal sealed interface ThreadItem {
    data class Line(val line: TranscriptLine, val answered: Boolean = false) : ThreadItem
    data class Outbox(val turn: TurnView, val status: BubbleStatus) : ThreadItem
}
internal fun relayThread(transcript: List<TranscriptLine>, turns: List<TurnView>): List<ThreadItem>
internal fun previousProfileTurns(turns: List<TurnView>): List<TurnView>
```

- **What `relayThread` builds:**
  - First, every transcript line in order, as `Line`.
  - Then, for each turn with `!previousProfile`, ordered by `sentAtMs`:
    - If it is `FINISHED_COMPLETED` and a USER line exists with `text == turn.text` and `createdAtMs >= turn.sentAtMs` that no other turn has matched, it matches the newest such line and adds no `Outbox`.
    - Otherwise it adds `Outbox(turn, bubbleStatus(turn))`.
  - Only the newest matched line gets `answered = true`.
- `previousProfileTurns` returns those turns, for the single "From an earlier profile · Clear" line.

- [ ] **Step 1: Write the failing tests:**
  - `pendingTurnIsOutboxAtEnd`: the last item is `Outbox`, with status "Sending…".
  - `completedTurnMatchedMarksLineAnswered`: there is no `Outbox`, and the matching `Line.answered`.
  - `completedWithoutMatchStaysOutboxAnswered`: `Outbox` with status "Answered".
  - `sameTextTwiceMatchesEachLineOnce`: two completed turns with the same text and two matching lines → no `Outbox`, and only the last line `answered`. With one matching line → one `Outbox` remains, for the older turn.
  - `lineBeforeSentTimeDoesNotMatch`: `Outbox` remains.
  - `previousProfileTurnsExcluded`: absent from `relayThread`, present in `previousProfileTurns`.
- [ ] **Step 2: Run them and confirm they fail.** Run `./gradlew :mobile:testDebugUnitTest --tests '*ThreadItemsTest*' :protocol:test --tests '*turnViewCarriesFullTextAndSentTime*'`.
- [ ] **Step 3: Implement** the protocol fields and `ThreadItems.kt`.
- [ ] **Step 4: Run them and confirm they pass,** then run the full protocol and mobile tests.
- [ ] **Step 5: Commit.** `git commit -m "feat(relay): turn bubbles with status; full turn text in TurnView"`

---

### Task 6: The thread UI for both modes

**Files:**
- Create in `chat/`:
  - `ChatThread.kt`: a `LazyColumn` with bubbles, jump chips and stick-to-bottom.
  - `Bubbles.kt`
  - `ApprovalCard.kt`
  - `ActivityStrip.kt`: the speaking/working/walking strip and the stop-reason line.
  - `MessageBox.kt`: the shared field and round mic/send button.
- Modify: `RelayComposer.kt` and `ConversationControls.kt`. Both render through `MessageBox` with their existing behaviors.
  - The reply waveform, Stop voice, Cancel turn and walking buttons move into `ActivityStrip`.
  - The media-muted hint becomes a line above the box.
- Modify: `ConversationPage.kt`. `chatBody` becomes `ChatThread` plus the composer, and the old content column is deleted.

**Interfaces:**
- Consumes: `relayThread`, `previousProfileTurns` (Task 5), `QuickChatHistory`/`visitTurns` (Task 4), `playbackStopText`, `playbackStop`/`playbackStopAtMs` (Task 1), `bubbleStatus` (Task 2), and `StructuredReply`.
- **Bubbles:**
  - Your bubble is right-aligned, in `primaryContainer`. The bot bubble is left-aligned, in `surfaceContainerHigh`, with the bot's name.
  - The latest reply renders with `StructuredReply(...)`. Archived quick-chat replies also render with `StructuredReply`, keyed by the archived state.
  - Under each bot reply: copy and text view (and replay when walking).
  - Outbox bubbles show their `BubbleStatus` line, with actions as `TextButton`s wired to `check`/`resend`/`abandon`.
- **What the thread shows:**
  - Quick chat: `visitTurns`, then the live `conversation`.
  - Saved: `relayThread(relay.transcript, relay.turns)`, plus a "Loading the conversation" spinner while ATTACHING, and a `refreshOwed` banner action that reuses `select`.
  - Phone copy (`retainedSelected`): read only, with a "Phone copy · read only" banner, Close (`closeRetained`), and no message box.
- **Approval card:** full width, `surfaceContainerHighest` with a 2 dp `secondary` border, the label "Needs your OK", and Decline (left) and Approve (right). The buttons have `Modifier.weight(1f).heightIn(min = 48.dp)` with a 16 dp gap between them.
  - When the card is off screen, a chip above the box reads "<bot> needs your OK ↓". The same chip mechanism shows "New reply ↓" when new content arrives while you're scrolled up.
  - A prompt waiting on another device (`!canAnswer`) shows its text without buttons, plus "Waiting on another device".
- **Task-count chip:** when `relay.tasksWorking` or `tasksNeedInput` is above 0, a small chip under the banner slot reads "Working: N, needs input elsewhere: M". That is today's text.
- **Empty chat:** "What would you like to work on?". In Quick chat, when `relay.resumable != null`, a chip "Continue <title>" → `select(id)`.
- **Pairing card:** the code in `headlineMedium`, the command, and Copy.
- **Activity strip:**
  - Speaking: waveform, "Speaking…", and a filled Stop button (min 48 dp) at the right edge.
  - Working: "Working…" and Cancel.
  - Walking: today's Replay / Stop / Tell me more.
  - While `playbackStop != null && now - playbackStopAtMs < 6000`, it shows `playbackStopText`.
- **Message box:**
  - Placeholder "Message <bot>". The round button is the mic when the field is empty and Send when it has text.
  - When voice is unavailable, the mic is disabled. A tap shows the snackbar "Voice isn't available here. Type instead."
  - Hold-to-talk behavior is unchanged, including `VoiceRecordButton` and `VoiceMessageGesture`.
- **Previous profile:** one line "From an earlier profile · Clear" above the box. Clear uses the same action today's `TurnRow` uses for `previousProfile` turns.

- [ ] **Step 1: Implement** the files above.
- [ ] **Step 2: Build and test.** Run `./gradlew :mobile:assembleDebug :mobile:testDebugUnitTest :mobile:lintDebug`. Expected: success, with 0/0 lint.
- [ ] **Step 3: Check on the emulator.** Type in Quick chat twice: both exchanges stay on screen. In all three appearances, the bubbles, approval card and strip are readable (screenshots).
- [ ] **Step 4: Commit.** `git commit -m "feat(phone): one bubble thread for quick chat and saved conversations"`

---

### Task 7: Protocol: canonical conversation delete

**Files:**
- Modify: `protocol/src/main/kotlin/dev/quantumink/hermesgadget/protocol/relay/session/MetadataIntent.kt`
- Modify: `SnapshotCodec.kt`. Set `FORMAT_VERSION = 5` and write `bool(item.delete)` after the core byte. A format below 5 decodes as `delete = false`.
- Modify: `RelayController.kt`
  - Add `deleteConversations` and `deleteAgain`.
  - Branch `sendMetadata` and its reply handling for delete. The call type differs: `RelayCalls.delete(...)` returns `RelayCall<Deleted>`.
  - Add the in-memory queue and the conversation filter.
- Modify: `RelayUi.kt`. Add `ConversationItem.deleteBlock`.
- Modify: `mobile/.../RelayPage.kt` (`RelayActions`) and `PhoneConversation.kt` (`relayActions()`), adding the two new actions.
- Test: `protocol/src/test/kotlin/dev/quantumink/hermesgadget/protocol/relay/session/RelayConversationDeleteTest.kt`. Use `ControllerSupport.kt`/`Seeds.kt` like `RelaySearchMetadataTest`.

**Interfaces:**

```kotlin
// MetadataIntent: new last constructor parameter
val delete: Boolean = false     // delete intents have title == null && bookmarked == null
// MetadataStatus: new entry
BUSY                            // retryable (added to `retryable`)
enum class DeleteBlock { NONE, REFRESH_FIRST, TURN_RUNNING, UNAVAILABLE }
// ConversationItem: new field
val deleteBlock: DeleteBlock = DeleteBlock.UNAVAILABLE
// RelayController
fun deleteConversations(conversationIds: List<String>)
fun deleteAgain(conversationId: String)          // STALE_SNAPSHOT / UNAVAILABLE: new intent, fresh revision, new id
// existing retryMetadata(requestId) resends the SAME id for UNKNOWN / TRANSIENT / BUSY / PENDING
// RelayActions (mobile)
val deleteConversations: (List<String>) -> Unit = {}
val deleteAgain: (String) -> Unit = {}
```

- **How `deleteBlock` is decided:**
  - `UNAVAILABLE` unless the phase is READY or SELECTED, `supports(CONVERSATION_DELETE)` holds, `!unsaved`, and no intent exists for that conversation.
  - Otherwise `REFRESH_FIRST` when `revision < 1`.
  - `TURN_RUNNING` when this phone has a turn in that conversation in SENDING, UNCERTAIN, QUEUED or RUNNING.
  - Otherwise `NONE`.
  - Read-only rows (`!canContinue`) may be deleted.
- **What `deleteConversations` does:**
  - It ignores ids whose `deleteBlock != NONE`.
  - If the selected conversation is among them, it calls the existing leave path first.
  - It appends the rest to an in-memory `ArrayDeque` that is never persisted.
  - `pumpDeletes()` then writes the next queued id as a delete intent while `baseSection().intents.size < 16`, and sends it when `metadataSending == null`. It runs after every metadata answer. The intent carries a fresh `RequestIds.mint` and the row's `revision`.
- **Outcomes for delete:**

  | Answer | Result |
  |---|---|
  | `Success(Deleted)` | Remove the intent, owe `HistoryEviction(namespace, id, EvictionKind.DELETED)`, drop the row from `conversations`, call `evictOwed()` |
  | `BUSY` | Status `BUSY` |
  | `PERMISSION_DENIED` | Status `REFUSED`, keeping the existing STOP_AND_EVICT_SCOPE handling |
  | `CONFLICT` / `NOT_FOUND` | Status `STALE_SNAPSHOT`, then refresh the list. When the refreshed list lacks the row, clear the intent silently |
  | Lost or timed out | `UNKNOWN`, never resent automatically |

- **The list filter:** `conversations` as published excludes ids that are queued or have a PENDING delete intent. A refresh or reconnect never brings them back.

- [ ] **Step 1: Write the failing tests** (each asserts on the recorded transport calls and the published `RelayUiState`):
  - `deleteSendsCanonicalDeleteWithRowRevisionAndFreshRequestId`: the method is `relay.conversation.delete`, `scope == "canonical"`, and `expected_revision` equals the row's revision.
  - `acceptedDeleteRemovesRowClearsIntentAndOwesDeletedEviction`.
  - `batchSendsOneAtATimeInOrder`: a second call is sent only after the first answer.
  - `batchBeyondFreeIntentSlotsQueuesAndSendsAsSlotsFree`: with 14 rename intents stored and 5 deletes requested, at most 2 delete intents are stored at once, and all 5 are eventually sent.
  - `queuedDeletesAreNotPersisted`: restoring from the store after queuing shows the queued rows again, and no intent for them.
  - `lostAnswerIsNeverResentAutomatically`: after a reconnect, no second delete call is sent. `retryMetadata` resends the same `request_id`.
  - `conflictRowStillListedIsStaleAndDeleteAgainUsesFreshRevisionAndNewId`.
  - `conflictRowGoneFromRefreshedListClearsIntent`.
  - `busyRefusalIsBusyAndRetryable`.
  - `permissionDeniedIsRefused`.
  - `refreshWhileDeleteInFlightDoesNotResurrectRow`.
  - `deletingSelectedConversationLeavesItFirst`.
  - `turnInProgressBlocksDelete`: `deleteBlock == TURN_RUNNING`, and `deleteConversations` sends nothing.
  - `revisionBelowOneBlocksDelete`: `REFRESH_FIRST`.
  - `codecRoundTripsDeleteFlagAndDecodesFormat4AsEdit`.
- [ ] **Step 2: Run them and confirm they fail.** Run `./gradlew :protocol:test --tests '*RelayConversationDeleteTest*'`.
- [ ] **Step 3: Implement** as specified.
- [ ] **Step 4: Run them and confirm they pass,** then run `./gradlew :protocol:test`. Expected: all pass, including the existing metadata tests (`RelaySearchMetadataTest`, `RelayMetadataReplayTest`).
- [ ] **Step 5: Commit.** `git commit -m "feat(relay): canonical conversation delete as a durable intent, queued, never auto-resent"`

---

### Task 8: The Undo window

**Files:**
- Create: `mobile/src/main/kotlin/dev/quantumink/hermesgadget/mobile/chat/PendingDeletes.kt`
- Test: `mobile/src/test/kotlin/dev/quantumink/hermesgadget/mobile/chat/PendingDeletesTest.kt`

**Interfaces:**

```kotlin
internal fun undoWindowMs(recommendedMs: Int): Long        // max(5_000, recommendedMs)
internal fun deletedText(titles: List<String?>): String     // 1: "Deleted 'X'" ('Untitled' for null); n: "Deleted n"
internal class PendingDeletes(private val clock: () -> Long) {
    data class Batch(val ids: List<String>, val titles: List<String?>, val deadlineMs: Long)
    val batch: StateFlow<Batch?>
    val hidden: StateFlow<Set<String>>
    fun start(ids: List<String>, titles: List<String?>, windowMs: Long, send: (List<String>) -> Unit)
    fun undo()
    fun commitNow()
    fun tick()      // commits when clock() >= deadlineMs
}
```

- `start` first calls `commitNow()` on any batch already showing.
- `send` is captured per batch. It is the `relayActions.deleteConversations` of the profile the batch started on.
- After a commit or undo, `batch` is null. `hidden` keeps committed ids, because the controller filter (Task 7) now hides them. `hidden` drops undone ids.
- There is no persistence of any kind.

- [ ] **Step 1: Write the failing tests:**
  - `startHidesIdsAndShowsBatch`.
  - `undoRestoresAndSendsNothing`.
  - `tickBeforeDeadlineSendsNothing`.
  - `tickAtDeadlineSendsOnceWithIds`: a second `tick` doesn't send again.
  - `commitNowSendsImmediately`.
  - `newBatchCommitsPreviousFirst`.
  - `commitUsesSendCapturedAtStart`: batch A's send is recorded, and B's send never receives A's ids.
  - `nothingPersisted`: a new `PendingDeletes` has `batch == null`.
  - `undoWindowHonorsLongerRecommendedTimeout`: `undoWindowMs(30_000) == 30_000L` and `undoWindowMs(1_000) == 5_000L`.
  - `deletedTextWording`: `deletedText(listOf("Dentist reschedule")) == "Deleted 'Dentist reschedule'"`, `deletedText(listOf(null)) == "Deleted 'Untitled'"`, and `deletedText(listOf("a", "b", "c")) == "Deleted 3"`.
- [ ] **Step 2: Run them and confirm they fail.** Run `./gradlew :mobile:testDebugUnitTest --tests '*PendingDeletesTest*'`.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them and confirm they pass.**
- [ ] **Step 5: Commit.** `git commit -m "feat(phone): undo window for conversation deletes"`

---

### Task 9: Conversations page, delete flows and the chat's Delete

**Files:**
- Create in `chat/`:
  - `ConversationsPage.kt`: search, chips, sections, rows, swipe, selection mode, Undo snackbar, new conversation and the Relay-off card.
  - `ConversationListModel.kt`
- Modify:
  - `PhoneConversation.kt`
    - Own `val pendingDeletes = PendingDeletes(System::currentTimeMillis)`.
    - `hide()` calls `pendingDeletes.commitNow()` first, and the connection close is posted after the delete send on the controller's queue, so the send is written before the socket closes.
    - On a profile change, the old batch commits through its captured send before the switch.
  - `ChatScreen.kt`/`ChatMenu.kt`: the CONVERSATIONS route renders `ConversationsPage`, and the chat ⋮ Delete is wired (it leaves first; the controller handles that).
  - `ChatChrome.kt` callers: pass `failedDeletes`.
  - `RelayPage.kt`: delete `RelaySection`, `RelayOff`, `RelayReady`, `RelaySelected`, `RelayConversationRow`, `TurnList` and the other composables this page replaces. Keep `RelayActions`, every `*Text` helper, `WakeControls` and `PhoneCopiesControls`.
- Test: `mobile/src/test/kotlin/dev/quantumink/hermesgadget/mobile/chat/ConversationListModelTest.kt`

**Interfaces:**

```kotlin
internal enum class ListFilter { ALL, BOOKMARKED, NOT_BOOKMARKED, ON_THIS_PHONE }
internal data class ConversationSections(val bookmarked: List<ConversationItem>, val recent: List<ConversationItem>)
internal fun conversationSections(items: List<ConversationItem>, hidden: Set<String>): ConversationSections
internal fun relativeTime(nowMs: Long, thenMs: Long): String
internal enum class DeleteFix { DELETE_AGAIN_FRESH, DELETE_AGAIN_SAME }
internal data class DeleteLine(val text: String, val fix: DeleteFix?)
internal fun deleteLine(intent: MetadataIntent, bot: String): DeleteLine?   // null unless intent.delete
internal fun deleteBlockText(block: DeleteBlock): String?
```

- **`conversationSections`:** drops `hidden` ids, puts bookmarked first, and sorts each section by `updatedAtMs` descending.
- **`relativeTime`:**

  | Elapsed | Text |
  |---|---|
  | under 1 min | "Just now" |
  | under 60 min | "N min ago" |
  | under 24 h | "N h ago" |
  | under 48 h | "Yesterday" |
  | otherwise | "MMM d" (US locale) |

- **`deleteLine`:**

  | Status | Text | Fix |
  |---|---|---|
  | PENDING | null (hidden) | |
  | STALE_SNAPSHOT, UNAVAILABLE | "Not deleted: it changed on another device" | DELETE_AGAIN_FRESH |
  | BUSY | "Not deleted: $bot is still working in it. Try again when it's done." | DELETE_AGAIN_SAME |
  | REFUSED | "This phone isn't allowed to delete here." | null |
  | UNKNOWN, TRANSIENT, EXPIRED | "Delete not confirmed" | DELETE_AGAIN_SAME (button label "Delete again (it may already be deleted)") |

  DELETE_AGAIN_FRESH maps to `deleteAgain(id)`, and DELETE_AGAIN_SAME to `retryMetadata(requestId)`.
- **`deleteBlockText`:**

  | Block | Text |
  |---|---|
  | REFRESH_FIRST | "Refresh the list first" |
  | TURN_RUNNING | "Wait for the reply first" |
  | UNAVAILABLE | "Delete isn't available right now" |
  | NONE | null |

- **The page** follows the spec's Conversations page and Deleting sections:
  - Quick chat is pinned and can't be selected.
  - A row with a non-delete metadata intent shows today's rename status line under it, with "Retry same edit (may apply it)" and "Stop tracking edit". That is the existing `MetadataControls`/`MetadataIntents` content, moved per row.
  - "Load more", the `listUnavailableCount` line, and the pending create's "Creating…" row with Discard are at the end of the list.
  - Swiping left (`SwipeToDismissBox`, end-to-start) starts a one-row batch.
  - Long-press enters selection mode: checkboxes, "N selected", Select all over the loaded visible rows, Delete, and back to exit.
  - Every start goes through `pendingDeletes.start(ids, titles, undoWindowMs(recommended), relayActions.deleteConversations)`, where `recommended = accessibilityManager.getRecommendedTimeoutMillis(5_000, FLAG_CONTENT_TEXT or FLAG_CONTENT_CONTROLS)`.
  - A composable `LaunchedEffect` calls `tick()` every 250 ms while a batch shows.
  - The snackbar shows `deletedText(...)` with Undo.
  - The "On this phone" chip lists `relay.retained`, through `searchRetained`/`openRetained`; opening one goes to CHAT.
  - The Relay-off card shows today's off text, Turn on, and `relayReasonText(reason)`.
- **Copy change:** `relayReasonText(TOO_MANY_ENROLLMENTS)` becomes "This phone already uses saved conversations with 16 profiles."

- [ ] **Step 1: Write the failing tests:**
  - `bookmarkedFirstThenRecentByTime`.
  - `hiddenIdsDropped`.
  - `relativeTimeBuckets`: 30 s → "Just now", 10 min → "10 min ago", 2 h → "2 h ago", 30 h → "Yesterday", 5 days → a "MMM d" string.
  - `deleteLineForEachStatus`: one assertion per table row.
  - `nonDeleteIntentHasNoDeleteLine`.
  - `deleteBlockTexts`.
  - In the `PhoneConversation` harness: `hideCommitsPendingDeletesBeforeClosing`. The recorded controller calls show `deleteConversations` before the close.
- [ ] **Step 2: Run them and confirm they fail.** Run `./gradlew :mobile:testDebugUnitTest --tests '*ConversationListModelTest*'`.
- [ ] **Step 3: Implement** the model, the page and the wiring, and delete the replaced composables.
- [ ] **Step 4: Run everything.** Run the full test command and `:mobile:lintDebug`. Expected: all pass, 0/0.
- [ ] **Step 5: Check on the emulator** (a fake or real dev endpoint isn't required: use the Relay-off and empty states). The list renders in all three appearances, and selection mode enters and exits with back.
- [ ] **Step 6: Commit.** `git commit -m "feat(phone): conversations page with delete, undo and multi-select"`

---

### Task 10: Saved conversations on by default for new profiles

**Files:**
- Create: `mobile/src/main/kotlin/dev/quantumink/hermesgadget/mobile/RelayDefaults.kt`
- Modify: `MainActivity.kt` (seed at startup) and `PhoneConversation.kt` (apply when a profile's chat opens).
- Test: `mobile/src/test/kotlin/dev/quantumink/hermesgadget/mobile/RelayDefaultsTest.kt`

**Interfaces:**

```kotlin
internal interface RelayDefaultsStore { var seeded: Boolean; var known: Set<String>; var defaulted: Set<String> }
internal class SharedPrefsRelayDefaultsStore(context: Context) : RelayDefaultsStore   // prefs file "relay_defaults"
internal class RelayDefaults(private val store: RelayDefaultsStore) {
    fun seedIfNeeded(storedCatalogKeys: Collection<String>?)   // null = stored catalog not readable yet: do nothing
    fun shouldDefaultOn(profileKey: String): Boolean           // seeded && key !in known && key !in defaulted
    fun markDefaulted(profileKey: String)
}
```

- **Seeding** happens once, from the catalog already stored on the phone (the persisted `CatalogVault`/`CatalogRepository` pages read at startup, never a network result). Profile key is `CatalogPage.key`.
  - Fresh install (no stored catalog): seed with an empty set.
  - Stored catalog not yet readable: pass `null` and try again on the next start.
- **Applying it:** when a chat opens for a TLS profile and `shouldDefaultOn(key)` is true, `PhoneConversation` calls `markDefaulted(key)` and then `relayEnable(true)`.
- **At the 16-enrollment cap**, the existing `TOO_MANY_ENROLLMENTS` reason shows, with Task 9's new wording. The switch stays off.

- [ ] **Step 1: Write the failing tests** (use an in-memory `RelayDefaultsStore`):
  - `seededKeysNeverDefaultOn`.
  - `newKeyDefaultsOnOnce`: true, then `markDefaulted`, then false.
  - `seedOnlyOnce`: a second seed with more keys doesn't change `known`.
  - `freshInstallDefaultsAll`: seed with an empty set → any key is true.
  - `seedWaitsForStoredCatalog`: `seedIfNeeded(null)` leaves `seeded == false`, and `shouldDefaultOn` returns false.
- [ ] **Step 2: Run them and confirm they fail.** Run `./gradlew :mobile:testDebugUnitTest --tests '*RelayDefaultsTest*'`.
- [ ] **Step 3: Implement** and wire it.
- [ ] **Step 4: Run them and confirm they pass,** then run the full suite.
- [ ] **Step 5: Commit.** `git commit -m "feat(phone): saved conversations on by default for profiles added after 0.2.8"`

---

### Task 11: Release 0.2.8-beta

**Files:**
- Modify: `mobile/build.gradle.kts`. Set `versionCode = 20012` and `versionName = "0.2.8-beta"`.
- Modify: `SESSION_STATUS.md`, keeping it short per `AGENTS.md`: the state, the next step (Quantum's device test), the blockers, and that the next watch build must skip 20011.
- Modify: `docs/manual.md`, where it describes the conversation screen. Describe the new layout in plain words.

- [ ] **Step 1: Bump the version and update the docs.**
- [ ] **Step 2: Run the full test command and lint.** Expected: protocol, client, mobile and wear all pass, and the counts are at least 1,035 / 23 / 273 / 18 plus the new tests. Lint reports 0/0.
- [ ] **Step 3: Take emulator screenshots** of Chat (quick, with a reply), Conversations (with selection mode), the profile page and the connection sheet, in Light, Dark and Electronic Moonlight. Save them to `.local/releases/0.2.8-beta/screens/` (ignored).
- [ ] **Step 4: Build the signed release bundle** with `./gradlew :mobile:bundleRelease` (signed through `.local/signing.properties`). Verify it with `jarsigner -verify`, and copy it to `.local/releases/0.2.8-beta/quantum-relay-phone-0.2.8-beta-20012.aab`.
- [ ] **Step 5: Commit.** `git commit -m "chore(mobile): 0.2.8-beta (20012) — chat-first redesign"`
- [ ] **Step 6: Upload to Play internal testing** per the `play-store-release` skill (fastlane supply, `--track internal`, vault key in a temp dir). Report the versionCode, the track and the rollout status.

---

## Emulator checks

- **Use a throwaway emulator, never Quantum's devices.**
  - Open it through the T3 device tools: `device_list`, then `device_open` with its `hostId`/`id`, and drive it with the returned `agent-device` command.
  - Install the debug build with `adb -s <emulator> install -r mobile/build/outputs/apk/debug/mobile-debug.apk`.
- **Appearances:** switch them in Settings → Appearance.
- **Screenshots:** take them with the `agent-device` screenshot command.
