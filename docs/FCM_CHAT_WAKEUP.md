# Design note: FCM wake-up for background room chat

**Status:** design only. No Firebase SDK, Android manifest entry, Firebase configuration, Supabase SQL, Edge Function, webhook, or server code is added by this note.

## Why consider it

Nexus currently keeps room Realtime connected from the service-owned room session while the process is alive. On some Android devices, including devices with aggressive vendor battery management, the process or socket may be suspended or killed when the app is backgrounded or the screen is off. A data-only Firebase Cloud Messaging (FCM) message could provide a best-effort wake-up signal so Nexus can fetch missed room rows from Supabase.

FCM is a wake-up hint, **not** a replacement for the database or the room's incremental REST reconciliation. The database remains the source of truth. Push delivery is not guaranteed to be immediate, especially under Doze, vendor power management, loss of connectivity, force-stop, or FCM throttling.

## Cost and current limits

Firebase lists **Cloud Messaging (FCM) as no-cost on both Spark and Blaze**. The Spark plan does not require a payment method for no-cost products. This is the FCM product charge, not a promise that every surrounding service or integration is free: Supabase Edge Function usage, database webhook traffic, logging, and any other Google Cloud services have their own plan limits and billing rules.

Official references:
- [Firebase pricing plans — FCM is a no-cost product](https://firebase.google.com/docs/projects/billing/firebase-pricing-plans)
- [Firebase pricing — Cloud Messaging is marked no-cost](https://firebase.google.com/pricing)

The Supabase side has separate Free-plan limits. The current Supabase pricing/billing documentation lists **500,000 Edge Function invocations per month**, **2 million Realtime messages per month**, and **200 peak Realtime connections** on Free; Free projects can pause after a week of inactivity. A webhook-driven function invocation per chat insert counts toward the Edge Function invocation allowance. These quotas are shared at the organization/project-plan level as described by Supabase, and should be checked against the actual organization plan before implementation:
- [Supabase pricing](https://supabase.com/pricing)
- [Supabase billing and quotas](https://supabase.com/docs/guides/platform/billing-on-supabase)
- [Supabase Edge Function invocation pricing](https://supabase.com/docs/guides/functions/pricing)

FCM still enforces delivery quotas and throttles. The current official documentation describes:
- A default HTTP v1 downstream quota of **600,000 messages per project per minute**.
- Android per-device limits of **240 messages per minute** and **5,000 messages per hour**.
- Collapsible-message throttling: a burst of **20 messages per app per device**, then a refill of one message every three minutes.

These are platform protection limits, not a recommended send rate. Google says quotas can change; check the official page before launch:
- [FCM throttling and quotas](https://firebase.google.com/docs/cloud-messaging/throttling-and-quotas)

For Nexus, a collapsible “room changed” hint is preferable to sending one push per chat message. Several chat inserts can collapse into one wake-up; after waking, the app fetches every missed message by its existing cursor.

## Proposed end-to-end flow

1. The owner creates a Firebase project and registers the Nexus Android application using the exact Android application ID/package name.
2. The owner enables Firebase Cloud Messaging for that project and downloads the Android app's `google-services.json`. This is Firebase client configuration, not the server credential.
3. A future Android integration adds the Firebase Messaging SDK and a `FirebaseMessagingService`. It obtains the device's FCM registration token and securely registers/refreshes that token with the authenticated Nexus account in Supabase. Token rotation and logout/device removal must be handled.
4. A new row is inserted into `public.room_messages`.
5. A Supabase Database Webhook for `INSERT` on `room_messages` invokes a Supabase Edge Function. Supabase documents Database Webhooks as asynchronous and supports calling an Edge Function from a webhook. **Important privacy detail:** the standard row webhook may include the inserted row's fields, including the message body, in the webhook request to the Edge Function. The function must immediately discard the body and must never forward it or log it. If the owner also wants to keep message text out of the internal webhook request itself, a future owner-approved database-side projection/wrapper must send only `room_id` and message ID; that is not implemented here:
   - [Supabase Database Webhooks](https://supabase.com/docs/guides/database/webhooks)
   - [Supabase Edge Functions](https://supabase.com/docs/guides/functions)
6. The Edge Function validates that the insert belongs to a valid room, finds the other active room member's current FCM registration token, and sends a data-only FCM HTTP v1 message to that device. It must not trust an arbitrary client-supplied token or room ID without server-side membership checks.
7. The Android service receives the data message and schedules a short, bounded catch-up. It fetches messages/receipts from Supabase using the existing incremental cursor, deduplicates by message ID, and updates the room UI if it is visible. It does not treat push payload data as chat content.

The Supabase webhook should send only the minimum event identity needed by the Edge Function. The Edge Function should send a compact FCM data payload such as:

```json
{
  "message": {
    "token": "<recipient-device-registration-token>",
    "data": {
      "event": "room_chat_changed",
      "room_id": "<opaque-room-id>",
      "message_id": "<inserted-message-id>"
    },
    "android": {
      "collapse_key": "room_chat_sync",
      "ttl": "300s"
    }
  }
}
```

This is illustrative only, not deployable configuration. The exact Android priority and TTL need testing against current FCM guidance and Nexus's intended battery behavior. If multiple chat rows arrive close together, the collapse key should coalesce wake-up hints; the subsequent REST catch-up must retrieve all rows, not just the ID in the latest hint.

## Payload privacy

**Never put message text in the FCM payload.** Also omit message previews, attachment URLs, sender display names, profile information, read receipts, and any other private chat content. The payload should say only that a room changed and identify the room/cursor needed for a server-authorized fetch.

FCM data messages are transport metadata and can be exposed in device diagnostics or provider infrastructure. Treat the payload as observable. The app must fetch the actual message only after Supabase authentication and room-membership authorization.

## Credentials and secrets that must never enter the repository

- Firebase service-account JSON files and their private keys.
- Any legacy FCM server key, if one still exists in an old Firebase project. Do not build a new integration around the legacy server-key API; use the HTTP v1 API with OAuth 2.0 credentials.
- OAuth 2.0 access tokens, refresh tokens, and signed JWT assertions derived from the service account.
- Supabase secret/publishable-key management credentials that are server-only, especially the Supabase `service_role` / secret key.
- Database-webhook shared secrets, Edge Function invocation secrets, and any signing/HMAC secrets used to authenticate webhook requests.
- Production FCM registration tokens in source files, test fixtures, screenshots, logs, or documentation. They are device identifiers and should be handled as sensitive operational data.

The HTTP v1 API uses OAuth 2.0 authorization. Google documents Application Default Credentials, a service-account JSON file, or a short-lived OAuth 2.0 access token derived from a service account; the old legacy server-key approach is not the design target:
- [Authorize FCM HTTP v1 send requests](https://firebase.google.com/docs/cloud-messaging/send/v1-api)

Keep the service-account credential only in Supabase Edge Function secrets (or another approved server-side secret manager). Supabase documents production Edge Function secrets and warns against placing secret values in committed files:
- [Supabase Function secrets](https://supabase.com/docs/guides/functions/secrets)

`google-services.json` is app configuration rather than the FCM server private key. The owner creates it when registering the Android app. It should be added only through the project's approved configuration process; it must never be confused with or used as a substitute for server credentials.

## Battery and reliability trade-offs

- FCM can wake a process for a short handler, but it cannot guarantee a permanently live socket or override every OEM battery policy.
- Android's FCM receive callback has a limited execution window. The handler should do minimal work and schedule longer work rather than performing a full history sync inside the callback:
  - [Receive messages in Android apps](https://firebase.google.com/docs/cloud-messaging/android/receive-messages)
- High-priority delivery is not a free “keep-alive” mechanism. It is subject to FCM policy and deprioritization; a silent sync-only message may not receive the same treatment as a user-visible urgent notification. Prefer coalesced, minimal wake-ups and measure actual delivery on the target iQOO devices.
- A wake-up can briefly activate CPU and radio, increasing battery use. Coalescing reduces repeated wakeups, but a longer TTL may deliver stale hints after a long offline period. The app must always reconcile against the current server cursor.
- A device that is force-stopped or has FCM disabled may not receive a message until the user launches the app again.

## Owner decisions before implementation

1. Approve a Firebase project and confirm its Android package registration.
2. Decide where the Edge Function's service-account credential will be stored and who can rotate it.
3. Decide whether the webhook should target only the other current room member, and define token cleanup on logout, account deletion, and device replacement.
4. Choose a collapsible message policy, TTL, and acceptable wake-up latency after measuring both phones with screen off and vendor battery management enabled.
5. Approve a privacy review of the registration-token table, webhook authentication, Edge Function authorization, retention, and logs.

**No implementation is authorized by this note.** No Firebase dependency/configuration, FCM token storage, Supabase schema change, webhook, or Edge Function has been added.
