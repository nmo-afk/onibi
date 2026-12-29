# Onibi roadmap

## 1.0.7 progress

The current checkpoint is [1.0.7-RC8](CHANGELOG.md), version code 10029. Maintain both signed packages for release checkpoints. Each push to main also [publishes Playback automatically](PLAYBACK_UPDATES.md) after successful checks. Retain application IDs and the signing key. Increment the version code for upgrades. Owner verification on Fire TV remains pending.

Steps 9 and 10 were built ahead of Steps 7 and 8. Step 7 follows Step 10.2. Step 11 follows Step 8. Step 11.1 addresses Live TV navigation, guide imports, logos, catalogue paging and Spotlight size. Step 12 produced RC1. RC2 incorporates the next round of owner feedback. RC3 addresses incomplete catalogues, row navigation, episode dates and anime playback feedback. RC4 addresses the catalogue audit and removes EZTV. RC5 connects to the dedicated Onibi service. Production access passed verification. Retest on Fire TV. Use the Android version code for upgrades.

1. **Built, testing pending.** TorBox first for manual source selection and autoplay. Keep the separate direct library route.
2. **Built, testing pending.** Season pack continuity, consistent quality and size ordering, compact provider rows and bounded fallback. Prefer an exact working pack, then TorBox, then other providers. Prefer compatible 4K within each tier. Never warm streams or retry a paused account.
3. **Built, testing pending.** Anime metadata and episode matching. Follow AniList entries exactly, including long lists that open at the current episode. Use anime IDs where independent verification is possible.
4. **Built, testing pending.** Expand AniList source coverage and show English titles. Check the preferred dub twice, first in the source metadata and then on the selected file. Leave alternatives manual if no suitable track can be confirmed.
5. **Built, offline player checks passed.** Icon controls with a lavender focus circle, explicit Next Episode, paused playback on Back, focus restoration and a persistent Now Playing shortcut. Include paged Trakt show and episode progress in the home widgets and Browse Trakt.
6. **Built, offline continuation checks passed.** Offer Skip Intro and Skip Outro when timestamps are available. Use the credits marker when available. Otherwise prompt at 95% for TV or 90% for anime. Continue after the episode ends. Check for continued viewing after five episodes.
7. **Built, offline import and navigation checks passed.** Stream large Xtream, M3U and XMLTV inputs, save selected channels and listings, cache logos and refresh daily. Include per-connection categories, individual favourites and a Rewind shortcut to Now Playing on browsing screens. IPTV provides live TV only. Confirm scheduled jobs and the real provider feed on Fire TV.
8. **Built, offline search and guide checks passed.** Browse 49 posters per page in categories and online title searches. Use Left and Right for Spotlight. Pause displays the player controls. Open provider groups directly into the saved timeline. Improve search by channel number, channel name and programme title across both providers, within a group and in Favourites. Keep focus and the current time visible when moving from a result to the guide and back.
9. **Built, testing pending.** TV Shows, Movies, Anime, Live TV, Search and Settings. Use cinematic horizontal shelves and category tiles. Merge duplicate Anime Lists rows and move My Library shortcuts to their relevant sections.
10. **Built, offline UI checks passed.** Narrow season selector on the left, scrolling episode thumbnails and synopses, progress indicators and customization in Settings. Includes Step 9 feedback on Torrentio priority, the scraper deadline, resolution and spoken language.
11. **Built, offline screensaver checks passed.** Show trending movies and TV shows with HD landscape artwork, timed plot overlays, adjustable idle delay, preview and a single press to resume browsing.
12. **Built, regression suite passed.** Integration review, reduced memory use in Live TV and consolidated release candidate.
13. Owner verification, corrections and final release.

Encrypted settings and credential backups are deferred. The GitHub checkpoints contain source and installable packages only.

## Before switching over from Kodi

- [x] Run offline tests for the current Playback checkpoint.
- [ ] Run lint and repeat offline checks on the release candidate.
- [ ] Resolve any failures and verify account isolation, focus, edition checks and request limits with local fixtures.
- [ ] Confirm Fire TV remote navigation, playback, memory use, audio and recovery on the target Stick.
- [ ] Confirm supported provider features with authorised accounts. Record unsupported playback formats, guide gaps and archive behavior.
- [ ] Review any missing provider coverage and final signing requirements before broader distribution.

- [ ] Verify the new download search against authorised TorBox account responses and compare the original direct path with the previous app.
- [ ] Check scoped folder access and M3U permissions, season preference changes, and mixed TVDB and TMDb orders on actual server metadata.
- [ ] Check combined releases, dated absolute episodes, saved progress after account changes, releases with multiple direct files, and servers requiring transcoding.

## Follow-up decisions

- Validate QR-assisted sign-in with a registered app and investigate reducing the remaining token entry step.
- Review combined and split episode files against confirmed mappings. Validate numbering with actual library metadata.
- Compare the remaining Kodi submenu functions and genre icons with the remote workflow. Check hero art at device resolution.
- Retain existing guide replay support and the one-connection default.
- Review device measurements before changing playback memory limits or adding another player. Keep recording, multiview and speculative downloads outside the current scope.
- Track the nine remaining modules with no adapter and the five partial anime integrations in [the coverage file](PROVIDER_COVERAGE.csv). Prefer documented search interfaces and a supported indexer where available. Review saved account scope, direct formats and anime coverage before expanding searches.
- Decide separately on Fire TV Home replacement.

