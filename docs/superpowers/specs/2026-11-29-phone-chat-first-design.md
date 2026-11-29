# Phone chat-first redesign (Layout A)

*Design, November 29, 2026. Builds the "chat first" layout Quantum approved on November 27, plus clearing
conversations. Research, the full inventory of today's controls and the clickable mockup:
`~/Documents/quantum-relay-design/2026-11-27-profile-redesign/` (`proposal.md`, `mockup.html`). They are kept out
of the repo because the mockup embeds personal portraits. Where this document and the proposal differ, this
document wins.*

## Why

Quantum tested 0.2.7-beta (Relay hold-to-talk) on the S25 on November 27 and reported:

- **Typed replies in a saved conversation are hard to see.** They sent two messages and couldn't tell whether they
  were answered (both were). The transcript is plain "You: / Kitana:" lines mixed in with about 20 Relay controls,
  storage notes and diagnostics on one long scrolling page.
- **The conversation list is messy and can't be cleared.** There is no delete anywhere in the app.
- **Stopping a spoken reply is hard.** Playback was interrupted twice before they could stop it themselves.
  (The cause of those interruptions is a separate open item: it needs the phone's log. This design only makes Stop
  obvious and says why playback stopped.)

The fix is the layout from the proposal: the chat gets the whole screen, past conversations get their own page,
settings live behind the bot's name, and diagnostics go in a sheet.

## Goals

1. **The chat is the whole screen:** top bar, one message thread, message box. Nothing else lives on it.
2. **One thread look for both modes.** Quick chat and saved conversations use the same bubbles, the same message box
   and the same hold-to-talk.
3. **You can always tell what happened to a message.** Every message you send in a saved conversation shows its status
   under your bubble until the reply arrives; the reply is a bubble right below it.
4. **Conversations can be cleared:** one at a time or many at once, with a 5-second Undo.
5. **Stop is obvious** while the bot speaks, and an interruption says why it happened.
6. **Same colors.** The existing appearance choice (Settings → Appearance: Light, Dark, Electronic Moonlight) stays,
   and every new screen follows it.
7. **Nothing dropped.** Every control and every word of Relay safety wording from today's page still exists
   somewhere (proposal section 4 is the checklist).

## Non-goals

- No server changes. Delete uses the existing `relay.conversation.delete`. Every paired device's grant already includes
  `relay:delete` (checked on the m5, November 28).
- No new color scheme and no new appearance.
- No watch changes, no widget changes, no Inbox changes.
- No "slide up to lock" for long dictation (proposal, later step).
- No archive or hide feature, and no server-side trash.
- No removal of a single phone copy from the "On this phone" list. The existing cache review stays the way to erase
  phone copies. Deleting a saved conversation already removes its phone copy (`EvictionKind.DELETED`).
- No fix for the playback interruptions themselves (separate item, needs the phone's log).

## Anti-goals (a failure even if it works)

- **Anything that runs by itself.** Relay's rule stays: resume, wake, reviews and sending are always a tap. A delete is
  only sent after the Undo window ends.
- **A delete the user didn't mean.** No delete without the Undo bar. Nothing deleted because a list refreshed,
  a cache expired or a profile changed.
- **Hard-coded colors that break Light or Electronic Moonlight.**
- **Dropped safety wording.** The profile-changed review, allow-again, wake confirm and cache-review texts keep every
  word. They move; they don't shrink.
- **Hiding an error.** A delete that fails brings the row back with the reason. It never silently disappears.

## Constraints

- **Colors come only from `MaterialTheme.colorScheme`**, which `PhoneAppearance.kt` maps from `AppearanceTokens`
  (`client/Appearance.kt`). No hex values in the new screens, and **no new tokens**: "keep the same color scheme"
  means the existing tokens only.
  - Note that `primaryContainer`, `secondaryContainer` and `tertiaryContainer` all map to the same `accentContainer`.
    Elements that must look different therefore differ by surface level, outline and layout, not by container role.
  - Roles (my call; builder may adjust within the existing tokens):

    | Element | Colors |
    |---|---|
    | Your bubble | `primaryContainer` / `onPrimaryContainer` |
    | Bot bubble | `surfaceContainerHigh` / `onSurface` |
    | Approval card | `surfaceContainerHighest`, a 2 dp `secondary` (supporting accent) border, and its label in `secondary` |
    | Speaking/Working strip and info banners | `surfaceContainerHigh`, with an accent (`primary`) icon |
    | Problem banners | `errorContainer` / `onErrorContainer` |

  - The approval card is set apart from your bubbles by its own border color, full width and large buttons.
  - The watch also uses `AppearanceTokens`, which is one more reason not to touch it.
- **Check every new screen in all three appearances.** Body text must have at least 4.5:1 contrast against its
  background.
- **Accessibility:**
  - Headings on page sections, and 48 dp touch targets (the approval buttons are 48 dp tall).
  - The status line and voice captions are live regions (already in place).
  - The mic keeps its TalkBack tap-to-record action.
  - Every swipe has a menu equivalent.
  - Banners are announced politely. The profile-changed review takes focus.
  - The Undo bar's duration honors Android's accessibility timeout (`AccessibilityManager.getRecommendedTimeoutMillis`,
    with 5 s as the minimum).
- **The protocol module stays free of Android imports.**
- Keep the stock Gadget SDK v0.2.0 compatibility.
- No personal endpoints, names or art in the repo.
- **Tests:**
  - All existing tests keep passing: protocol 1,035, mobile 273, client 23, wear 18.
  - `:mobile:lintDebug` stays at 0 errors and 0 warnings.
  - New logic gets unit tests.

## Approaches (decided November 27)

The proposal compared three layouts:

- **A. Chat first (picked).**
  - The chat is the whole screen. Conversations is its own page, reached from a top-bar icon.
  - The profile page opens from the bot's name, and diagnostics go in a bottom sheet.
  - It matches ChatGPT, Claude, Signal and WhatsApp habits, frees the chat completely, and gives the strict
    Relay wording room on pages and dialogs. Medium work.
- **B. Tabs inside the profile (Chat | Conversations | Settings).**
  - Cheaper to build.
  - But it costs a strip of chat height on every visit, keeps rare settings level with the chat, stacks a second tab
    row on the app's own bottom tabs, and tab swiping fights slide-to-cancel.
- **C. Everything in bottom sheets (Gemini Live style).**
  - The chat is never left.
  - But long lists and text fields in sheets mean sheets on sheets, the weakest for TalkBack, with history hidden
    further than people expect.

For clearing conversations (decided November 28), Quantum picked **permanent delete with a 5-second Undo**. The
alternative was a phone-only hide/archive. It was safer, but the desktop and other devices would keep showing the
clutter, and the server has no archive.

Quantum's earlier answers to the proposal's questions:
- **Quick chat keeps this visit's earlier turns on screen.**
- **Saved conversations are on by default for new profiles.**
- "Slide up to lock" stays a later step.

## The design

### Screens and navigation

```
Profiles ──tap──▶ CHAT (Kitana)                       bottom tabs hidden from here down
                   top bar: ←  [portrait  Kitana / "Dentist reschedule"]   [Conversations] [⋮]
                   ├─ tap portrait or name ─▶ PROFILE PAGE
                   ├─ Conversations icon ───▶ CONVERSATIONS PAGE
                   ├─ ⋮ ────────────────────▶ menu
                   └─ tap status line / ⋮ → Connection & health ─▶ CONNECTION SHEET
```

- Back goes Chat → Profiles. Conversations and the profile page go back to the Chat.
- The app's bottom tabs (Profiles, Inbox, Watch, Settings) are hidden on the Chat and the pages under it.
- The phone connection lifetime does not change: it still stops when you leave the chat for the Profiles list or lock
  the phone. The Conversations page, the profile page and the sheet count as "in the chat" (the connection stays up).

### Chat screen

```
┌───────────────────────────────────────────┐
│ ←  ▣ Kitana                    ☰   ⋮      │  name; 2nd line = open conversation, or live status
│      Dentist reschedule                   │  ("Listening…", "Working…", "Speaking…", "Needs your OK", "Offline")
├───────────────────────────────────────────┤
│ ⚠ Offline · Connect this phone   [Connect]│  ONE banner slot (only when something needs attention)
├───────────────────────────────────────────┤
│                     ┌───────────────────┐ │
│                     │ Can you move the  │ │  your bubble (right)
│                     │ dentist to Friday?│ │
│                     └───────────────────┘ │
│                                 Answered  │  status under your bubble
│ ┌───────────────────────────┐             │
│ │ Kitana                    │             │  bot bubble (left), cards inline
│ │ Done. Friday 10:30 am.    │             │
│ │ [address card]            │             │
│ └───────────────────────────┘             │
│   ⧉  ≣                                    │  copy · text view (· replay in walking mode)
│                                           │
│  ▮▮▯▮▮▮▯▮  Speaking…            [■ Stop]  │  strip, only while speaking / working
├───────────────────────────────────────────┤
│ ( Message Kitana                    ) (🎤)│  mic when empty, Send when typed
└───────────────────────────────────────────┘
```

- **Top bar:**
  - Back, the square portrait (never round on the phone), the bot's name, and a second line.
  - The second line shows the open conversation ("Quick chat" or its title). While something is happening it shows the
    live status instead.
  - Tapping the portrait or name opens the profile page. Tapping the second line while it shows a connection status
    opens the connection sheet.
  - Two icons: Conversations and ⋮.
  - With the keyboard open on a short screen, the top bar collapses, as today.
- **One banner slot** under the top bar.
  - Priority: profile changed (review) > access removed (Allow again) > offline/pairing > storage problem > unsaved
    changes > failed deletes > other notices.
  - One banner at a time, each with one button. Tapping the banner opens the full explanation.
  - Small confirmations ("Copied", "Wake sent") are snackbars.
  - Every error and notice string shown today on the page (`error`, `connection.error`, conversation status/notice,
    `relayNoticeText`, `relayStorageText`, `relayStoppedText`, `relayReasonText`) ends up in the banner or a snackbar.
    None is dropped.
- **The thread.** One scrolling list, newest at the bottom. It stays at the bottom when new content arrives, unless
  you've scrolled up: then a "New reply ↓" chip shows.
  - **Your bubbles** sit on the right, the **bot's** on the left with its name. The bot's cards (code, links, addresses,
    checklists, pictures, the response image) stay inline, using today's `StructuredReply`.
  - Under each bot reply: copy, full-text view, and replay in walking mode.
  - **Quick chat** shows every turn of this visit: what you said and the reply. This is memory only. It is cleared when
    you leave the chat, tap Start over, or the profile changes, and nothing is written to disk. (Today it shows only
    the latest exchange.)
  - **Saved conversation:** the transcript lines become bubbles. The phone's own turns (`TurnView`) show their status
    under your bubble (next section). A phone copy opens as a read-only thread with a "Phone copy · read only" banner
    and no message box.
  - **Empty chat:** "What would you like to work on?" in the middle. In Quick chat with saved conversations on, a
    "Continue <last conversation>" chip shows under it (today's Resume). It is still a tap and never automatic.
  - **Pairing:** a pairing card in the thread with the code in large type, the command, and Copy.
- **Approval card:** a tinted card with an outline and a "Needs your OK" label, the request in plain words, and two
  full-height buttons with space between them: **Decline** on the left, **Approve** on the right.
  - If you scroll away, a chip above the message box says "Kitana needs your OK ↓".
  - When the question waits on another device, the card says so and has no buttons.
- **Speaking/working strip** just above the message box:
  - **Speaking:** a waveform, "Speaking…" and a filled **Stop** button, at least 48 dp tall, on the right edge, away
    from the mic.
  - **Working:** "Working…" and **Cancel**.
  - Walking mode turns the strip into today's big Replay / Stop / Tell me more buttons.
  - **When playback stops by itself,** the strip shows one line for a few seconds saying why, instead of the generic
    "Playback interrupted.":
    - another app took the audio;
    - headphones or Bluetooth disconnected;
    - the phone couldn't keep up;
    - playback error.

    `PcmPlayback` already knows which of these it hit (focus loss, BECOMING_NOISY, queue overflow, exception). Pass it
    through. This also gives the next device test the answer to "why did it stop twice".
- **Message box:**
  - A "Message Kitana" field with one round button: the mic when empty, Send once you type. It is the same box in
    Quick chat and in saved conversations (`RelayComposer` and `ConversationControls` end up looking identical).
  - Hold-to-talk behaves exactly as in 0.2.7: hold, slide left to cancel, timer, waveform, caption "Release to send to
    Kitana".
  - When voice isn't offered here, the mic is greyed out, and a tap says "Voice isn't available here. Type instead."
  - The media-muted hint becomes a thin line above the box.
- **⋮ menu:**
  - New conversation
  - Hand off…
  - Walking mode (toggle)
  - Rename, Bookmark and Delete (only for an open saved conversation)
  - Clear finished
  - Leave conversation
  - Start over (new session)
  - Connection & health

### Message status under your bubble (saved conversations)

Nothing links a phone turn to a transcript line: `TurnView` has only a request id and an 80-character preview, and
transcript lines carry no request id. So (my call):

- **The phone's own typed turns are drawn as your bubbles at the end of the thread,** from the turn record, with their
  status. This is the familiar "outbox" look.
  - Give `TurnView` the turn's full text (redacted in `toString`) so the bubble isn't cut off. This is a change in the
    phone's protocol module, not the server.
- **When a turn finishes,** its bubble keeps an "Answered" line until the refreshed transcript contains that exchange.
  - Then the transcript's own copy replaces it. To find that copy, match the turn's full text against your transcript
    lines created after the turn was sent, taking the newest match.
  - If the refresh brings no match, the turn bubble stays with "Answered", rather than ever showing a duplicate.
- **Voice turns** have no `TurnView`. They keep 0.2.7 behavior: the transcript shows as your message, with the voice
  status in the message box's caption.
- **Turns from an earlier profile** (`previousProfile`) are not bubbles. They collect in one small "From an earlier
  profile · Clear" line above the message box.

Each turn bubble shows one short status line, with today's actions as small text buttons. Wording (builder may tune
it, keeping the meaning):

| TurnStatus | Shown | Actions |
|---|---|---|
| NOT_SENT | Not sent | Send again |
| SENDING | Sending… | |
| UNCERTAIN | Not confirmed | Check · Send again · Stop tracking |
| CHECKING | Checking… | |
| QUEUED | Waiting | Stop tracking |
| RUNNING | Working… | Stop tracking |
| UNKNOWN_ADMITTED | Sent, status unknown | Check · Stop tracking |
| FINISHED_COMPLETED | Answered | (none; the reply bubble follows) |
| FINISHED_OTHER | Stopped | |
| FAILED | Didn't go through | Send again (if `canResend`) |
| previousProfile | From an earlier profile | Clear |

- An action shows only when its `can*` flag allows it.
- "Answered" stays as a small check under the last answered bubble. Older ones drop the line, once their reply is in
  the transcript.
- "Clear finished" is in the ⋮ menu.

### Conversations page

```
┌───────────────────────────────────────────┐
│ ←  ▣ Conversations                   ⟳    │
│ ( 🔍 Search                            )  │
│ [All] [Bookmarked] [On this phone]        │
│ ⚡ Quick chat          Live, nothing saved│  pinned, not selectable, not deletable
│ BOOKMARKED                                │
│ ★ Trip planning                  2 h ago ⋮│
│ RECENT                                    │
│   Dentist reschedule            10 min  ⋮ │  ← swipe left = Delete
│   Untitled                      Yesterday⋮│
│   Load more                               │
│   2 conversations can't be shown now      │
│                               [+ New]     │
└───────────────────────────────────────────┘
```

- **Rows and order:** Quick chat pinned first, then Bookmarked, then Recent, each with relative times from
  `updatedAtMs`.
  - Badges: "read only" (`!canContinue`) and "phone copy".
  - A pending create shows "Creating…" with Discard.
  - At the end: "Load more" (`hasMore`) and the `listUnavailableCount` line.
- **Search and filters:** search and the All/Bookmarked chips use today's online search and bookmark filter.
  "Not bookmarked" moves into a chip menu. "On this phone" lists the retained phone copies (today's retained-history
  search and read-only view).
- **Refresh:** pull down to refresh, plus the ⟳ icon.
- **New:** "+ New" asks for an optional name (today's create).
- **Row ⋮ menu:**
  - Rename (dialog, today's wording), Bookmark/Unbookmark, Delete.
  - Today's rename status, "Retry same edit" and "Stop tracking edit" show as a small status line under that row.
- **Saved conversations off:** the page shows one card explaining them, with **Turn on** (today's off text). When the
  box doesn't offer them, the card says why (`relayReasonText`).

### Deleting conversations

- **Ways to delete** (all feed the same flow):
  - Row ⋮ → Delete.
  - Swipe a row left.
  - Long-press a row to enter **selection mode**:
    - Each row gets a checkbox, and tapping rows toggles them.
    - The top bar becomes "3 selected" with Select all (the rows loaded right now) and a Delete icon.
    - Back leaves selection mode.
  - ⋮ → Delete on the open conversation in the chat. It leaves the conversation first, back to Quick chat, then
    deletes.
- **What happens:**
  1. The rows disappear at once.
  2. A snackbar shows "Deleted 3 · Undo", or "Deleted 'Dentist reschedule' · Undo" for one.
  3. Undo puts them back exactly where they were. Nothing was sent.
  4. When the bar's time is up, or another delete starts a new bar, the phone sends one `relay.conversation.delete`
     per conversation, one after another. Each carries a fresh request id and the row's `revision` as
     `expected_revision`.
  5. Moving between the Chat, the Conversations page and the profile page doesn't affect the bar. **Leaving the chat
     for Profiles, locking the phone, or the app going to the background ends the Undo window early** (my call; it's
     what Gmail does). The deletes are sent right then, before the connection closes. Any whose answer doesn't arrive
     in time are "not confirmed" (below).
  6. If the app is killed before the window ends, nothing has been sent, and the conversations come back on the next
     list. That is the safe failure: a delete is never sent until the Undo window has ended.
- **After sending.** A sent delete is a durable intent, like rename's `MetadataIntent`: it is written down before
  sending, and it stays hidden while it's in flight.
  - **It is never resent automatically.** This follows the server contract ("unresolved requests are never
    auto-resubmitted") and rename's existing behavior.
  - **Accepted:** the row is gone for good, and its phone copy is evicted (the existing `ConversationDeleted` path).
  - **Refused, revision mismatch or not found:** the server reports both the same way. The row comes back, if the
    refreshed list still has it, with "Not deleted: it changed on another device" and Delete again, which uses the
    fresh revision and a new request id. If the list no longer has it, it was deleted elsewhere, and the intent just
    clears.
  - **Refused, busy** (a turn is still running in it, on any device): the row comes back with "Not deleted: <bot> is
    still working in it. Try again when it's done."
  - **Refused, no permission:** the row comes back with "This phone isn't allowed to delete here."
  - **Answer lost** (connection dropped or timed out): the row comes back with "Delete not confirmed" and "Delete
    again (it may already be deleted)". That resends the same request id, which the server's journal answers safely.
    There is no read-only check for a delete, so no "Check" button.
  - Failed deletes also take a banner when there are several ("2 conversations weren't deleted").
  - **Storage bound:** the phone stores a bounded number of delete intents at once (builder picks, in line with the
    16 pending edits rename allows). Larger batches queue in memory and are written and sent as slots free up.
    Queued ones that were never sent come back if the app dies, which is the same safe failure as above.
- **When Delete is unavailable:**
  - For a row with `revision < 1`: refresh the list first.
  - For a conversation where this phone has an unfinished turn (QUEUED / RUNNING / SENDING / UNCERTAIN): the menu
    says "Wait for the reply first". Stopping tracking doesn't stop the run, and the server would refuse the delete
    as busy anyway.
  - While the profile-changed review, access removed or a storage problem is showing: no deletes at all.
  - Quick chat and phone-copy rows have no Delete.
- **Bookmarked rows** can be deleted like any other. The Undo bar is the safety.

### Profile page (tap the bot's name)

- **Header:** a large square portrait, name, role and box, and a status chip.
- **Buttons:** Chat, New conversation, Hand off, Wake box.
- **Conversations section:**
  - The saved conversations switch: one switch instead of today's five Turn on/off buttons.
  - Phone copies: "Keep for N days, applies to every profile" (retention).
  - Review phone copies: the cache review and its confirm dialog, word for word, with record version, bytes and
    SHA-256 under "Details". Removal pending status sits here too.
- **Voice section:**
  - Walking mode switch.
  - Speech providers, showing "Server voice" or the provider.
  - The "Server voice is the default…" note.
- **Box & connection section:**
  - Connection & health (opens the sheet).
  - Wake a box (today's `WakeControls`, with its confirm).
  - Start over.
- **About section:** endpoint, catalog source and status, watch picture.

### Connection sheet

- A modal bottom sheet. From top to bottom:
  1. Status ("Ready · paired for this connection").
  2. The endpoint.
  3. **Reconnect** or **Connect this phone** ("requires a wss endpoint" when not TLS).
  4. The pairing code and command, if pairing.
  5. **Details**: today's `ConnectionHealthDialog` content, expanding in place.
  6. **Share a report**: Preview, then Copy / Share, with the reason when Share is blocked.
  7. The footnote: "This phone only. Phone pairing is separate from the watch. Audio and the phone connection stop when
     you leave this screen or lock the phone."
- It opens from ⋮ → Connection & health, from the profile page, or by tapping the status line.

### Saved conversations on by default for new profiles

- **"New" means first seen by the phone after this upgrade.** The phone stores a Relay choice only when someone flips
  the switch, so "never stored a choice" would also catch every existing profile Quantum never touched. Instead
  (my call):
  - On the first run of 0.2.8, record the set of profile keys the phone already knows.
  - Profiles in that set keep today's behavior (off unless turned on).
  - A profile first seen later starts with saved conversations **requested on**. It still needs a wss endpoint, and the
    server still has to offer it.
- **The 16 cap.** The phone holds at most 16 Relay enrollments (`StateLimits.MAX_ENROLLMENTS`). A new profile is never
  switched on by default if that would exceed the cap. It starts off, and its Conversations card says "This phone
  already uses saved conversations with 16 profiles", plus whatever the existing code offers for freeing one.
  Raising the cap is not part of this.
- Turning it off is the profile-page switch.

## Delivery

- **Build all of this as one beta: 0.2.8-beta, phone versionCode 20012.** Quantum's three complaints span the whole
  layout, so one release is what they can test.
- Work goes in three commit groups that each leave tests passing, so a stage can ship early if needed:
  1. Navigation and shell: top bar, hidden bottom tabs, ⋮ menu, connection sheet, profile page, banner slot.
  2. The bubble thread for both modes, message status, the approval card and jump chips, the Speaking/working strip
     with stop reasons, and Quick chat visit history.
  3. The Conversations page, delete/undo/multi-select, the "Continue" chip, and Relay default-on for new profiles.
- Branch: keep working on `relay/delivery` (the repo's one-branch rule). Nothing is pushed to the remote until Quantum
  says so.
- Play internal testing is ours to upload. Production is not part of this.
- **Verification:**
  - Unit tests for the new logic: banner priority, delete/undo queue and its timer, turn-status wording, Quick chat visit
    history, the Relay default for new profiles.
  - On an emulator (not Quantum's devices), screenshots of every new screen in Light, Dark and Electronic Moonlight,
    attached to the hand-off.
  - Device testing on the S25 is Quantum's.

## Left to the builder

- How navigation is implemented (it extends the existing string routes in `MainActivity`, or a small back stack),
  and the component and file structure.
- Splitting `RelaySection` into the Conversations page, phone copies and banners, keeping the text helpers.
- Icons (existing drawables or new vectors), motion, list animation, and exact spacing.
- Timing details within the rules above, such as how long the stop-reason line shows.
- How the delete intent is stored, reusing the `MetadataIntent` pattern and the existing journal and retry rules.
- How "new profile" is detected for the Relay default.
