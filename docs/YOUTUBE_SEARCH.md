# Nexus federated search

## Search behavior

The Search screen always uses the **all-results** scope. It does not apply YouTube's Music category filter. The search icon in the field is an indicator, not a mode switch.

Nexus now owns the search orchestration. It does not use the YouTube Data API, an API key, or a Google Cloud quota.

## Search sources

- **NewPipeExtractor** is the primary public YouTube search source. It returns canonical video URLs and metadata; its continuation page is retained in an opaque, session-owned cursor so scrolling can request more results.
- **Piped** and **Invidious** are independent, best-effort metadata sources. Nexus reads their public instance directories, accepts HTTPS endpoints only, caches the last known-good endpoint lists, and rotates across available instances. Instances are not permanent or guaranteed.
- The existing resolver remains responsible for converting a selected canonical video URL into playable audio. Search providers do not supply a stream URL to the player.

All sources are queried independently within the SearchSession concurrency/deadline limits. Results are de-duplicated by canonical YouTube video ID. Each provider page is ranked against the original query using title and channel/uploader matches; ties preserve the provider's returned order, and already displayed results are never reordered.

## Bounded query expansion and caching

1. Nexus tries the exact user query first.
2. Only when a provider returns fewer than eight results does it try at most one conservative fallback: remove query quotation marks, relax punctuation, or drop the last token from a query of at least four tokens.
3. The fallback is merged with the exact-query results and de-duplicated. The original query remains the pagination source, so a broader fallback cannot replace the user's actual search.

Successful first pages are cached in memory for three minutes, with a 96-entry limit, by provider/query/scope. Failures are not cached. NewPipe continuation pages are fetched only when the user scrolls; SearchSession currently caps a source at three pages. Piped and Invidious currently contribute their first page only.

This design deliberately avoids sending speculative keyword floods on every search. The extra fallback request is conditional on sparse results, and duplicate IDs are discarded before they reach the UI.

## Limits and playback

This is a federated metasearch engine, not a locally owned copy of YouTube's index. It can improve coverage by combining independent sources, but cannot guarantee every public video. Private, deleted, unlisted, region/age-restricted, unindexed, or source-blocked videos may be absent. Piped/Invidious instance outages or upstream changes can reduce coverage.

A search result is not proof that background audio can be resolved. Nexus passes the canonical video URL to its existing resolver. When resolution fails, the UI offers the original video in YouTube or a browser. No hidden WebView player scripting or stream extraction was added.

## Validation

Unit tests cover source expansion limits, result de-duplication, query relevance ordering, cache expiry, provider failure isolation, and NewPipe page cursor handling at the SearchSession boundary. Live provider availability, long-tail coverage, mobile-data usage, Wi-Fi behavior, and playback on physical devices must still be verified on-device.