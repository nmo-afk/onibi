# Onibi 1.0.7 RC2

27 December 2026 · Version code 10022. This is a test candidate. Use the package matching the installation you already use. The earlier [Step 12 checkpoint](BUILD_1.0.7-RC1.md) is preserved on main.

## Catalog and navigation

The old backend ignored a numeric network filter. The result could be a largely unrelated page with only a few matching shows. The TV Horror query also returned only two titles from the popular chart. RC2 uses the all-time Trakt chart for these filters, uses the display name or network alias for the request, and checks the returned network. Direct TMDB network requests still use TMDB's IDs. Studios use their slug where available.

| Public check | What the provider returned |
| --- | --- |
| ABC | 795 raw entries over 17 pages. The first page contained 41 exact current-network matches out of 49. |
| TV Horror | 173 raw entries over four pages. The second page was reachable. |
| ITV1 | An ITV1 query returned zero. The ITV alias returned 521 raw entries with ITV1 as a displayed network. |
| Other networks | Reviewed the first page of all 23 built-in network queries. The app can discard mismatched or unavailable records before display. |

These counts describe upstream results at the time of the check. They are not guaranteed poster counts. Providers can change availability or enforce their own last page. A 7 × 7 wall is a display window. For personalized Trakt recommendations the app asks for up to 100 records at a time and follows paging metadata where available. A repeated batch ends the list. Tests simulate a 151-title feed and an unpaged service repeating the same 100. Locally assembled rows, history and saved lists only have as many unique records as exist. A sparse query can offer Continue loading to bound the work per press.

The suite covers movie and TV genres, provider tiles, networks, studios, years, decades, language, certification, sort order, search, AniList charts and schedules, and page boundaries. It does not exercise every live region, subscription and filter value. Remote tests cover a move between shelves, jumping to the first card from the end of a large row, and preserving the selected poster when returning to page two.

## Watching and playback

- Menu or a long press opens watched status first on an eligible card or episode. The original open, episode, source and library paths remain available. Season and series actions ask for confirmation. A manual Trakt undo can remove matching watch history only after a user chooses and confirms it.
- Movies now default to autoplay. Stored manual choices, language settings and quality limits remain effective. Navigation keys no longer turn off an automatic attempt while it loads. A successful library search with no eligible file can continue to enabled providers. A TorBox pause, timeout or account problem does not trigger another TorBox call.
- The automatic picker shows artwork, a progress bar and a short status. Choose a source remains available. The matcher filters CAM, TS, telesync and similar tags and distinguishes a transport-stream extension. Unverified, contradictory, unreleased and unsupported files still require caution or are excluded. A missing suitable source is a valid outcome.
- Select opens controls while playback continues. A matching intro interval offers Skip Intro. The ending interval can bring up Up Next before the fallback countdown. No next episode is queued across a gap, an unconfirmed release or an edition change.
- The screensaver now zooms by up to 3.2% during each still. The plot and interface stay fixed. The player uses a smaller adjustable subtitle style. After an OpenSubtitles.com login, automatic matching can retrieve an external SRT when the preferred embedded language is missing.
- [Anime, tracking, Otaku and Kodi comparison](OTAKU_AUDIT_RC2.md) covers confirmed mappings, failed service responses, local versus remote state, earlier tracking risks and gaps in feature parity.

## Live TV findings

The provider's own guide and per-channel corrections have priority. [The supplementary feed](https://github.com/ferteque/Curated-M3U-Repository/blob/main/epg6.xml.gz) contained 16,164 channel IDs and 665,281 program entries in a 21,764,089-byte gzip snapshot. The expanded data was about 182 MB. Recent commits were generally four hours apart with a gap of eight hours. That is an observed interval, not a service guarantee. The file contained 2,026 US-suffix and 330 UK-suffix IDs and no Colombia-suffix IDs. In the 24 hours from 14:00 UTC on 27 December, 2,336 matched IDs had a usable listing in the sample. A channel appearing in the feed does not establish that a private provider uses the same ID.

Onibi checks selected channels locally against an ID-only list. Download requires an exact eligible gap. It never uploads the channel list. A daily check and a 20-hour attempt limit per playlist guard against repeat downloads. The parser streams the file, stages candidate listings, checks for existing schedules again and excludes overlaps. The supplemental source can be disabled in Live TV refresh options. Feeds with missing, different or manually overridden IDs are not matched by fuzzy name. Guide coverage by group reports the saved schedules for the enabled groups, channels with no ID and the availability of a logo link. A saved link cannot prove the host will serve an image.

An additional local Android test streamed the full public gzip through the parser for two eligible US/UK IDs. It added 69 listings, left a third channel's existing program intact, skipped a missing Colombian ID and avoided a second import. A separate Android check accepted all 12 episode images and descriptions in the public anime metadata sample. Neither snapshot is bundled with the APK. Regression tests also cover interrupted imports, large playlists and guides, clock corrections, safe GitHub image paths and disabled or overridden channels.

## Test results

The unchanged Step 11.1 baseline passed 254 Playback tests. RC1 passed 255. RC2 passed 273 tests on each of the Playback and standard builds with zero failures, errors or skips. Both install variants assembled and their application IDs, version, signatures and alignment were checked. Playback lint reported 0 errors and 71 warnings, including localization, drawing, API compatibility and static reference warnings. Native Android test renders were inspected for the loading screen, player, Up Next, Spotlight and screensaver. The playback screenshots use a local backdrop. Real Fire TV performance, provider output, signed-in service behavior and private guide coverage remain [device checks](FIRE_TV_TEST.md). No account writes or history deletion were performed during verification.

## Signed packages

| APK | Application ID | SHA-256 |
| --- | --- | --- |
| [Onibi-Playback-1.0.7-RC2.apk](../dist/Onibi-Playback-1.0.7-RC2.apk) | `tv.onibi.app.playback` | `eb89c729d81eadd83c435a446ce5287a74f6820f79a3e69a5f65f02fc5a1fecb` |
| [Onibi-1.0.7-RC2.apk](../dist/Onibi-1.0.7-RC2.apk) | `tv.onibi.app` | `a505850bc822de4749c6bf3648ebe4768ea0f4d07461eb01e9d52f2125697a8b` |

Signing certificate SHA-256 `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940`.
