# Onibi roadmap

## 1.0.7 progress

The current checkpoint is [1.0.7-step10.1](BUILD_1.0.7-step10.1.md), version code 10015. Build and push the source and both signed packages to main at each completed step. Keep the Playback application ID and signing certificate for in-place upgrades. Increment the Android version code for each build. Offline automated tests passed at Step 10.1. Live service and device checks are pending.

The delivery order after Step 6 is 9, 10, 7 and 8. Use the Android version code for upgrades.

1. **Built, testing pending.** TorBox first for manual source selection and autoplay. Keep the separate direct library route.
2. **Built, testing pending.** Season pack continuity, consistent quality and size ordering, compact provider rows and bounded fallback. Prefer an exact working pack, then TorBox, then other providers. Prefer compatible 4K within each tier. Never warm streams or retry a paused account.
3. **Built, testing pending.** Anime metadata and episode matching. Follow AniList entries exactly, including long lists that open at the current episode. Use anime IDs where independent verification is possible.
4. **Built, testing pending.** Expand AniList source coverage and show English titles. Check the preferred dub twice, first in the source metadata and then on the selected file. Leave alternatives manual if no suitable track can be confirmed.
5. **Built, offline player checks passed.** Icon controls with a lavender focus circle, explicit Next Episode, paused playback on Back, focus restoration and a persistent Now Playing shortcut. Include paged Trakt show and episode progress in the home widgets and Browse Trakt.
6. **Built, offline continuation checks passed.** Offer Skip Intro and Skip Outro when timestamps are available. Prompt at credits or with 30 seconds left, then continue after the episode ends. Check for continued viewing after five episodes.
7. Import large channel and guide feeds incrementally. Keep listings and logos on disk between sessions. Refresh automatically with the previous data available.
8. Open groups in provider order with an immediate timeline. Offer personalized events, sports channels and a choice of broadcaster, quality and language.
9. **Built, testing pending.** TV Shows, Movies, Anime, Live TV, Sports, Search and Settings. Use cinematic horizontal shelves and category tiles. Merge duplicate Anime Lists rows and move My Library shortcuts to their relevant sections.
10. **Built, offline UI checks passed.** Narrow season selector on the left, scrolling episode thumbnails and synopses, progress indicators and customization in Settings. Includes Step 9 feedback on Torrentio priority, the scraper deadline, resolution and spoken language.
11. In-app idle screensaver with trending movie, TV and anime posters, cached art and instant return to browsing.
12. Integration review, performance work and consolidated release candidate.
13. Owner verification, corrections and final release.

Encrypted settings and credential backups are deferred. The GitHub checkpoints contain source and installable packages only.

## Before switching over from Kodi

- [ ] Obtain approval for the test pass, then run offline tests and review lint.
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
- Evaluate more replay routes only with a provider that documents them. Retain the one-connection default.
- Review device measurements before changing playback memory limits or adding another player. Keep recording, multiview and speculative downloads outside the current scope.
- Track the nine remaining modules with no adapter and the five partial anime integrations in [the coverage file](PROVIDER_COVERAGE.csv). Prefer documented search interfaces and a supported indexer where available. Review saved account scope, direct formats and anime coverage before expanding searches.
- Decide separately on Fire TV Home replacement.

