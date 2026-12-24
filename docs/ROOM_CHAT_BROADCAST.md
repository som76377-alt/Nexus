# Room chat Realtime broadcast optimization

## Scope

This is an additive optimization for the existing private room topic. It does not replace the REST message/receipt reads, change room membership authorization, or modify playback broadcasts.

- A database trigger emits `chat_invalidated` after a message insert.
- A database trigger emits `chat_receipt_invalidated` after a receipt insert or a meaningful update.
- The Android client treats both events as invalidation hints and runs the existing incremental message fetch or monotonic peer-receipt refresh. It does not trust broadcast payloads as message content or as an authoritative receipt.
- Existing Postgres Changes subscriptions and visible-screen polling remain enabled as fallback when this SQL is not installed or a broadcast is missed.
- Typing uses a small ephemeral private Realtime Broadcast (`typing`) with a three-second client expiry. The app calls a new membership-checked `broadcast_room_typing` RPC, which emits the event server-side; clients do not write directly to `realtime.messages`. The existing `set_room_typing` / `other_room_member_is_typing` RPC path and four-second polling remain as fallback.

The broadcast payloads contain only room/message/user identifiers and timestamps. They do not include message bodies, access tokens, or playback data.

## Project and manual application

Target Supabase project region: **ap-south-1 (Mumbai)**.

The SQL is in [`sql/nexus_room_chat_broadcast_invalidation.sql`](sql/nexus_room_chat_broadcast_invalidation.sql).

1. Confirm the project ref/name in the Supabase Dashboard before applying anything.
2. Open that project's SQL Editor.
3. Review the complete script and its rollback block.
4. Run the forward script as a database owner.
5. Verify a message insert and receipt update from two authenticated room members; confirm the receiver refreshes from REST and that the existing Postgres Changes fallback remains configured.

**This repository change does not apply SQL to Supabase.** No live schema, policy, publication, trigger, or function was changed as part of this PR.

## Rollback

The SQL file contains a separate rollback block. Run it only if reverting the optimization. It removes only the two new triggers, their two private trigger functions, and the new `public.broadcast_room_typing(uuid, boolean)` RPC. It leaves existing tables, policies, RPCs, Postgres Changes publication entries, playback functions and playback triggers untouched.

## Operational notes

- Private-topic receive authorization continues to use the existing membership policy for `nexus-room-<room UUID>`. The typing RPC separately checks active membership before emitting; no client-side Realtime INSERT policy is added.
- Message and receipt broadcasts are hints only. Duplicate, delayed or missing hints are safe because clients fetch the current state through existing authenticated endpoints.
- The typing event is intentionally ephemeral and is not persisted by Broadcast. A missed event naturally expires; the existing RPC polling path provides compatibility. If the optional broadcast RPC is missing on first use, the client caches that capability result for the service/repository lifetime and continues using the existing typing RPC; restart Nexus after manually installing the SQL to activate the broadcast path.
- D5 diagnostics log only message IDs and monotonic/server timestamps. Message bodies and authentication material are never logged.
- Physical two-device validation remains required after the SQL is manually installed.
