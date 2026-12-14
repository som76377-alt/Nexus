# Nexus visual system — Frutiger Aero experiment

**Status:** Reversible UI experiment on `experiment/frutiger-aero`  
**Baseline:** `main` at `1aa49c73f1cb12e6b0d9fc2da6226fbfb211100e`  
**Identity:** An early-web music player with clear blue glass, aqua light and optimistic desktop-media character.

This document describes the experiment only. It does not authorize merging it into `main`. The original visual baseline remains available on `main` and is the rollback point.

## Art direction

The reference vocabulary is the polished desktop software of roughly 2004–2011: Windows Vista Aero glass surfaces, Windows Media Player-era media controls, rounded Windows Live-era buttons, clear blue gradients, thin light rims and a restrained upper reflection. This is an original Nexus interpretation, not a pixel copy of a proprietary app.

Principles:
- Blue sky and water tones form the foundation; deep marine blue carries text and action meaning.
- Panels feel like clear, cool glass: a light vertical gradient, a narrow white edge and one static reflection band at the top.
- Primary actions use a saturated blue-to-cyan gradient; secondary controls use pale aqua glass.
- Album artwork and track thumbnails remain the real content, never decorative overlays.
- Use rounded edges with deliberate hierarchy. Do not turn every item into an oversized pill.
- Avoid dark neon, random rainbow accents, excessive blur, fake lens flares and moving shimmer.
- Keep text readable against light surfaces and retain 48dp minimum touch targets.
- Do not use AI-generated shine, textures, photography or interface screenshots.

## Palette

| Token | Hex | Role |
|---|---|---|
| Canvas | #DAF3FA | Cool sky-blue page foundation |
| Surface | #F6FDFF | Clean glass-white surface |
| Raised | #CDEDF8 | Pale aqua secondary surface |
| Foreground | #09314E | Deep marine text |
| Muted | #396983 | Secondary labels and metadata |
| Action blue | #0084C3 | Primary buttons and seek progress |
| Aqua | #35C6D8 | Supporting highlights |
| Deep blue | #005B99 | Deepest brand / selected states |

The older semantic palette names remain as compatibility aliases so existing presentation code can move safely without changing behavior.

## Material treatments

| Material | Native implementation | Use |
|---|---|---|
| Aero canvas | Low-contrast vertical sky gradient | Main page background |
| Glass panel | White-to-aqua vertical gradient, 1dp white rim, static top reflection | Search, room compartments, playlist/library rows |
| Glass control | Bright aqua-white gradient and thin rim | Search field, shortcuts and secondary actions |
| Glossy primary | Blue/cyan vertical gradient with upper white reflection | Search, create/join, play, selected navigation and room actions |
| Content image | Existing real thumbnail or supplied artwork | Tracks and playlist art; never generated as texture |

All effects are created with Android's native `GradientDrawable` and `LayerDrawable`. No continuous animation, per-frame bitmap work or new visual dependency is added. The current experiment does not bundle a photographic wallpaper or synthetic texture; a real photograph may only be added in a later change after its exact file, licence and intended crop have been reviewed.

## Typography

Use the platform's `sans-serif`, `sans-serif-light` and `sans-serif-medium` faces to approximate the clear Segoe-style hierarchy of that desktop era without bundling Microsoft's proprietary fonts. Durations and technical codes retain a monospace face. Script-specific fallbacks remain a separate coverage concern.

## Component rules

- Navigation keeps its existing four destinations, touch targets, selection motion and callbacks; only its surface and ink colours change.
- The mini-player keeps its measured outer dimensions, position, margins, artwork geometry, seek behavior and playback callbacks.
- Search keeps the same query, paging, result identity and selection pathways.
- Home keeps its current shortcuts, category data and click actions.
- Library, playlist and settings rows gain glass surfaces without changing persistence or action ownership.
- Now Playing keeps the existing vinyl/tonearm assets, sensor rules, animation lifecycle, seek behavior and Media3 callbacks.
- Rooms keeps the same bounded viewport, chat ownership, room synchronization, message layout logic, actions and accessibility descriptions; only its visual tokens and static surfaces change.
- The updater remains functionally untouched.

## Boundaries and rollback

The experiment changes presentation-only files and this design note. It must not change `SPEC.md`, playback services, stream resolution, catalog/network logic, RoomController state, Supabase schemas, update installation, signing or release workflows.

To return to the exact current app, use `main` at the baseline SHA above. The experiment is isolated on its own branch and is not merged automatically.

## Asset and licence rules

Do not commit an unlicensed asset or a generated imitation of glass, bubbles, grass, water or a proprietary UI. Any future photographic asset must include its original source, author, licence and attribution requirements in the repository. Keep photo backgrounds rare and away from dense text; do not ship a large master decoded at screen size.

## Verification

Run Android lint, JVM unit tests and debug APK assembly on the exact experiment head. A green CI build verifies compilation and tests, not the visual result on a physical phone. Real-device inspection of layout, brightness, touch, data usage and playback remains a separate check.
