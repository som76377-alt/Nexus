# Nexus visual system — Classic Web Authoring Software

**Status:** Isolated redesign experiment on `experiment/classic-web-editor`  
**Baseline:** `feature/home-smart-mixes-room-blend` at `40e3d77eee9ba28a731de26ecc051fcd7082ea60`  
**Reference:** Owner-supplied screenshot of a 1990s WYSIWYG HTML editor  
**Production:** `main` is not modified. No merge is authorized by this design note.

## Art direction

Reinterpret the reference as a mobile music application that feels like a carefully made 1990s desktop authoring tool. This is not Windows Vista/Aero, Frutiger Aero, generic Windows 95 theming, or a modern Material UI with grey recolouring.

The visual language is built from:
- A compact, framed application title strip with restrained title typography.
- Dense but readable command toolbars with square, raised controls, separators, and genuine icon artwork.
- Recessed content wells, crisp one-pixel outlines, and visible light/dark bevel edges.
- Warm ivory/yellow "document" surfaces inspired by the reference's editing canvas.
- Neutral grey application chrome with black/dark-grey text and a restrained blue selection/focus state.
- Small, exact labels and consistent baselines. No decorative nonsense text, arbitrary font sizes, or filler content.

## Core palette and geometry

Use a shared palette instead of screen-specific guesses:
- App chrome: classic neutral grey (approx. #C6C6C6).
- Main panel face: #E0E0E0; raised control face: #D4D4D4; pressed face: #B8B8B8.
- Highlight edge: #FFFFFF; mid edge: #707070; deep edge: #303030.
- Document surface: warm pale ivory (approx. #FFFCCB), with near-black text.
- Selection/focus: restrained classic blue; use only for selected items, keyboard focus, and active progress.
- Secondary surfaces: neutral light grey, not unrelated gradients or saturated accent cards.

Bevels must be deterministic: a dark outer edge, a light top/left highlight, and a darker bottom/right edge. Raised controls become visibly pressed when activated. Recessed wells use the inverse edge treatment. Avoid pill controls, giant rounded corners, glass, blur, glossy Aqua gradients, floating capsules, and shadows that look like modern cards.

## Typography and text

- Use the platform sans-serif family throughout, with a restrained bold face for titles and toolbar labels. Do not ship a font that imitates a proprietary OS face.
- Use a monospaced face only for technical values such as elapsed time, duration, room codes, and status data.
- Shared type scale: 10sp technical micro-labels, 11sp captions, 12sp supporting text, 14sp body and control labels, 15sp section headings, 18sp screen titles, and 20sp primary page headings.
- Keep actual product terminology and concise labels. Do not invent pseudo-English, nonsense strings, decorative letter spacing, or placeholder copy.
- Do not bundle proprietary system fonts. Prefer an existing platform face or a properly licensed open font already in the repository.

## Icons and artwork

- UI action icons must come from one consistent, properly licensed icon family.
- Prefer original SVG/vector sources or native vector drawables so they remain sharp at every density. The first Nexus toolbar and action set is stored as vector drawables and attributed to Material Design Icons under Apache-2.0 in `app/src/main/assets/MATERIAL_ICONS_NOTICE.txt`. Do not enlarge the existing 32×32 Oxygen PNGs and call them high-resolution.
- No AI-generated icon art, emoji, arbitrary Unicode glyphs, clip-art mixtures, blurry screenshots, or rasterized toolbar mockups.
- Keep the actual album artwork and video thumbnails as supplied content; do not substitute decorative generated images.
- Every icon must have a meaningful content description, consistent optical size, and aligned baseline.

## Screen-level redesign

Every app surface must share the same visual grammar. A theme change is incomplete while one screen still contains unrelated modern cards, floating pills, or old styling.

- **Application shell:** replace the glass/Aero shell with compact title chrome, command toolbar(s), classic navigation controls, and a stable content viewport. Adapt the hierarchy for a phone instead of shrinking a desktop screenshot.
- **Home:** organize History and Playlists as clear destinations; retain the genre/activity presets and Daily Mood, Weekly Mood, and Blend mix sections from the current feature branch. Use compact, aligned modules with deliberate hierarchy and no empty decorative panels.
- **Search:** use a clearly framed query field, an explicit command button, consistent filter controls, and a dense but touch-readable result list. Preserve search scope, session identity, paging/infinite loading, and playback selection behavior.
- **Now Playing / mini-player:** use a coherent transport-control panel with consistent real artwork, legible track metadata, a precise seek control, and pressed/disabled states. Preserve the approved mini-player outer geometry and playback/seek behavior unless a separate request authorizes changes.
- **Playlists / Library / You:** present collections, history, settings, and account actions using the same toolbar, list-row, properties-panel, and document-surface vocabulary.
- **Rooms:** apply the shared visual system to the room's surfaces and controls, but do not alter room synchronization, message delivery, typing/read receipts, chat scrolling, or the approved room compartment geometry as part of a visual-only task.

## Mobile rules

- Treat Android phone dimensions as the primary canvas, not a desktop viewport compressed to fit.
- Keep primary controls at touch-friendly sizes (target 44dp touch areas), even when the visible artwork is smaller.
- Keep type readable at normal display density; no body copy below 12sp and no inconsistent scaling.
- Use real spacing tokens, alignment guides, and shared component dimensions. Avoid arbitrary pixel offsets and per-screen exceptions.
- Support system insets, keyboard visibility, scrolling, accessibility, and reduced-motion settings.

## Behavior boundaries

This branch is presentation-only. Preserve the current feature branch's Home/Mood/Blend behavior, search and paging behavior, playback, Media3 service, updater, provider resolution, local library persistence, room protocol, Supabase schema, signing, and release configuration. Do not edit `SPEC.md`.

## Current implementation on the experiment branch

The first end-to-end pass is now present on `experiment/classic-web-editor`:
- Shared neutral-grey/ivory palette, platform typography, square geometry tokens, and a density-aware native bevel drawable with raised, pressed, focused, recessed, and document-surface states.
- Compact application title strip with working Search and Settings destinations; labelled Home/Search/Rooms/You command strip; the mini-player keeps its existing 336dp maximum width and 84dp height.
- Home, Search, Playlist index, Library/History, You settings, and full Now Playing have been rebuilt with compact framed panels, explicit alignment, real action labels, and native vector artwork.
- Genre/activity presets retain their distinct color identity as restrained side markers; Daily, Weekly, and Blend are compact framed mix controls.
- Rooms receives the shared bevel treatment while its sync, message, typing, scrolling, and viewport code paths are not intentionally changed.
- Existing track thumbnails remain loaded from their original image URLs; the Now Playing screen now displays the real track artwork instead of an invented visualizer placeholder.
- Media3 actions, search/session callbacks, paging triggers, Library callbacks, updater flow, and room callbacks remain in their existing owners.

This describes the source changes only. Android lint, unit tests, APK assembly, and screenshot/device inspection are not marked complete until the exact branch head passes the relevant checks. No physical-device behavior is claimed.

## Verification and acceptance

A visual redesign is not accepted merely because it compiles. Before it is considered complete:
1. Build every screen from shared visual tokens and reusable components; check for legacy styling that leaks through.
2. Confirm icon sources, licence, source resolution, optical size, and density behavior.
3. Run Android lint, JVM unit tests, and debug APK assembly on the exact branch head.
4. Run the Web Room Test if room or player behavior is affected.
5. Inspect screenshots at the target phone viewport and verify clipping, text sizing, touch targets, alignment, contrast, and visual consistency.
6. Keep physical-device behavior (mobile data/Wi-Fi, background playback, lock-screen controls, and two-device room sync) marked unverified unless actually tested.

The branch remains isolated. Do not merge into `main` without the owner's explicit authorization.
