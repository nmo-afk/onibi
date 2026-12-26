# Onibi 1.0.7 · Step 10

**Episode browser and playback defaults**

## Episodes

Open a series to see a season column on the left and a scrolling episode list on the right. Highlighting a season for 300 ms previews it. Select or Right enters the list immediately when ready. Left or Back returns to the seasons. Jump to episode accepts a listed number. My episode returns to the current position. Menu on a TV episode includes manual source selection.

The TV browser uses paused progress, the next episode reported by Trakt and locally recorded play history to find your place. A total watched count alone never marks a specific episode watched. Episode cards can show a watched check, a resume ring and bar, an upcoming clock or a next episode marker. The browser keeps up to four recently opened TV seasons in memory.

TMDb may fill in missing stills and plots for matching Trakt episodes. Onibi checks the series, season and episode and compares episode IDs or unambiguous names. It leaves playback identity and release information unchanged. When an image is unavailable, a card can show series art or an episode number. AniList keeps its own numbering and uses unambiguous episode labels and supported thumbnail addresses. Xtream series use provider metadata, direct confirmation and device progress.

**Settings → Episode browser** includes three row heights, three season widths, an option to hide unwatched plot details, pictures and names, and controls for previews, current episode focus, specials, thumbnails, descriptions, markers and progress bars.

## Changes from Step 9 feedback

- A verified working season pack and the TorBox library retain priority. Onibi moves Torrentio ahead of Comet in the default search order and promotes it once in an existing saved order. Later manual changes are respected. At the same quality, recommended ordering favors verified Torrentio results among ordinary scraper matches before comparing size. Comet stays enabled if already enabled.
- **Scraper time limit** defaults to **12 seconds** shared across the provider round. Choose 5, 8, 12, 15, 20 or 30 seconds. Completed results remain selectable. The separate TorBox library check retains its 20-second budget. Playback link resolution and startup are separate. The timer is not a promise that a video will start within 12 seconds.
- The default **Minimum resolution** is **1080p** unless an existing maximum is lower. The minimum applies to reported resolution. During source selection, choose **Include lower and unknown quality** for a manual exception. It does not reduce the autoplay threshold. The standalone TorBox library and live channels keep their own behavior. The existing TorBox request limits, cooldown and one automatic selection remain in place.
- English is the general default for new installations and previously blank audio preferences. A saved language order takes precedence. The player checks the supported tracks when they load and can use an English label when the language tag is missing. An explicit audio choice stays in effect for the video. Choose **Automatic** to resume preferred audio. Select **Use player default** and **Save audio order** to opt out under **Settings → Audio and subtitle defaults**. Files without a supported, identifiable English track may still play in another language. Anime retains separate dub verification.

## Packages

Built on 26 December 2026. Version name `1.0.7-step10`, Android version code `10014`. Use the variant that matches your [Step 9](BUILD_1.0.7-step09.md) installation.

| APK | Application ID | SHA-256 |
| --- | --- | --- |
| [Onibi-Playback-1.0.7-step10.apk](../dist/Onibi-Playback-1.0.7-step10.apk) | `tv.onibi.app.playback` | `5e551281e58241f705af58a07fd0093148cee4673b85a2736349c219c4170284` |
| [Onibi-1.0.7-step10.apk](../dist/Onibi-1.0.7-step10.apk) | `tv.onibi.app` | `34f8bb087ab6387e14feb481b3ebc09ac887cfb389c6709a94f50ae031241211` |

Signing certificate SHA-256 `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940`. Both APKs were assembled offline and checked for application ID, version and signature. Automated tests, lint, live provider checks and Fire TV testing remain [pending approval](FIRE_TV_TEST.md). Guide import and the channel timeline are next on the [roadmap](ROADMAP.md).
