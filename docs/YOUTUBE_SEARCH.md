# Nexus search coverage and fallback

## Search-source strategy

Nexus combines a first-page result from its existing NewPipe/provider resolver with additional independent search sources that are configured and reachable:

- **YouTube Data API v3** (optional, authoritative official search index) when `YOUTUBE_DATA_API_KEY` / `nexusYoutubeDataApiKey` is supplied at build time. It returns canonical video IDs and metadata and exposes page tokens; scroll-to-bottom requests another page. Music scope uses YouTube's Music category filter, which is narrower than a perfect "all songs" classifier.
- **Piped and Invidious** are additional best-effort metadata search sources only when their HTTPS instances are configured or have been discovered and cached. They are not treated as permanent or guaranteed services.
- **NewPipe and the existing provider resolver** remain the default path when no API key is configured or third-party search sources are unavailable.

SearchSession deduplicates across source results by parsed YouTube video ID and retains the exact canonical watch URL. The selection path hands that URL to the existing resolver; it does not reconstruct IDs from titles.

## Optional official API configuration

1. In Google Cloud, create a project, enable **YouTube Data API v3**, and create an API key.
2. Restrict the key to YouTube Data API v3 and, where practical, the Nexus Android package plus signing-certificate fingerprints. A key compiled into an APK is extractable; it is not a server secret.
3. Local build: `./gradlew :app:assembleDebug -PnexusYoutubeDataApiKey=YOUR_KEY`, or set `YOUTUBE_DATA_API_KEY` in the build environment.
4. GitHub Actions: add repository secret `YOUTUBE_DATA_API_KEY`; Android CI and signed validation workflows pass it to Gradle if configured. Without the secret, builds still succeed and use the available extractor/instance sources.

The YouTube Data API quota is project-wide. `search.list` costs 100 quota units per request; the standard default quota is commonly 10,000 units/day, so a configured project has roughly 100 search-page requests/day absent quota changes or other API usage. The source requests 25 results/page, caches each successful query/page in memory for 10 minutes (up to 128 page entries), and only asks for subsequent pages when the user scrolls. SearchSession follows each source's native continuation cursor while the provider supplies another page. NewPipe search uses the extractor's continuation pages; the optional YouTube Data API uses `nextPageToken`. Piped and Invidious adapters currently expose only their first page. Results are appended as the user approaches the bottom, deduplicated by video ID, and are not cut off by an artificial result-count or page-count cap. A source stops when it reports no next page, fails, or returns two consecutive pages with no new video IDs. Monitor the Cloud Console quota and restrict the key.

## What “missing videos” means

This increases discoverability for public, indexed videos; it cannot guarantee every YouTube item. Private, deleted, unlisted (not surfaced by search), age/region-restricted, unavailable, or unindexed videos may not appear or may not be resolvable.

The API supplies metadata/video IDs, not audio stream URLs. Nexus still attempts its existing resolver for background audio. If that fails, it offers to open the original canonical YouTube URL in the YouTube app/browser. This deliberately does **not** inject scripts into a hidden WebView or extract streams from an embedded player: that approach is brittle and can conflict with YouTube's terms and playback restrictions. Review YouTube API Services terms and applicable platform terms before distributing an app that combines API-derived results with third-party extraction/background playback.
