# Onibi Test 0.3.0 for Fire TV

Install **Onibi Test** beside the existing **Onibi** app. It has its own settings and accounts. The supplied debug APK uses the same public metadata endpoint as the previous test build. No personal tokens, watchlists, streams or sample cache files are packaged with it.

## Install

Connect ADB to the Fire TV on the same network and accept the prompt on the TV. Run these commands from the folder containing the test APK, replacing FIRE_TV_IP with the Stick’s address.

```powershell
adb connect FIRE_TV_IP:5555
adb install -r Onibi-Test-0.3.0.apk
```

Open **Onibi Test** from Apps. If the TV displays two identical banners, launch the test app directly.

```powershell
adb shell am start -n tv.onibi.app.test/tv.onibi.app.MainActivity
```

## First pass without signing in

| Check | What to try | Expected result |
| --- | --- | --- |
| First launch | Start with the Stick online and leave all accounts disconnected. | TV Shows displays real titles and artwork. Movies has its own trending and popular rows. Anime loads public AniList rows. |
| Posters and focus | Press Down from Details through the action strip. Hold Right past the fourth poster. Move down through shorter rows and back up. | The outline stays visible. The top panel follows the highlighted title after a brief pause. Vertical movement remembers the previous column when possible. |
| Back | Select a poster several places along the row, then press Back. Try this while other rows are loading. | The same title stays selected. If removed, focus moves to a nearby card. |
| TV and search | Open Search in TV Shows. Find Breaking Bad, select Browse episodes and Season 1. Start another search and move to the tabs while it runs. | Seven Season 1 episodes appear. Late search results leave the tabs focused. |
| Retry | Start online, let posters load, then close the app. Reopen it briefly without a network, reconnect and press Refresh. | Saved public rows can appear for up to 24 hours. Without saved rows, the app labels offline samples. Refresh retries the connection. |
| Player | Go to Settings → Play test clip. Wait for playback, pause, seek, resume and press Back. | The panel clears after about three seconds of playing. Pausing shows elapsed and total time. Back returns to Settings. |

**If only samples appear**, open Settings → TMDb metadata → Verify read access. Check the connection and try Refresh. If titles appear but the artwork stays blank, record which section and row failed. The metadata service and image hosts can fail separately.

## Player controls

| Remote button | Action |
| --- | --- |
| Select or Play/Pause | Pause, resume, replay, or retry a temporary failure when offered |
| Left / Right or Rewind / Fast Forward | Seek 10 seconds on seekable video or 2 seconds on the bundled clip. Hold to repeat. Live TV ignores seek commands. |
| Up or Info | Show time to first frame and stall count for this attempt |
| Down or Menu | Choose available audio and subtitle tracks |
| Back | Dismiss the track menu or leave playback |

## Second pass with your own sources

- Configure one compatible stream provider in Settings. Try a known playable movie and one episode through **Choose a source**. Metadata alone does not supply video.
- Check audio and subtitles with a source that includes multiple tracks. Press Home and reopen the player. Confirm that the same session returns to its position and track choices.
- Connect Trakt and verify the watchlist, recommendations and in-progress entries. Compare resume with the stored progress of a known title.
- For live TV, connect Xtream, select a known channel and try a second one from the channel list. Test Back, an unavailable stream and a short interruption. Watch for a blank screen or audio continuing after exit.

For each failure, record the Stick model, Fire OS version, app version, section, remote buttons, visible message and whether it repeats. For playback, include the Info readings if available. Omit private links, account IDs, tokens and provider credentials.

## Building another test APK

Use the [project build setup](../README.md#build-locally-on-windows) including the ignored local debug properties. Configure the public metadata endpoint or add a TMDb read token on the device. Without either, TV and movie discovery cannot run. The side-by-side flag affects only the debug build.

```powershell
.\gradlew.bat -PonibiSideBySide=true :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

Use the same signing key for in-place updates. A locally rebuilt debug APK signed on a different machine may require a fresh install of **Onibi Test**. The original app uses a different package.
