# Onibi — Changelog

## 1.1.3 · 2 January 2027

- File 24/7 titles by the word after a leading “The”. Keep every feed and its original playback identity.
- Resolve provider prefixes, dates, corrected spellings, collections and people. Fit wide logos inside portrait cards. Retire the stock illustrations. Press Menu on an ambiguous feed to choose a specific edition or restore automatic selection.
- Restore the heading when scrolling back to the first row in Settings and other shared menus. Open TV and anime series on Information and keep single-season buttons one row tall.
- Retry missing related-title art by its own ID. Allow synopsis scrolling without a related row. Account for additional UHD resolution labels in guide matching.
- During rewatch, offer the next episode in sequence even if watched. Preserve progress and the viewing check. Close completed episodes when no handoff or decision remains.

## 1.0.7 RC8 · 29 December 2026

- Halve the original width and height of Up Next. Scale all actions inside the popup, including Skip Outro. Keep standalone skip buttons at their usual size.

## 1.0.7 RC7 · 29 December 2026

- Reduce the Up Next popup and keep the remote controls available when Skip Outro appears.
- Follow a valid closing chapter first, then a verified community marker. Without either, use 95% of the runtime for TV and 90% for anime. Keep custom countdowns and wait for the episode to finish before automatic playback.
- Leave the final second of the opening when skipping an intro on TV or anime. A late press cannot seek backward. Skip Outro and watched thresholds stay unchanged.

## 1.0.7 RC6 · 29 December 2026

- Use current language codes for Yiddish, Hebrew and Indonesian even when Android lists legacy aliases first.
- Show Up Next at 90% for TV and anime, or earlier when credits start sooner. Keep custom countdown choices, Skip Outro timestamps and end-of-file autoplay.
- On a late resume, check for the following episode before requesting optional community timestamps.
- Publish signed Playback updates to the [same download link](PLAYBACK_UPDATES.md) after the automatic checks pass.

## 1.0.7 RC5 · 29 December 2026

- Switch the built-in movie and TV metadata URL to Onibi's own Vercel project. Keep direct TMDb connections and custom backend overrides available.
- Validate the filters that Android sends for providers, networks, languages and dates. Block account paths and prevent caller credentials from reaching TMDb.
- Explain the on-device token option when the metadata service is unavailable.

[Service setup](../backend/README.md) · [Build and verification](BUILD_1.0.7-RC5.md)

## 1.0.7 RC4 · 29 December 2026

- Remove the EZTV preset and reject results attributed to it. Keep unrelated saved index profiles on upgrade.
- Load the network directory independently of the home timeout. Preserve each network ID, label shared names by market or ID, and include UK HBO Max and the other missing provider entries.
- Keep the selected filters when splitting large years and decades. Check the original language, combine duplicate US rating choices and page through saved Trakt lists. Remove fixed result counts from channel searches.
- Use the updated metadata service for network IDs, date ranges, provider directories and media-specific searches when supported. Older deployments keep the fallback paths.

[Build and verification](BUILD_1.0.7-RC4.md) · [Device checks](FIRE_TV_TEST.md)

## 1.0.7 RC3 · 28 December 2026

- Load the provider and network directories independently of preview titles. Refresh supported genres and ratings, expand anime tags and studios, and correct the HBO Max, Paramount+, NOW and Discovery+ availability queries.
- Continue online title rows on Right. Left from the first card reaches the end. Open categories in 7 × 7 pages, retaining unshown titles, previous pages and the selected card.
- Show known episode dates. Start a verified anime episode from the list and keep its source and mapping options on Menu.
- Count new verified anime episode saves as watched at 90%. Reuse validated intro times on resume. Prefer ending markers and allow up to 90 seconds for the anime fallback countdown.

[Build and verification](BUILD_1.0.7-RC3.md) · [Device checks](FIRE_TV_TEST.md)

## 1.0.7 RC2 · 27 December 2026

- Corrected network and genre discovery, expanded Recommended paging, and reset horizontal focus on vertical movement. The 7 × 7 grid and detail return position stay intact.
- Added watched actions and personal row refreshes, separated mapped anime from Trakt, and added AniList write confirmation and a read-only history review.
- Added episode artwork and plots, a track check for ambiguous dub labels, earlier credit prompts, and a small screensaver zoom.
- Restored automatic movie discovery when appropriate, hid automatic source selection behind artwork, filtered theatrical recordings and kept Select separate from Pause.
- Adjusted caption styling and preferred languages. Added optional OpenSubtitles.com matching for movies and regular TV.
- Added a guide coverage readout, exact-ID supplemental XMLTV for missing schedules, and support for public GitHub logo links.

[Build and verification](BUILD_1.0.7-RC2.md) · [Anime review](OTAKU_AUDIT_RC2.md) · [Device checks](FIRE_TV_TEST.md)

## 1.0.7-RC1 · 27 December 2026 · Step 12 integration review

Favourites now query the saved channel IDs directly on typical playlists. Very large sets still preserve playlist order and avoid allocating channel objects for unrelated stations. Android memory pressure now releases decoded channel artwork along with poster caches. Saved logos, settings and the guide stay on disk.

## 1.0.7-step11.1 · 27 December 2026 · Live TV and catalogue fixes

- Pin list navigation and return to the same channel after using the controls.
- Match XMLTV feeds with different channel IDs, keep manual mappings and fill gaps using the Xtream short guide.
- Read additional channel icon fields, handle image redirects and refresh visible stations after an import.
- Use the seven-column poster grid for catalogue filters, search, account lists and saved titles. Add year and studio navigation.
- Increase the expanded Spotlight height while retaining a smaller version for shelf navigation.

[Step 11.1 changes, tests and packages](BUILD_1.0.7-step11.1.md)

## 1.0.7-step11 · 26 December 2026 · Trending screensaver

- Alternate full-screen HD images from trending movies and TV series after two minutes of inactivity.
- Keep the image and synopsis together. Allow longer passages more reading time and crossfade when the next image is ready.
- Add a preview and an adjustable idle timer in Settings. The first remote press returns to the same browsing screen.

[Step 11 changes, tests and packages](BUILD_1.0.7-step11.md)

## 1.0.7-step08 · 26 December 2026 · Poster pages, pause controls and guide navigation

- Browse TV series, movies and anime in seven columns. Turn pages after 49 results and return to the selected title after reading its full description.
- Move through Spotlight with Left and Right. Show viewing progress, provider and network artwork and prioritize discovery rows in the default layouts.
- Open the player controls on pause and keep Up Next out of the way while paused.
- Open the timeline directly from a channel group. Use Menu for its channel list. Try guide and broadcaster images if a channel logo is missing.

[Step 8 changes, testing and packages](BUILD_1.0.7-step08.md)

## 1.0.7-step07 · 26 December 2026 · Saved Live TV data and remote navigation

- Update Step 10.2 in place. Press Rewind from any browsing list to focus Now Playing. Down returns to the previous row.
- Stream large channel lists and XMLTV data into staging tables. Preserve saved listings through interrupted imports, refresh daily and cache eligible channel logos.
- Default to US, UK, LA Colombia and nonregional categories. Add a searchable category manager per connection and favourite controls in the guide and search.
- Remove IPTV movie and series catalogues, source options and playback paths. Keep live groups, catch-up, independent playback sources and direct TorBox handling.

[Step 7 changes, testing and packages](BUILD_1.0.7-step07.md)

## 1.0.7-step10.2 · 26 December 2026 · Live TV navigation

- Remove the Sports tab, My Sports board, team editor, built-in league filters and shortcuts from both Live TV services, Settings and the library.
- Keep provider channels and groups, programme search, Favourites, switching and guide reminders. Use the shared search text rules when grouping listings so titles in different scripts remain distinct.
- Focus the next two Live TV steps on saved guide data, search and guide navigation.

[Step 10.2 changes, testing and packages](BUILD_1.0.7-step10.2.md)

## 1.0.7-step10.1 · 26 December 2026 · Playback controls and episode continuation

- Show large white playback icons over the video. A single lavender circle follows remote focus. Show the active audio and subtitle languages when available.
- Use Next Episode or the remote Next key to request a verified successor. Keep the current file open when there is no match. Opening the controls no longer discards a pending Play When Finished choice.
- Restore episode selection when focus moves from touch input to the remote. Keep the selected episode when art or details arrive late.
- Reject provider install links with parent directory segments, including encoded segments. Update regression checks for hidden empty shelves and manual same-site HLS choices.

[Step 10.1 changes, testing and packages](BUILD_1.0.7-step10.1.md)

## 1.0.7-step10 · 26 December 2026 · Episode browser and playback defaults

- Browse seasons and episodes side by side, jump to the current episode, and show available stills, plot text and watched or resume indicators. Customize the layout and hide spoilers in Settings.
- Prioritize Torrentio ahead of Comet at equal quality. Keep verified packs and TorBox first. Use a 12-second scraper round and a 1080p minimum by default. Offer a manual override for lower or unknown quality.
- Prefer English when there is no saved order. Recheck supported tracks when they become available and preserve manual audio selection.

[Step 10 changes and packages](BUILD_1.0.7-step10.md)

## 1.0.7-step09 · 22 December 2026 · Streaming home

Put TV Shows, Movies, Anime, Live TV, Sports, Search and Settings on the main navigation. Bring progress shelves forward, combine the two anime tabs, and move saved titles, files and app shortcuts into horizontal rows.

[Step 9 changes and packages](BUILD_1.0.7-step09.md)

## 1.0.7-step06 · 22 December 2026 · Development build

- Offer the next released episode at the outro or in the last 30 seconds. Allow Play Now, Play When Finished and Cancel Autoplay. Ask for confirmation after five episodes by default.
- Keep the decision with Now Playing. Check TV edition, season boundaries, AniList numbering, account and progress before continuing. Resolve sources only after Play Now or the end of playback.
- Offer manual Skip Intro and Skip Outro using named chapters from the selected stream. Add optional community timestamps and controls in Settings.
- See [Step 6 packages, controls and limitations](BUILD_1.0.7-step06.md).

## 1.0.7-step05 · 22 December 2026 · Development build

- Pause on Back after the first picture and return through the source picker to the prior browsing screen. Keep one on-demand session available through Now Playing. Release live connections and return to the selected station on request.
- Add a remote control strip with transport, track, speed, source and stop actions. Keep diagnostic and season pack controls.
- Populate In Progress from active Trakt series as well as paused episodes. Read watched progress and next episodes across pages. Keep local progress and show more than 40 cards by moving through a row.
- See [Step 5 packages, controls and limitations](BUILD_1.0.7-step05.md).

## 1.0.7-step04 · 21 December 2026 · Development build

- Add separate anime autoplay and English dub defaults. Verify the actual audio track before starting and return to the picker on a mismatch.
- Keep the English AniList name through source selection and playback. Use romaji for provider searches when appropriate.
- Search six anime indexes, compatible manifests, configured feeds and supported libraries without a TV match. Keep title-only and interactive results manual.
- Recheck the selected cached file and remember verified working anime packs by viewer and entry. Retain the TorBox-first picker, cooldowns and single automatic selection.
- See [Step 4 packages and pending verification](BUILD_1.0.7-step04.md).

## 1.0.7-step03 · 21 December 2026 · Development build

- Open AniList entries at the viewer’s current episode. Jump with Menu, scroll long lists and keep sequels, films and specials separate.
- Verify the selected episode against corrections and saved season offsets before using TV metadata. Reuse one AniBridge entry across the active series.
- Offer anime ID searches when a TV match is unavailable. Keep TorBox first for confirmed releases and enforce file-level checks before recording local progress.
- See [Step 3 packages and pending verification](BUILD_1.0.7-step03.md).

## 1.0.7-step02 · 21 December 2026 · Development build

- Remember a verified working pack after ten seconds of viewing. Keep manual pins and recheck each new episode.
- Compare compatible files across the discovery round. Use season pack, TorBox and other sources in that order, then resolution and known file size within each group.
- Show compact source rows with match status, provider, quality, size and decoder information.
- Limit optional startup fallback to two through four distinct verified direct links in total. TorBox stays at one automatic selection.
- See [Step 2 packages and pending verification](BUILD_1.0.7-step02.md).

## 1.0.7-step01 · 21 December 2026 · Development build

- Check the TorBox library before submitting other providers. Keep the manual picker on the library until the viewer chooses **Run Scrapers**.
- Show resolution, selected pack, edition status, available format hints and file size on the TV. Retain library matches after expanding the search.
- Apply exact file checks and the resolution cap before selecting library results. Prefer the verified saved pack. Keep uncertain files manual.
- Keep direct TorBox playback, account isolation, the shared cooldown and deliberate saved-download searches. See [Step 1](BUILD_1.0.7-step01.md).

## 1.0.6 · 21 December 2026 · Fire Stick candidate

- Add a home row picker, original genre artwork, sharper backdrops, a Light mode detail option and episode thumbnails.
- Add catalogue sorting, decade, language and content rating shelves, anime charts and an upcoming anime schedule. Show season details and jump directly to an episode in long seasons.
- Add saved Now and Next listings, channel badges, optional server logos, one-day agendas and channel lookup in the TV guide.
- Search saved TV listings by time window, open results in their guide, and find eligible Xtream replays. Keep M3U favourites scoped to their list.
- Allow live switching throughout the selected list, including beyond the first 40 channels. Add a last channel shortcut and programme information in the player.
- Keep both application IDs and the signing certificate from 1.0.5-dev. [Build details](BUILD_1.0.6.md) and [feature notes](DEVELOPMENT_1.0.6.md).

## 1.0.5-dev · 21 December 2026 · Built, testing pending

- Recover missing IMDb IDs through an explicit retry, Trakt ID lookup, alternative edition search or direct library access.
- Prioritize verified results, use device decoder and language hints, and remember a working provider after sustained playback. Keep a chosen provider order and the existing TorBox request limits.
- Add filtered one-click playback, manual retries for individual failed searches, playback failure reasons and a photo-friendly details screen.
- Reuse current anime matches and support manual direct anime lookup without TMDb. Add anime audio preferences and same-site HLS support to the five partial site adapters.
- See the [playback handover](DEVELOPMENT_1.0.5.md) and [signed APKs](BUILD_1.0.5.md).

## 1.0.4-dev · 20 December 2026 · Built, testing pending

- Add Easynews member video search, scoped playback, seek handling and device-side account removal.
- Add ApacheTorrent and Zooqle release choices, selected NNMClub file metadata and a configurable BitLord-compatible HTTPS search.
- Add five partial anime site searches with explicit website handoff or manual same-site video selection. Browser activity never starts progress tracking.
- Use advertised AniList, MyAnimeList and Kitsu IDs for compatible manifests. Retain the IMDb route when supported. Offer a separate optional ID list and an alphabetical source shortcut.
- See [development notes](DEVELOPMENT_1.0.4.md) and [coverage](PROVIDER_COVERAGE.csv). The owner subsequently approved the build and GitHub sync. [Build details](BUILD_1.0.4.md) cover the signing change. No application tests or device deployment were performed.

## 1.0.3-dev · 20 December 2026 · Source only

- Enable all supported sources and categories on upgrade. Keep later changes, provider priority, permissions, playback settings and TorBox lookup policy.
- Add 42 public search presets, configurable index servers and feeds, 24 manifest slots, and access to existing Real-Debrid downloads, Premiumize files, Offcloud individual downloads and AllDebrid saved links.
- Request one metadata result page per selected index. Match translated and romanized anime titles, use SeaDex file lists and merge duplicate release hashes.
- Show which searches timed out or never started. A separate user action covers the remaining indexes without repeating earlier results.
- Inspect a single selected same-host release page for eight providers. Require confirmation before a cached-file request. Batch screen updates while searches arrive.
- [Development notes](DEVELOPMENT_1.0.3.md) and [coverage](PROVIDER_COVERAGE.csv) describe what still needs setup or validation. No build or test has been run.

## 1.0.2-dev · 20 December 2026 · Source only

- Search saved TorBox downloads by explicit request. Keep the original torrent browser and reuse the shared cooldown.
- Match selected folder scans and saved M3U on-demand groups. Check manifest capabilities and let each provider opt into movie, TV and anime searches separately.
- Check returned Xtream series details and distinguish unavailable or incompatible sources. Keep verified season preferences scoped to the edition and account.
- Support TVDB order in Jellyfin and Xtream, bounded anime range corrections and a user-requested next episode. Keep AniList progress updates explicit.
- Keep playback failures across activity recreation and prevent automatic search repeats. Add offline fixture sources for a future approved pass.
- [Read the handover](DEVELOPMENT_1.0.2.md). Compilation, testing, hardware checks and release remain pending.

## 1.0.1-dev · 19 December 2026 · Source only

- Combine manifest, saved Xtream, TorBox library, Jellyfin and device search in one ordered picker. Show which source responded, returned no matches or needs attention.
- Default to one checked episode attempt. Keep film selection manual and preserve existing preferences. Check episode, edition, account and file evidence at handoff.
- Match AniList progress to mapped seasons, specials and films. Keep original confirmed seasons and allow a correction for one episode. Add optional QR-assisted authorisation.
- Add the seven Anime Lists templates from the November backup, Live TV and group search, optional station logos, remote language ordering, episode summaries and supported stills.
- Add offline fixture sources. No build or validation was run. See [development notes](DEVELOPMENT_1.0.1.md).

## 1.0.0 · Personal sideload

- Add My library with local pins, watch history, episode queues, connections, TV shortcuts and startup settings.
- Add M3U channels and XMLTV alongside Xtream, with search, favourite channels, a time grid, sports filters and channel switching.
- Add videos and folders through a document picker, direct network video, file resume, playback speed and external subtitle selection for compatible videos.
- Show quality counts, edition checks on the final TorBox file, paged season and cloud lists, and optional manual AniList updates.
- Use the configured public TMDb and Trakt defaults for release builds. Keep credentials and signing material out of source.

## 0.6.0-dev — Unreleased source

- Bring saved provider offers, incremental manifest results and explicitly requested TorBox matches into one picker. Preserve file indexes and sizes and keep temporary URLs in memory.
- Keep ambiguous releases and mapped anime manual. Separate part numbers from tracked episode numbers and reject conflicting IDs, editions and episode ranges for autoplay.
- Remove forced cache bypass and the second TorBox availability lookup. A failed TorBox attempt ends automatic switching. Extend HTTP 429 handling to known TorBox playback responses.
- Add language preferences, embedded subtitle modes, source switching with resume, more playback timing information and a saved quick guide. Detect unexpected HLS responses on the primary live connection.
- Import full XMLTV and optional Xtream movie and series lists. Add a time grid, replay where available, manual channel remapping, backup feed selection, match reminders and editable teams.
- Add periodic checkpoints, a confirmed next episode prompt, account-specific Trakt updates and a pending changes screen. Add global search, configurable rows and custom Trakt lists.
- Add offline cases for the release test pass. Build, lint, automated tests, ADB and live checks are pending.

## 0.5.1 — TorBox request handling

- Default to one playback source per autoplay selection. Existing explicit fallback preferences carry over.
- Send TorBox API requests one at a time. On HTTP 429, stop autoplay and save the wait period across app restarts.
- Stop player retries and automatic source changes when a video server reports HTTP 429.

## 0.5.0 — Playback and live TV preview

- Show source results progressively and keep up to four distinct attempts for autoplay. Manual selection, Back and the first video frame end automatic switching. Explicit HLS hints work with extensionless links.
- Check edition clues and episode codes, mark uncertain choices and allow an explicit season pack preference for TorBox magnet sources.
- Look for matching filenames in the connected TorBox library from the title picker. These suggestions require manual selection.
- Remember a working source by fingerprint after ten continuous seconds and save device progress on player exit. Trakt progress supplied by the caller takes precedence. Season lists can suggest a local resume point or the next numbered episode.
- Rank existing discovery candidates by genre overlap with recent local plays. Settings can clear viewing data. No viewing data is sent to a new recommendation service.
- Add a paged SQLite programme cache, separate My Sports and Sports menus with team aliases and competition filters, and a channel list that reuses the live player.

## 0.4.0 — Fire TV browsing

- Spotlight updates the title and position on each remote press. A separate worker loads the backdrop once the selection settles.
- A missing or failed backdrop can use a fitted poster over a softened copy of its colours. Cards can use the alternative image. Refresh retries failed artwork.
- Rows keep the selected poster near the left and show the previous card until the end of a row. Full mode can prepare up to two nearby images when browsing pauses.
- Added Auto, Light and Full browsing modes and session counters in Settings. Light reduces the image cache and skips background prefetch and animated row movement.
- Added optional TMDb logos on title details and QR codes for supported Trakt and TorBox activation pages.
- Added Android view tests for remote focus, rapid selection and fallback artwork. See the [Fire TV test guide](FIRE_TV_TEST.md).

## 0.3.0 — Fire TV test build

- Added public TV, movie and anime discovery with posters, backdrops, genre browsing and signed-out TV episode lookup.
- Updated Spotlight to follow the highlighted card. Rows appear as they arrive and retain focus by title and widget.
- Added a bounded cache for public discovery and artwork, manual refresh and a labelled sample fallback.
- Added an auto-hiding player panel, elapsed time, controlled repeated seeks, track selection, playback info and limited retries for transient failures.
- Added a test clip shortcut in Settings and an optional side-by-side debug package. See the [Fire TV test guide](FIRE_TV_TEST.md).

## Documentation updates — 10 December 2026

- Added a clearer project overview, feature table, technology badges and development status.
- Added the existing application icon, roadmap and changelog links.
- No application code or build configuration changes.

## 0.2.0 — Connected preview

The previous connected preview used version code 2.

The documented current scope includes:

- Native, remote-first Fire TV interface with 23 saved widget rows.
- Trakt and AniList discovery and account-connected lists, with sample catalogue rows identified.
- TMDb metadata and title search.
- Media3 playback for compatible sources, configurable source selection and resume.
- Live TV channel groups, favourites and programme listings when supplied by the provider.
- Device-side account configuration with Android Keystore encryption.

Live account sign-in and playback still require physical Fire TV verification. See [current scope and remaining work](../README.md#current-scope-and-remaining-work) and the [roadmap](ROADMAP.md).
