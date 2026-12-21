# Onibi 1.0.7 · Step 2

Built on 21 December 2026. This is the second development checkpoint in the [13-step plan](ROADMAP.md). The [Step 1 TorBox picker](BUILD_1.0.7-step01.md) remains in place.

## Packages

Use the same variant as the installed app. Version name `1.0.7-step02`, Android version code `10008`. Both packages retain the application IDs and signing certificate used for Step 1 and 1.0.6. Playback keeps its own settings and can coexist with the original Onibi 1.0.0.

| Installed app | Update | Application ID |
| --- | --- | --- |
| Onibi Playback | [Onibi-Playback-1.0.7-step02.apk](../dist/Onibi-Playback-1.0.7-step02.apk) | `tv.onibi.app.playback` |
| Onibi | [Onibi-1.0.7-step02.apk](../dist/Onibi-1.0.7-step02.apk) | `tv.onibi.app` |

## What changed

- **Season packs** are remembered after ten seconds of advancing playback on a verified episode. TorBox needs two distinct episodes from the same season. Samples, extra encodes of one episode and unrelated seasons cannot establish continuity. A verified Xtream series can also be remembered. Manual pins win. Use the player menu to prefer or forget a pack, or turn off **Remember working season packs** in Settings.
- **Episode checks** still apply to every file. A saved pack cannot turn a vague label, wrong edition, conflicting episode number or episode range into permission to autoplay. The player learns from opaque identifiers. A cached torrent selected through another provider can be recognized in the TorBox library without another lookup during playback.
- **Recommended order** compares the verified working pack, then TorBox, then other eligible results. Each group favors higher compatible resolution and then the smallest known size. The decoder check uses the device's advertised formats and maximum heights when conclusive. It cannot guarantee profile, HDR, bitrate or audio support.
- **Search timing** keeps the first TorBox lookup separate. Manual selection waits for **Run Scrapers**. A verified library hit can autoplay immediately. After a miss, normal autoplay waits for the provider round to finish or reach its existing 20-second deadline. The fastest-provider option can shorten this wait at the cost of missing a later result.
- **Source rows** show the filename, match, provider, file type, quality, size and available format hints in a consistent layout. Sort and filter remain available. Playback details include the pack status and attempt limits.
- **Fallback** stays off by default. The opt-in limit is two, three or four direct selections including the first. Each must be a verified HTTPS file already in the results. Rotating signatures on the same host, port and path do not earn another attempt. Only permanent failures before the first picture allow switching. Playback stops switching on interruption, a rate limit, a temporary server error, a manual choice or leaving the player.
- **TorBox safeguards** retain one automatic selection, serialized requests, the shared cooldown and cache-only torrent selection. The selected torrent can update an existing ten-minute account snapshot. It cannot create a partial library or extend the expiry. Playback does not warm or prefetch another stream.

## Build record

Both APKs are non-debuggable and use Android API 26 minimum, target and compile API 35. Built offline with JDK 17, Gradle 8.9 and Android SDK Build Tools 35.0.0. With the cached distribution and dependencies, the equivalent wrapper command is

```sh
./gradlew --offline --console=plain --max-workers=4 :app:assembleRelease :app:assemblePlayback -x test -x lint -x lintVitalRelease -x lintVitalPlayback -x connectedAndroidTest
```

The signing key stays outside Git. Package metadata and signing certificates were inspected after assembly.

| Item | SHA-256 |
| --- | --- |
| Playback APK | `9e3d11c8b3f678bbf1ddf824b44709b8614cf054d763e98e2d1f0a9903e1c2ba` |
| Standard APK | `2b59d1f318e0176ea6d128138d123d05881b950dad9ec10a56cc413db454f440` |
| Signing certificate | `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940` |

## Deferred verification

Automated tests, lint, live account requests, emulator runs and Fire Stick testing remain deferred. Offline regression cases are included for the eventual test pass.

- Check an in-place upgrade with settings and watch progress intact.
- Play ten seconds from a season pack, then select the next episode. Check both a missing file and a conflicting edition. Pin and forget a pack.
- Compare a late smaller 4K file, a larger 4K file, a 1080p file, an unknown size and an unsupported codec. Repeat with a resolution limit.
- Check remote focus, manual sorting and the separate **Run Scrapers** action.
- Confirm the direct-link limit and verify that TorBox, rate limits, transient failures and failures after a first frame never cause an automatic source switch.

Step 3 covers AniList metadata and episode matching. The end-of-episode prompt and automatic continuation are scheduled for Step 6.
