# Session status

Updated 2026-11-30. Keep this file short: current state, next step, blockers. History lives in git.

## 2026-11-30: phone 0.2.8-beta (20012), chat-first redesign

- Built from spec `docs/superpowers/specs/2026-11-29-phone-chat-first-design.md` and plan
  `docs/superpowers/plans/2026-11-29-phone-chat-first.md`. Each task had its own review, then a whole-branch review
  and one fix wave.
- What changed:
  - The chat fills the screen: top bar, a single banner, and one bubble thread for Quick chat and saved
    conversations.
  - Quick chat keeps this visit's turns (memory only) and shows typed text immediately.
  - Outbox bubbles carry a status: Sending, Working, Answered, Not confirmed.
  - Approval card, a Speaking strip with Stop, and the reason playback stopped.
  - The ⋮ menu, the profile page and the connection sheet replace the old long page.
  - Conversations page with search and filters. Delete is permanent, with a 5 s or longer Undo (follows the
    accessibility timeout), by swipe, ⋮ menu or multi-select.
  - On leave, the phone keeps the connection up to 15 s, with no audio, so queued deletes finish. Failures come back
    with a reason.
  - Saved conversations are on by default for profiles first seen after 0.2.8.
  - Colors come only from the existing appearance tokens (Light, Dark, Electronic Moonlight).
- Protocol changes (additive; the watch ignores them):
  - Canonical delete as a durable intent, never resent.
  - Snapshot format 5, which reads format 4.
  - New fields: `replyCarriedOver`, `TurnView.text` and `sentAtMs`, `deleteBlock`, `MetadataStatus.BUSY`,
    per-profile `deletesNotSent`.
  - Metadata calls are no longer fenced by conversation switches.
- Tests: protocol 1,073 (6 skipped), client 23, mobile 393, wear 18, all passing; `:mobile:lintDebug` 0 errors /
  0 warnings. Device tests on the Android 10 emulator: the four connection-health tests updated for the new sheet
  now pass. 18 other failures are environmental: they also fail on the 0.2.7 code there (no Wear services, API-31
  widget fields, injection permissions).
- Bundle (upload key, same cert as 0.2.7): `.local/releases/0.2.8-beta/quantum-relay-phone-0.2.8-beta-20012.aab`
  (SHA-256 `0ea820d7…e65b96`).
- Screens in all three appearances: `.local/releases/0.2.8-beta/screens/` (ignored).
- Next: Quantum's device test on the S25. In particular: delete, Undo and rotate; leave right after a multi-delete;
  replies and status in a saved conversation; and the reason shown when playback stops. Still owed:
  `relay/delivery` push (only when told).
- Uploaded to Play internal testing on 11/30 at 2:10 am (phone track; the watch keeps its own Wear track).
- Follow-ups. These were deferred by the reviews and are not blockers:
  - **Deletes:**
    - A `reattach` (`relay.info` re-read) still ends an in-flight delete as "not confirmed".
    - `expected_revision` is taken when the delete commits, not when the user taps.
    - A same-id "Delete again" does nothing if another edit is in flight.
    - The failed-delete banner can count one conversation twice.
  - **Thread:**
    - `replyCarriedOver` can't tell a stale card or picture from stale text, so a held card or picture can repeat
      for one turn.
    - `typedEchoFresh` stays set after the very first typed send, which can show a stale "You" bubble on a
      server-started turn.
    - Scroll state isn't saved across rotation, and one `ChatThread` serves every mode.
    - "New reply ↓" also fires on changes that aren't replies.
    - The stock approval card shows inside saved and phone-copy threads.
    - `state.error` shows twice in saved mode.
  - **Code size:** `ConversationsPage.kt` (~980 lines) and `ChatThread.kt` (~450 lines) are worth splitting.
  - **Device tests:** run the full device suite on an API 34+ emulator with Wear services. On Android 10, 18
    environmental failures hide real results.

## 2026-11-27: phone 0.2.7-beta (20011), Relay hold-to-talk (plan V5) — NOT released

- Inside a selected Relay conversation the composer now has a microphone when the server advertises Relay voice input
  (`relay.voice.info` input on this socket). Hold, speak, let go: it sends right away and the transcript shows as the
  user's own message. Slide left cancels. No voice advertised: typed-only with "type instead". Stock chat unchanged.
- Audio goes only to `relay.voice.capture.*` on channel 5 (PCM16), never to the stock chat; records are durable before
  start/finish; only receipt reads after a lost answer; a transcript that can't be auto-sent (reconnect, restore, hide,
  too late) lands in the message box as an unsent draft. Reply speech of a voice turn: server mode only, once, Stop works.
- Review fixes (commits `5087d3f`, `8b5004d`): a refused `capture.start` stops the mic; a busy/rate-limited `finish` is
  re-sent, not reported lost, and a never-sealed capture is discarded on the server; leave/select/delete write their
  discard and speech stop after the scope fence; a profile change resets voice; held frames are paced under the 32 KB
  uplink bound; Stop always reaches the controller; the Relay composer has its own draft (never the stock chat's;
  shared text and quick actions still fill the stock draft). The fenced test transport also caught `relay.voice.info`
  being refused after a reconnect (mic never came back): now asked after the attach fence.
- Branch `feat/phone-relay-voice` (off `relay/delivery` f6e44ee), not pushed. Tests: protocol 1,035, mobile 273,
  client 23, wear 18 unit tests pass; `:mobile:lintDebug` 0 errors/0 warnings. Bundle (upload key, same cert as 0.2.6),
  rebuilt after the fixes: `.local/releases/0.2.7-beta/quantum-relay-phone-0.2.7-beta-20011.aab`
  (SHA-256 `dc969a52…5071f86`). Not on Play, not on the phone.
- Server needs, per profile: `enable_relay_conversations` + `enable_relay_voice_input` (and `enable_relay_voice_output`
  plus ffmpeg for reply speech) with the core voice seam installed; otherwise the phone stays typed-only by design.
- Open: BYOK client-mode Relay speech (wire `SpeechResult` has no TTS `model`, so it would undo the 0.2.6 fix),
  Replay/More/notification Play, routing policy, Compose UI tests, every V7/V8 device gate. Version code 20011 is odd
  (the phone-even/watch-odd habit): the next watch build must skip 20011.

## 2026-11-26 (evening): phone 0.2.6-beta (20010), wrong voice on the phone — NOT released

- Symptom: a phone chat with critic (Akuma) spoke in the wrong voice; the watch and the Silver board were right.
- Cause: phone client speech used the right voice id but always `eleven_v3` (the 11/3 Kitana fix, `a2504f3`).
  The watch and the board play server speech, rendered with the profile's `tts.elevenlabs.model_id`, and
  eight m5 profiles (critic among them) set none, so the core default `eleven_multilingual_v2`. ElevenLabs
  usage for 11/26 shows Akuma's voice on `eleven_v3` at 7 pm (phone) and on `eleven_multilingual_v2` at 9 am
  (watch). It surfaced now because 0.2.5 made the phone's own chat usable.
- Fix (branch `fix/phone-speech-profile-model`): `tts.speak` may carry `model`; the phone renders the server's
  voice with it, and keeps `eleven_v3` when there is none or the voice was chosen on the phone. It needs the
  plugin side too: `hermes-gadget-sdk` branch `fix/phone-voice-model-20261126` (not deployed).
- Tests: protocol 998, client 23, mobile 254 unit tests pass. Bundle (upload key):
  `.local/releases/0.2.6-beta/quantum-relay-phone-0.2.6-beta-20010.aab`. Not on Play, not on the phone.
- Watch: source carries the model through `tts.request`, no new watch build (it uses server voice).

## 2026-11-26: phone 0.2.5-beta (20008), hold-to-talk

- Symptom: on the phone, hold-to-talk did nothing. Cause: `MainActivity.onStop` hides the chat, which closes the
  socket, and only the "Connect this phone" button reconnected, so the mic sat disabled with no message.
- Fix (commit `67b53e5`): opening a chat reconnects endpoints this phone already holds an identity for
  (`vault.lookup` only, creates nothing); while offline the mic connects instead of being ignored, with a status
  hint. Replies, the Relay transcript and the Relay composer use the bot's name instead of "Hermes".
- Tests: 253 unit tests pass (7 new in `PhoneReconnectTest`); new instrumented reconnect test fails on the old
  code and passes on the new. `completionCanOverlapHideWithoutLockInversion` fails on the baseline too
  (no-audio emulator).
- Released on Play internal testing 11/26 12:25 pm. Play-signed APK (same cert as 20006):
  `.local/releases/0.2.5-beta/phone-20008-play.apk`. Not yet on the phone; check hold-to-talk against critic's
  `gateway.log` (`audio.start`) once it is.
- Version codes only need to be unique across form factors: phone even, watch odd. Phone 20008 above watch
  20007 is fine.
- Emulator harness: `.local/venv` broke when Homebrew dropped Python 3.14.8; AVD `Hermes_M6_Phone` was
  recreated (android-29 google_apis arm64, pixel_6).

## 2026-11-07: watch reply audio (Kitana), in progress

- Symptom: wrong voice earlier; silent, then truncated, today. The m5 voice is right (`ndHQ…` on `eleven_v3`,
  owner-confirmed, also at 16 kHz). Diagnosis and toolkit: wiki `concepts/quantum-relay-watch-audio.md`.
- Server fix (SDK worktree `plugin/pets.py`, `hub.py`; uncommitted; live only in personal's plugin copy): pet sheets
  wait for 3 s idle and `asset.abort` during turns. Before it, 2.2 MB of pet art on every short watch connection delayed
  replies past the screen-off disconnect.
- Watch fix next, build 20007: `PcmPlayback` holds only 32000 bytes before its AudioTrack starts, and `PetCache.load`
  reloads stall the main looper about 2 s, so only the last ~0.7 s plays. Also `screenOrientation="nosensor"` on
  `MainActivity` (already edited). The owner approved iterating builds and Play internal uploads.

## 2026-11-03 (12:15 am): phone 0.2.2-beta

- Phone 20004 on Play internal testing and on the phone (commit `a2504f3`): client speech uses `eleven_v3`. With
  `eleven_multilingual_v2`, Kitana's Voice Design voice sounded like an older British woman (owner-confirmed by A/B).
- Phone client speech restored after the reinstall: shared ElevenLabs key saved; all 21 profiles set to "shared BYOK key"
  (speech keys are never in the export).

## 2026-11-02 (night): 0.2.1-beta on Play internal testing

- Phone 20002 and watch 20003 are "Available to internal testers" (released 11:04 and 11:05 pm). Commit
  `ff2e166`: watch fallback crash (NetworkOnMainThreadException in `WatchRelay.close()`), and the 1x tile
  preview now uses the launcher icon. Bundles: `.local/releases/0.2.1-beta/`.
- Both devices run the Play-signed builds (phone installed by Play; watch from the bundle explorer's universal
  APK via `pm install -i com.android.vending`). All 21 profiles were re-paired on 11/2.
- Watch rotation is a device setting (`accelerometer_rotation 0`, `user_rotation 0`), not the app.
- Open: the Play Console Wear OS track reads "Inactive" even with a live release and testers attached (the
  watch Play Store says "Item not found"); the m5 profile gadget plugins were 10/11 copies until synced on 11/2.

## Branch

`relay/delivery` is the single working branch (`feature/multi-box-profile-carousel` is superseded).

Server code:

- Gadget plugin: `~/Projects/hermes-gadget-sdk` branch `relay/combined` (continuity + attachments +
  remote wake + the edit-stream speech fix). Installed at `~/.hermes/plugins/gadget` on the m5.
- Hermes core seams: ported to v0.22.5 (`1c0cd66774`); bundle
  `~/Backups/hermes-watch-agent/core-relay-0.22.5.bundle`. Live on the m5 through the mesh patch
  `~/.hermes/scripts/patch-relay-core-seams.py` (re-applied by the mac fleet-update leg).

## Live on the m5 (2026-10-24)

- All 11 profiles + root: pets, Opus, client speech.
- Root (Cthulhu), personal (Kitana), critic (Akuma), biz (C. Viper): relay history, task inbox,
  outbox, prompts, controls, task outbox, attachments (grants in each `plugin-data/gadget/relay-grants.json`).
- Root: remote wake (`plugin-data/gadget/wake-policy.json`: arm Parallels VM, gpu5090 Wake-on-LAN).

## Devices

Phone and watch updated in place on 2026-10-24; backups in `.local/expansion/device-baselines/`.
Phone has sharing, walking mode, handoff and wake. Watch has walking mode.

2026-10-25: watch reinstalled with the pet-cache quota fix (whole-pet LRU, 64 MiB) and watch
history/inbox. All 11 m5 profile pets were also installed straight into the watch cache.
Server pet delivery fixed the same day (plugin `be3ccf4`): the hub resolved every profile's pet
against the root profile (Cthulhu) because the multiplexed gateway scopes a profile only per turn;
a pet.request sent before pairing approval is now answered on approval; failures are logged.

## Feature status (spec: docs/superpowers/specs/2026-10-18-relay-expansion-design.md)

| Feature | State |
|---|---|
| O1 pets, O2 expressions | Live; Akuma verified on the watch (listening, talking, full speech) |
| O3 Opus | Live; battery measurement still open |
| O4 ElevenLabs | Phone client speech live on all profiles |
| O5 outbox, N1 history, N2 inbox | Server live on 4 profiles; phone and watch built and installed |
| N3 sharing | Text/links done; images/documents next (server store is live) |
| N4, N6, N8, N10 | Built and installed |
| N5 walking mode | Built and installed (phone + watch) |
| N7 handoff | Built and installed (phone) |
| N9 remote wake | Server live on root; phone built and installed |

## Beta launch kit (2026-10-25)

`docs/launch/` holds the beta plan, plugin-catalog strategy, announcement copy and shot list;
`docs/install.md` and `docs/manual.md` are the tester guides. Blockers: relay features need the
Hermes core-seams patch (catalog rule 9), our plugin is a fork of the listed `gadget` (rule 16),
and owner devices are debug-signed. Nothing posted or published.

## Next

0. Owner test: Arrange sheet (phone installed 2026-10-25 19:17) and watch order follow.
1. Owner test: phone Relay history/inbox on the 4 profiles; wake from Cthulhu's Relay section.
2. Watch: surface "catalog offline" (phone Tailscale off) instead of silent still portraits.
3. N3 images/documents; Opus battery measurement.
5. Roll the Gadget relay plugin and the core seams patch to gpu5090 and arm (Windows leg 2 patch list;
   the plugin's Windows storage-privacy verifier already exists). Owner wants all three boxes eventually.
