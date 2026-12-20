# Onibi 1.0.2-dev

20 December 2026 · `tv.onibi.app` · version code 10002 · local branch `dev/provider-playback-anime`

**Development source only. Keep Kodi installed.** Builds, automated testing, device checks and live provider requests remain deferred. No APK, installation, release, tag or GitHub write was made. The behavior below describes the implementation pending verification.

## Which work to keep

The two handovers contain overlapping instructions and Fire TV evidence. The December 16 recovery task describes an older GitHub tree. The December 19 continuation archive supplies 1.0.0. Both original source archive digests below match the earlier development record.

| Source | Identity | Use |
| --- | --- | --- |
| GitHub main, checked read-only | `9e11db9d0c17942651a212981c90fdf37b0b79f1` | Older 0.6.0-dev reference |
| Supplied 1.0.0 ZIP | `5044f87162982cb4cb9f9e230d74b37401cf14ec` | Prior baseline already included in the later tree |
| Saved 1.0.1-dev ZIP | `fa08626e98456351e8688def6ce102131a61daf5` | Starting source for this work, 108 tracked files |
| Restored local baseline | `7431aa3c5b03c372b2f7b023e8f00c7960b54cf9` | Local Git history starts from the extracted 1.0.1-dev tree. The archive supplied no original Git database. |

The supplied 1.0.0 source SHA-256 is `08b5cda415d47b6456bd427a5181b87d421b94b1bcd8dbdcda714f627a8b7db7`. The saved 1.0.1-dev source SHA-256 is `ad9d1df193f7a0810407dc9fdc1e39508771aea232f92da6d2f9c5bd1f361a73`. The historical 1.0.0 APK SHA-256 in the handover is `fe2ff342ae34fd45235c1531ab6f08c94e66d0142fccbf49513224c5b253ef4c`. The actual installed build and certificate remain unknown. The project reference APK is unrelated to the Onibi build.

The [1.0.1 notes](DEVELOPMENT_1.0.1.md) retain the earlier setup, licensing, mapping provenance, 30-row Kodi comparison, Live TV and artwork work. Preserve that revision's integrations. Do not reapply its patch.

## Getting a playable file

| Source | Setup and intended behavior | Limit |
| --- | --- | --- |
| TorBox torrent browser | Keep using **Browse TorBox library** and pick a file. The torrent routes, resume key, HTTPS requirement, request lock and persisted cooldown remain. | The account still needs access to the selected file. |
| TorBox saved search | From a title choose **Search saved TorBox downloads** or enter a name from the account screen. Search one page of cached torrents, Usenet and web downloads. | One explicit search for up to 50 items. No download creation by the search. A link is requested only for the chosen file. |
| Compatible manifests | Install an HTTPS or stremio:// manifest. Use **Refresh provider details** once on an older entry to read its current stream rules. | This client sends IMDb identifiers. Resources declaring other IDs are skipped. Configurations requiring custom HTTP headers or browser playback are unsupported. |
| Xtream | Save the movie or series catalogue. Confirm possible matches manually. Series details are checked for conflicting IDs, dates and episode numbers. | The provider must supply the necessary metadata for automatic selection. The player menu can remember an identified series for the current season. |
| Jellyfin | Use an authorised HTTPS server with one suitable direct file. | Transcoding and multiple media versions still need work. |
| M3U on demand | Import a playlist under Live TV, then choose up to 12 video groups in **Sources and libraries → M3U on demand**. A changed playlist revision invalidates old selections. | Confirmation required. Direct HTTPS video files or HLS addresses with supported extensions only. The original live guide stays available. |
| Selected folders | Under **Files and folders**, grant folder access and choose **Scan for title searches**. The scan reads names and sizes. A network folder may contact its own server. | Needs a working system picker and retained grant. Lists stay in memory and require another scan after process exit. |
| Device videos | Grant read permission in **Files and folders**, then enable the separate device source. | Uses the existing device media index. |

Each source can be included separately for movies, TV and anime. The original priority, quick selection, explicit autoplay choices and resolution limits remain. Ordered autoplay can advance past an empty higher-priority response without waiting for all lower priorities. Unverified titles stay manual. An incorrect file year, episode, ID or version can veto a preferred result. Denied access, excluded categories, unavailable links, missing TVDB order and unsupported stream results have separate status messages.

The folder scanner accepts three selected trees in memory. Each has a limit of 2,000 video entries, 5,000 distinct document IDs, 150 directories and six levels below the root. A 30-second budget is checked between operations. Provider calls can take longer if they ignore cancellation. The previous list is kept when a scan fails. Before opening a document Onibi rechecks the grant, scan identity, document ID, name, size when reported and file type. A parent folder alone cannot authorise autoplay.

## Request and playback safeguards

- No stream warming, test downloads, polling for the next episode, account-wide background refresh or scheduled retry was introduced. **Read library on Play** remains off by default. Enabling it applies to the existing torrent list, never the new download search.
- The last full torrent list has a ten-minute in-memory lifetime. The new lookup reuses only the same normalised query for the same account for one minute. Neither cache stores playback URLs. Account changes clear both.
- The existing TorBox request lock and stored 429 deadline remain in place. Queued operations check the session. The selected download kind determines which file-link route is used. Recognised TorBox media hosts are excluded from automatic fallback. A cached-only magnet still requires the final matching file.
- The default remains one automatic attempt for a checked released TV episode and manual selection for movies. Stale searches are not restarted when the source screen is recreated. A failed video needs a user action to retry. The player preserves its retry count and displays elapsed opening time during initial buffering. No claim is made about account enforcement by external services.
- The source picker uses remembered season preferences only after renewed file checks. The device retains fingerprints for verified choices. User-selected folders keep a temporary list only. No account secrets, signed links or personal backup files are packaged.

## Following an anime

1. Open an AniList title or Next Up. Onibi retains the existing cross-season AniBridge mapping and TMDb confirmation. If reading a signed-in position fails, choose a number or retry. A finished list no longer silently opens episode 1.
2. For a library that uses TVDB, enable **Anime episode order → TVDB** in the relevant Jellyfin or Xtream source. The default remains TMDb. Missing TVDB coordinates skip that library lookup. Only the library request is translated.
3. The One Piece fixture uses AniList 21 at 539, TMDb 37854 S14 E539 and TVDB 81797 S15 E23. These are separate coordinates for the same example. No series-specific episode number is embedded in the resolver. Bare numbered files in a correctly identified pack and common release tags are recognised. Ranges, ambiguous season restarts and alternate ordering require caution or manual selection.
4. To override several wrong matches, start on the first AniList episode to change. Pick the exact edition and season, then **Correct a range**. Choose one to 100 consecutive released episodes. The confirmation identifies earlier corrections that would change. Overlapping edits retain distinct tokens so removing a span preserves newer individual corrections. A longer correction can be split across seasons.
5. A finished mapped episode launched from the matching screen can offer **Find next episode**. Only accepting it opens the next metadata lookup. It respects known series length and reported unaired episodes. The local continuation shortcut stops at the first gap. AniList writes still require confirmation and an account recheck.
6. New absolute-episode progress is separated by both the Trakt profile and the current AniList viewer. Older unscoped absolute records remain readable in the signed-out device view. Legacy season bindings remain available. A downloaded index replacement invalidates earlier automatic route records on revision change. Manual corrections remain in force.

## Remaining release gates

Follow the [proposed validation plan](FIRE_TV_TEST.md) only after approval. The new offline fixture source is `SourceContinuationTest.kt`. No pass result exists. Compare direct TorBox behavior before relying on any new path. Confirm supported provider responses, assigned permissions, codec and subtitle support, Fire TV remote focus, memory limits, profile isolation and signing continuity. Keep the existing install and account data until an upgrade path is confirmed.

There is no built-in replacement for every Kodi scraper. This revision relies on user-configured providers and libraries. Combined episodes, ambiguous files, some numbering systems and missing metadata still need manual handling. Full Kodi submenu parity, including language and decade browsing, calendar and music search, remains open. No private configuration or signing material was restored from a source ZIP.

## Interface references

- TorBox public documentation for [searching saved downloads](https://api-docs.torbox.app/operations/search_downloads), [listing downloads](https://api-docs.torbox.app/operations/get_download_list), [Usenet file links](https://api-docs.torbox.app/operations/request_usenet_download_link) and [web file links](https://api-docs.torbox.app/operations/request_web_download_link)
- Stremio add-on SDK documentation for [manifest resources](https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/api/responses/manifest.md) and [stream results](https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/api/responses/stream.md)
