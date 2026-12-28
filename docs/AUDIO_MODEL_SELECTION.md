# Nexus audio-feature model selection — 2026-12-28

## Decision

Do not ship MERIT, CLAP, OpenL3, Essentia, or YAMNet as an unconditional Android dependency yet. Nexus now has a small, dependency-free DSP baseline connected to Media3's decoded PCM during active user playback. It extracts continuous spectral/temporal vectors locally and passes the original samples through unchanged. It is not a genre classifier or a trained neural model.

The product must not define a closed genre/mood/instrument/vocal taxonomy. Sound descriptors and cluster membership are open-vocabulary outputs discovered from available features. The number of clusters emerges from the candidate set; clusters can appear, disappear, split, or merge. The metadata fallback extracts free-form title terms and is clearly labelled metadata inference, not audio understanding.

## Candidate assessment

| Candidate | Strength | Main constraint | Decision |
|---|---|---|---|
| MERIT + MERT-v1-330M | Separate melody, rhythm and timbre similarity scores; directly matches the cross-artist instrumental/BGM goal. | Frozen 330M-parameter backbone is not a sensible first on-device target. The published MERIT training dataset is CC BY-NC-SA 4.0; the MIT code/model-head label does not by itself settle rights for every upstream component or use case. | Research benchmark only; no app integration. |
| CLAP | Audio/text embeddings enable queries such as “soft piano with airy synth pads”; useful for text-to-audio discovery. | The Microsoft checkpoint is marked MS-PL; this is not the same as Apache-2.0/MIT. General audio-text alignment is not equivalent to reliable music timbre/melody ranking. | Secondary comparison; license review required. |
| OpenL3 | Established audio embedding API with a music-trained option; code is MIT and published weights are CC BY 4.0. | TensorFlow runtime and 512/6144-dimensional embeddings need mobile footprint/latency testing; it does not explicitly disentangle melody/rhythm/timbre. | Benchmark candidate, not yet selected. |
| Essentia | Broad music-information-retrieval feature extraction and pretrained models. | Essentia library is AGPLv3 for the open-source edition; MTG model weights are commonly CC BY-NC-SA 4.0. This is a poor default for a publicly distributed app without a separate licensing decision. | Do not integrate into Nexus at this stage. |
| YAMNet/TFLite | Quantized mobile model; 521 AudioSet classes and a 1024-D embedding output can provide a practical acoustic baseline. | General sound-event representation, not music-specific. Class scores need task-specific calibration; domain mismatch is documented. | First mobile feasibility experiment only. |

## Why acoustic features are not wired to remote playback yet

Nexus currently plays remote catalogue streams. Building a similarity index by capturing or retaining arbitrary streamed audio would create platform-terms and rights questions that have not been resolved. We must not silently record, cache, or index YouTube playback audio for recommendation-model purposes.

A model can be evaluated against a corpus of public-domain, explicitly licensed, or user-owned audio. For a production feature, the app needs a clearly permitted audio source and a defined consent/data-retention policy. The model must not change playback quality, startup latency, data use, or battery behavior.

## Benchmark protocol

1. Assemble a small, versioned set of permitted clips. Include instrumental/BGM, solo piano, acoustic guitar, orchestral/cinematic, ambient, electronic, lo-fi, vocal tracks, and cross-artist pairs.
2. Create human pairwise judgments for same sound/different artist, same artist/different sound, same mood but different timbre, and deliberately unrelated pairs.
3. Compare metadata-only, low-cost DSP descriptors, YAMNet embeddings, OpenL3 music embeddings, CLAP audio/audio and audio/text similarity, and MERIT factor scores only if the complete model stack and dataset provenance are cleared.
4. Measure pairwise win rate, precision@10/NDCG@10, false matches, cold-start coverage, model download size, peak RAM, CPU time per 30-second clip, battery impact, and incremental storage.
5. Test on low/mid-range Android hardware, not only CI runners.
6. Promote a provider only if it materially beats metadata/DSP baselines and stays within explicit performance budgets.

## Current implementation status

- AudioFeatureProvider supports open-vocabulary profiles and optional model embeddings.
- MetadataSoundFeatureProvider extracts arbitrary title descriptors and is explicitly metadata-only.
- PcmSoundFeatureExtractor implements a dependency-free 92-dimensional spectral/temporal DSP baseline. PlaybackAudioFeatureTap now collects transient decoded PCM windows during active playback, and PlaybackSoundProfileStore persists only local feature vectors. PcmAudioFeatureProvider remains gated by a caller-supplied PermittedPcmSource.
- SoundClusterDiscovery derives cluster count and labels from observed profiles; it does not use fixed genre/mood/instrument categories.
- No neural model is integrated. The live DSP provider is connected to active playback, but only previously played tracks have measured acoustic profiles; unmeasured YouTube catalogue candidates still use metadata fallback. No claim of neural melody/harmony understanding is made.
- The next gate is a permitted-audio benchmark, human pairwise judgments, coverage measurement, and low/mid-range Android resource/battery measurement.
