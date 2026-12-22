# Onibi 1.0.7 · Step 6

Built on 22 December 2026. Both packages use version code `10012` and version name `1.0.7-step06`. The application IDs and signing certificate match [Step 5](BUILD_1.0.7-step05.md). Install the variant already on the Fire Stick.

| Installed app | APK | Application ID |
| --- | --- | --- |
| Onibi Playback | [Onibi-Playback-1.0.7-step06.apk](../dist/Onibi-Playback-1.0.7-step06.apk) | `tv.onibi.app.playback` |
| Onibi | [Onibi-1.0.7-step06.apk](../dist/Onibi-1.0.7-step06.apk) | `tv.onibi.app` |

## When the credits start

With a confirmed next TV or AniList episode, the prompt appears at a recognized outro. Otherwise it opens with 30 seconds remaining, capped at the last third for very short videos. The countdown follows playback position and speed. Pausing and buffering pause the countdown.

| Choice | Effect |
| --- | --- |
| Play Now | Close this video and start source selection for the next episode immediately. The usual watched threshold still applies to the episode you leave. |
| Play When Finished | Keep playing through the credits, then continue at the end. This also answers the viewing check. |
| Cancel Autoplay | Stay on the current video. Use Menu to re-enable the prompt for this episode. |

Use Left or Right and Select. Back dismisses the prompt and cancels automatic continuation. Back again follows the existing Now Playing behavior. The paused player keeps the current decision and episode count.

With autoplay enabled, leaving the prompt alone normally continues at the end. Manual source selection, a disabled automatic default or an offer arriving too late for a choice waits for input. After five consecutive episodes the player asks **Still watching?** and waits. Choosing to continue starts a new count. Change the default, fallback countdown, viewing interval and skip controls under **Settings → Next episode and skipping**.

## Which episode can play

- TV requires the adjacent released episode of the same edition. A season change needs a confirmed finale, the next numbered season and its released first episode. A gap in a partial list cannot prove a finale.
- Anime follows the same AniList entry and the next released episode number. Mapped and direct AniList routes retain their existing source and audio checks.
- Missing or inconclusive metadata can leave the prompt unavailable. The player avoids jumping over a watched episode or guessing the next series. Movies, live TV and unverified files do not use this flow.
- Only metadata is needed before the handoff. Onibi releases the selected video before looking for the next source. It keeps the normal season pack preference, TorBox priority and account cooldown. It does not preload the successor or request a speculative playback link. A confirmed episode can still lack a suitable source.

## Skip controls and privacy

Skip Intro and Skip Outro require a seekable episode and a usable time range. Select performs the skip. The player checks named chapters in up to the first MiB already delivered for a progressive MKV or MP4. Chapters late in the file, unnamed or unsupported chapters and segmented streams may have no local markers. Without timestamps the player offers no guessed skip.

**Look up community timestamps** is off by default. If enabled, [IntroDB](https://api.introdb.app/reference/get-segments/) receives the IMDb ID, season and episode for TV. [AniSkip](https://github.com/aniskip/aniskip-api) receives the MyAnimeList ID, episode number and runtime for anime when available. Onibi sends neither stream links nor account tokens to these services. Local markers take priority. Community timestamps can differ by cut. A known post-credits boundary limits the outro skip.

## Package integrity

| Item | SHA-256 |
| --- | --- |
| Playback APK | `dd42c0690133f9e4c897f9bd5eec8404caf3f37b77bcad0e8eb8197405321fac` |
| Standard APK | `7ec99fed839438273c7c60203e9eacb9a8569beb8fdd13a595d2fc84953aced6` |
| Signing certificate | `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940` |

Both variants assembled offline. Package metadata and signatures were checked. Automated tests, lint, live provider checks and Fire Stick validation remain [pending approval](FIRE_TV_TEST.md). [Step 7](ROADMAP.md) covers large channel and program guide imports, local storage and logo caching.
