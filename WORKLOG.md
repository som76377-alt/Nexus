## 2026-12-27 — Fix Realtime client Broadcast authorization

- Root cause confirmed from Supabase Realtime's own `realtime.authorize` implementation: its INSERT authorization probe creates rows with `topic` and `extension` but leaves `event` NULL. The prior Nexus INSERT policy additionally required `event = 'chat_invalidated'`, so it denied all client-originated private Broadcast sends even though room membership/topic were valid.
- Applied live migration `20261227092629_nexus_fix_realtime_broadcast_client_authorization_probe`. The replacement policy retains `TO authenticated`, `extension = 'broadcast'`, active `room_members` membership, exact `nexus-room-<room_id>` topic match, and one-hour active-room check; it no longer filters on `event`.
- Verified the live `pg_policies` definition contains the expected membership/topic/activity checks and no event predicate.
- Added the matching migration file to this PR. Removed the proposed migration that dropped the message, receipt, and playback Broadcast triggers: those are useful fallback paths for message delivery, seen ticks, and playback; Postgres Changes and visible polling remain additional recovery paths.
- Android diagnostics now distinguish local WebSocket queue acceptance from server delivery and explicitly log the Realtime ACK `response.error` code. Physical-device verification remains **UNVERIFIED** until both phones rejoin after the policy update and are tested.

## 2026-12-27 — Chat Broadcast acknowledgement instrumentation (PR #177 follow-up)

- Enabled server acknowledgements for the private client Broadcast channel. Chat invalidation frames now use tracked UUID refs; matching `phx_reply` status/latency is logged, with a 5 s missing-ACK diagnostic. The send call still reports local socket queue acceptance and does not block the sender UI waiting for the ACK.
- Extended `RoomRealtimeClientWiringTest` to guard ACK configuration, ref tracking, ACK handling, and timeout diagnostics.
- Corrected the live HTML diagnostic: Broadcast ACKs are enabled, direct-delivery timing is separated from database insert timing, and the page explicitly identifies itself as two clients in one browser—not a two-phone test.
- Live Supabase inspection: the INSERT policy authorizes authenticated active room members by private topic and event; it does not inspect payload room_id. The current daily `realtime.messages` partitions are present through 2026-12-30 (the earlier missing-partition condition recovered when Realtime initialized). The three database Broadcast triggers remain installed; the PR #177 migration is not applied.
- The five diagnostic inserts had PostgREST origin processing around 282–317 ms; the 2.5 s client-side outlier was not matched by a comparable database processing spike. Two-device latency, Android client Broadcast delivery, and read-tick behavior remain **UNVERIFIED** until tested on the phones.

## PR 1 — restore Realtime watchdog and delivery-path diagnostics

| Task | Status | Branch / base | CI | Evidence boundary |
|---|---|---|---|---|
| Restore the 10 s Phoenix heartbeat reply watchdog; keep join and heartbeat reply branches separate; record socket/reconnect/heartbeat events and per-message delivery path in the existing copied synchronization log | IMPLEMENTED — exact-head CI passed | `fix/restore-room-realtime-heartbeat-watchdog` from `397ed9a3f14c67476d2e18d4641372c41b648cdc` | [Android CI #1361](https://github.com/som76377-alt/Nexus/actions/runs/51548288013) passed (lint, unit tests, debug APK artifact); [Web Room Test #739](https://github.com/som76377-alt/Nexus/actions/runs/51548288129) passed | #165's PR diff explicitly removed the #163 tracker integration while adding typing. The submitted head was stale relative to its base for this file; no merge-conflict evidence was found. Message delivery root cause remains unproven until copied logs show `via=fallback_poll` after a heartbeat timeout. All two-phone/network behavior remains UNVERIFIED. |

## PR B — realtime heartbeat reply deadline

| Task | Status | Branch / head | CI | Learning |
|---|---|---|---|---|
| Track Phoenix heartbeat refs, record reply latency, and force a reconnect when no matching reply arrives within 10 seconds | MERGED — exact-head Android CI and Web Room Test passed; physical-device validation UNVERIFIED | `fix/room-heartbeat-pr-b`; base `f0154fc0bbc84bc4e22ad55d8baa5fd9a2e32e68`; current head `40b957978e2f46437caf0a3e2d86248f1fb25cfb` | Exact-head Android CI and Web Room Test passed | Matching `phx_reply` refs complete only the outstanding heartbeat; stale/unrelated replies are ignored. A silent peer triggers connected=false, socket close, and the existing reconnect backoff. Added fake-socket timeout, ref/latency, and early-reply race tests. The tracker retains an acknowledged ref until the waiting coroutine consumes it, avoiding a callback-before-await race. First Android run exposed three invalid test clock references; replaced them with deterministic zero-based elapsed times. No timeout, retry, concurrency, or read-timeout settings changed. Two-device behavior remains UNVERIFIED. |

## Chat PR 1 — client-side instant and incremental chat

| Task | Status | Head SHA | CI | Learning |
|---|---|---|---|---|
| Replace full-history chat refresh with optimistic UUID sends, incremental message cursors, diffable rows, cheap receipt-only refresh, receipt coalescing and visible-only seen state | PASS (CI); DEVICE UNVERIFIED | `b2785721033f91d1b8d60f2d8c43100510e80140` | [Android CI #1303](https://github.com/som76377-alt/Nexus/actions/runs/50199767935) — success; [Web Room Test #688](https://github.com/som76377-alt/Nexus/actions/runs/50199767954) — success | PR #158 is client-only; approved room styling is preserved, with no Supabase schema/backend changes. Live extractor smoke test was skipped. Send/read latency, peer delivery timing, keyboard/scroll behavior and mobile-data/Wi-Fi behavior remain UNVERIFIED on both phones. |

# Nexus integration work log

## Stream resolver resilience baseline (R0)
| Task | Status | Squash commit | CI run | Learning |
|---|---|---|---|---|
| R0a NewPipeExtractor v0.27.1 baseline | DONE | 7c53cb180b3281aa7c79ce1a69b5f58bee376720 | [Android CI run #717](https://github.com/som76377-alt/Nexus/actions/runs/43024780972) | Included in PR #70's squash merge to main. The exact R0b head commit passed Android lint, unit tests, debug APK assembly and the unsigned-release guard. |
| R0b Provider Lab diagnostics | DONE (code/CI only) | 7c53cb180b3281aa7c79ce1a69b5f58bee376720 | [Android CI run #717](https://github.com/som76377-alt/Nexus/actions/runs/43024780972) | Hidden Provider Lab covers five fixed samples across default, IPv4-only and IPv6-only modes with search, exact-ID selection, resolution, ranged probe and 10-second Media3 playback. Live extractor smoke test was skipped. UNVERIFIED on device: no timestamped Provider Lab reports are recorded for either phone/network combination. |

## R3 stream validation and local failover

| Task | Status | Head SHA | CI runs | Learning |
|---|---|---|---|---|
| R3 stream probe, per-stream headers, IP-family consistency, and local playback-error failover | DONE — squash-merged to main | `162d3e05f80c61d0eeb8293c8feb9d51c107eccb` | [Android CI #792](https://github.com/som76377-alt/Nexus/actions/runs/43262567908) — success; [Web Room Test #364](https://github.com/som76377-alt/Nexus/actions/runs/43262568000) — success | PR #76 was squash-merged on 2026-11-12. S5/S8 code-level regression test covers local recovery bypassing the room-intent forwarding player. UNVERIFIED on physical phones: live probe, live failover, IP-family behavior, and two-phone timing/synchronization. |

## R2 implementation
| Task | Status | Commit | CI run | Learning |
|---|---|---|---|---|
| R2 stream resolver resilience | DONE (code) | 9bdc0172eb1cd224cc287c97c69fbccb96504c3b | [Android CI #768](https://github.com/som76377-alt/Nexus/actions/runs/43149701077); [Web room test #350](https://github.com/som76377-alt/Nexus/actions/runs/43149701042) | PR #71 squash-merged to main as `R2: resilient multi-provider stream resolver`. Exact main SHA: `9bdc0172eb1cd224cc287c97c69fbccb96504c3b`. Final code-only audit: MainActivity and PlaybackService share NexusCatalog; Provider Lab uses NewPipeStreamProviderAdapter directly, leaving one YoutubeCatalogRepository construction; obsolete ExtractorFailoverPolicy/PipedFallbackExtractor/InvidiousFallbackExtractor references are absent; missing/invalid STREAM_PROVIDER_ORDER falls back to newpipe,piped,invidious; CONTENT_UNAVAILABLE and NETWORK alone do not open provider circuits; user-facing errors are generic and retryable, with search diagnostics confined to Provider Lab; room playback still resolves locally through the shared catalogue and existing local fallback path. UNVERIFIED: live NewPipe extraction; live Piped/Invidious; real search fallback and audio on the phone; network-failure recovery on the phone. |

| T4 system interruptions and local-first playback | DONE | c73889587620d89744d55dfe4b6c16dc5945d748 | [Android CI](https://github.com/som76377-alt/Nexus/actions/runs/42376020571); [Web room tests](https://github.com/som76377-alt/Nexus/actions/runs/42376020388) | S5/S8: Media3 audio-focus and becoming-noisy reasons now create local-only interruption intents; transient focus release and explicit Play rejoin the current room timeline without publishing. Drift correction and local fallback are suspended during interruption; pending barriers and remote applies are held until release. Added three S5 regression tests. Android lint, unit tests, debug APK assembly, unsigned-release guard, and web build passed. Two-device behavior remains UNVERIFIED. Net diff: +389 / -5. |

| Task | Status | Commit | CI run | Learning |
|---|---|---|---|---|
| T1 integrate room simplification and remove stale notification permission request | DONE | d3e5fd06393e65918ff7be2c76d479f1319d85cc | [Android CI](https://github.com/som76377-alt/Nexus/actions/runs/42364696177) | Lint, unit tests, assembleDebug and release guard passed. Root causes: stale permission method; 3 appended duplicate test/helper blocks; two SelectTrack fixtures missing artist. Exact duplicate bodies removed; assertions unchanged. |
| T2 single publish path with backoff and seek coalescing | DONE | 9620af8b50f7b61be5a2030eb3dc56c404a3bf36 | [Android CI](https://github.com/som76377-alt/Nexus/actions/runs/42366027758); [Web room tests](https://github.com/som76377-alt/Nexus/actions/runs/42366027761) | Polling no longer publishes. One serialized worker handles intents and RECOVERY, coalesces seek bursts, and retries transient failures with capped exponential backoff. Android lint, unit tests, debug APK assembly, unsigned-release guard, and web room tests passed. Diff: 108 additions / 109 deletions (net -1). |
| T3 commit immutable SPEC and AGENTS rules; enforce SPEC protection in CI | DONE | d1e2bbae25368f4cde1edd06556406f492158347 | [Android CI](https://github.com/som76377-alt/Nexus/actions/runs/42372842460); [Web room tests](https://github.com/som76377-alt/Nexus/actions/runs/42372842550) | SPEC bootstrap guard passed because the base had no SPEC.md; Android lint, unit tests, assembleDebug, unsigned-release guard, and web build passed. Future PR edits to SPEC.md are rejected. The initial implementation's 4-second S2 fallback mismatch was corrected by the S2 follow-up recorded below. |
| S2 follow-up — enforce the three-second new-track fallback deadline | DONE | 67be6509ec3d1567602ccdc560cfffb2e61033ce | [Android CI](https://github.com/som76377-alt/Nexus/actions/runs/42373932753); [Web room tests](https://github.com/som76377-alt/Nexus/actions/runs/42373932759) | Reduced both peer-readiness and local fallback deadlines to 3,000 ms. The regression test asserts playback is still paused at 2,999 ms and starts at 3,000 ms; Android lint, unit tests, debug APK assembly, unsigned-release guard, and web build passed. Two-device timing remains UNVERIFIED. |
| T4 system interruptions and local-first playback | DONE | c73889587620d89744d55dfe4b6c16dc5945d748 | [Android CI](https://github.com/som76377-alt/Nexus/actions/runs/42376020571); [Web room tests](https://github.com/som76377-alt/Nexus/actions/runs/42376020388) | S5/S8: Media3 audio-focus and becoming-noisy reasons create local-only interruption intents; transient focus release and explicit Play rejoin the current room timeline without publishing. Drift correction and local fallback are suspended during interruption; pending barriers and remote applies are held until release. Added three S5 regression tests. Android lint, unit tests, debug APK assembly, unsigned-release guard, and web build passed. Two-device behavior remains UNVERIFIED. Net diff: +389 / -5. |
| T5 playback phase simplification | DONE | 1653c1be0192f53f79c938e785c8cc9c49f7b6b3 | [Android CI](https://github.com/som76377-alt/Nexus/actions/runs/42389718109); [Web room tests](https://github.com/som76377-alt/Nexus/actions/runs/42389718112) | S2/S3/S5/S8: Replaced duplicate player pending-track state and cross-class state callbacks with controller-owned PlaybackPhase exposed through one function; consolidated start lifecycle and resolved MediaSession skips to concrete track/seek intents. Added synchronous phase and skip-resolver regression tests, including rejection of incomplete changed-track metadata. Android lint, unit tests, debug APK assembly, unsigned-release guard, and web build passed. Two-device behavior remains UNVERIFIED. Controller + player-port diff: +294 / -461 (net -167). |

| T6 SPEC-tagged test diet | DONE | 7a41735a2608a9cbb8ac77653e17a52ec4c25900 | [Android CI](https://github.com/som76377-alt/Nexus/actions/runs/42423610086) | S1–S8: all 25 retained ServiceRoomControllerTest tests now identify their applicable SPEC IDs; removed only the T5 PlaybackPhase implementation-detail test. Exact-duplicate audit found none. Lint, unit tests, assembleDebug, unsigned-release guard and artifact upload passed. File 1,586 → 1,567 lines (net −19). |
| T8 dead-code audit and stale controller contract | DONE | 701432bb9e34515d5c84b30cd4fc154e996a7475 | [Android CI](https://github.com/som76377-alt/Nexus/actions/runs/42424785457); [Web room tests](https://github.com/som76377-alt/Nexus/actions/runs/42424785439) | `RoomController.submit(command)` was already absent from the integration baseline; no declaration or caller remained to delete. Audited the controller, player port, activity, playback service, realtime client, domain models/ports and production private members; retained symbols have live references. Corrected the stale controller ownership comment. Android lint, unit tests, debug APK assembly, unsigned-release guard and web tests passed. PR #22 squash-merged to integration. No SPEC changes; diff +4 / -2. |
| T9 diagnostics | DONE | cd597a5cabf120a961f7cc20996d7bdc12312bd7 | [Android CI](https://github.com/som76377-alt/Nexus/actions/runs/42425653240); [Web room tests](https://github.com/som76377-alt/Nexus/actions/runs/42425653183) | S1–S8 observability only: app/device/API/wake-mode metadata, calibrated clock offset/RTT, per-action intent/publish-ack/receive/apply/resulting-drift trace, 60-second drift samples, phase/barrier events, 300-entry ring buffer and formatter tests. Exact-head Android lint, unit tests, debug APK assembly, unsigned-release guard and web tests passed. PR #23 squash-merged. Two-device behavior remains UNVERIFIED. Diff +173 / -22. |
| T10 updater and APK publication audit | DONE | c5ee46e93c1d57d263c82d5010e4e9eb61b14c25 | [Android CI](https://github.com/som76377-alt/Nexus/actions/runs/42426991173) | Audit covered Android CI debug artifact, signed validation artifacts, tag release publication, Gradle release fail-closed rules, updater feed/parser/download verification, installer, manifest and retired background worker. Fixed manual-dispatch-on-tag release/FCM bypass and added a CI contract test. Unknown or unavailable installed signer now reports UNKNOWN rather than asserting a different key; added signer classification tests. Android lint, unit tests, debug APK assembly, unsigned-release guard, contract test and artifact upload passed. No SPEC changes or signing-secret changes. Diff +66 / -26 (net +40). |
| T7 room screen diet | DONE | e2cdbdf7c518039f0bd7b0f9afff808e4f70dfff | [Android CI](https://github.com/som76377-alt/Nexus/actions/runs/42424238995); [Web room tests](https://github.com/som76377-alt/Nexus/actions/runs/42424239013) | S7/S8 presentation-only: active room now shows only room code + Copy code, one-line connection status, chat/composer and Leave; long-press status opens diagnostics/Copy log. Removed duplicate Play/Pause, seek bar, now-playing row, visible diagnostics row, activity playback ticker and active-room intro/navigation chrome. Android lint, unit tests, assembleDebug, unsigned-release guard and web build passed. Visual result UNVERIFIED without device inspection. File net delta −71 lines. |

| Vinyl player motion and owner-supplied assets | PENDING CI | c6e4b4f827789cf99a995dd36cee3dcfdf3c1c51; b5594662c504dc3b3d1c85eb452af6da98c2514c; 8443f26f0772921d8e99d9ba47f43e9ddfcf565a; eb8ce675f2352fb6c0661440bbe5e769fc4c20ea; 34bf697e4d8008588fc18a3723672f50075c6d16; 4c4cfca00ee92258b56a0e940eb56c14b0fdc03d; cd38f7d51f3679455871e392a3fad939518f62a7; f07d6f92ed641fa411588df99878a1c7ece2893f; 992c24192702d28dd0747356ee43e647d006e139; 09d7fda80cf4f01702b7def8954a18fd84aa316d; 027b9d1f7f6a1b4c09e26bd3883b11774bd24b6c; ad53133f42b211e01db447fda82a579ad5d4920a; ec07796a057e2213964380c011174e3cdca9eda5; 093418a27ffb0a3156d3cd455c5e145b19c260f8 | CI not triggered for final head; no dispatch action available | Reused the owner-supplied record/tonearm Git blobs unchanged (628,867 / 16,183 bytes); obsolete asset-fetch script and workflow are absent. Added pure Kotlin tracking/speed math and JVM tests, animated 33⅓ RPM platter and tonearm, and guarded rapid animation reversals. Reduced-motion mode now jumps to static final states without starting the frame ticker or retaining hardware layers. Pivot: 180dp/40dp with +63dp X offset; rest/play-start/play-end angles −42°/0°/+4.5°; lift 4dp. On-device visual result UNVERIFIED. |


## J0 — truth, tripwires, and fast feedback
| Job | Status | Branch head | CI | SPEC IDs | Net line delta | Learning |
|---|---|---|---|---|---:|---|
| J0 truth and CI tripwires | DONE — squash-merged to main | `002473be01f4f30ad1590ee64efa4e9ca98b4657` | [Android CI #802](https://github.com/som76377-alt/Nexus/actions/runs/43354668894) — success; [Web Room Test #374](https://github.com/som76377-alt/Nexus/actions/runs/43354671382) — success | S1–S8 unchanged; no SPEC edits | +100 net (+102 / -2) | PR #78 tested exact head `854c5e68d42a4ece64bfb32512aeca1e82839c31` and squash-merged after both checks passed. Added first-step Media3 opt-in guard, concise lint/unit failure digest, and current-state evidence table. Phone behavior remains UNVERIFIED. |


## J1 — offline-capable persistent audio cache
| Job | Status | Branch head | CI | SPEC IDs | Net line delta | Learning |
|---|---|---|---|---|---:|---|
| J1 persistent byte + metadata cache | DONE — squash-merged to main | PR #79, squash merge `bddd72779564f41ab205176eb5e9fefb74051dc6` (tested head `8bc25743eb9149e39781024e93dbaf06abe861f6`) | [Android CI #814](https://github.com/som76377-alt/Nexus/actions/runs/43359165809) — success; [Web Room Test #386](https://github.com/som76377-alt/Nexus/actions/runs/43359165884) — success on exact tested head | S1–S8 unchanged; no SPEC edits | +577 net (+599 / -22; 15 files) | Squash-merged after both exact-head checks passed. Persistent Media3 byte cache uses app-private files, stable videoId:itag keys, configurable LRU cap (500 MB / 1 GB / 2 GB), persisted metadata, app and room resolver integration, failed-entry eviction before local retry, and You-screen storage controls. Resolver tests cover offline full-cache bypass, fresh URL reuse, provider fallback, thrown provider failure, cap clamping and deterministic LRU ordering. Physical airplane-mode replay remains UNVERIFIED. |

## J2 — stream failover hardening
| Job | Status | Branch head | CI | SPEC IDs | Net line delta | Learning |
|---|---|---|---|---|---:|---|
| J2 classify recoverable failures, bound provider retry behavior, and expose one retry action | IN PROGRESS | `jobs/j2-failover-hardening`, current head pending CI | Exact-head Android CI and Web Room Test pending | S5, S8; no SPEC edits | Pending | Recovery eligibility is limited to HTTP 403/404/410/416, validated-network connection failure/timeout, and read-position-out-of-range. Decoder and parsing errors are excluded. Recovery uses raw service-owned ExoPlayer mutations (not the MediaSession forwarding player), preserves position and playWhenReady, evicts the failed cache entry, and exposes one status line with Retry after exhaustion. Physical room behavior and the one-second resume target remain UNVERIFIED. |


## J3 — Provider Lab and debug-only chaos switches
| Job | Status | Branch head | CI | SPEC IDs | Net line delta | Learning |
|---|---|---|---|---|---:|---|
| J3 Provider Lab chaos diagnostics | DONE — squash-merged to integration | `3f09ffca66db373eb153cd6173550742d8773867` (PR #81; tested head `7c01866a799ac265c6e5e69a98c88cbe908e2ad9`) | [Android CI #822](https://github.com/som76377-alt/Nexus/actions/runs/43373215665) — success; [Web Room Test #394](https://github.com/som76377-alt/Nexus/actions/runs/43373215645) — success | S1–S8 unchanged; no SPEC edits | +434 / −32 (11 files) | PR #81 retargeted from main to integration/room-v2 and squash-merged only after exact-head Android and Web checks passed. Adds per-provider testing and health/backoff diagnostics, six debug-only forced failure classes, timed stream-403 injection, a 40-line environment/config/cache report, and release-build exclusion checks. CI is deterministic and does not contact live services. Physical playback, IP-family behavior, and two-phone acceptance remain UNVERIFIED. |
| J4 remote provider config + NewPipeExtractor PR automation | DONE — squash-merged to integration | `dae8b340debcaddf38c11a980faf362e14de88de` (PR #85; tested head `0b456b8bb9d991c966620af3cdf67caa9ee9563d`) | [Android CI #826](https://github.com/som76377-alt/Nexus/actions/runs/43384317018) — success; Web Room Test skipped by path filter (no room/web paths changed; prior integration Web Room Test #395 passed) | S1–S8 unchanged; no SPEC edits | +360 / −3 (9 files) | Adds allowlisted data-only provider order/enabled config with ETag refresh, last-good persistence and bundled offline defaults; resolver updates are atomic and limited to existing adapters. Adds weekly/manual NewPipeExtractor dependency PR workflow with no auto-merge or live YouTube test. Android lint, unit tests, debug APK, release compile/chaos guard, unsigned-release guard and artifact upload passed. Remote config and provider playback on physical devices remain UNVERIFIED; the main-branch config URL becomes live when integration is later promoted to main. |


## Consolidation preparation — branch repair and owner authorization
| Task | Status | Commit | CI run | Learning |
|---|---|---|---|---|
| Restore mini-player visibility on integration | DONE — merged to integration | `3b819a4476b90bf808b6c9445c76c3ed96cbce91` | [Android CI #925](https://github.com/som76377-alt/Nexus/actions/runs/43695912171) — success | Restored the state-driven mini-player container and visibility predicate lost from integration; added four JVM state tests. UI lifecycle only; YouTube search, extraction, and live playback were not changed or validated. |
| Permit owner-authorized final consolidation merge | DONE — merged to integration | `ebc9a78dd0f21205771b74e5cbdca9e2dd6ce9cc` | [Android CI](https://github.com/som76377-alt/Nexus/actions/runs/43696486989) — success | Owner explicitly authorized changing the default draft-only final-merge rule. AGENTS.md now permits one fully reviewed integration-to-main consolidation PR after exact-head Android and Web checks pass. No app behavior changed. |


## Final consolidation conflict resolution
| Task | Status | Commit | CI run | Learning |
|---|---|---|---|---|
| Preserve current Home discovery design while reconciling branch divergence | DONE — implementation CI passed | `9f70f66f8cab574ff0dc94ae5e2397836b82a7f5` | [Android CI #43697290730](https://github.com/som76377-alt/Nexus/actions/runs/43697290730) — success | Kept main's newer neutral category-row/ripple redesign and its 48dp targets instead of restoring integration's superseded coloured-chip layout. Other overlapping MainActivity and NowPlayingView edits were identical on both branches. The final combined main/integration PR still requires its own exact-head checks. |


## CI reliability — separate debug APK delivery from release-only validation
| Task | Status | Commit | CI run | Learning |
|---|---|---|---|---|
| Upload debug APK immediately after assembleDebug; move release-variant compilation, Provider Lab build-type class inspection, and unsigned-release refusal test to a manually dispatched workflow with a 12-minute compile diagnostic limit | IN PROGRESS | pending | pending | The previous required Android CI assembled the debug APK successfully but did not upload it until after a release-only Kotlin compilation. That step remained in progress for over 45 minutes. Debug validation and release guard validation are now separate so a slow release variant cannot block the installable debug artifact. Release checks are preserved in `.github/workflows/release-validation.yml`, but are not claimed as passed by the debug CI. |


## Nexus Blueprint v1 — owner-directed redesign branch
| Task | Status | Commit | CI run | SPEC IDs | Net line delta | Learning |
|---|---|---|---|---|---:|---|
| Coordinated Nexus visual, Home/Search, local library, recommendations and Blend-domain pass | BLOCKED pending exact-head CI and owner review | redesign/nexus-blueprint-v1 (see branch head in PR) | Pending PR checks | None — S1–S8 playback contract untouched | Pending compare | Branch adds roadmap.md, native Views material tokens, four-tab destinations, local playlists/Watch later, genre presets, deterministic recommendations, local taste aggregation, Blend generator stub, haptics/Reduce effects, debug JankStats and device test checklist. No provider, PlaybackService, Media3 session or room transport behavior was changed. Room persistence remains SharedPreferences not Room; Blend sharing requires approved Supabase pair table/RLS; real CC0 scans unavailable; Rooms still separate Activity. Roadmap-only unit tests were deferred because no immutable S1–S8 SPEC ID truthfully applies. Automatic audio cache remains a separate prohibited playback-layer task. Visual/device behavior is UNVERIFIED. |


## Nexus Blueprint v1 — Home discovery and responsiveness correction
| Task | Status | Commit | CI run | SPEC IDs | Net line delta | Learning |
|---|---|---|---|---|---:|---|
| Render the full local category catalogue, repair first recommendation paint/Reroll, and move blocking app-side work off the UI thread | PENDING exact-head Android CI and owner review | fix/home-discovery-performance (commit pending) | Pending PR checks | None — room-playback S1–S8 behavior unchanged | Pending compare | Root causes found: HomeDiscoveryView exposed only library shortcuts; MainActivity rendered only shelves whose results survived an overly strict official-marker filter; the first fetch awaited one of six selected buckets; the visible Reroll action called the non-reroll path; only Picked for you was recorded in shown history; preference/cache/library reads and lazy catalogue construction happened on the Main dispatcher. Added local category navigation from genre-buckets.json, a bounded first batch for every selected shelf, permissive single-track filtering, all-visible-item history, background preference/repository/search/resolve work, debug timing and a brief Reduce-effects-aware arrival transition. Provider/extractor implementations, PlaybackService, Media3, rooms and SQL remain untouched. Device latency and appearance remain UNVERIFIED. |

Follow-up in the same Home responsiveness task: Search and Now Playing view trees are now initialized on first open, Home category labels reuse one resolved typeface, legacy WorkManager cleanup is dispatched to IO, and individual recommendation rails are capped at eight thumbnails while the For You mix remains 20 tracks.
CI correction: lint's Kotlin compilation found the Home category callback still used the internal DiscoveryBucket parameter type while the view exposes HomeDiscoveryCategory. The handler now accepts the public view model with the same id/query/scope fields. The failed run was stopped at compileDebugKotlin before unit tests or APK assembly; rerun on the corrected head is required.

Search-result playback warm-up follow-up: after the Search results have rendered, the same bounded prefetch path now warms up to the first four visible results in the background (it never gates the search UI). Debug builds also record per-track prefetch resolution time. If a prefetch is already running, the existing two-track concurrency bound is preserved and the current job is not duplicated.

## Performance roadmap — Task 0: read-only branch reconciliation
Base: `integration/room-v2` at `ea2c51e5fe5bc995063d752d9bf400ce0442ad3e`. Compared with `main` at `ca1f10f21316c2eef973caa4b0d77be594dae4b0` and `fix/home-discovery-performance` at the reviewed `90ad391b` snapshot. No wholesale rebase, cherry-pick, overwrite, or branch promotion was performed.

| Area | Decision | Rationale / implementation |
|---|---|---|
| Home category discovery | PORT selectively | Keep the current Home shell and shortcuts; use the bundled category catalogue and declared search scopes in PR #123. No dynamic genre inference or network discovery is introduced. |
| Home Reroll and recommendations | PORT selectively | Use Task 5's cache-first independent shelves and local-only Reroll in PR #129; do not copy the large performance branch wholesale. |
| Reduced timeouts, `MAX_INSTANCE_ATTEMPTS=2`, preferred endpoint | DROP | No repeatable measurements justify changing existing timeout, retry, or endpoint-selection policy. |
| `StreamProbe` vs `LocalStreamRecovery` | KEEP `StreamProbe` | Pre-playback ranged HTTPS/audio/redirect validation and address-family pinning are not replaced by post-failure local recovery. |
| NewPipe lock interruption | PORT cancellation handling | Use the exclusive priority-aware coordinator and `runInterruptible`; preserve concurrency one because shared NewPipe runtime safety is unproven. |
| 250-ms `DefaultLoadControl` start buffer | HOLD | Do not change playback buffering without device evidence and S2/S8 regression proof. |
| `NexusPerformance` timing | PORT / extend | Use debug-only monotonic correlated tracing in PR #124; do not add release overhead or log search text, full URLs, or raw IPs. |

Task 0 is a reconciliation decision record, not a blanket port of `fix/home-discovery-performance`. S1–S8, StreamProbe, playback/room semantics, and existing provider policy remain protected. Exact-head CI for the category-catalogue implementation is triggered by this work-log close-out commit; device rendering remains UNVERIFIED.


## P1 — performance instrumentation
| Task | Status | Branch head | CI | SPEC IDs | Net line delta | Learning |
|---|---|---|---|---|---:|---|
| P1 debug-only startup, Home, search, cache, provider, NewPipe, DNS and Media3 playback tracing | DONE — exact-head Android and Web CI passed; basic app function confirmed on Wi-Fi and mobile data | `93a23ad6c5af1c2149bbfff154fd4e65c640f8f1` | [Android CI #1019](https://github.com/som76377-alt/Nexus/actions/runs/45834256829) — success; [Web Room Test #486](https://github.com/som76377-alt/Nexus/actions/runs/45834256773) — success | S1–S8 unchanged; no SPEC edits | Adds monotonic elapsed-realtime trace IDs and correlated startup/Home/search/provider/NewPipe/cache/Media3/DNS milestones; release builds skip trace clocks, IDs, context propagation and log writes. Search text, complete stream URLs and raw IPs are not logged. No scheduling, timeout, provider policy, cache policy, playback decision, room, updater or UI behavior changed. Owner confirmed the instrumentation APK functions on Wi-Fi and mobile data. Detailed timing-log capture and measured latency improvements remain UNVERIFIED. |


## Performance repair — Task 2: NewPipe access coordinator
| Task | Status | Branch | CI | SPEC IDs | Learning |
|---|---|---|---|---|---|
| Serialize NewPipe's process-wide mutable runtime with foreground/diagnostic/background admission, cancellation-aware foreground preemption, stable normal downloader reuse, and whole-run Provider Lab reservation | IMPLEMENTED — exact-head CI triggered by close-out commit | `perf/task2-extractor-coordinator` | CI pending on close-out head | S2, S8 unchanged; no SPEC edits | NewPipe extraction remains exclusive because concurrent safety is not proven. Foreground requests preempt active lower-priority work and jump queued lower-priority work; queued cancellation releases its place. Home shelf discovery uses BACKGROUND priority. Provider Lab reserves NewPipe for all 15 cells, switches its downloader only while holding the lease, and restores the shared normal downloader in NonCancellable cleanup. Tests cover foreground preemption/order, queued cancellation, FIFO, non-overlap, and downloader identity switching. Branch diff from `integration/room-v2`: +465 / −33 (net +432). The same coordinator and tests are also present in Task 5's CI-passing branch/PR #129. Live extraction, full network interruptibility, device latency, and physical playback remain UNVERIFIED. |


## Performance repair — Task 3: provider selection and hedging

| Task | Status | Implementation commit | CI | Learning |
|---|---|---|---|---|
| Task 3 — advance fallback immediately after fast provider failures/empty search results; hedge only while a request remains slow | IMPLEMENTED — exact-head CI triggered by close-out commit | `3d21c33d70caf236c19b3e1e03332d1b2fc2a1a2` | CI pending on close-out head | The previous fixed stagger delayed fallback after a provider had already failed or returned no search matches. The resolver now advances immediately on completed misses/failures and retains staggered hedging only while a request is still running. Provider order, health cooldown ranking, attempt cap, error classification, and loser cancellation are preserved. Proving tests cover immediate fallback after failure/empty result and avoid unnecessary backup after a fast success, alongside existing slow-hedge/cancellation bounds. Branch diff from `integration/room-v2`: +103 / −9 (net +94). Device/network latency remains UNVERIFIED. |


## Performance roadmap — Task 4: search cache and single-flight
| Task | Status | Branch | CI | Scope and evidence |
|---|---|---|---|---|
| Add bounded process-memory search caching and coalesce identical in-flight searches on the current integration baseline | IMPLEMENTED — exact-head CI triggered by close-out commit | `perf/task4-search-cache` | CI pending on close-out head | Repository-level coordinator caches up to 24 query/scope entries for five minutes and shares identical in-flight requests. Query whitespace/case is normalized for keys; search scope remains part of the key. Shared work runs independently of an individual screen waiter, so cancelling one waiter does not cancel another caller's request. Successful and empty results are cached; failures are not. Tests cover deduplication, waiter cancellation, scope isolation, retry after failure, LRU eviction, TTL expiry and repository integration. Branch diff from `integration/room-v2`: +421 / −1 (net +420). No provider, playback, room, byte-cache, updater, or UI behavior changes. `SPEC.md` unchanged. Device/network latency and cache hit rates remain UNVERIFIED. |


## Performance repair — Task 5: cache-first Home recovery and local Reroll
| Task | Status | Commit | CI run | Net diff | Learning |
|---|---|---|---|---|---|
| Cache-first Home recommendations, independently bounded shelf refresh, and history-aware local-only Reroll | COMPLETE — exact implementation commit passed Android lint, unit tests, and debug APK assembly/upload | `3b1366bb3ccce47c04740b4a5e38a2b01181f9ce` | [Android CI #45935166438](https://github.com/som76377-alt/Nexus/actions/runs/45935166438) | +920 lines (972 additions, 52 deletions; includes the Task 2 coordinator prerequisite) | Home shell appears before asynchronous disk-cache decoding; valid/stale persisted shelves render before network refresh. Each existing shelf has an independent 6-second timeout and a single bounded background worker. Reroll selects only from cached 40-track pools, prefers unseen tracks, then reintroduces oldest-seen tracks with a bounded 120-URL history. Foreground search/playback preempts background NewPipe work and Home schedules recovery afterward. Empty refresh results preserve useful stale recommendations. No SPEC.md edits; S1/S2/S8 unchanged. Live extractor smoke test and physical-device responsiveness remain UNVERIFIED. |


## Performance repair — Tasks 6–7
| Task | Status | Branch / evidence | Learning |
|---|---|---|---|
| Task 6 — bounded speculative audio prefetch with foreground promotion | DONE — exact-head CI passed; basic device install/function confirmed by owner; detailed latency/prefetch behavior still UNVERIFIED | `ae7056b23e4780231fe1b394a102b9efa033304a` on `perf/task6-audio-prefetch` | [Android CI #1054](https://github.com/som76377-alt/Nexus/actions/runs/45942136630) — lint, unit tests, debug APK assembly/upload passed; live extractor smoke test skipped. [Web Room Test #500](https://github.com/som76377-alt/Nexus/actions/runs/45942136666) — passed. One background worker drains a deduplicated queue capped at 12; completed resolved streams use a 12-entry process-memory LRU with a 60-second maximum residence and signed-URL expiry enforcement. Only one likely next track is scheduled after Home discovery. Matching taps promote and join the existing extraction; unrelated taps cancel speculation. Search, Home refresh, navigation away and app background cancel speculation. NewPipe concurrency remains one. |
| Task 7 — DNS/address-family decision | SKIPPED — no production change justified by current evidence | Task 1 instrumentation is available in [PR #124](https://github.com/som76377-alt/Nexus/pull/124); owner reports Nexus functions normally on both Wi-Fi and mobile data. | No network-specific failure has been reported, and no family-correlated trace shows IPv4 or IPv6 is slower or unreliable. `StreamAddressFamily` remains unchanged; this is the intended no-op outcome for a conditional task, not an unresolved app defect. |


## Performance consolidation — reviewer-requested defects F1–F7
Base: `integration/room-v2` at `ea2c51e5fe5bc995063d752d9bf400ce0442ad3e`. The combined PR and exact-head CI are pending.

| Fix | Status | Commit | Proving test | SPEC IDs | Learning |
|---|---|---|---|---|---|
| F1 — preserve/promote search priority | DONE — Android CI #1078 and Web Room Test #520 passed on consolidated head; owner confirmed all five device checks | `1f4a8c8d65e31077d4a7dd5c4aa11af2a457cb72`, `87614b55fafcec04313347c3b30a8b98499704cc`, `be2e33aa5520ac7553ac6be278502e8a0e365d21`, `f4f530ca10569a414822e3269920b1f9610e8453` | `foregroundWaiterPromotesSharedBackgroundSearchToForeground`; `loneBackgroundSearchRemainsPreemptable` | S1–S8 unchanged | Shared worker now owns extractor admission; its context carries BACKGROUND/FOREGROUND and a higher-priority waiter promotes that same job. It no longer inherits/cancels the Home parent loader. |
| F2 — do not cache empty results | DONE — Android CI #1078 and Web Room Test #520 passed on consolidated head; owner confirmed all five device checks | `7f90b3b8a56e9a019ee0496114cf2099088ab213` (cache guard was included in F1 code commit) | `emptySearchResultsAreNotCachedAndCanBeRetried` | S1–S8 unchanged | Only non-empty successful results enter the LRU; failures and empty lists remain retryable. |
| F3 — race-safe hedge boundary | DONE — Android CI #1078 and Web Room Test #520 passed on consolidated head; owner confirmed all five device checks | `eac4a4d2c106cd8d409a69d3047f7bad3ec406bb`, `c7d6c8adeb704a9a45a1e2b42ec9c18ab129f29d` | `outcomeAtExactHedgeBoundaryIsConsumedWithoutHanging` | S1–S8 unchanged | Atomic select between channel receive and hedge timeout prevents a boundary receive from being cancelled after consuming the only outcome. |
| F4 — cancel active OkHttp call | DONE — Android CI #1078 and Web Room Test #520 passed on consolidated head; owner confirmed all five device checks | `3c40f1bd0506a43dd8dfa36f30de0855270f412a`, `7f87855478732ba64a646578db37d21ed7166d8b`, `e17a80c21c85cd7de7bf4cc9c2bf0d7e918fbd5d` | `foregroundStartsPromptlyWhenFakeDownloaderCallIsCancelled` | S1–S8 unchanged | The active extraction registers its OkHttp Call cancellation callback; coroutine preemption invokes Call.cancel(). Task 1 produced no captured latency numbers, so connect/read/call timeouts remain 15s/30s/45s. |
| F5 — exclude lease wait from shelf timeout | DONE — Android CI #1078 and Web Room Test #520 passed on consolidated head; owner confirmed all five device checks | `602987ce39c39d4e22fd296e57851d45b1050ec4`, `0f5e4c00fef9ee9f290d7f51e733ab033a1513d8`, `80b44b0d330e6f0156780f31fa2aa07c39a122b9`, `814c0afb5ba3166354e51d69cc2216bc6719f918`, `b9f5c139f05c6e27a8759b04aa7a1aa33a031e52`, `8a1cb107f18e5208af1964b41473f04cf1fbc666`, `b92ba8890351bfc59e5aa4ea4087d46201f3c55d` | `queuedShelfGetsItsFullTimeoutAfterEightSecondForegroundLease` | S1–S8 unchanged | Shelf deadline is applied inside the admitted extraction, after foreground/diagnostic/background queue wait. |
| F6 — isolate preempted extraction child | DONE — Android CI #1078 and Web Room Test #520 passed on consolidated head; owner confirmed all five device checks | `1f4a8c8d65e31077d4a7dd5c4aa11af2a457cb72`, `f863090ec20b969ec13d1f3e2a6c8a55677f2183` | `tapWhileHomeLoadsCancelsOnlyExtractionChildThenAllShelvesRecover` | S1–S8 unchanged | Shared extractor worker is a child independent of the Home loader. A foreground tap cancels only the extraction child; the supervisor-owned shelf sequence survives and a subsequent Home refresh restores every shelf. |
| F7 — signed URL expiry is the prefetch freshness limit | DONE — Android CI #1078 and Web Room Test #520 passed on consolidated head; owner confirmed all five device checks | `5b73d04d6e4e15e3c988743b3e609a926f911b8d`, `da043a78a169dd957c49da0c76f1b66cb386cda5`, `f54f75f17a581750ee9b42017a2d1fc184ea066a` | `completedPrefetchRemainsUsablePastFormerSixtySecondCutoffWhileSignedUrlIsFresh`; `persistentCacheLookupsCompleteBeforeProviderNetworkResolution`; `fullyCachedPersistentAudioBypassesProviderNetwork` | S1–S8 unchanged | Removed arbitrary 60-second residence cutoff; entries expire only when AudioCachePolicy says the signed URL is no longer fresh. Queue/LRU bounds remain 12. Both speculative and explicit-play fallback use CachedAudioResolver, which checks persistent cache before provider network. |

Consolidated implementation preserves debug-only NexusPerformance traces through the NewPipe coordinator and provider fallback. No Task 1 timing capture exists, so no lower background timeout was guessed. `StreamAddressFamily`, the 250 ms load control, StreamProbe, S1–S8, room/playback ownership, SQL, signing, release publishing and `main` remain unchanged.


## Search coverage and missing-video resilience — in progress

- Added an optional official YouTube Data API v3 search source that returns canonical video IDs, validates IDs, carries API page tokens, and requests the next 25-item page only when the user scrolls. Music scope maps to category 10 (Music), not a promise of complete song classification.
- Search sessions now fan out over the existing resolver search plus configured/discovered Piped and Invidious metadata search sources; results are de-duplicated by video ID. API key is optional; extractor/instance sources continue to work without it.
- Exact canonical watch URLs remain the selection identity and pass unchanged to the existing resolver. If background-audio resolution is unavailable, UI offers opening the original video in YouTube/browser; no hidden WebView JS stream extraction was added.
- API key can be passed as Gradle property `nexusYoutubeDataApiKey` or environment variable/GitHub secret `YOUTUBE_DATA_API_KEY`. Key/quota limitations and platform-terms caveat documented in `docs/YOUTUBE_SEARCH.md`.
- CI, unit tests and APK assembly pending on the feature branch; live API quota/network and device behavior remain UNVERIFIED.


## Adaptive Home discovery engine port — in progress

- Porting the prior draft's useful adaptive engine onto the canonical redesigned `main`, not merging the old-base PR #134 wholesale. Home starts with a bounded taste/exploration query plan, pages five shelves at a time on scroll, and expands up to 40 shelf queries from artist names actually returned by catalog searches.
- Local-only preference memory tracks played artist weights, recommended URLs, explicit track/artist dismissals; ranking is novelty-first with taste and popularity tie-breaks. The plan remains on-device and does not upload listening history.
- Ported the ranked-pool preservation fix so reroll/shelf refresh does not shuffle away the discovery engine's relevance ordering.
- Reroll regenerates the plan; long-press on a recommendation marks it not interested and rerolls. Category browse shortcuts remain available, but are no longer the sole recommendation source.
- PR #135 code head `99bbe9b` passed Android CI (lint, 272 unit tests with 1 skipped, Debug APK assembled/uploaded) and Web Room Test. Official API pages are cached in memory for 10 minutes (128-entry cap) to reduce repeated quota/data use. Live extractor smoke test was skipped; real API-key/quota behavior and physical-device scroll, visual, mobile-data, and data-use validation remain UNVERIFIED.

## Floating bottom navigation — UI polish

- Replaced the text-button row with one shared black capsule used by Home, Search, Rooms and You. It has inset spacing, a subtle grey outline, four fine-line destination icons, and a soft white-grey selection capsule that slides between destinations.
- The main Activity now retains the same navigation view while switching content; the Rooms Activity uses the identical shared component. Navigation destinations and room-session behavior are unchanged.
- Source baseline: `d84ff2a0ab29ee0962bec9b2ee2e40f89dd44170`; implementation branch: `ui/floating-navigation-capsule`. Exact-head Android CI and visual device inspection: pending.

- Navigation follow-up: reduced the floating island to a centered 244dp × 46dp capsule with finer 1.1dp icon strokes and smaller optical glyphs; the selected surface now eases out over 420ms.
- The dock is a transparent overlay rather than a reserved opaque bottom row, so Home content can scroll beneath it. Main and Rooms now share the same bottom/system-inset positioning; Rooms reserves safe space for its composer.
- Fixed cross-Activity tab routing: MainActivity now handles reordered-to-front intents, and destination changes finish the indicator slide before launching another Activity.


## Responsive bottom-controls positioning

| Task | Status | Code commit | CI run | Learning |
|---|---|---|---|---|
| Replace independently bottom-anchored mini-player/navigation with a shared measured vertical host; make edge-to-edge and IME insets explicit; derive shared safe width and scroll clearance from measured geometry | DONE (code/CI) | `9a3dfec07d82ae4c071060a56bff42ec266d8e5d` | [Android CI #47475940554](https://github.com/som76377-alt/Nexus/actions/runs/47475940554) — success: lint, unit tests, debug APK assembly and artifact upload | The player and dock are siblings in one bottom-anchored host with a 10dp design-token gap. System-bar/IME bottom clearance is applied once to that host; both controls share a safe-window-derived width; scroll padding follows the measured host height and margin. Added eight geometry regression tests. No SPEC.md, playback, room, provider, or visual component changes. Physical-device visual validation remains UNVERIFIED. |


## Chat hardening PR A — history, cursor and receipt safety
| Task | Status | Branch head | CI | Device evidence |
|---|---|---|---|---|
| Older-history exception containment with bounded 2s/5s/10s retry, incremental catch-up (10 pages/run), 10s cursor overlap, viewport-fill history loading, overlay insets from measured view heights, and monotonic peer receipts | MERGED — exact-head Android CI and Web Room Test passed; physical-device validation UNVERIFIED | `835dd49eef97c70cd93b1d661f5bee52ca54f168` | Exact-head Android lint/unit/debug APK and Web Room Test passed | Two-phone delivery, 200+ message history, airplane-mode retry, keyboard/overlay visibility and network switching remain UNVERIFIED. |

## Room playback edge-case PR C — stale revisions, start intent and terminal expiry
| Task | Status | Branch / head | CI | Device evidence |
|---|---|---|---|---|
| Prevent stale publish acknowledgements from rolling playback UI backwards; discard superseded local intents; preserve playing intent on seeks during a staged start; use trailing debounce for seek bursts; retain room-expiry error after session cleanup | MERGED — exact-head Android lint, unit tests and debug APK passed; main Web Room Test passed | `fix/room-playback-pr-c` | Android CI #1352 and main Web Room Test #737 passed | Regression fixes: stale ACK comparison now checks the pre-ACK authoritative revision before advancing local revision state; SEEK carries staged play intent; a conflated pending-action signal restarts the 100 ms quiet window immediately on every new tap, including during retry waits. C5/C6 were not reproduced. Two-device playback, drift, barrier timing and expiry UI remain UNVERIFIED. |

## Room chat broadcast optimization PR D — dependent on PR A
| Task | Status | Branch / head | CI | Device / backend evidence |
|---|---|---|---|---|
| Additive message/receipt invalidation broadcasts, ephemeral private typing broadcasts with three-second expiry, incremental REST refresh integration, and message delivery timing diagnostics | MERGED — exact-head Android CI #1355 and Web Room Test #738 passed; main CI #1356/#739 passed | `feat/room-chat-broadcast-pr-d` (merged into `main`, after PRs #162–#164) | Android CI #1355 and Web Room Test #738 passed | SQL is documented at `docs/sql/nexus_room_chat_broadcast_invalidation.sql` for manual application to the ap-south-1 (Mumbai) project. It was NOT applied. Existing Postgres Changes and RPC typing fallbacks remain enabled. Two-phone message/receipt/typing validation and manual SQL validation remain UNVERIFIED. `SPEC.md` and playback triggers/functions are unchanged. |

## Room hardening integration — completed
| Item | Final status |
|---|---|
| PR #162 chat hardening | Merged to `main` |
| PR #163 heartbeat reliability | Merged to `main` |
| PR #164 playback synchronization | Merged to `main` |
| PR #165 chat broadcast optimization | Merged to `main` |
| Final main commit | `a8e457a62b86a1a014e4631773fc57d4324aaf9b` |
| Main Android CI | Run #1356 — passed |
| Main Web Room Test | Run #739 — passed |
| Signed APK validation | Run #163 — signature/version/checksum verification passed; GitHub Release publishing and Firebase notification were skipped because this was not a tag push |
| Physical two-device checks | UNVERIFIED |
| Supabase migration | Manual SQL retained at `docs/sql/nexus_room_chat_broadcast_invalidation.sql`; not applied to live project |


| PR 2 — network-aware room recovery | IMPLEMENTED; exact-head CI pending | `fix/rooms-network-aware-recovery` (stacked on PR #167; merge #167 first) | Pending | Adds a session-scoped default-network callback, 500 ms debounce, 3 s forced-reconnect throttle, one forced socket reconnect plus playback/chat/receipt catch-up, and foreground catch-up without socket closure. Uses existing ACCESS_NETWORK_STATE. Fake-monitor tests cover callback bursts and foreground recovery. Real Wi-Fi/mobile/airplane-mode behavior remains UNVERIFIED. |

| PR 3 — adaptive chat fallback and honest health state | IMPLEMENTED; exact-head CI pending | `fix/rooms-adaptive-chat-fallback` (stacked on PR #168; merge #167 → #168 → #169) | Pending | Chat polling uses actual joined + recent-heartbeat state: 30 s healthy, 4 s for the first two unhealthy minutes, then 10 s; it stops unless the Rooms page is visible and Activity started. The status line shows “Reconnecting…” unless the heartbeat is fresh. Policy tests cover health, intervals, recovery and visibility. Battery trade-off: the 4 s incremental REST poll is limited to a visible, unhealthy room. Device behavior remains UNVERIFIED. |

| PR 4 — reliable persisted chat outbox | IMPLEMENTED; exact-head CI pending | `fix/rooms-reliable-send-outbox` (stacked on PR #169; merge #167 → #168 → #169 → #170) | Pending | Adds a 50-item SharedPreferences outbox with 24-hour expiry, per-room restore, strict insertion order, UUID idempotency and sequential retries (1/2/4/8/15 s). HTTP 408/429/5xx and network IO remain pending; other HTTP 4xx/auth/permission failures become FAILED. Leaving or expiry clears the room queue; worker cancellation stops retries. Tests cover retry/success, permanent errors, restart restore, order, expiry, cap and cancellation. Device persistence/delivery remains UNVERIFIED. |

| PR 5 — best-effort local room message cache | IMPLEMENTED; exact-head CI pending | `fix/rooms-local-message-cache` (stacked on PR #170; merge #167 → #168 → #169 → #170 → #172) | Pending | Caches the newest 200 unique visible server-confirmed messages per room in SharedPreferences; restores them before the server fetch, then reconciles through the existing incremental path. Read/write corruption is ignored; cache is cleared on leave/expiry. Hidden ping rows and pending/failed outbox rows are never cached. Tests cover cold restore, server-row preservation/dedupe, corruption, ping exclusion, 200-row cap and clear. Device behavior remains UNVERIFIED. |


## PR #172 backup exclusion review
- Confirmed `android:allowBackup="false"` and added explicit full-backup plus Android 12+ cloud-backup/device-transfer exclusions for `nexus_room_chat_outbox.xml` and `nexus_room_message_cache.xml`.
- No message cache or outbox data is intended to move through Android backup or device-transfer extraction.


## Room chat broadcast payload fast path — stacked PR pending
- Target branch: `fix/rooms-local-message-cache`; source head: `50a6f9ef1fc5a21957371fb7c40cc86d166572aa` (#172). This PR is stacked on #172 and the preceding #167–#170 reliability stack; merge order is #167 → #168 → #169 → #170 → #172 → this PR.
- E1 adds a manual, unapplied SQL script replacing only `private.broadcast_room_message_invalidation()`; its rollback restores the previous function body exactly. The payload retains its existing keys and adds `id`, `sender_id`, and `body`; it remains on the existing private per-room topic.
- E2 renders validated chat message payloads immediately through `ChatMessageReducer.reconcile`, deduplicates later REST rows, preserves existing scroll/badge rules, leaves ping rows on the existing fetch path, and never advances the incremental cursor from a broadcast. A coalesced incremental catch-up remains enabled; old payloads without a body use the invalidation-only path.
- E3 applies valid `last_read_at` payloads monotonically; only missing/invalid receipt payloads use `other_room_member_read_at`. A one-time initial hydration lookup is retained only when no receipt payload has arrived. Postgres Changes remains as an invalidation-only compatibility path, with a short coalescing window so a paired valid broadcast cancels/suppresses the redundant lookup. Removed the receipt RPC from incremental message refreshes and the post-mark-seen path.
- E4 adds debug synchronization-log timing for chat-send HTTP calls (`dns_ms`, `connect_ms`, `tls_ms`, `ttfb_ms`, `connection_reused`), tap-to-ack, and receiver signal-to-display.
- Regression tests cover payload/fetch deduplication, wrong-room filtering, missing-body fallback, monotonic receipts, and per-send timing instrumentation.
- Exact-head validation for `2c79b86d7110a72bf029fc19c365519d0fe6d8c6`: Android lint, unit tests, debug APK assembly/upload PASS ([Android CI run 51570363659](https://github.com/som76377-alt/Nexus/actions/runs/51570363659)); Web Room Test PASS ([run 51570363723](https://github.com/som76377-alt/Nexus/actions/runs/51570363723)). Debug artifact: `nexus-debug-apk` (artifact 17762301234). Two-device delivery latency and receipt latency remain UNVERIFIED; SQL application remains NOT DONE.

| PR — Postgres Changes recovery and chat latency | IMPLEMENTED; exact-head CI pending | `fix/rooms-postgres-change-delivery` (stacked on PR #174; merge #174 first) | Pending | Use Postgres Changes for chat, receipt and playback invalidations independent of the broken `realtime.messages` Broadcast partition path; record join rejection and Postgres Changes diagnostics; reduce healthy visible-chat fallback from 30s to 5s; serialize incremental catch-up requests; give chat sends a 15s dedicated HTTP deadline and skip the redundant verification GET after transport failure. Two-phone behavior remains UNVERIFIED. |


## 2026-12-27 — Network resilience follow-up (stacked on #175)

- Added best-effort client Broadcast invalidation after a chat row receives its durable REST acknowledgement. The message remains stored in Postgres; the peer fetches by cursor, and Postgres Changes plus REST catch-up remain independent fallbacks.
- Added a narrow live Supabase INSERT policy for private chat invalidations only: authenticated active room members, matching room topic, `extension='broadcast'`, and `event='chat_invalidated'`. Applied as migration `20261227042727_nexus_room_client_chat_broadcast_policy` and verified in `pg_policies`. No managed Realtime table or partition was modified.
- Added Android Data Saver / advertised-downlink network hints. Constrained networks prefer the highest original audio stream at or below 128 kbps (or the lowest original stream when none meet the target); normal networks retain the existing highest-quality selection. In constrained mode, bypass a fresh cached high-bitrate URL and avoid overwriting the normal-network URL metadata; complete local audio cache still wins offline.
- Provider hedge delay is now network-aware: 350 ms normally and 8 s under constrained-network hints.
- DNS retains the preferred address family first but includes other resolved addresses as fallback, and re-pins if the previously selected family disappears after a network transition.
- Playback network failures can remain in a waiting state while offline and automatically retry after Android reports validated connectivity. Recovery uses the existing local-only replacement path, preserves position/play intent, and does not emit a room command.
- Stream URL validation has a longer bounded deadline for slow links (8 s connect / 12 s read / 15 s total). Chat history/catch-up reads use a dedicated 12 s deadline so a stalled poll cannot monopolize the serialized refresh lane for the general 25 s API timeout.
- Chat fallback catch-up is limited to three pages per pass and repeated REST failures back off up to 30 seconds; event-driven wakes remain immediate.
- Added unit coverage for constrained bitrate selection, network-policy thresholds, DNS fallback, offline recovery classification, chat invalidation payloads, and poll backoff.
- Two-phone Wi-Fi/mobile/airplane-mode latency and real constrained-bandwidth audio playback remain **UNVERIFIED** pending physical-device testing. CI must pass on the exact PR head before an APK is supplied.


## 2026-12-27 — Final chat delivery repair (stacked on PR #176)
- Reduced visible-room fallback catch-up from 5s/4s/10s to 2s/1s/2s, with bounded REST-failure backoff reduced to 2s/4s/8s/15s. This directly addresses the measured 5–10 second delay when Realtime delivery is unavailable.
- Reduced the dedicated chat-history/catch-up HTTP deadline from 12s to 8s so a stalled read cannot monopolize the serialized refresh lane as long.
- Expanded Realtime join/socket/channel failure diagnostics with HTTP response code and bounded error detail, without logging credentials.
- Added migration `20261227061000_nexus_rooms_use_postgres_changes_without_database_broadcast.sql` to remove partition-dependent database Broadcast triggers for messages, receipts and playback, and to make the legacy send RPC persist-only. Postgres Changes remains the durable invalidation path; client Broadcast remains best-effort for chat.
- The migration has **NOT BEEN APPLIED** to the live Supabase project. Live database inspection confirmed the three database Broadcast triggers still exist and the `realtime.messages` daily partitions are stale. Do not claim this is fixed on the live backend until the migration is applied and verified.
- Exact-head Android CI, Web Room Test, and two-device delivery latency must be checked on this repair PR. Physical-device latency remains **UNVERIFIED**.

## 2026-12-28 — Recommendation intelligence foundation (PR #180)

- Started a separate Home/recommendation implementation from `main` at `38cd8a758801feda3009ab0ddb2cddaf5b0564a6`; PR #179 remains unmerged and is not used as the base.
- Added `ListeningBehaviorStore`, a bounded device-local ledger keyed by canonical catalogue URL. It samples Media3 playback snapshots and aggregates play starts, forward listening time, completions and early skips. Temporary resolved audio URLs are not persisted.
- Added `SoundProfile` and `AudioFeatureProvider` contracts plus a metadata-only fallback. The fallback is explicitly labelled `METADATA_INFERENCE`; it is not acoustic/waveform analysis.
- Added multi-signal ranking, artist/sound diversity reranking, playlist sequencing and offline evaluation metrics (precision@K, NDCG@K, artist diversity, pairwise win rate).
- Connected listening events and the ranker to Home discovery; refreshed the Home discovery hero/category controls; added explicit “Not interested” and metadata-driven “Explore this sound” actions; added a debug-only Recommendation Lab comparing the current baseline and new ranker on the same local candidate pool.
- Added unit tests for feature labelling, ranking, duplicate/dismissal handling, playlist ordering and evaluation metrics.
- Added `docs/RECOMMENDATION_SYSTEM_DESIGN.md` with architecture, local-data rules, audio-model selection gates, benchmark design and staged completion sequence.
- First exact-head CI run #1446 failed during Kotlin compilation in `RecommendationEvaluator.kt`; the ambiguous/unresolved power expression was corrected in commit `8d31e59b6e5cf042a90f1b823aee7459fefe0381`.
- Exact-head Android CI run #1447 for `8d31e59b6e5cf042a90f1b823aee7459fefe0381` is currently running. Lint is in progress; unit tests and debug APK assembly/upload have not yet run. No APK is available from this PR yet.
- No playback resolver/provider order, room protocol, Supabase backend, updater, signing/release workflow, or `SPEC.md` changes. Physical-device behavior remains **UNVERIFIED**.
- This is the first implementation slice, not the completed acoustic recommendation system. No MERIT/CLAP/OpenL3/Essentia model has been integrated; real audio-model selection requires permitted-audio benchmarks and a separate license/runtime review.


## 2026-12-28 — Recommendation correctness and audio-model feasibility follow-up

- Exact-head Android CI for the original recommendation foundation commit `31e938f2bae28d61d58c7d30955f8bb213339318` passed in run #1448 (Android lint, unit tests, debug APK assembly and artifact upload).
- Fixed a ranking-order defect: `RecommendationMixer` previously shuffled already-ranked taste candidates and shuffled the final mixed list, discarding the personalized ranker's ordering. It now keeps taste order stable and interleaves the ranked taste list with discovery candidates. Added `RecommendationMixerTest` to guard relative order.
- Fixed listening-ledger start accounting so a media item selected while Media3 is still `STATE_IDLE` does not increment playStarts before buffering/ready.
- Added `docs/AUDIO_MODEL_SELECTION.md` with the model/license/runtime assessment and benchmark protocol. MERIT is not selected for direct Android deployment because its MERT-v1-330M backbone is large and its published training dataset is CC BY-NC-SA 4.0; CLAP requires an MS-PL license review; OpenL3 requires mobile runtime/footprint testing; Essentia has AGPL/model-license constraints. YAMNet/TFLite is the first mobile feasibility baseline, not a final music similarity model.
- No audio model is integrated yet. Nexus currently plays remote catalogue streams; do not capture, retain, or index arbitrary YouTube playback audio for model purposes without a permitted source and rights review. Acoustic-model quality and Android resource use remain unbenchmarked.
- No playback path, provider order, rooms, Supabase backend, updater, signing workflow, or SPEC.md changes. Device-level recommendation quality, latency, RAM and battery remain UNVERIFIED.
- Follow-up fixes and the new regression test are committed on the PR branch; exact-head CI is pending for the updated branch head.


## 2026-12-28 — Open-vocabulary sound discovery and acoustic baseline

- Removed the fixed `genre-buckets.json` catalogue and its Home loader. Home's discovery chips are now derived from emergent clusters in recent/saved library metadata; initial search seeds are generated from discovered cluster descriptors and listener artist history.
- Replaced the fixed mood/instrument/texture word maps with open-vocabulary title descriptors. Metadata-derived terms are explicitly labelled metadata inference and are not represented as acoustic facts.
- Added `SoundClusterDiscovery`: cluster count and membership emerge from similarity between observed profiles; labels are generated from member descriptors, not a predefined genre taxonomy.
- Removed the mixer's hard requirement for at least five genre buckets. It now accepts any number of runtime candidate pools, including zero, while preserving ranked taste order.
- Added `AudioEmbeddingProvider` and `PcmSoundFeatureExtractor`, a dependency-free 38-dimensional spectral/temporal DSP baseline for PCM. Added `PcmAudioFeatureProvider`, which requires an explicit `PermittedPcmSource`; no remote YouTube stream source, capture, or persistence was added.
- Added regression tests for open-vocabulary clusters, arbitrary pool counts, PCM feature extraction, and metadata-only labelling.
- Important boundary: the DSP implementation is not connected to Nexus's remote playback pipeline and is not yet used to rank YouTube catalogue tracks. It is ready for a permitted local/licensed PCM source. MERIT, CLAP, OpenL3, Essentia, and YAMNet neural models are still not integrated; no measured model has been selected.
- No changes to playback resolver/provider order, rooms, Supabase, updater, signing/release workflow, or SPEC.md. Device-level sound quality, runtime, RAM, battery and low-network behavior remain UNVERIFIED. Exact-head CI is pending.


- Follow-up cleanup: removed the remaining fixed genre asset and loader, renamed mixer input to dynamic candidate pools, and changed Home copy to avoid implying fixed mood categories.
- Added a PCM-backed provider test proving DSP profiles are produced only when the caller supplies a permitted buffer; missing PCM returns no profile rather than a guessed acoustic result.
- Final branch head for this slice is being validated by exact-head Android CI; no APK is claimed until that run completes.


## 2026-12-28 — Recommendation quality follow-up

- Normalized sound evidence across the listener profile so a longer history cannot inflate the sound score simply by containing more events; recent artist signals are deduplicated before weighting.
- Listener evidence now discounts repeated early skips and decays with a 30-day half-life, allowing the taste profile to adapt instead of treating old listening as permanently dominant.
- Cached feature profiles within each ranking/sequence pass so an acoustic provider is not repeatedly invoked from the O(n²) reranker.
- Embedding comparisons now require a matching feature/model version; equal vector length alone is not treated as proof that two coordinate spaces are comparable.
- Replaced transitive connected-component sound clustering with deterministic complete-link assignment to reduce unrelated tracks being chained into one cluster through a single bridge track. Added a regression test for the chaining case.
- Bounded PCM resampling and analysis to the first ~15.5 seconds, reject non-finite input samples in the analysed window, and removed per-frame list allocations from spectral-flatness and flux calculations. DSP feature version incremented to `2`.
- Added regression coverage for model-version mismatch, one-profile-per-track reuse, invalid PCM, bounded long-input processing, and cluster chaining.
- These changes improve correctness and bounded resource use, but do not change the audio-source limitation: no permitted PCM source is wired to remote YouTube playback, no neural audio model is integrated, and actual music-similarity quality remains unmeasured. Exact-head CI and APK are still pending.


## 2026-12-28 — Live playback acoustic feature path

- Added a Media3 decoded-PCM identity processor that observes only active playback, downmixes/resamples transient samples to 16 kHz, and emits bounded eight-second windows.
- FFT extraction runs on a single background executor with one pending window maximum; overloaded devices skip an analysis window instead of blocking playback or building an unbounded queue.
- The processor passes original decoded PCM through unchanged. PCM samples are not persisted; only versioned feature vectors are stored locally, bounded to 300 canonical catalogue URLs.
- Connected the stored acoustic profiles to Home ranking, sequencing, and emergent sound clustering. Unmeasured tracks retain the explicit metadata fallback; the UI discloses local-only analysis.
- Expanded DSP representation from 38 to 92 continuous values: normalized spectral bands, temporal variation, frame statistics, and energy-envelope autocorrelation. No fixed genre/mood/instrument taxonomy was introduced.
- Added pass-through and paused-playback gating tests, plus updated DSP dimension tests.
- CI run #1498 passed the opt-in guard but failed compilation because the custom sink override used the wrong Media3 signature and a removed builder method. Corrected the override to the Media3 1.11.1 three-argument API, removed the unsupported builder call, and disabled audio offload through TrackSelectionParameters so decoded PCM remains available. CI run #1501 is now validating the corrected code; no APK or green CI is claimed yet.
- Scope remains limited to audio already decoded for user playback. Unplayed YouTube candidates are not fetched/decode-sampled in the background; this needs a separate source-rights/platform-terms review. Thus acoustic cold-start coverage is still incomplete and recommendation quality is UNVERIFIED.
