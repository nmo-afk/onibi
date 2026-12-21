# Onibi 1.0.7 · Step 4

Built on 21 December 2026. This checkpoint adds anime playback and source selection to the [Step 3 AniList browser](BUILD_1.0.7-step03.md). See the [release plan](ROADMAP.md) for the remaining work.

## Updating your Fire TV

Install the same variant you already use. Both packages have version code `10010` and version name `1.0.7-step04`. Their application IDs and signing certificate match Step 3.

| Installed app | APK | Application ID |
| --- | --- | --- |
| Onibi Playback | [Onibi-Playback-1.0.7-step04.apk](../dist/Onibi-Playback-1.0.7-step04.apk) | `tv.onibi.app.playback` |
| Onibi | [Onibi-1.0.7-step04.apk](../dist/Onibi-1.0.7-step04.apk) | `tv.onibi.app` |

## What happens when you press Play

1. Onibi keeps the AniList title and episode on screen. It prefers English and falls back to romaji. A confirmed TV match keeps its original title, identifiers, year and numbering for the provider and Trakt.
2. Released episodes and films can use **Play** with or without a TV match. **Choose a source** or **Find AniList sources** keeps control with you. When the TorBox library is available, **Run Scrapers** expands the picker without repeating the library check.
3. Autoplay needs a verified file for the right edition and episode, within the quality limit, with evidence of the preferred audio. Among eligible files the working season pack wins, then TorBox, then other providers. Resolution and size decide within each group.
4. Only the selected file is prepared. The player checks for a supported audio track in the requested language before playing or resuming. It can select a matching track when another one is the default. Missing, unsupported or commentary-only audio returns you to the picker. A wrong-language result does not start another stream automatically.
5. Verified AniList-only playback saves your place locally. An unverified anime file stays manual and cannot update watch progress. AniList account changes remain explicit.

## Settings and fallback behavior

- **Settings → Play verified anime automatically** controls anime episodes and films. It defaults to on and initially respects a saved choice to turn off episode autoplay.
- **Settings → Audio and subtitle defaults → Anime** defaults to **English dub**. Previous Japanese selections remain in effect. You can select Japanese with subtitles or use the general audio defaults. The latter removes the anime-specific language requirement.
- English subtitles alone, a generic dub label or unspecified dual audio leave the file for manual selection. A file with missing audio tags can still contain a dub. Pick it manually and use Menu to inspect tracks.
- **Sort and filter** can show only sources labeled for the preferred audio. **Playback details** shows the number of matching files. A provider label is a clue. The selected track still needs confirmation.
- After ten seconds of actual viewing a verified multi-episode TorBox pack can be remembered for this viewer and AniList entry. A matching fingerprint never substitutes for checking the next file.

## Sources

| Source | Step 4 behavior |
| --- | --- |
| TorBox library | Check the selected entry against title, alias, year, IDs and file numbering. Keep the direct library path and account cooldowns. |
| SeaDex | Use the selected AniList ID. Require one eligible file and recheck the returned name and size in TorBox. |
| AnimeTosho, Nyaa, NekoBT, Tsukihime and SubsPlease | Search using the English or romaji title. A release listing requires manual selection. Recheck the cached episode before requesting a playback link. |
| Installed manifests | Use supported AniList, MAL and Kitsu identifiers. Direct HTTPS files and named cache-only releases must pass the applicable identity and file checks. |
| Configured Prowlarr, Torznab and RSS sources | Support title-based searches for released AniList entries. Title listings stay manual. |
| Local videos, selected folders, saved libraries and Easynews | Use existing permissions or configured accounts. Check the individual file against the AniList entry. |
| Jellyfin | Use audio stream metadata alongside the existing mapped library search. |
| AnimePahe, AnimeWorld, HiAnime, AniMixPlay and WatchNixtoons2 | Keep interactive pages manual. Check available IDs and exact episode attributes. Some pages require a browser or have no compatible link. |

No automatic bulk cache checks, preloading, parallel stream opens or extra TorBox retries were added. A selected torrent uses the existing cache-only request. If the cached file is missing, ambiguous or conflicts with the selected episode, Onibi does not request its playback URL. The five site adapters are still partial. Provider availability and the audio tags on real files need live verification.

## Build record

Both signed, non-debuggable packages target API 35 and require API 26. The offline build used JDK 17, Gradle 8.9 and Android Build Tools 35.0.0.

```sh
./gradlew --offline --console=plain --max-workers=4 :app:assembleRelease :app:assemblePlayback -x test -x lint -x lintVitalRelease -x lintVitalPlayback -x connectedAndroidTest
```

| Item | SHA-256 |
| --- | --- |
| Playback APK | `d569083f98846430c1019c7d64bd70d555ba1541fa85025da2a5f5e9468f1b57` |
| Standard APK | `4280857269a5834e08ac6ca5027f6a3d37824a89cd05378eb6b2a56fc637ad78` |
| Signing certificate | `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940` |

## Deferred verification

Only assembly, signing and package inspection were performed. The new offline cases are in `AnimePlaybackTest.kt`. Automated tests, lint, live provider checks, emulator runs and Fire Stick testing remain deferred.

- Verify the update over Playback 1.0.6 or Step 3 and check that saved account and provider settings remain intact.
- Compare a mapped split season, a standalone AniList entry, an anime film and a long-running series.
- Check English as a secondary audio track, an unsupported English track, commentary, subtitles alone and an unlabeled dual-audio release.
- Verify exact season pack reuse, source selection, manual expansion, cancellation and cooldowns. Confirm progress remains unchanged on rejection.
