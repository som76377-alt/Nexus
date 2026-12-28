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
  - open-vocabulary sound descriptors and emergent clusters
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

The system must not depend on a fixed list of genres, moods, instruments, vocal types, or vibe labels. It uses open-vocabulary descriptor weights and optional continuous embeddings. Clusters are discovered from the current data: their number and membership are not preset, and they may split, merge, appear, or disappear as evidence changes.

Implemented pieces:
- `SoundProfile` stores arbitrary descriptor keys, optional model embedding values, feature origin, and feature version.
- `MetadataSoundFeatureProvider` extracts free-form terms from track titles. It is explicitly metadata inference and is not evidence of actual audio similarity.
- `SoundClusterDiscovery` derives clusters from observed profile similarity and generates labels from terms found in cluster members; it has no genre taxonomy.
- `PcmSoundFeatureExtractor` computes a 92-dimensional continuous vector from transient PCM: 32 normalized log-frequency bands, per-feature temporal variation, six frame statistics, and 16 energy-envelope autocorrelation values. It is a lightweight DSP baseline, not a trained music model.
- `PlaybackAudioFeatureTap` is attached to Media3's decoded PCM audio sink. It observes only active playback, downmixes/resamples transiently to 16 kHz, emits eight-second windows, and passes the original PCM through unchanged.
- FFT work runs on a single background worker with at most one pending window. If the device is busy, a window is skipped rather than delaying playback or creating an unbounded queue.
- `PlaybackSoundProfileStore` persists only the compact 92-value feature vector and version for up to 300 canonical catalogue URLs. It never persists PCM samples or temporary resolved stream URLs.
- Home ranking, sequencing, and emergent clustering prefer these measured playback profiles; tracks without a locally measured profile still use the explicitly labelled metadata fallback.
- `PcmAudioFeatureProvider` remains available for explicitly permitted external PCM sources and is separate from the live-playback tap.

The current DSP vector is the first live acoustic signal, but it is not a trained semantic music embedding and should not be described as reliable melody/harmony recognition. A future neural `AudioEmbeddingProvider` may supply embeddings only after:
- model/checkpoint, code, and training-data license review;
- a permitted audio corpus and human pairwise judgments are assembled;
- inference footprint, latency, memory, and battery are measured on low/mid-range Android;
- the model beats metadata and DSP baselines for cross-artist sound similarity.

Candidate research queue: MERIT-style disentangled melody/rhythm/timbre embeddings, CLAP-style audio/text embeddings, and OpenL3-style embeddings. YAMNet may be tested as a mobile general-audio embedding baseline, but its AudioSet class list must not become Nexus's product taxonomy. Essentia is not a default dependency: its licensing and model terms require a separate review. No arbitrary remote playback audio may be extracted for model training or indexing.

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

Home should be driven by dynamically discovered listener patterns, not a static genre/mood menu. The interface may show:
- strongest personal matches;
- emergent sound clusters with labels derived from their member tracks;
- new artist and catalogue discoveries;
- saved, history, and playlists;
- exploratory candidates that are not yet confidently personalized.

Every recommendation should eventually expose a concise reason only when the underlying feature provider supports it. A metadata-derived descriptor must never be presented as measured acoustic similarity. The listener can correct the system through positive/negative feedback.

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
- distinct artists and emergent sound clusters per shelf;
- cluster stability and usefulness as new tracks arrive, without fixed category coverage targets;
- repeat rate over 1/7/30 days;
- playlist transition ratings;
- cold-start quality;
- Home first-content latency, extraction requests, network bytes, CPU and memory.

Compare old and new ranking on the same candidates and fixtures. A benchmark without permitted source audio and human judgments is not evidence of acoustic similarity.

## Implementation sequence

1. **Listening signals and pure ranking contracts** — local ledger, versioned feature contract, deterministic tests. (Foundation is being implemented now.)
2. **Home feedback and explainability** — explicit like/not-interested controls, reasons, resettable recommendation lab.
3. **Permitted audio benchmark** — collect licensed clips, evaluate the live DSP baseline and candidate neural providers, audit licenses, publish measured results.
4. **Measured audio feature provider** — integrate only a provider that beats the live DSP baseline behind the interface; keep metadata fallback and open-vocabulary clustering.
5. **Candidate retrieval and sound index** — precomputed compact descriptors, incremental refresh, offline cache.
6. **Playlist sequencing and Home redesign** — coherent playlists, dedicated instrumental/BGM discovery, polished Home shelves.
7. **A/B and device validation** — compare against baseline; test cold start, long listening, weak Wi-Fi/mobile data, battery and memory.

No step may weaken existing tests or modify SPEC.md. Every Android PR requires exact-head lint, unit tests, debug APK assembly and artifact upload. Physical-device claims remain UNVERIFIED until tested on actual devices.


## Live playback acoustic path (2026-12-28)

The recommendation branch now has a real decoded-audio path:

1. Media3's audio sink invokes an identity `BaseAudioProcessor` on decoded PCM.
2. The tap runs only while ExoPlayer reports active playback and associates each window with the canonical catalogue media ID.
3. It downmixes channels and resamples to 16 kHz in memory. It keeps an eight-second ring window, then sends a copied window to a single background worker.
4. The worker computes the 92-dimensional DSP profile. At most one analysis job is pending; overloaded devices skip a window rather than queueing work.
5. Only the feature vector, feature version, and timestamp are saved locally (bounded to 300 tracks). Audio samples are discarded after analysis.
6. The Home ranker and dynamic clustering read the stored profile for tracks with a measured local profile. Unmeasured candidates continue through metadata fallback and must not be represented as acoustically matched.

The audio processor is identity/pass-through and does not change samples delivered to the output. It disables audio offload because offload bypasses decoded PCM processors. This is a deliberate battery/CPU trade-off that requires device measurement.

This path learns from tracks the listener actually plays. It does not silently resolve and decode extra candidate streams in the background. Extending acoustic analysis to unplayed candidates requires a separate source-rights/platform-terms review and explicit product/privacy decision; the current implementation does not claim cold-start audio understanding.
