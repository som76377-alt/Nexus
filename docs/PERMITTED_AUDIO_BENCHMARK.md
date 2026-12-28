# Permitted audio benchmark dataset

This directory is intentionally not populated with copyrighted music. Add only short clips
that are public-domain, explicitly licensed for this benchmark, or supplied by the owner
with permission to analyse them. Do not add YouTube downloads or recordings of Nexus
playback. Keep the source URL and licence/provenance outside the app.

## Required manifest

Create a versioned CSV manifest alongside the privately held audio corpus:

```csv
clip_id,relative_path,source_url,rights_basis,licence,artist_key,notes
clip-001,clip-001.wav,https://example.org/clip-001,public-domain,CC0,artist-a,mono 16 kHz PCM
```

Use stable opaque clip IDs in pairwise judgments. Do not put names, personal data, or
unlicensed audio into the repository.

## Pairwise judgments

Create a separate CSV with one row per independently reviewed pair:

```csv
left_clip_id,right_clip_id,same_sound,reviewer_id,question
clip-001,clip-002,true,r1,overall sonic similarity
clip-001,clip-003,false,r1,overall sonic similarity
```

The binary label is only an evaluation question, not a fixed category system. Include
cross-artist pairs, same-artist/different-sound pairs, and difficult borderline pairs.
Use multiple reviewers where possible and resolve disagreement before treating a label
as ground truth. Keep reviewer IDs pseudonymous.

## Evaluation rules

- Generate one embedding per clip and record the provider/model/version.
- Use identical clips, pair labels, and preprocessing for every provider.
- Choose a similarity threshold on a development split, then report metrics on a held-out
  split. Never tune and report on the same pairs.
- Report coverage separately: missing or incompatible embeddings are not silently scored.
- Report accuracy, precision, recall, specificity, balanced accuracy, and ROC-AUC.
- Measure extraction latency, peak memory, model/asset size, CPU/battery cost, and cold
  start on low/mid-range Android hardware.
- Compare DSP and any candidate neural model against the same human judgments. Do not
  select a model from synthetic tones alone; tones validate implementation, not music
  similarity.
- Keep metadata-only results separate from acoustic results. Metadata inference is not
  waveform understanding.

The benchmark helper in `SoundSimilarityBenchmark.kt` consumes precomputed embeddings
and pairwise labels. This keeps model execution and dataset handling outside the scoring
code and allows fair comparisons without bundling audio into the app or repository.
