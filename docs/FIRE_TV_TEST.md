# Fire TV test plan

## 0.6.0-dev · Awaiting approval

No build, test, installation or live provider work has been completed for these sources. Start the relevant phase only after approval. Record the exact source revision, package, device, settings and outcome. A prior APK cannot validate this revision.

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
| Down on demand or Menu | Choose available audio and subtitle tracks |
| Back | Dismiss the track menu or leave playback |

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
| Open a live group and choose Now & next. | Up to eight listings load independently. Open My Sports to check this page for favourite teams, F1 and major fights. Repeat with Favourites. |
| Select Sports from Live TV. Check Top 5, an individual league, international games and European competitions. | Back returns to the group picker, then the sport or league list. A Champions League game can appear in My Sports without appearing as a domestic game. |
| Compare UFC and My Sports. | A numbered card can appear in both. An ordinary Fight Night belongs under UFC. Highlights and weigh-ins are excluded when labelled. |
| Watch live and press Down, then move the selection without pressing Select. | Video continues. Select switches within the current 40-channel page. Menu opens tracks. Back closes the list. |
| Open another group before the guide finishes. | Late responses from the prior page leave the new group unchanged. Disconnecting clears the stored guide. |

The guide uses the provider’s short listings. Check separate channels for delayed broadcasts, regional names and coverage gaps. Sports matching uses programme titles and can miss or misidentify events.

## Same-name shows and packs

1. Open the US series of *Ghosts*, then Choose a source. Check that US or 2021 appears in the target. A listing marked UK or 2019 should be hidden. A bare episode number should say **Check edition**.
2. Repeat with the animated *Avatar: The Last Airbender*. The 2024 live-action version should be hidden. A streaming service name alone is insufficient evidence.
3. While a confirmed TorBox magnet episode is playing, press **Menu** and choose **Prefer this pack for season**. Check the next episode. A provider returning the same info hash should be preferred when the file also passes the episode checks. Use **Forget this season pack** in the same menu to remove it.
4. Try a different show with **Require edition evidence for all autoplay** on. Unidentified releases must wait for a manual selection. The episode title may be absent. A stated IMDb ID, release year or episode that conflicts with the target must never become a preferred automatic match.

Onibi checks supplied metadata and file names. It cannot identify the video inside an incorrectly labelled direct link. A saved pack preference cannot make a provider return that pack, and Onibi does not pre-download the next episode.
