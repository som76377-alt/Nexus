# Private Profile PDF Reader

This implementation is intentionally isolated on \`personal/profile-sync-reader\`. Do not merge it into public \`main\`.

## Runtime stack

- Android Storage Access Framework selects PDFs without broad storage permission.
- Android framework \`PdfRenderer\` renders one page at a time. The reader holds only the visible page bitmap and renders off the UI thread.
- A small native Android View supplies previous/next arrows, numeric page jump, swipe navigation and a lightweight 3D rotation page-turn transition. No Compose migration or extra PDF engine is required.
- Shared PDFs are stored in the private Supabase Storage bucket \`nexus-room-pdfs\` with a 100 MiB object limit.
- \`public.room_shared_documents\` stores the active document pointer, SHA-256, current page and monotonic revision for each room.
- The existing authenticated room Realtime WebSocket subscribes to room-scoped Postgres Changes for \`room_shared_documents\`. Receivers fetch the current durable row after an invalidation; reconnect also triggers a catch-up fetch.
- Page changes use \`publish_room_document_page\`, which increments the revision atomically and updates the current page. Only small page-state changes travel through Realtime; PDF bytes are downloaded directly from Storage.

## Security

- Storage is private; no public object URLs are used.
- Storage object paths begin with the room UUID. RLS checks active room membership for uploads and downloads.
- Document metadata is protected by room-membership RLS and active-room expiry.
- No service-role key is embedded in the APK.
- The existing playback/chat tables and policies are not modified by the reader migration.

## Limits and behaviour

- PDFs larger than 100 MiB are rejected.
- A selected document is copied into app cache and SHA-256 checked before sharing; remote downloads are also hash-verified.
- Page changes are debounced briefly to coalesce fast repeated turns.
- A new upload replaces the active room document pointer. The previous Storage object is not automatically deleted yet.
- Room page state is durable, so a reconnecting reader can fetch the latest page. If a client is offline, it cannot receive page turns until it reconnects.
- The current UI is a single-page book presentation with a perspective page-turn transition, not a full two-page spread.

## Verification still required

CI can validate compilation, lint and unit tests. Physical two-phone validation is still required for:
- Uploading a PDF from one phone and automatically opening it on the other.
- Page turns and page-number jumps in both directions.
- Reconnect after a temporary network loss and catch-up to the latest page.
- Large PDFs, cloud document providers and weak mobile data.
- Room membership isolation: a non-member must not download the object or read the document row.
