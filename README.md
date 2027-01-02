# Onibi

<img src="app/src/main/res/drawable-nodpi/onibi_icon.png" alt="Onibi application icon" width="100">

**A native, remote-first media application for Fire TV.**

![Status](https://img.shields.io/badge/Status-Offline_tests_passed-blue)
![Version](https://img.shields.io/badge/Version-1.1.3-blue)
![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white)
![Platform](https://img.shields.io/badge/Platform-Fire_TV-232F3E)
![Android](https://img.shields.io/badge/Android-SDK_35-3DDC84?logo=android&logoColor=white)
![Media3](https://img.shields.io/badge/Playback-AndroidX_Media3-555555)
![Gradle](https://img.shields.io/badge/Build-Gradle-02303A?logo=gradle&logoColor=white)

## About the Project

Onibi is a personal media application for Fire TV designed around the remote. Movies, television, anime and live TV share one application, with configurable horizontal shelves across TV Shows, Movies and Anime. Empty rows stay hidden.

**[Download the latest Onibi Playback APK](https://github.com/nmo-afk/onibi/releases/latest/download/onibi.apk)** · [Fire TV updates and release workflow](docs/PLAYBACK_UPDATES.md)

Enter **3067054** in Downloader and install over **Onibi Playback**. Look for the installed version under ONIBI. From 1.1.0 onward, Playback checks for updates and downloads verified releases in the background. Confirm installation on Fire TV when prompted. You can also use **Settings → Check for updates** or the same Downloader code. Onibi Playback uses Onibi's dedicated [metadata backend](backend/README.md). For the original Onibi installation, choose the standard APK below. Use **Settings → TMDb metadata → Verify read access** to check catalogue access. The [service](https://onibi-metadata.vercel.app/api/tmdb?path=%2Fonibi%2Fstatus) is active. You can browse without entering a TMDb token on the device. Keep your app data when upgrading.

[Standard APK](dist/Onibi-1.1.3.apk) · [1.1.3 changes and coverage](docs/BUILD_1.1.3.md) · [Previous releases](https://github.com/nmo-afk/onibi/releases) · [RC5 checks and signing](docs/BUILD_1.0.7-RC5.md) · [RC4 changes and signing](docs/BUILD_1.0.7-RC4.md) · [RC3 changes and signing](docs/BUILD_1.0.7-RC3.md) · [Device checks](docs/FIRE_TV_TEST.md) · [RC2 changes and signing](docs/BUILD_1.0.7-RC2.md) · [Anime review](docs/OTAKU_AUDIT_RC2.md) · [RC1 changes and signing](docs/BUILD_1.0.7-RC1.md) · [Step 11.1 changes and signing](docs/BUILD_1.0.7-step11.1.md) · [Step 11](docs/BUILD_1.0.7-step11.md) · [Step 8](docs/BUILD_1.0.7-step08.md) · [Step 7](docs/BUILD_1.0.7-step07.md) · [Release plan](docs/ROADMAP.md) · [Step 10.2](docs/BUILD_1.0.7-step10.2.md) · [Step 10.1](docs/BUILD_1.0.7-step10.1.md) · [Step 10](docs/BUILD_1.0.7-step10.md) · [Step 9](docs/BUILD_1.0.7-step09.md) · [Step 6](docs/BUILD_1.0.7-step06.md) · [Step 5](docs/BUILD_1.0.7-step05.md) · [Step 4](docs/BUILD_1.0.7-step04.md) · [Step 3](docs/BUILD_1.0.7-step03.md) · [Step 2](docs/BUILD_1.0.7-step02.md) · [Step 1](docs/BUILD_1.0.7-step01.md) · [Previous 1.0.6 packages](docs/BUILD_1.0.6.md) · [Guide and browsing](docs/DEVELOPMENT_1.0.6.md) · [Playback](docs/DEVELOPMENT_1.0.5.md)

See the [provider handover](docs/DEVELOPMENT_1.0.4.md) and [provider inventory](docs/PROVIDER_COVERAGE.csv) for setup and unresolved work. The [previous handover](docs/DEVELOPMENT_1.0.1.md) contains the original Kodi widget comparison. The [1.0.0 notes](docs/RELEASE_1.0.md) describe the previous package.

Onibi integrates with external media services for discovery, metadata, watchlists and viewing progress. It also provides configurable playback through AndroidX Media3 for compatible media sources. With a configured TMDb connection, TV Shows and Movies load trending and popular titles before sign-in. Anime uses public AniList data. Personal lists appear after connecting the relevant account. When no catalogue is available, Home offers setup or refresh. Press Menu for My library.

## Features

| Area | Functionality |
| --- | --- |
| Movies and television | Public TMDb discovery, Trakt watchlists, recommendations and viewing progress |
| Anime | AniList episodes, verified dub autoplay, saved progress, season mapping, films, specials and corrections |
| Metadata | TMDb artwork, poster fallback, title logos, summaries, ratings, genres and search |
| Shortcuts | Watch later, history, upcoming and unfinished episodes, TV app shortcuts and user-selected files |
| Live TV | Xtream, M3U, daily saved XMLTV guide, selectable categories, favourites, channel corrections, catch-up, channel and programme search, reminders, channel switching and an optional backup login |
| Playback | Media3, progressive source selection, startup fallback, local resume, audio and subtitle controls, and playback stats |
| TV navigation | Search all, personal lists, editable home rows, focus restoration and browsing diagnostics |
| Account configuration | Device-based connections with Android Keystore encryption |

**Settings → Browsing diagnostics** shows recent remote navigation times, image failures and cache usage. Auto selects a lighter mode on devices with limited memory. You can also choose Light or Full manually. This only changes browsing.

## Choosing the right version

Onibi checks available IMDb IDs, release years, version labels and episode numbers. *Ghosts* (US and UK) and *Avatar: The Last Airbender* (animated and live action) have extra rules. Their uncertain matches remain manual. **Provider match** means Onibi is relying on the provider’s response to the title query. Autoplay requires a checked edition or a saved matching season pack. Review other offers manually.

**Remember working season packs** is on by default. After ten seconds of actual viewing, a verified TorBox season pack can become the preferred source for that season. Use **Menu** while playing to pin a specific pack or forget it. A manual pin takes priority. Each new episode still needs its own verified match. Onibi keeps opaque fingerprints and does not preload the next episode. Metadata cannot guarantee the contents of a mislabeled file.

## Finding a playable file

- **Find the right title** retries a missing IMDb match, looks up an exact TMDb ID through a connected Trakt account or offers a search by name. Check the edition before choosing a file.
- **Sort and filter** offers recommended order, provider order, highest resolution and smallest file. **Play best verified match** respects the visible filters. **Playback details** shows IDs, timing, matching and failure counts without file names, account names or addresses.
- **Retry one provider** repeats a failed or timed-out search on an index, anime site or manifest. Other results stay available. Returning from an unsuccessful playback marks the file for this search.
- **Audio and subtitle defaults** offers an English dub, Japanese audio with subtitles or the general audio settings. English is the default for general playback and anime. A saved language order takes precedence for general playback. When tracks arrive, the player checks their language and labels. A manual choice stays in effect until you select Automatic or change video. **Sort and filter** can show only sources labeled with the preferred audio.
- **Browse episodes** uses the selected AniList entry and focuses your current episode. On Fire TV, press Menu in the list to jump to a number. **My episode** returns to your position.

## Anime episodes

AniList supplies the title, format, release information and episode numbers. Each sequel and part keeps its own numbering. The browser reuses visible rows for long series. It opens at the AniList position, advances through consecutive episodes completed on this device, and falls back to recent device progress when there is no list position. Episode labels are used only where the number is explicit and unambiguous.

Select a released episode to check your saved mapping and start the usual playback flow. For the edition, mapping and source options, use **Menu → Sources and episode details**. The episode browser shows known air dates. Verified anime episodes count as watched at 90% on new saves. TV episodes and films keep their 95% threshold. The source picker and player show the English AniList name when available. The TV edition keeps its own title and episode numbers for provider matching. Anime stays separate from Trakt. A missing English name falls back to romaji.

For a released episode or film, **Play** can search and start a verified match even without a TV mapping. **Choose a source** and **Find AniList sources** leave selection to you. The latter uses the AniList entry directly. Verified playback on that route saves local progress for the viewer. Unverified anime files require a manual choice and leave progress unchanged.

**Play verified anime automatically** has its own switch. English dub mode requires an explicit audio indication on an eligible source. The player then confirms a supported English track before starting or seeking to your saved position. A generic dub label, unspecified dual audio or English subtitles alone leave the choice to you. You can still use the remote to select another version. See [Step 4 sources and settings](docs/BUILD_1.0.7-step04.md) for provider limits.

## TorBox and autoplay

On a supported title with the TorBox library enabled and connected, Onibi checks the available torrent files first. It reuses a ten-minute account-specific list or reads it once when you request sources. In **Choose a source**, select a file or choose **Run Scrapers** to search the other enabled sources. Existing TorBox matches stay in the results. The separate search for saved Usenet and web downloads remains manual.

Autoplay checks the enabled TorBox library first. It can start the other providers after a completed lookup with no eligible file. A timeout, failure or cooldown requires a new decision. Disabling or disconnecting the library leaves other discovery routes available.

**Recommended** and autoplay rank verified matches from the active search in the same order. A working season pack comes first, then TorBox files, then other sources. The highest compatible resolution within your limits wins in each group. At equal resolution, the default order favors Torrentio over other scrapers including Comet, then the smallest known file. You can change provider order under **Settings → Sources and libraries**. Onibi compares the completed provider round by default. **Autoplay from the fastest provider** allows an earlier choice from the results available so far. The picker also offers manual sorting by provider, resolution or size.

Verified released TV episodes and anime autoplay by default. Other films and uncertain matches open the picker. **Try another verified direct link before video starts** is off by default. When enabled, **Direct playback attempts** allows two to four distinct verified HTTPS files in total. Only a permanent startup failure can switch links. A network interruption, server error, rate limit or first picture stops automatic switching.

TorBox always gets at most one automatic selection. Resolving a cached magnet can add the torrent to the account, read its files and request one playback link. Onibi uses that file list to update an existing library snapshot without extending its lifetime. It does not warm streams, request a future link or start new scrapers after a failed selection.

Onibi sends one TorBox API request at a time per installation. After HTTP 429 it stops automatic selection and pauses TorBox API access for at least one minute, honouring longer Retry-After values. When the wait ends, another request requires a new action. The player also stops on a 429 from the video server. Other apps, devices and third-party providers can still use the same account.

**Settings → Scraper time limit** defaults to 12 seconds per search across all scrapers. The separate TorBox check and playback startup have their own time limits. Results already received stay available. Retry a timed-out source or start a new search for providers that never got to run.

**Settings → Minimum resolution** defaults to 1080p, reduced if you already use a lower maximum. **Include lower and unknown quality** reveals hidden files for manual selection on the current title. The direct TorBox library and live channels are unchanged.

## Now Playing and Trakt progress

Press **Back** after the picture starts to pause a movie or episode and browse. Use **Now Playing** above the navigation to resume the same session or **Stop** to release it. Starting a different video replaces the paused one. If Fire OS closes the app or needs the memory, reopen the title using saved progress where available. Press **Rewind** anywhere in a browsing list to focus Now Playing. Use **Select** to return to the player or **Down** to get back to your previous row. Live TV releases the connection and returns to the selected channel at the live edge.

The TV widgets and **Browse Trakt** now share the same progress rules. **In Progress Episodes** contains paused episodes. **In Progress** also includes shows between episodes. **Next Episodes** combines Trakt’s next episode for each series with locally known next episodes. A paused file no longer hides every other episode of the same series. Move Left or Right to continue through a long home row. The counter shows the full row size.

## Streaming home

Use the top bar to switch between **TV Shows**, **Movies**, **Anime**, **Live TV**, **Search**, **More** and **Settings**. **More** includes Browse rows, Browse teams, section search, Refresh, TorBox and the library. Watch later is available there in TV Shows and Movies. Open **Settings → Home rows and order** to move or hide shelves and add personal Trakt lists.

Title shelves show a larger preview as you move between posters. Category rows and episode shortcuts leave more room for browsing. **Anime** includes On Hold from AniList. Press **Menu** on a title to change its watched or watchlist status. Connected movies and TV use Trakt. Anime uses AniList, including anime films.

## Screensaver

Leave a browsing page idle for two minutes to see full-screen scenes from trending titles. Each scene gradually zooms toward a point in the artwork and shows the title, synopsis, year and available rating. Onibi checks local and connected viewing history to exclude known watched titles. Press Select or Back once to return to your previous position.

Use **Settings → Screensaver → Preview now** to try it immediately. Select **Start when idle** to cycle through 1, 2, 5 or 10 minutes and Off. The screensaver runs inside Onibi while browsing. It leaves the player and Fire OS sleep settings alone.

## Episode browser

Selecting a TV or anime series opens **Information** above its seasons with the synopsis, ratings, watchlist and watched actions, and related titles. An explicit episode or resume action keeps its episode target. Highlight a season to preview it, then press **Right** or **Select** to enter the episode list. **Back** returns to seasons. On Trakt and TMDb shows, **Menu** on an episode includes manual source selection.

Movies open on a single scrolling page with playback, source selection, watchlist and watched actions. Move down to browse related posters. Press **Menu** for title actions or **Select** to open the related title.

Cards show progress, watched and upcoming markers, a synopsis and a thumbnail when available. AniList keeps its own numbering. Open **Settings → Episode browser** to choose the column width, row size, spoiler protection, previews, current episode focus, specials, pictures, synopses and markers.

## Browsing catalogues

Spotlight expands when selected and leaves room for the shelves as you move down. Press Right through a discovery or account row to load more titles. Left from the first card reaches the last card, including **View all** on rows with a poster grid. Right from the last card wraps back. Up and Down start the destination row at its first item. Title pages have seven columns and up to seven rows. Choose **Next page** for more and **Previous page** to return.

Select a **Decade** to browse the whole period or pick an individual year. Anime genres and tags share a shorter list. Grouped networks and providers display one card per family, with the name under the artwork. Selecting a family combines its member catalogues and removes duplicate titles across pages.

**TV Shows** has 41 Networks and 32 Providers in alphabetical order in the 2 January 2027 snapshot. Networks group commissioning broadcasters. Providers combine US and UK listings from JustWatch via TMDb, keeping the country for each offer. Some cards group services by theme or region. An exact TV search such as **TNT**, **Nicktoons** or **Sky Living** lets you choose the original listing or its wider group. Searching for **Netflix** still finds the network and provider.

Onibi combines members before checking the [TV directory snapshot](app/src/main/res/raw/tv_families.tsv). Each visible group has at least 100 distinct shows. Networks also need at least 40 confirmed English or Spanish originals, including 15 of the 20 most popular distinct shows. This sample decides which network cards appear. Opening a group still shows titles in every language. **Movies** keeps its 262 bundled providers. The Original languages row has been removed from both home screens. Audio and subtitle settings are unchanged.

## Next episode and skipping

For a verified TV or anime episode with a confirmed, released successor, the player offers **Play Now**, **Play When Finished** and **Cancel Autoplay**. Up Next follows the file’s closing chapter, then a verified community timestamp if enabled. A valid marker can be earlier or later than the fallback. Without a marker, the default is 95% for TV (42:45 of 45:00) and 90% for anime (21:36 of 24:00). A saved fixed countdown replaces this fallback. With automatic playback enabled, the next episode starts after the current one finishes. Manual source selection waits for your choice. Every fifth episode asks whether you are still watching.

Starting a watched episode allows Up Next to offer an already watched successor in sequence. Replays leave saved progress intact. At the end of an episode, the player returns to browsing when there is no next episode or pending decision. A pending lookup gets up to four seconds after the end. A deliberate cancellation or an active viewing confirmation stays on screen.

Use **Settings → Next episode and skipping** to change the countdown, default action or viewing check. **Skip Intro** and **Skip Outro** appear on seekable episodes with recognized timestamps. They require a press of Select. Skip Intro leaves one second of the opening to avoid cutting into the first scene. Skip Outro still seeks to the marked end. Named chapters use bytes already being played. If enabled, community timestamps come from IntroDB or AniSkip. A resumed anime episode can reuse its validated opening interval for the same viewer, episode, file and runtime. Community intervals remain unavailable when online timing is off. See [Step 6](docs/BUILD_1.0.7-step06.md) for coverage, privacy and limitations.

## Live TV search and guide

Open **Live TV** for search, **Options** and the group wall. **Favourites** and **All Channels** open their guides directly. A group such as UK, US or 4K opens the categories under that playlist prefix. Choose a category for its schedule. Search looks through saved channels and programme listings. **Options** holds connection and guide controls.

**24/7** groups continuous channels by folder. Channels sort by title after removing region, quality and one leading “The” from the sort key. The Simpsons appears under S. Each card still plays its own stream, including duplicates and quality variants.

Onibi checks title aliases, year, region, media type and supplied TMDb identifiers. It can show a series or film poster, a verified collection, an actor or director portrait, a station logo or the current programme. If none is available, the card keeps its name and a locally drawn design. Ambiguous editions remain available for manual selection.

To correct a poster, highlight the channel and press **Menu → Choose artwork**. Search for the title and select the production by type, year and catalogue ID. **Restore automatic artwork** clears just that feed's choice. Searches use the configured metadata service. The override is local to the current playlist and channel.

- **Manage categories** is available in each connected playlist. Filter the list by typing part of a name. Toggle rows with Select, then press Right to reach **Save and refresh**. **Reset defaults** changes the draft. Save to apply it or cancel to keep the old choices.
- **Defaults** keep US, UK, LA Colombia and nonregional categories such as 4K, 8K Sports and CS Christmas. Other recognized regions start off. Unrecognized categories start on. Asia-labelled and on-demand categories stay excluded. Mixed sports and UHD feeds use channel tags where available.
- **Favourites** sorts by channel name within a connection, keeping quality variants together. Press **Menu** in the guide to add or remove a specific channel. Duplicates remain available until removed. A saved favourite can stay accessible even if you turn off its group.
- **Daily Live TV refresh** updates the selected channels and available guide in the background. Fire OS controls the schedule. Opening Onibi checks for an overdue refresh. For M3U, Onibi reads a compatible same-server XMLTV address from the playlist header when available. You can also enter one manually. Servers may still send a complete file. Filtering happens during import, before saving channels and programmes. Supported static HTTPS logos are cached on the device.

In channel lists or group lists, press **Left** to jump to the fixed controls and **Down** to return to the same row. Manual mappings take priority. During guide refresh, Onibi accounts for labels such as UHD and 3840p when matching channels to programme data. Regional, delayed or ambiguous feeds can still need manual mapping. An incomplete guide leaves the last working schedule in place.

Open the **TV guide** to browse the schedule, watch a current programme or set a reminder for an upcoming listing. The Xtream **Now & next** view checks eight channels per page. Catch-up availability depends on the channel and provider.

## Current Development Status

The top right shows the 24-hour clock, date and Liverpool temperature and conditions. Turn weather on or off under **Settings → Liverpool weather**. The app uses Kanso’s existing [Liverpool feed](https://kanso-weather-nmo.vercel.app/api/weather) with a direct [Open-Meteo](https://open-meteo.com/) fallback, without requesting device location. It refreshes every 15 minutes while the header is visible and hides readings older than two hours.

Highlight a section icon to switch sections. From Live TV, press **Right** twice to reach the gear, then **Select** for More, including Search and Settings. **Plan to Watch** samples up to 20 anime per load. When there are more, **View all** opens the complete alphabetical list. See the [Fire TV test guide](docs/FIRE_TV_TEST.md) for checks that require a device, accounts or a playlist. The [update guide](docs/PLAYBACK_UPDATES.md) explains how builds are verified and published.

## Project Documentation

[Fire TV test guide](docs/FIRE_TV_TEST.md) · [Roadmap](docs/ROADMAP.md) · [Changelog](docs/CHANGELOG.md)

## Getting Started

- [Connect your services](#connect-your-services)
- [Build locally on Windows](#build-locally-on-windows)
- [Try it on Fire TV](#try-it-on-fire-tv)
- [Current scope and remaining work](#current-scope-and-remaining-work)

Only configure services and media sources you are authorised to access. Enter credentials on the device rather than committing them to the repository.

---

## Connect your services

Open **Settings** from Onibi’s top bar. Connections are encrypted on the Fire TV with Android Keystore. Enter credentials on the device.

1. **TMDb metadata.** If your build has a configured backend, choose **Verify read access** in TMDb settings. For a direct connection, enter your **API Read Access Token** from [TMDb API settings](https://www.themoviedb.org/settings/api). Onibi adds available posters, backdrops, summaries, ratings, and genres to titles from Trakt. Public rows supply poster and backdrop paths for the full page. Trakt cards can load missing art as they come into view. Episode cards retain their own episode details. **Search Movies** and **Search TV Shows** also look up titles in TMDb once connected.
2. **Trakt.** Use the configured client ID if available. For your own configuration, register a Development app at [Trakt’s developer settings](https://app.trakt.tv/settings/apps/api/new). Use `urn:ietf:wg:oauth:2.0:oob` as the redirect URI. Enter the public client ID and the exact registered URI in Onibi, then authorise the device code on your phone. Watchlist, recommendations, trending and in-progress lists are available from **Browse Trakt**. Play tracks progress in Trakt once the stream starts. In-progress entries can resume their saved position.
3. **TorBox.** For a paid plan, choose **Get a device code**, enter the code on your phone, then select **Check authorisation** on the TV. You can also enter your existing API key for features included in your plan. Keep using **Browse TorBox library** for direct torrents. **Search saved downloads** also looks for Usenet and web files already in your account. Choose a file to request a playback link.
4. **Sources and libraries.** Choose the services that hold your videos. Connect your own HTTPS Jellyfin server, grant access for device videos, or add an authorised HTTPS stream manifest. Select a source to enable, disable or reorder it and choose movie, TV and anime coverage. Use **Refresh provider details** to read updated stream types and ID rules. **Anime provider IDs** offers an optional download for Kitsu and missing MyAnimeList IDs. The existing episode map stays in place. Automatic TorBox reads default to on. An explicit Off choice is retained. Disable **Read library on Play or Choose source** in the TorBox source settings to rely on the saved list or a manual check. A magnet result requires a cached file through TorBox.
5. **Xtream Codes.** Enter your provider’s server URL, username, and password in Onibi. The **Live TV** tab opens channel groups, favourites and listings. Down opens the channel list during live playback. Menu opens audio and subtitle controls. Choose an HTTPS server URL when the provider offers one.
6. **AniList.** Use the public client ID of your registered application to display a sign-in QR on the TV. Finish by pasting the OAuth token. Open **Next Up** and select an episode. Public anime browsing works without signing in. If needed, download the full public AniBridge list once or correct an episode or a range. Jellyfin has a TVDB order switch for anime. Progress writes to AniList require confirmation. The original season and part editor remains available.
7. **M3U.** Open **Live playlists and guide** and import a direct M3U URL. Supply an optional XMLTV URL and then choose **Update XMLTV guide**. The playlist can coexist with Xtream. Use **Manage categories** to change the selection for this playlist.
8. **Local or network video.** Open **Shortcuts → Files and folders**. Choose a video, grant folder access with a compatible document picker, browse indexed videos with optional read permission, or enter a direct network video URL. Select **Scan for title searches** beside a saved folder to include its videos for this session.

For Trakt and TorBox, scan the activation QR code when shown or open the displayed address on your phone. Enter the user code and choose **Check authorisation** on the TV. Onibi generates the QR locally using [ZXing Core](https://github.com/zxing/zxing).

Trakt device codes and token refresh use `auth.trakt.tv`. Watchlists and viewing progress use `api.trakt.tv`. The TV flow needs your device approval and public client ID.

Media3 plays supported local videos, remote files and live channels. Use **Select** to pause or resume, left and right to seek in on-demand media, and **Back** to return.

## Build locally on Windows

Install Android Studio and use SDK Manager to install Android 15 (API 35), Android SDK Build-Tools 35.0.0, and Android SDK Platform-Tools. Use JDK 17 for Gradle. Open this checkout in Android Studio or set `ANDROID_HOME` and `JAVA_HOME` in your terminal.

From the repository root, run this command in PowerShell.

```powershell
.\gradlew.bat :app:assembleRelease
```

On Linux or macOS, run `./gradlew :app:assembleRelease`. Sign `app/build/outputs/apk/release/app-release-unsigned.apk` with your own signing key before installation. Keep the same key for future updates.

The separate test plan is in [FIRE_TV_TEST.md](docs/FIRE_TV_TEST.md).

Debug, playback and release APKs use Onibi's public metadata URL unless overridden in `.onibi-local.properties` at the repository root. Git ignores this file. Anyone with the APK can read these two values. Keep account tokens, client secrets and signing passwords out of them.

- Remove any old `tmdbBackendUrl` override to use the dedicated Onibi service. A custom HTTPS endpoint must use the same /api/tmdb path. Set the property to an empty value to disable the server. A personal TMDb token saved on Fire TV takes precedence and enables direct IMDb ID lookups.
- Set `traktClientId=YOUR_PUBLIC_CLIENT_ID` to prefill Trakt pairing. If omitted, enter the public ID on the Fire TV.

Before distributing the signed APK, check Movies and TV Shows on a fresh installation without signing in. Confirm that real titles and posters load and that Trakt shows the intended public client ID.

## Try it on Fire TV

Both Step 11.1 packages use version code 10020 and the same signing certificate as Step 11. Install the variant that matches the existing app. If you still have the original Onibi 1.0.0 or a differently signed 1.0.4 build, leave it installed and use Onibi Playback. The offline clip and browsing diagnostics remain in Settings. See [the validation plan](docs/FIRE_TV_TEST.md).

### New controls

- **Browse rows** lists populated home rows and opens the row manager. Back from a home shelf returns to the current section tab.
- **TV guide** opens the selected feed. Select a current programme to watch. Menu opens the schedule, channel lookup, logo options, reminders and replay choices.
- **Down** during a movie or episode opens the player controls. Left and Right move the lavender circle between the white icons. Select activates the focused control. Up returns to the video or opens the countdown choices when an episode is ending. Menu opens all playback options.
- **Next Episode** or the remote Next key asks Onibi to find the next episode of a verified series, even while paused. If no eligible episode is available, the current file stays open.
- **Play When Finished** keeps the next episode queued while you use the controls. Back during the countdown cancels autoplay.
- **Left and Right** seek during on-demand playback and change channels during live TV. Down opens the channel list on live TV. Menu opens the live controls.
- **Rewind** jumps to Now Playing from a browsing list, including the guide. Inside the player it keeps its usual function.
- **Play/Pause** resumes the parked video while browsing. In the TV guide it still tunes the selected station. Use the Now Playing bar there to resume instead.
- **Search channels and programmes** searches saved TV data. Refresh the selected Xtream channels and update the programme listings from the search screen if the index is incomplete.

## Current scope and remaining work

New installations enable the supported movie, TV and anime source providers. Live TV uses its own category defaults. The provider migration introduced in 1.0.3 preserves later manual choices. **Settings → Sources and libraries** lists the search providers, lets you enable all again, and can pause the public indexes and anime sites together. Use **Jump to a source** to find a provider by name. Public searches send the title or an identifier and sometimes episode numbers to external sites. Review the list before opening a title. Previously configured manifests, permissions, accounts and library settings stay on this device.

The source includes 45 built-in public index presets and five separate anime site searches. No live provider has been checked in this development pass. Results from the public indexes still need the correct file in TorBox. Servers, personal manifests, local permissions and accounts require setup. Easynews can use a separate membership for direct video. Anime sites may need a browser. Browser viewing cannot update Onibi progress. See [coverage by Kodi module](docs/PROVIDER_COVERAGE.csv) for the remaining gaps.

To check metadata on the Fire Stick, open a trending movie with TMDb configured. Connect Trakt to check a personal **Movies Watchlist** entry. To verify the same title through playback, use a configured provider with a matching source and authorise TorBox if it returns a cached file. The independent **TorBox library** screen can verify playback of an available file in your account.

Live sign-in, playback, catch-up routes and device performance need verification on the target Fire TV Stick. AniList sign-in still uses a user-supplied OAuth token. Fire TV Home replacement is a separate project track.

## References

The [AniBridge licence](app/src/main/assets/licenses/anibridge.txt) covers the bundled [mapping data](https://github.com/anibridge/anibridge-mappings/blob/ab62b67149339573a5b0642a7260051c5ba07e45/mappings.edits.yaml).

[ARVIO](https://github.com/ProdigyV21/ARVIO) informed the source picker, cached guide, playback recovery, progress and home row designs. These features use Onibi’s Kotlin and Media3 code. No ARVIO binaries, artwork or hosted services are included.

[Aura TV](https://github.com/cookedzera/aura-tv) informed the browsing delay, image fallback, low-memory mode and remote navigation tests. Onibi uses its own Kotlin implementation. The [ZXing licence](app/src/main/assets/licenses/zxing-core.txt) is included in the APK.
