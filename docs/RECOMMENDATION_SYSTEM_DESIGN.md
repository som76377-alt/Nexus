# Nexus Recommendation System — Engineering Design

Status: foundation implementation in progress. This document is the acceptance contract for the complete Home/recommendation overhaul; it is not a claim that the final system is already implemented.

## Product goals

1. Learn from what a listener actually does, not just which tracks were opened.
2. Recommend music by sound and listening context, not only artist/title similarity.
3. Produce playlists that feel coherent while avoiding repetitive artist runs.
4. Keep Home fast, useful on weak networks, and local-first.
5. Make recommendations explainable and correctable by the listener.
6. Preserve the existing playback resolver, provider order, room protocol, updater, and approved app-wide design.

## Architecture

```text
Media3 playback snapshots
        |
        v
Local listening ledger (canonical URL only)
  - starts, listened milliseconds, completion, skip
  - saves and explicit negative feedback
        |
        v
Listener profile
  - artist/track affinity
  - mood / instrumentation / texture / vocal preference
  - recency decay and confidence
        |
        +-------------------------------+
        |                               |
        v                               v
Catalogue candidate retrieval      Sound feature provider
  - saved/recent artists             - measured audio embeddings
  - genre and mood searches          - tempo / energy / vocal features
  - related metadata                 - model + feature version
        |                               |
        +---------------+---------------+
                        v
                 Candidate scoring
       sound similarity + personal taste + novelty
          + context + negative feedback
                        |
                        v
               Diversity reranker
                        |
                        v
             Playlist sequence optimizer
                        |
                        v
             Home shelves + explanations
                        |
                        v
          feedback / A-B evaluation / telemetry
```

## Data and privacy contract

- Store canonical catalogue/source URLs only. Never persist temporary resolved audio stream URLs, request headers, or signed media URLs.
- Keep the listening ledger on-device by default. Do not upload raw listening history or derived profiles without a separately designed, explicit opt-in and a documented retention policy.
- Record meaningful playback progress from Media3 snapshots. Ignore seeks, buffering jumps, and stale snapshots; count only forward playback deltas.
- Bound local history and provide a future clear/reset control. The first implementation uses a versioned SharedPreferences key and bounded aggregate records to avoid an unreviewed Room migration.
- Recommendation history must distinguish shown, played, saved, completed, skipped, and explicitly dismissed tracks.

## Sound representation

The app now has a versioned `SoundProfile` contract with independent mood, instrumentation, texture, vocal-mode, energy, and tempo fields, plus feature origin and model version.

**Important current limitation:** the built-in provider infers weak tags from catalogue text. It is a fallback, not acoustic analysis. It must be labelled as metadata inference and must not be used to claim that two tracks sound alike based on their waveforms.

A real `AudioFeatureProvider` must be selected only after:
- model/checkpoint and code license review, including commercial redistribution and derivative-feature rights;
- a permitted audio corpus is assembled (public-domain, licensed, or user-owned clips);
- inference footprint, latency, memory, and battery are measured;
- instrumental/BGM, vocal music, ambient, cinematic, acoustic, electronic, and genre-crossing examples are evaluated separately.

Candidate research queue: MERIT-style disentangled melody/rhythm/timbre embeddings, CLAP-style audio/text embeddings, OpenL3-style embeddings, and lightweight DSP descriptors. Essentia is not a default dependency: its licensing and model terms require a separate review. Do not extract arbitrary YouTube playback audio for model training or indexing. No model is approved by name alone.

## Ranking and sequencing

Candidate ranking is multi-signal:
- audio similarity when measured features exist;
- conservative metadata-inferred similarity when no measured feature exists;
- completed/meaningful listening signals;
- recent and saved artist affinity;
- novelty and catalogue popularity as weak tie-breakers;
- negative feedback and repetition penalties.

The diversity pass penalizes consecutive same-artist runs and excessive sound-profile repetition. Playlist sequencing should balance smooth transitions with enough contrast to avoid one-note playlists.

## Home experience

The Home page must distinguish:
- **Made for you** — strongest personal match;
- **Sound worlds** — instrumental/BGM and cross-artist sound discovery;
- **Continue exploring** — new artists/styles;
- **Your library** — saved, history, playlists;
- **Fresh picks** — novelty without pretending they are personalized.

Every recommendation should eventually expose a concise reason (for example, “similar mellow piano texture” or “because you saved …”) and allow positive/negative feedback. Avoid showing a reason that the underlying feature provider cannot support.

## Evaluation gates

Do not ship a new ranker based on subjective confidence alone. Maintain a fixed, versioned evaluation set with human pairwise judgments for:
- same sound, different artist;
- same artist, different sound;
- instrumental background music;
- mood/energy matches;
- deliberate contrast;
- false positives caused by title keywords.

Track:
- pairwise preference win rate and NDCG@10;
- sound-match precision@10;
- distinct artists and sound clusters per shelf;
- repeat rate over 1/7/30 days;
- playlist transition ratings;
- cold-start quality;
- Home first-content latency, extraction requests, network bytes, CPU and memory.

Compare old and new ranking on the same candidates and fixtures. A benchmark without permitted source audio and human judgments is not evidence of acoustic similarity.

## Implementation sequence

1. **Listening signals and pure ranking contracts** — local ledger, versioned feature contract, deterministic tests. (Foundation is being implemented now.)
2. **Home feedback and explainability** — explicit like/not-interested controls, reasons, resettable recommendation lab.
3. **Permitted audio benchmark** — collect licensed clips, evaluate candidate feature providers, audit licenses, publish measured results.
4. **Measured audio feature provider** — integrate only the winner behind the interface; keep metadata fallback.
5. **Candidate retrieval and sound index** — precomputed compact descriptors, incremental refresh, offline cache.
6. **Playlist sequencing and Home redesign** — coherent playlists, dedicated instrumental/BGM discovery, polished Home shelves.
7. **A/B and device validation** — compare against baseline; test cold start, long listening, weak Wi-Fi/mobile data, battery and memory.

No step may weaken existing tests or modify SPEC.md. Every Android PR requires exact-head lint, unit tests, debug APK assembly and artifact upload. Physical-device claims remain UNVERIFIED until tested on actual devices.
