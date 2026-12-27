# Nexus device validation

Run this only with a debug APK produced by a green Android CI run from the redesign PR. Do not use a release APK or replace the installed production build.

## Test devices
- Weaker Android 10 device (2 GB RAM): primary stability/performance target.
- iQOO Z9s Pro 5G: secondary comparison device.

## Navigation and keyboard
1. Open Nexus and switch Home → Search → Rooms → You → Home.
2. Confirm the bottom navigation stays at the same screen position and that each tab opens the intended screen.
3. Open Rooms, tap the message composer, show the keyboard, and check that the navigation remains visible/anchored while only the composer and chat area react to the keyboard.
4. Leave the room and re-enter Rooms. Confirm the create/join screen returns when no active room exists.

## Home, library and Search
1. Open Saved, History and Playlists from Home.
2. Add a track to Saved and Watch later from the track overflow menu.
3. Create a playlist, add a track to it, reopen it, and remove a track.
4. Open Search. Tap several genre/mood presets and confirm the existing result-selection/playback path is used.
5. On Home, open the app three times and tap Reroll twice. Compare the batches; note repeated tracks and whether the list shows a broad range of genres.

## Player and settings
1. Start a track, open the Player and confirm album art, title, seek, play/pause and close work.
2. Switch Reduce effects on, repeat Player open/close, and confirm the decorative motion stops while controls still work.
3. Switch haptics off and confirm controls continue to work without haptic feedback.
4. Enable Android battery saver and confirm decorative effects are suppressed.
5. Background the app, return, and confirm audio and room state are unchanged.

## Performance notes to record
- Device model / Android version / available RAM.
- Cold launch and first Home render.
- Home/Search scrolling: visible dropped/janky frames and whether thumbnails blur.
- Reroll duration and whether scrolling remains responsive while it loads.
- Memory pressure, app restarts and battery impact.
- Player start, seek, pause and resume behavior.
- Any navigation or keyboard position change.

## Result format
Record each device separately as PASS, FAIL or NOT TESTED. Attach screenshots or screen recordings for visual defects. Do not infer two-device synchronization from a single-device run.


## Room chat and sync acceptance checklist (two physical phones)
- Send 10 messages quickly from both phones at once; verify none are missing.
- In a room with 200+ messages, scroll to the top and verify all history is reachable; enable airplane mode while scrolling, confirm no crash, then verify retry works.
- Switch Wi-Fi to mobile data mid-chat; verify reconnect within about 15 seconds.
- Pause, seek and skip from each phone, including a seek during track start.
- Open the keyboard at the bottom; verify the last message remains visible.
- Verify the typing pill and member badges never cover a message.


## Room chat broadcast optimization (after manual SQL application)
- On two authenticated room members, send messages in both directions. Confirm each peer receives the invalidation and loads the message through REST; verify no duplicates or missing rows.
- Confirm the sender's optimistic message becomes sent after the server acknowledgement. Compare `message_send_tap`, `message_server_ack`, and `message_peer_receive` log timestamps by message ID; do not log message bodies.
- Type continuously, pause, then clear the composer. Confirm the partner's typing indicator appears promptly and expires within about three seconds after typing stops.
- Temporarily disable the broadcast SQL or test against a project where it has not been applied. Confirm existing Postgres Changes and RPC typing polling still update chat and typing.
- Advance peer read receipts from both devices. Confirm the receipt invalidation triggers the existing REST refresh and the displayed peer-read cursor never moves backwards.
- Verify a non-member cannot join the private topic or publish a typing event.
- Record the Supabase project region, SQL application timestamp, app commit, device models, and PASS/FAIL/NOT TESTED per item. SQL application is a manual operator action and must not be inferred from the app build.


## Weak-network room chat recovery (two physical phones)
- Send 10 messages from both phones at once; verify every message appears exactly once.
- Switch Wi-Fi to mobile data mid-chat; verify chat resumes within about 5 seconds.
- Enable airplane mode for 20 seconds, then disable it; verify queued messages send once with no duplicates or loss (requires the outbox PR).
- Kill Nexus while messages are pending, reopen the same room, and verify pending messages recover (requires the outbox PR).
- After each test, copy the Synchronization log on both phones and inspect each `chat.message_received` line's `id`, `created_at`, `received_at`, and `via=` value.
- Record each phone separately as PASS, FAIL or UNVERIFIED; attach the copied logs and note the transport/network transition.

## PR 2 — network-aware room recovery
- While a room is open, switch Wi-Fi to mobile data and back; confirm the default-network callback produces one debounced recovery and chat/playback catch-up.
- Toggle airplane mode off after 20 seconds; confirm the room catches up and the socket rejoins without repeated reconnect storms.
- Background Nexus and return with the room open; confirm incremental chat and receipt catch-up occurs without closing a healthy socket.
- Repeat rapid network callback transitions; confirm no more than one forced reconnect per three seconds.
- Record copied synchronization-log entries for network callback, forced reconnect, catch-up, and subsequent socket join. Physical-device results remain UNVERIFIED until recorded.

## PR 3 — adaptive visible chat fallback
- With a healthy joined socket and fresh heartbeat, confirm fallback polling remains at 30 seconds.
- Interrupt realtime while keeping Rooms visible; confirm incremental fallback polling uses 4-second intervals for the first two minutes, then 10 seconds.
- Restore healthy heartbeat; confirm polling immediately returns to 30 seconds and the status line no longer says “Reconnecting…”.
- Navigate away from Rooms or background the Activity; confirm fallback polling stops entirely.

## PR 4 — reliable persisted chat outbox
- Disconnect one phone from the network and send several messages; verify they remain visible as pending and retry in original order after reconnection.
- Confirm transient failures retry at 1, 2, 4, 8, then 15-second intervals; permanent permission/4xx errors show FAILED with manual retry.
- Kill Nexus with pending messages, reopen the same room, and verify every queued message sends once with no duplicates or loss.
- Leave the room or use an expired room; verify its pending queue is discarded and is not sent after rejoining.
- Fill the outbox to 50 messages; verify the next send is not silently lost and the queue does not exceed 50.

## PR 5 — best-effort local message cache
- Open a room after previously loading messages; confirm cached rows render before the server response.
- Reconnect and confirm the server incremental fetch reconciles/deduplicates cached rows without hiding any rows returned by the server.
- Simulate unavailable/corrupt local cache; confirm chat still opens and server-backed chat continues normally.
- Confirm hidden ping rows and pending/failed outbox messages never appear from the cache.
- Leave the room and reopen it; confirm the old local cache is cleared and the new view is populated from the server.


## PR #172 backup exclusion
- Inspect the merged manifest on Android 12+ and confirm cloud backup and device-transfer extraction exclude `nexus_room_chat_outbox.xml` and `nexus_room_message_cache.xml`.

## PR — Postgres Changes recovery and chat request bounds
- Join a room on two authenticated devices and confirm both logs contain `realtime.join_ok`; if not, inspect `realtime.join_rejected` and the reason before treating the socket as healthy.
- Send a message and confirm the receiving device logs `realtime.postgres_change_received table=room_messages`, then `chat.message_received` with `via=postgres_changes_signal`.
- Confirm receipts update through `room_message_receipts` Postgres Changes even when database Broadcast delivery is unavailable.
- Confirm playback updates reconcile through the `room_playback` Postgres Changes subscription when Broadcast is unavailable.
- Verify the healthy visible-chat fallback catches up within 5 seconds when no Postgres Changes event arrives; confirm it stops when Rooms is hidden or Activity is stopped.
- Switch Wi-Fi/mobile data and airplane mode; confirm the outbox wakes on network recovery, retries the same message UUID, and produces no duplicates.
- Compare tap-to-server-ack and peer-receive timestamps. Physical-device behavior remains UNVERIFIED until tested on two phones.


## Network resilience follow-up (stacked on PR #175)

- Verify the sender records `chat.message_server_ack`, then `realtime.client_chat_broadcast` with `sent=true`.
- Verify the peer receives `chat_invalidated` over the existing private socket and fetches the authoritative row from Postgres; force-drop the event and confirm Postgres Changes / REST catch-up still recovers it.
- Verify chat history/catch-up requests fail within their dedicated 12-second deadline on a stalled connection and later recover without blocking new invalidations indefinitely.
- Confirm the new Realtime INSERT policy only permits `extension='broadcast'`, `event='chat_invalidated'`, and a currently active room member on the matching `nexus-room-<room_id>` topic.
- Repeat sender/peer delivery and seen-receipt checks on Wi-Fi, mobile data, network handoff, and a deliberately constrained link. Compare tap-to-ack and peer-display timestamps.
- With Android Data Saver enabled or a low advertised downstream bandwidth, verify NewPipe, Piped, and Invidious choose the highest available original-audio stream at or below 128 kbps; when none exists, verify they choose the lowest available original stream. Confirm normal-network selection remains highest quality.
- Verify a fresh cached high-bitrate URL is bypassed for provider re-resolution in constrained mode, while complete local audio cache still works offline and normal-network cached URL behavior remains unchanged.
- Force an audio network failure while offline, restore a validated network, and verify Nexus retries resolution and resumes from the saved position without publishing a new room playback command.
- Test Wi-Fi/mobile transitions against IPv4-only, IPv6-only, and dual-stack stream hosts. DNS should prefer the previously selected family but retain the other addresses as connection fallbacks.
- Confirm constrained-network provider resolution uses the longer 8 s hedge delay and normal-network resolution retains 350 ms.
- Verify repeated fallback REST failures back off (5/10/20/30 s), while a new realtime invalidation or health transition still wakes catch-up immediately.
- Physical-device latency, audio recovery, and constrained-network results remain **UNVERIFIED** until run on two real phones. CI is not a substitute for this section.


## Final low-latency chat repair (stacked on PR #176)
- Confirm `realtime.join_ok` on both phones; if joining fails, record `realtime.join_rejected`, `realtime.socket_failure`, or `realtime.channel_error` details.
- With a joined socket, verify the sender's client Broadcast invalidation is received by the peer and followed by an authoritative Postgres fetch.
- Disable/drop the Broadcast event and verify Postgres Changes still wakes catch-up; disable Realtime entirely and verify the visible-room fallback catches up on its 1–2 second cadence.
- Confirm receipt and playback invalidations arrive through Postgres Changes without database Broadcast triggers.
- After applying the migration, verify no `WarnSendingBroadcastMessage: no partition of relation "messages"` warnings are emitted for room message, receipt, playback or legacy `send_room_message` writes.
- Physical-device delivery latency remains **UNVERIFIED** until measured on both phones. CI is not a substitute for this test.
