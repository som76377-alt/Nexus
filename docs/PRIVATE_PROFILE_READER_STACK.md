# Private Profile Reader Stack

This document applies only to `personal/profile-sync-reader`. The branch is intentionally independent of the public Profile implementation on `main`.

## Selected components

- **PDF page rendering:** Android framework `android.graphics.pdf.PdfRenderer`. Nexus has minSdk 24 and PdfRenderer is available from API 21, so no extra PDF engine or native binary dependency is needed.
- **Document picker:** Android Storage Access Framework via `ACTION_OPEN_DOCUMENT`, restricted to `application/pdf`. Persist the read grant so the selected document can be reopened.
- **Page transition:** implement a small native Android View/Canvas transition after validating the reader layout. Do not add a Compose-only page-curl library to this Views-based app or migrate the Profile to Compose solely for animation.
- **Page memory:** render pages on demand on a worker dispatcher. Keep only a small bounded window of nearby bitmaps; evict and recycle pages when they leave the window.
- **Room sync:** reuse the existing room identity and Supabase Realtime client. Broadcast document identity and ordered navigation events only; do not broadcast page bitmaps.
- **Shared document storage:** evaluate the existing Supabase Storage project and current access rules before implementing uploads. Do not change production schema, storage policies, migrations, or backend configuration without explicit approval.

## Deliberately not selected yet

- `androidx.pdf:pdf-viewer-fragment`: currently a beta release and adds a ready-made viewer UI that would conflict with the custom book/page-turn presentation. Re-evaluate only if its compatibility with minSdk 24 and the current Android toolchain is verified.
- Compose Page Curl: not selected because the existing Nexus Profile is a native Android Views `LinearLayout`, not Compose. Adding Compose only for one animation would increase app complexity and dependency footprint.
- Legacy AndroidPdfViewer/Pdfium forks: not selected for the first implementation because platform PdfRenderer covers the required render path without another native PDF engine. Revisit only if device testing finds a concrete rendering limitation.

## Current first slice

- Replace the private branch's old Profile settings with a centered PDF upload entry point.
- Wire Android's document picker and retain the selected content URI.
- Add a small PdfRenderer adapter that renders one page at a time and falls back to a local cache copy when a provider does not supply a seekable descriptor.

This is a foundation, not a completed reader. The page UI, page-number navigation, page animation, shared upload, room protocol, reconnect state, and two-device tests remain to be implemented.
