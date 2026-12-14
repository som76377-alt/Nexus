# Nexus visual system — Windows Aero / Aqua experiment

**Status:** Reversible UI experiment on `experiment/frutiger-aero`  
**Baseline:** `main` at `1aa49c73f1cb12e6b0d9fc2da6226fbfb211100e`  
**Target period:** 2007–2011 desktop media software and Windows Vista Aero-era portals

This document describes the experiment only. It does not authorize merging it into `main`. The production branch remains untouched and is the rollback point.

## Art direction

The UI takes its cues from Vista Aero windows, Aqua glass surfaces, Windows Media Player-era transport controls, and the full-colour desktop icon language of KDE Oxygen. It is a Nexus interpretation, not a pixel-copy of a proprietary operating system.

- No flat design or default Material/Tailwind card styling.
- Primary and secondary buttons use a custom four-stop vertical shader with a hard specular split at 49/50%: white highlight, pale reflection, dark blue transition, saturated aqua base.
- Glass windows use a dark outer edge, inset white highlight, translucent layered gradients, upper reflection and a soft native elevation shadow.
- Chat and tracklist containers are recessed dark-blue wells with inset top shadow and a bright lower edge.
- Navigation uses a portal-style titlebar and top row of labelled tabs, not a bottom navigation dock.
- Real full-colour Oxygen artwork replaces the fine-line navigation and transport glyphs.
- Typography requests Tahoma through Android's system typeface resolver, with small emboss shadows for contrast.
- Album art and video thumbnails remain actual content; they are not used as decorative texture.

## Scenic background

The canvas is a lightweight static native vector landscape: blue sky, a soft sun halo, cloud banks, aqua water/aurora ribbons, subtle water droplets, and a green horizon. It is drawn once by a native Drawable. It is not an AI-generated texture or a bundled photograph. The artwork adds colour behind the translucent panels without downloading image data or adding a decoded bitmap memory cost.

## Materials

| Material | Native implementation | Use |
|---|---|---|
| Scenic canvas | Static Canvas drawing with linear/radial gradients and paths | Main Activity and Now Playing |
| Double-bevel glass | Translucent layered gradient, dark 1dp outer edge, inset white 1dp rim, top reflection and bottom highlight | Window chrome, panels, buttons and portal controls |
| Hard-stop glossy button | Custom LinearGradient with colour positions 0%, 49%, 50%, 100%, dark outer stroke and inner white highlight | Primary and secondary actions, selected tab |
| Recessed well | Dark marine gradient, dark outer stroke, inset top shade and crisp white bottom edge | Search results, chat, library tracklists |
| Content image | Existing real thumbnail or artwork | Tracks and playlists |

The CSS `backdrop-filter: blur(12px)` rule is not directly available to a native Android View background. The implementation therefore simulates the glass through translucency, layered highlights and a scenic background; it does not claim true per-panel backdrop blur.

## Icon artwork and licence

The navigation and transport controls use unmodified 32×32 PNGs from the KDE Oxygen Icon Theme: Home, Search, Rooms/chat, You/profile, Settings, Music, Play, Pause, Skip Back, Skip Forward, and playlist. The copied files are under `app/src/main/res/drawable-nodpi/oxygen_*.png`.

Upstream source: https://github.com/KDE/oxygen-icons  
Upstream licence: GNU Lesser General Public License, version 3 or later. The upstream `COPYING` text is included in `OXYGEN_ICONS_LICENSE.txt`; attribution and source information are in `OXYGEN_ICONS_NOTICE.txt`. Artwork is not altered. See the upstream project for its licensing details.

## Typography

The app requests the system Tahoma face. Devices that do not provide Tahoma will resolve a platform fallback; no proprietary Segoe UI font is bundled. Small white/dark shadows provide the era-appropriate embossed edge. Technical durations retain a monospace face.

## Component rules and behavior boundaries

- The titlebar buttons perform real actions: minimize Nexus, open Now Playing, and close the Activity. The Settings icon opens the existing You/settings destination.
- The four portal tabs retain the existing Home, Search, Rooms and You navigation callbacks.
- A desktop-style status strip occupies the former bottom-navigation row. This keeps the approved mini-player outer size, bottom-stack height and on-screen vertical position unchanged.
- The mini-player retains its 84dp outer height, width calculation, margins, artwork geometry, seek behavior and playback callbacks.
- Search retains its existing query, paging, result identity and selection pathways.
- Home retains its existing shortcuts, category data and click actions.
- Library, playlist and settings rows keep their existing persistence and action ownership.
- Now Playing keeps its vinyl/tonearm assets, sensor rules, animation lifecycle, seek behavior and Media3 callbacks; only the transport artwork and surfaces change.
- Rooms keeps the same bounded viewport, chat ownership, room synchronization, message layout logic, actions and accessibility descriptions. Only its static visual treatment changes.
- The updater retains its existing update and installation flow.

## Boundaries and rollback

The experiment is limited to UI presentation, visual assets, design notes and the work log. It must not change `SPEC.md`, playback services, stream resolution, catalog/network logic, RoomController state, Supabase schemas, update installation, signing or release workflows.

To return to the exact production app, use `main` at the baseline SHA above. The experiment is isolated on its own branch and is not merged automatically.

## Verification

Run Android lint, JVM unit tests, debug APK assembly and the separate Web Room Test against the exact experiment head. CI verifies build and test tasks, not the visual result on a physical phone. Device inspection of layout, brightness, touch, playback and data use remains separate.
