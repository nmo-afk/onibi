# Fire TV test plan

## 1.1.3 · Remote, artwork and episode endings

1. Update Playback in place. Confirm 1.1.3, saved favourites, watchlists, playback preferences and account connections.
2. Tap and hold Down from Settings to Search. Tap and hold Up until Check for updates is focused. Confirm the heading and helper text are completely visible. Repeat in display settings, row editors, source lists and signed-in grids. Check Back from the middle of each list and repeat after a guide refresh.
3. Open TV and anime series from Home, search, categories, related titles and personal lists. Expect Information, a visible synopsis and a normal-sized Season 1 button. Test one season, many seasons, long names, larger text, Jump, Resume, My episode and Back.
4. Check The Simpsons under S in both 24/7 views. For duplicate, numbered and regional entries compare the channel ID, actual programme and settled poster. Test first load, a return visit and fast scrolling. Choose an edition via Menu, confirm only the selected feed changes, then restore automatic artwork. Select should still play the original stream.
5. Play watched episode 8 with 9 and 10 watched and 11 new. Expect each successor in order. Try the prompt, the remote Next key and the on-screen button. Confirm existing history stays intact. Verify TV updates Trakt and anime updates only AniList.
6. Check the finale, no successor, a slow lookup, autoplay off, Cancel, the fifth-episode viewing check, a deliberate pause and a backward seek. Check that a natural end returns to the right row unless a handoff or decision is active.
7. Refresh the guide and compare identically scheduled HD and UHD feeds. Check US and UK variants, local feeds, +1 shifts and any manual corrections independently.

## 1.1.2 · TV directories and 24/7 artwork

1. Update Playback over 1.1.1 using Downloader **3067054** or **Settings → Check for updates**. Confirm 1.1.2 under ONIBI. Check saved favourites, connected accounts, audio and subtitle settings.
2. Open TV Shows. With both rows enabled, count 41 Networks and 32 Providers in A–Z order. Check wraparound, open Turner and Amazon, and browse at least two full 7×7 pages. Check Previous page restores the same posters.
3. Search for TNT, FX, Sky Living and HBO Max. Try the combined card and original listing. Switch between those results and title search, then go back. Netflix should be available in Providers and via exact network search.
4. Check that TV Shows and Movies have no Original languages row, including row settings. Movie provider choices and Anime lists should be unchanged.
5. Visit All 24/7 channels and individual folders. Try a series, a film collection, an actor, a numbered movie channel and an ambiguous name. Check for a readable title and artwork even offline. A repeated service badge should never replace a themed cover. Scroll quickly, then open a channel and come back. Check selection, artwork and playback still refer to the same channel.

## 1.1.1 · Weather and 24/7

1. Update 1.1.0 in place through **Settings → Check for updates** or Downloader **3067054**. Check for 1.1.1 beneath ONIBI.
2. Focus every section, including Live TV. Check that the clock, date, weather icon, temperature and attribution fit. Turn Liverpool weather off and on and verify focus stays in the same place. Offline, the app should keep a recent reading and hide stale weather.
3. In **All 24/7 channels** and two subfolders, compare the order, regional remakes and HD/4K variants. Open an entry, change channels and return. Check that the right station opens and Back restores the card.
4. Check provider labels with decorative frame rates, dates, pipes and HD/RAW. Check ambiguous shows, missing images, and fast scrolling away and back. A station without usable art should show one readable title. Existing favourites must be intact.

## 1.1.0 · Installation and remote checks

1. Use Downloader **3067054** to update Playback in place. Check the version under ONIBI, saved accounts and settings. Try **Settings → Check for updates**. On the next release, check **Later**, reopen the manual check and confirm the system installer. Check that playback is uninterrupted.
2. Focus each section without pressing Select. Press Right twice from Live TV to reach the gear, open More and check Search and Settings. Holding Right should stop at Live TV.
3. Move quickly between rows. Check the heading, count, focus outline, stable poster widths and artwork after stopping. No header should obstruct the current row.
4. Highlight Information. Move Right to the title actions, Up to check focus stays out of Season 1, Left back to Information and Down to Related titles. Check artwork and metadata on short and long titles.
5. On a test title, confirm Trakt membership and watched state separately. For anime, check the AniList status selector and verify the episode progress remains intact after switching lists. Cancel removal. Verify short lists have no redundant View all. A long Plan to Watch list should show a stable sample of 20 per load and an alphabetical full list across page boundaries.
6. Check the Live TV landing tiles fit without scrolling. Search and Options belong on that screen. Check that Prime, Peacock and sports folders stay regional while explicitly marked 24/7 folders appear in 24/7.
7. If the app closes unexpectedly, note the screen and last remote action. Check **Settings → Browsing diagnostics** after relaunch. Exit details depend on OS support.

## 1.0.7 RC8 · Next episode timing and size

Install [the latest Playback build](https://github.com/nmo-afk/onibi/releases/latest/download/onibi.apk) over Onibi Playback. In **Settings → Next episode and skipping**, check the timing choice. A previously selected fixed countdown stays selected.

1. Select **95% TV, 90% anime**. Choose episodes with a verified successor and no known credits markers. Check a 24-minute anime episode at 21:36 and a 45-minute TV episode at 42:45.
2. Resume just before and just after the threshold for each episode. Confirm the prompt appears once playback and the next episode are verified. Seek back before the prompt and return. The countdown should track the remaining playback time.
3. Test early and late closing chapters. Both should override the fallback and online timing. Check all four labels and move focus through the smaller prompt. Confirm the standalone skip button stays full size, then check the three-action countdown and the two actions after playback finishes. Skip Outro should appear only during the marked interval. Pause, resume and let playback finish. Confirm autoplay waits for the end. Repeat with Play Now and Cancel Autoplay.
4. Set a 30-second countdown and play a file without markers. Check the override and then return to the default.
5. Press Skip Intro during an opening with a known end on TV and anime. A 01:40 opening should land at 01:39. Try again during the final second. The button should be gone and playback should never rewind.

## 1.0.7 RC4 · Catalogue and source checks

Update the installed variant in place using [Onibi-Playback-1.0.7-RC4.apk](../dist/Onibi-Playback-1.0.7-RC4.apk) or [Onibi-1.0.7-RC4.apk](../dist/Onibi-1.0.7-RC4.apk). Keep app data. Stop if prompted to uninstall.

1. Open the TV network row on a fresh launch. Check Left from the first tile, Right from the last and navigation through several screen widths. Find both ABC and ABC · AU, and separate HBO Max and Max entries. A Trakt result marked “by name” may combine regions until the shared service updates.
2. In TV Shows and Movies, open both HBO Max and HBO Max · GB under Providers. Check three 7 × 7 pages, a title and Back. The network row can have a different count.
3. Check Spanish under Original languages, a recent year, the 2020s, a genre and a rating. Check that Not Rated appears only once. Retry a failed page and confirm that Previous page returns the same posters.
4. Check that EZTV is absent and other saved index settings remain in place. Do not reopen any retired source.
5. Repeat the episode and remote checks below on RC4.

## 1.0.7 RC3 · Retest on Fire TV

Update the installed variant in place with [Onibi-Playback-1.0.7-RC3.apk](../dist/Onibi-Playback-1.0.7-RC3.apk) or [Onibi-1.0.7-RC3.apk](../dist/Onibi-1.0.7-RC3.apk). Keep app data. Stop if prompted to uninstall.

1. Open **TV Shows → Providers → HBO Max**. Turn through at least three pages. Check 49 distinct cards on each full page, open a title, then use Back to return to the same poster. Repeat under Movies. Check the separate HBO Max network query under TV Shows. Licensed titles and original programming can differ.
2. Press Left from the first provider and network, then Right to wrap. Cross several screen widths. Hold Right through a title row, release at the preview boundary, then check that more titles become available. Move Down and check that the new row starts at the beginning.
3. Open a late provider, a network outside the usual names, a genre, rating, decade, year, language, search, anime tag and studio. Check paging where the service has more than 49 matches. For a short list record the exact section, filter, market, page and any message. A retry must keep previous pages.
4. Compare an upcoming TV and anime episode with a known date. Select a released anime episode. Check manual options through Menu. Resume the same file inside a known intro, then after it. Skip Intro should only appear during the opening.
5. Exit a verified anime episode at 94%. Check its watched status, next episode, widgets and AniList after refresh. A prior RC2 resume position needs a fresh playback save or a manual watched action. Check that Trakt stayed unchanged.
6. Check Up Next with and without credits markers. On default settings, expect the marker first, otherwise up to 90 seconds for anime and 30 seconds for regular TV. Confirm the next episode waits for the end unless you press Play Now.

## 1.0.7 RC2 · Device checks

Install the same variant you already use. For Onibi Playback choose [Onibi-Playback-1.0.7-RC2.apk](../dist/Onibi-Playback-1.0.7-RC2.apk). For the original Onibi choose [Onibi-1.0.7-RC2.apk](../dist/Onibi-1.0.7-RC2.apk). Keep app data and check that connected accounts, favorites and personal settings remain available. Stop if Android requests an uninstall.

1. **Check anime isolation first.** In Pending Trakt changes, open Review anime in recent Trakt history. It checks 100 plays and does not delete anything. Note any previous matches. Leave old queued anime changes alone.
2. **Start an anime episode you intend to watch.** Try *You and I Are Polar Opposites*. Check thumbnails and descriptions. Confirm English speech on a source without a dub label, then return to Currently Watching after at least 15 seconds. Check the same title directly on AniList and check that Trakt received no new play.
3. **Finish an episode.** Check Skip Intro and Up Next against the real credits. If timings are missing, expect the fallback countdown. Let playback finish, verify the exact new count on AniList, then reopen Onibi to check for duplicate advances. A change made directly in AniList should be reflected after a refresh. Confirm that an anime film also stays out of Trakt.
4. **Play a show and a movie.** Compare a verified TorBox hit with a movie absent from the library. Check the artwork, loading status, automatic discovery, direct handoff, manual picker and no-source message. Check for CAM, TS and telesync tags. Avoid repeated attempts on a rate limit. Confirm regular progress and history on Trakt.
5. **Use the remote.** During playback press Select, Play/Pause, the on-screen Pause button, and Stop. Use Menu or a long press on a suitable card, season and episode. Check the first watched action, badges and personal rows. To protect real history, cancel any unwatched confirmation unless you actually want to remove those plays.
6. **Check subtitles.** Compare preferred embedded English with a video missing that track. To try automatic downloads, connect OpenSubtitles.com in Audio and subtitles using your own API key and login. Confirm the result suits the edition, follows seeks and stops when switched off. Check size, contrast and saved language order.
7. **Browse a few lists.** Try ABC, TV Horror and Recommended, plus a provider, studio, genre and search in each applicable section. Turn through more than 49 results where available. Check Back, row looping, vertical reset, the 7 × 7 grid and the idle artwork zoom.
8. **Check live coverage.** Open Guide coverage by group in Live TV. Compare a working and a sparse group after refresh. Check a US, UK, Colombian and unprefixed group, Favourites and one manually mapped channel. The logo figure counts available links. Compare with the images actually shown. For remaining gaps record the group, channel display name, time, and whether the channel has a guide ID. Leave credentials and playlist URLs out of screenshots.

## 1.0.7-RC1 · Step 12 integration review

- Open Favourites on a large playlist. Check the order, a disabled group and a channel that was renamed by the provider.
- Return from the player after browsing a long guide. Confirm the saved channel and player shortcut remain accessible.
- Use the subsequent tracking fix before testing signed-in anime playback.

## 1.0.7 Step 11.1 · Live TV and catalogue fixes

These checks require a Fire TV and the relevant accounts.

1. Open a long Live TV group. Press Menu for the channel list, move to the second page and scroll down. Confirm the heading and controls stay visible. Press Left, then Down. Check the original row regains focus. Repeat on the group list and with Now Playing visible.
2. Let the first refresh finish. Open several US and UK groups and LA Colombia. Check current and next programmes against the provider and confirm logos appear in both the channel list and the guide. Verify a manual guide correction survives a refresh. Reopen with the network disconnected and check the saved guide.
3. Browse movie and TV genres, networks including ABC, providers, years, decades, languages and content ratings. Try a studio from a matched title. Test anime genres, studios, seasons, years and decades. Open broad searches and account lists. For lists with enough results, verify 49 distinct cards, another page, Back from details and return to the original page.
4. Select Spotlight in TV Shows, Movies and Anime. Verify that Left and Right still rotate the artwork and synopsis. Move down and confirm the selected shelf is visible.

## 1.0.7 Step 11 · Trending screensaver

1. Install the matching variant over Step 8. Open **Settings → Screensaver → Preview now**. Watch at least two movies and two shows. Check image sharpness, title and synopsis matching, safe margins, reading time and the transition between scenes.
2. Press Select to leave the preview. Set the delay to one minute. On a second page of posters move focus just before the minute expires and confirm the timer restarts. When the screensaver appears, hold Select and release. Check the same poster remains selected. A second press should open it.
3. Repeat with Back in a guide group. Confirm it wakes the page without leaving the guide. Try a parked Now Playing session and return to the same playback position.
4. Leave playing and paused video, Live TV playback, a sign-in prompt and an account form idle for longer than the delay. Check the Onibi overlay never covers them. Verify the Fire OS sleep policy still works.
5. Check any cached images with the connection unavailable. If no slides are available the original screen should remain usable. Set the timer to Off and verify Preview now still works. Restore the preferred delay.

## 1.0.7 Step 8 · Catalogue pages and guides

1. Install the matching Step 8 package over Step 7. Confirm saved accounts and category selections survive.
2. On TV Shows, Movies and Anime, focus Spotlight. Press Left and Right and open the highlighted title. Check the default provider order, logos and progress icons. A custom row order should stay intact.
3. Try ABC, Action, a streaming provider, an anime genre and a common title in Search. Check the source label, posters and seven columns. For long lists, go past 49 titles. Open a poster partway down page two, read Full information, press Back and check the same poster stays focused. Try Previous page and the final partial page.
4. Pause during an ordinary episode and during Up Next. Confirm Play receives focus, the prompt stays hidden while paused and the controls disappear on resume. Check an English track and the next episode with your own source.
5. Refresh the channel list and XMLTV once. Select UK, US, LA Colombia and an unprefixed group, then Favourites. Check local time, logos and current programmes. Try Menu on a category for the list. Search by number, spaced or joined name and programme. Visit a future programme in the guide and return to the result.
6. Repeat a group offline to check cached listings and previously fetched logos. Record the channel, group and missing artwork or listing where the provider data is incomplete. Omit account details and playlist URLs.

## 1.0.7 Step 7 · Live TV and Now Playing

1. Upgrade the same variant from Step 10.2. Start a channel, press Back, scroll several pages and press Rewind. Confirm the Now Playing button receives focus without retuning. Press Down to return to the same channel, then Rewind and Select to watch. Repeat from a guide row, a season list, Movies and Anime. Verify Rewind still seeks in the player.
2. Open each configured live connection. Confirm the default groups include US, UK, LA Colombia, 4K, 8K Sports and CS Christmas when supplied. Check that Asia groups and IPTV on-demand options are absent. Use Manage categories to turn a default group off and another region on. Check search, Save and refresh, reset, cancellation and retention after reopening.
3. Add favourites from the channel list, search and the guide with Menu. Open Favourites, check the schedule, then disable a parent group. Confirm only the starred channel remains accessible in Favourites. Remove the last favourite and check the empty list.
4. Refresh the full provider lineup and XMLTV. Confirm the correct local time, channel logos and search results. Interrupt a refresh and try offline browsing after reopening. Verify daily refresh after standby, the return-to-app check and the manual option with automatic updates turned off.
5. Check that configured TorBox playback, pack selection, next episode and account limits still work independently of the guide.

## 1.0.7 Step 10.2 · Live TV

1. Upgrade with a configured playlist. Check that Live TV is followed by Search, and that team and league shortcuts are gone from Home, Settings, the library, Xtream and M3U.
2. Try Xtream alone, M3U alone and both together. Check the connection picker, saved guide, group search, Favourites, Now & next and return from a channel.
3. Open a provider group named Sports and search for one of its channels and a listed programme. Confirm that provider names, groups, channel numbers and saved favourites are unchanged.

## 1.0.7 Step 10.1 · Player and remote

See the [offline test results and signed packages](BUILD_1.0.7-step10.1.md). These checks still need physical hardware or a live service.

1. Upgrade the matching package. Open the offline clip in Settings. Check Down, Left, Right, Select and Back. Watch the lavender highlight move and check the elapsed time, subtitles and controls against the edges of your screen.
2. Play a verified mid-season TV episode. Try Next Episode before the credits, including while paused. Check that Stop or Back during a lookup prevents a delayed switch. Check a finale without an available successor.
3. Leave the controls open during credits. Check the visible countdown and the Up shortcut. Confirm Play When Finished, reopen the controls and let the file finish. Check for one correct next episode. Repeat with Cancel Autoplay and Stop. Check the five-episode confirmation.
4. Repeat with a verified AniList mapping and with manual source selection. Confirm the correct episode and audio track, the absence of early stream requests and the normal picker when required.
5. Check D-pad focus on return from the player. Move between seasons and verify the current episode stays selected when artwork loads.

## 1.0.7 Step 10 · Pending device and service checks

1. After approval, run the offline Step10Test cases and existing provider, episode, playback, progress and TorBox regression suites. Upgrade Step 9 Playback in place and check saved data and provider settings.
2. Open a TV show with several seasons, missing art and a partial Trakt watch history. Check current position, an unwatched gap, specials, upcoming episodes, and a transition across seasons. Switch seasons before art arrives. Check Back, Menu, Jump, My episode and a return from Now Playing. Verify spoiler hiding at each row size.
3. Open a long AniList entry. Check explicit numbering, invalid thumbnail fallback, progress and manual confirmation.
4. Compare a verified pack, a matching TorBox file, Torrentio and Comet. Try a saved provider preference and a new manual reordering. Try 720p, unknown, 1080p and 2160p with the default floor, a lower ceiling and the manual override. Check that an override never enables low-quality autoplay. Confirm direct library playback and cooldown behavior are unchanged.
5. Try a slow provider and a fast provider together at the 5- and 12-second limits. Check retained results, skipped providers, a manual retry, cancellation and the separate TorBox stage. Check that browsing episodes issues no playback requests.
6. Try media with French or Russian selected by default, English in a later group, a commentary track, a missing language tag, and no English audio. Check manual change, Automatic, a saved alternate language, the player default opt-out, channel changes and the stricter anime dub check.

## 1.0.7 Step 9 · Pending approval

1. Upgrade with a saved Anime Lists start screen, hidden rows and custom Trakt lists. Check the merged tab, order, labels, focus and restoration.
2. Compare TV and movie Watch later, Continue watching and History against the unfiltered Menu view. Check Shortcuts while offline. Try the direct TorBox entry, Files and TV apps.
3. Check horizontal scrolling beyond card 40, category art, D-pad focus with Now Playing, delayed artwork and a compact display. Compare local and mapped anime progress with two different account pairs.
4. Open Search and Live TV with zero, one and two live services configured.

## 1.0.7 Step 6 · Pending approval

The APKs are signed. These checks have not been run.

1. Run the offline continuation and player suites after approval. Use short seekable episode fixtures with named chapters, no markers, a post-credits scene, malformed chapters and conflicting online times. Confirm a movie, live channel, unverified file or offline diagnostic clip never starts an episode search.
2. With a verified episode, check the countdown at the outro and the 30-second fallback without chapters. Pause, buffer, change speed, seek back and jump to the last frame. Confirm the prompt follows the picture and that jumping to the end without a prior offer waits for input. Check the D-pad, Back, Menu, Stop and Now Playing.
3. Try each choice, manual source mode and autoplay disabled. Confirm the fifth episode waits for a response, the sixth starts a new count and changing or disabling the interval works. Check cancellation persists through Now Playing. Play several episodes and press Back to check picker history and episode focus.
4. Check a verified season finale and premiere, partial season data, gaps, unaired or watched successors, a different edition with the same name and an account change. Check both native and mapped AniList episodes, a split cour, a finale and an unconfirmed dub. Confirm that manual review is available where required and no unverified successor autoplays.
5. In a controlled fixture, count requests and player lifetimes. Before Play Now or end of playback there should be no stream preload, provider search, new TorBox link request or second player for the next episode. Check the existing cooldown, verified pack preference and single transition on repeated end events. Simulate failures offline.
6. Check that community timestamps default to off. With mock responses, check the public identifiers, runtime, mismatched cuts, missing markers and 429 cooldown. Confirm skipping stops at a known post-credits scene. Any live service, account or device checks require separate approval.

## 1.0.7 Step 5 · Pending approval

The packages have been assembled and signed. The following checks are deferred.

1. Start the offline clip and press Back after the picture appears. Move up to Now Playing and resume. Repeat from another screen. Stop from both the bar and player. Check that the bar disappears without leaving a gap or losing focus.
2. Open an episode past the first 40 and select a source. Press Back after playback starts. Confirm that the episode is focused, including on a long AniList list. Check Select, Left, Right, Down, Menu, Up, speed, audio and subtitles. Confirm manual source changes retain the playhead and still respect edition checks.
3. In a controlled fixture, compare player identity and the number of source resolutions before and after Back. Confirm no new TorBox link, search, automatic fallback or video preparation on resume. Simulate a late 429 while paused. Check that Stop, changing accounts, critical memory pressure and process loss invalidate the shortcut. Never provoke a live rate limit.
4. With separate owner approval, compare the TV widgets and Browse Trakt with an account containing more than 40 series. Include a show with no pause, two paused episodes of one series, an already finished episode, a future air date and a title missing an IMDb ID. Scroll across cards 40 and 41 in both directions. Verify partial refresh and Retry-After handling using offline fixtures.
5. Change live channels before pressing Back. Verify the provider connection closes. Return to the last selected channel at the live edge and check that the previous channel shortcut still works. Verify timeline navigation and normal Play/Pause tuning.

## 1.0.6 · Owner's Fire Stick checks

These are suggested checks for the owner. No device, live service or automated results have been recorded for 1.0.6.

1. Install Onibi Playback. Leave the original app installed. If upgrading the 1.0.5-dev Playback package, confirm that logins and saved settings remain available. A fresh installation needs its own connections.
2. Play the offline clip from Settings. Move along a long home row, choose Jump to row and return from a detail page. Check genre artwork, episode thumbnails and the high detail backdrop option in Light mode.
3. Try one known working direct TorBox file. Check a movie, an episode and a known anime match. If a file fails, photograph the Playback details dialog. Keep account and pairing screens out of photos. Respect any provider pause.
4. Open Live TV. For Xtream, save selected channels and update programme listings from search. For M3U, import the playlist and supply XMLTV if available. Search by channel number, team and programme. Try the three-day window, group guide, favourites and replay when offered.
5. Open a channel, use Left and Right, and try Down near the 40th entry in a large list. Check Last channel, the current programme label and the next listing. Confirm that Back returns to the intended group and on-demand playback still seeks.

Older checklists below describe the scope at the time of each build.

## 1.0.4-dev · Proposed only

Leave these steps pending until the owner explicitly approves the relevant checks. The offline examples in ProviderContinuationTest.kt use synthetic data.

1. Include the previous playback, provider and account isolation cases. Check that a restored installation starts with all applicable source switches on, later exclusions persist and Pause public indexes and anime sites leaves configured services alone.
2. Check Easynews with synthetic records for a wrong year, wrong episode, multipart file, invalid farm, untrusted host and stale account. Check a local simulated range response, ignored seek, 429 and redirect. A redirect must drop member authorization. Check Jellyfin still rejects redirects. No logs or diagnostics may contain login data.
3. For mapped anime, check IMDb priority, resource-specific prefixes, Kitsu and MyAnimeList IDs, absent or ambiguous mappings, changed account and corrections. Verify ID refresh cancellation, malformed data and removal preserve existing episode mappings. Verify exactly one stream request per manifest.
4. Check exact series, season, film and episode choices, conflicting external IDs, language labels, specials, changed page format, no browser, blocked links and Back during inspection. Confirm a website launch never marks a title watched. Confirm an explicit same-site progressive video uses the normal player with the quality limit.
5. Check public release choices, held-back inspection and confirmation. Include a single file and a pack, private metadata, oversized or truncated input, duplicate keys, wrong file, wrong size and two matching files. Reject ambiguous metadata. No TorBox call is allowed at inspection time. Recheck the original TorBox path, request lock, persisted pause and episode-only autoplay.
6. Separate account or device work needs explicit approval. Use authorized content and start with broad searches paused. Check one provider at a time. Log only provider name, result state and timing. Monitor Fire Stick memory on the optional ID update and large searches.

## 1.0.3-dev · Proposed only

Wait for explicit approval. No live service, device, Gradle, lint or test execution has been authorized.

1. Start with offline fixtures including IndexCoverageTest. The existing empty-setup resume case explicitly pauses the public presets. Keep the test device offline for this phase.
2. Cover a fresh install and an upgrade with disabled providers, disabled categories and explicit playback options. Check Enable all, Pause built-in public indexes, reordering, later individual disables and the separate cloud lookup switch across restarts.
3. Exercise each response format with fixtures. Check rejected host changes, 429, authentication errors, XML declarations, invalid identifiers, nested scripts, truncated pages, unrelated titles, duplicate hashes and file indexes. Confirm no index credential reaches another host or the media player.
4. Simulate a saturated search. Keep three concurrent workers, the shared deadline and the difference between an expired active request and one that never started. Request remaining indexes only. Cancel on Back. Confirm manual TorBox access can interrupt a search and never automatically repeats a cloud call.
5. Verify paired anime names and SeaDex against correct and wrong AniList IDs, missing files, duplicate episode files, wrong seasons and ambiguous packs. Compare direct TorBox playback to the previous release before testing new account paths.
6. With separate live approval use only authorized sources, one at a time. Start with the public presets paused, then check status, provider compatibility and file resolution. Check account changes, expired links, AllDebrid delayed links and saved session removal. Avoid stress and forced rate limits.

7. Using offline HTML fixtures, verify that no detail page is fetched as part of discovery. Select one row and reject a different host, changed episode, conflicting hashes, quality above the cap, redirect, script-only magnet or canceled response. Confirm a separate user choice is required for TorBox. Check that Offcloud ignores pending and folder entries, and that an invalid server name cannot supply a video URL.

## 1.0.2-dev · Proposed only

Keep all execution paused until the owner approves. Include the prior regression plan below. No live stress or deliberate throttling.

1. After approval use the offline SourceContinuationTest examples alongside ProviderAndMappingTest, TorBoxRequestsTest, ReleaseRulesTest, EditionTest and the full existing suite. Include lint and the approved build. Review any failures before installation.
2. With fixtures, check the search and file-link paths for torrent, Usenet and web downloads, including overlapping IDs, missing fields, denied access, blocked accounts, stale links, queued cancellations and account changes. Confirm a 429 with Retry-After persists across restarts. Confirm no time-based retry, no extra download-list calls, no link during search and no next-episode preload.
3. Check manifest migration and refresh, per-category exclusions, priority after empty and slow results, cancellation, unsupported headers and direct URLs with contradictory names. Check repeated episode IDs, saved choices after server change, both supported Jellyfin episode orders and no TVDB lookup without a mapping.
4. Verify permission revocation, renamed documents, cancellation mid-scan, unavailable system picker, large folders, process restart and M3U group changes. A stale revision must refuse the old selection. Check the live channel, guide and replay paths independently.
5. Use a test profile to verify progress 538 → AniList 539. Check absolute files, season boundaries, specials, release dates, missing metadata, cour restarts and range removal. Confirm a user can go from the end of playback to the next mapping with no automatic write. Check local gaps, rewatch, completed titles, account switch and index replacement.
6. With separate device and account approval, verify package and signing continuity before installation. Compare direct TorBox playback to the working baseline, then test seeking, subtitles, audio, resume, Back and home/reopen during failures and buffering. Verify one automatic attempt for a checked episode and manual movie selection. Include an ambiguous Ghosts or Avatar release and a film with no available files.

## 1.0.1-dev · Proposed checks only

Do not build, run tests or use a Fire Stick before explicit approval. The sections below this one describe older versions. Use the following expectations for this revision.

1. Use JDK 17, Android SDK 35 and Build Tools 35.0.0. After approval compile, run the new ProviderAndMappingTest fixtures, then the existing suites and lint. Cover provider cancellation and timeouts, account swaps, stale mappings and 429 with offline fixtures. Never manufacture live rate limits.
2. Confirm the package, version code and signing certificate of both the candidate and installed app before installation. Stop for a mismatch. Preserve sign-ins, custom rows, audio preferences, explicit autoplay choices and the previous guide database. Check the v2 to v3 stations table migration before and after refreshing listings.
3. With authorised media, verify one checked TV attempt, manual movie selection, and manual choice for ambiguous editions. Check Ghosts, both Avatar adaptations, cached files, conflicting years, direct TorBox playback, 429 persistence, Back, resume, tracks and first frame. Disable automatic fallback for the initial pass. Exercise enabled fallback separately with direct fixtures.
4. Compare a mapped long-running episode, cour boundary, special, film and missing mapping against the source. Check correction, undo, offline index retention, unavailable metadata, unaired limits and a confirmed AniList update. Verify that different TV orders do not send the wrong Trakt progress.
5. Open each home tab, browse seasons and check focus on return. Confirm channel, group and programme search without online title queries. Verify missing guide states, optional images, reminders, catch-up and memory use on the target device.
6. Record build identity, results, exact failures and deferred checks. Keep Kodi installed until the agreed workflows work end to end.

## 1.0.0 · Historical plan

The owner reported playback on a 1.0.0 installation. Its exact package and signing provenance remain unconfirmed. Start the relevant phase only after approval. Record the exact source revision, package, device, settings and outcome. A prior APK cannot validate this revision.

| Phase | Proposed work | Expected result |
| --- | --- | --- |
| Offline | Compile the source, run the local suite and lint, including ReleaseRulesTest and ReleaseStateTest. | Compiler and test results are recorded before device work. All fixtures use synthetic IDs. |
| Offline | Use fixtures for 429 and connection failures. Cancel searches and leave the picker during a delayed response. | No warm-up, retry loop or late playback. A known TorBox cooldown survives relaunch. Never trigger throttling against a live service. |
| Remote | Check the sample clip, Home, Back, held Select, changing rows, Search all, original layout reset and language defaults. | Focus stays on the selected item, and one key press produces one action. |
| Identity | Compare Ghosts US and UK, the two Avatar series and episode 13 mapped to Part 2 episode 1. | Incorrect editions and episode numbers are excluded. Removing the mapping invalidates its playback request. |
| Progress | Pause offline, reopen, compare a newer remote checkpoint, complete an episode, then reconnect a different account. | One eligible episode per series. No advance into an unreleased episode. Pending changes remain account-specific. |
| Guide | Use a controlled guide across a clock change. Interrupt import, relabel a channel, shift time and try a replay inside and outside its archive. | The previous import survives. Only the displayed time shifts. The archive receives the original instant. |
| Player | Compare a cold and warm start, pause, seek, switch source and review Info. Try one primary live feed and an explicitly selected alternate. | Only the selected stream is opened. Channel navigation keeps one player. Compare first picture, stalls, dropped frames and sound. |
| Accounts | With separate approval for live calls, verify sign-in, guide coverage and one authorised cached selection. | Record request counts and errors without recording secrets, playback links or account details. Stop at the first refusal. |
| Upgrade | Check clean installation and upgrade from the ordinary 0.5.1 package. | Settings and account data stay intact. The installed app reports 1.0.0. |
| Library | Press Menu from Home. Pin a movie and series, search offline and return to a long episode list. | Correct editions open, focus returns and pins stay separate from Trakt watchlists. |
| Playlists | Import two synthetic M3U groups, match XMLTV, change channels, refresh, import bad data and remove. | Only the target provider is used. Invalid input preserves saved channels. Both providers stay isolated. |
| Files | Check picker availability, grant a folder, resume a video, add SRT and WebVTT, change speed and revoke access. | The optional device browser requests permission only on selection. Missing pickers or revoked access do not crash the app. |
| Anime | Use a mock list entry and exercise mapping changes, completed status and a newer remote episode. | Only a confirmed forward change to an existing list entry is submitted. |

## Historical instructions for the 0.5.1 build

The remainder describes the previous build. Its APK and expected results apply to 0.5.1 only.

For a first install, use **Onibi-0.5.1.apk**. This debug build opens as **Onibi** and uses the standard package `tv.onibi.app`. The public metadata endpoint is configured. No account sign-in is needed to check the catalogue and artwork. Personal playback sources are configured separately in Settings.

This APK updates the standard Onibi 0.4.0 build signed with the same key. **Onibi Test** is a separate app. Its accounts and preferences stay in that installation.

## Install

Connect ADB to the Fire TV on the same network and accept the prompt on the TV. Run these commands from the folder containing the test APK, replacing FIRE_TV_IP with the Stick’s address.

```powershell
adb connect FIRE_TV_IP:5555
adb install -r Onibi-0.5.1.apk
```

Open **Onibi** from Apps or launch it directly with ADB.

```powershell
adb shell am start -n tv.onibi.app/.MainActivity
```

## First pass without signing in

| Check | What to try | Expected result |
| --- | --- | --- |
| First launch | Start with the Stick online and leave all accounts disconnected. | TV Shows displays real titles and artwork. Movies has its own trending and popular rows. Anime loads public AniList rows. |
| Posters and focus | Press Down from Details through the action strip. Hold Right past the fourth poster. Move down through shorter rows and back up. | The selected poster stays in the second position through the middle of a row. The title and counter change at once. Art follows when you stop. Vertical movement remembers the previous column when possible. |
| Back | Select a poster several places along the row, then press Back. Try this while other rows are loading. | The same title stays selected. If removed, focus moves to a nearby card. |
| TV and search | Open Search in TV Shows. Find Breaking Bad, select Browse episodes and Season 1. Start another search and move to the tabs while it runs. | Seven Season 1 episodes appear. Late search results leave the tabs focused. |
| Retry | Start online, let posters load, then close the app. Reopen it briefly without a network, reconnect and press Refresh. | Saved public rows can appear for up to 24 hours. Without saved rows, the app labels offline samples. Refresh retries the connection. |
| Player | Go to Settings → Play test clip. Wait for playback, pause, seek, resume and press Back. | The panel clears after about three seconds of playing. Pausing shows elapsed and total time. Back returns to Settings. |

**If only samples appear**, open Settings → TMDb metadata → Verify read access. Check the connection and try Refresh. If titles appear but the artwork stays blank, record which section and row failed. The metadata service and image hosts can fail separately.

## Artwork and navigation checks

1. Start in **TV Shows** with all accounts disconnected. Move across at least eight titles, pause, and move back two places. Compare the outlined card to the name, position and backdrop in Spotlight. No image from an earlier selection should appear over the final choice.
2. Move right, immediately press Select and then Back. Check the same title and its artwork return. Repeat after switching to Movies. Open a few details screens. Titles with a suitable logo show it above the summary. Other titles use text.
3. Try **Settings → Browsing diagnostics**. The catalogue line describes the last completed refresh. The image counters show successful displays, substitutes and failures. For a missing scene, expect the poster on a softly coloured background when a poster is available.
4. Compare the same row in **Light** and **Full**. Select the mode button to cycle through the options. Light skips the slide and background prefetch. Full can prepare two nearby images once visible work has finished. Neither setting changes stream resolution. Return the setting to **Auto** after the comparison.
5. If movement feels uneven, reset the counters, browse the same row again and record the frame count and time shown under **Remote navigation**. The last 120 frames during arrow presses and the following half second are eligible. These timings describe the interface. Video playback has separate readings in the player.
6. If connecting Trakt or TorBox, scan the activation QR code when available, confirm the provider address and enter the displayed code. The on-screen link also works manually. Keep pairing codes out of screenshots.

## Player controls

| Remote button | Action |
| --- | --- |
| Select or Play/Pause | Pause, resume, replay, or retry a temporary failure when offered |
| Left / Right or Rewind / Fast Forward | Seek 10 seconds on seekable video or 2 seconds on the bundled clip. Hold to repeat. Live TV ignores seek commands. |
| Up or Info | Show time to first frame and stall count for this attempt |
| Down on demand | Show transport, audio, subtitle, speed and other controls. Up returns to video. |
| Menu | Open all options on demand or show the control strip on live TV. |
| Back | Dismiss a dialog, cancel startup or return to browsing with working on-demand playback paused. |
| Stop | End playback and clear the current shortcut. |

## Second pass with your own sources

- Configure one compatible stream provider in Settings. Try a known playable movie and one episode through **Choose a source**. Metadata alone does not supply video.
- Check audio and subtitles with a source that includes multiple tracks. Press Home and reopen the player. Confirm that the same session returns to its position and track choices.
- Connect Trakt and verify the watchlist, recommendations and in-progress entries. Compare resume with the stored progress of a known title.
- For live TV, connect Xtream, select a known channel and try a second one from the channel list. Test Back, an unavailable stream and a short interruption. Watch for a blank screen or audio continuing after exit.

For each failure, record the Stick model, Fire OS version, app version, section, remote buttons, visible message and whether it repeats. For playback, include the Info readings if available. Omit private links, account IDs, tokens and provider credentials.

## Building another test APK

Use the [project build setup](../README.md#build-locally-on-windows) including the ignored local debug properties. Configure the public metadata endpoint or add a TMDb read token on the device. Without either, TV and movie discovery cannot run.

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

Use the same signing key for in-place updates. To keep two installations on a development device, the optional Gradle property `-PonibiSideBySide=true` builds **Onibi Test** with separate settings. Skip this property for the standard installation.

## 0.5.1 playback and guide checks

Use **Onibi-Test-0.5.1.apk** to keep an existing installation separate. The test app starts with its own settings.

| Check | Expected result |
| --- | --- |
| Open playback settings before changing any preferences. | Both autoplay switches, fallback and fastest provider start off. |
| Run the TorBoxRequestsTest suite with simulated HTTP 429 responses. | A second screen and a new client respect the cooldown. The player offers no immediate retry and does not switch sources. |
| Enable a slow provider and a faster one. Open Choose a source. | Results arrive in batches. Focus stays on the highlighted stream. Selecting a file bypasses automatic fallback. |
| Enable autoplay and fallback with an unsupported first stream and a playable alternative. | A permanent error before video starts advances to a distinct source. Back cancels. A temporary network problem offers retry. |
| Try the same title with fallback disabled. | Only the chosen source is attempted. The Info panel measures time from the search or manual pick until the first frame. |
| Play a title for at least ten continuous seconds, then leave halfway through. | Reopen it without Trakt progress and check the resume prompt. An identical saved source is favoured within its provider. |
| Open a series pack in Check TorBox library. | Confirm the correct episode manually. Samples and files above the selected resolution are filtered when their names identify them. |
| Finish an episode and reopen the season. | At 95% the episode displays a tick. The next numbered episode is suggested when present in that season. |
| Watch a title with genre data and return to discovery. | The personalised label appears when three or more other candidates match. Clear device history from Settings and refresh to restore generic lists. |
| Open a live group and choose Now & next. | Up to eight listings load independently. Repeat with Favourites. |
| Search for a programme on two channels. | Both matching feeds are accessible. A separate start time has its own result. |
| Select a future listing in the guide or search. | Toggle its reminder on and off, then check the choice after reopening the guide. |
| Watch live and press Down, then move the selection without pressing Select. | Video continues. Select switches within the current 40-channel page. Menu opens the live controls. Back closes the list. |
| Open another group before the guide finishes. | Late responses from the prior page leave the new group unchanged. Disconnecting clears the stored guide. |

The guide uses the provider’s short listings. Check separate channels for delayed broadcasts, regional names and coverage gaps.

## Same-name shows and packs

1. Open the US series of *Ghosts*, then Choose a source. Check that US or 2021 appears in the target. A listing marked UK or 2019 should be hidden. A bare episode number should say **Check edition**.
2. Repeat with the animated *Avatar: The Last Airbender*. The 2024 live-action version should be hidden. A streaming service name alone is insufficient evidence.
3. While a confirmed TorBox magnet episode is playing, press **Menu** and choose **Prefer this pack for season**. Check the next episode. A provider returning the same info hash should be preferred when the file also passes the episode checks. Use **Forget this season pack** in the same menu to remove it.
4. Try a different show with **Require edition evidence for all autoplay** on. Unidentified releases must wait for a manual selection. The episode title may be absent. A stated IMDb ID, release year or episode that conflicts with the target must never become a preferred automatic match.

Onibi checks supplied metadata and file names. It cannot identify the video inside an incorrectly labelled direct link. A saved pack preference cannot make a provider return that pack, and Onibi does not pre-download the next episode.
