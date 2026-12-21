# Onibi 1.0.7 · Step 3

Built on 21 December 2026. This is the third development checkpoint in the [release plan](ROADMAP.md). It builds on the [TorBox picker](BUILD_1.0.7-step01.md) and [season pack and ranking changes](BUILD_1.0.7-step02.md).

## Updating

Keep the variant already installed. Both packages retain their corresponding Step 2 IDs and signing certificate. Playback also matches the package ID and certificate of Playback 1.0.6. Android version code `10009`, version name `1.0.7-step03`.

| Installed app | Update | Application ID |
| --- | --- | --- |
| Onibi Playback | [Onibi-Playback-1.0.7-step03.apk](../dist/Onibi-Playback-1.0.7-step03.apk) | `tv.onibi.app.playback` |
| Onibi | [Onibi-1.0.7-step03.apk](../dist/Onibi-1.0.7-step03.apk) | `tv.onibi.app` |

## Using the episode list

1. Open an anime from Home, search or an AniList shelf. **Browse episodes** or **Browse AniList episodes** opens the selected AniList entry. Films have a separate path. A one-episode special stays an episode.
2. The focus starts at the next AniList episode, skipping only a continuous run completed locally. Without a list position, the most recent local episode sets the starting point. Upcoming episodes are marked and blocked.
3. Use **Menu** to jump by number. **My episode** restores the current position. Long series recycle visible rows. Scrolling never starts a source search or asks a TV service to fetch every season.
4. Select a number to resolve that episode. An explicit correction wins, followed by a confirmed season and the AniBridge mapping. The TV edition, season offset and provider numbering stay separate from the AniList number. Back returns to the episode list.
5. **Find AniList sources** opens the anime-specific route. A missing TV link does not prevent using supported AniList, MAL and Kitsu identifiers. A confirmed release can use the same TorBox-first selection and manual **Run Scrapers** flow. This route uses direct files only and does not add a torrent.

## Matching and progress

- One AniList detail request reads the entry, available episode labels and the connected viewer's progress. A streaming label needs an unambiguous number. Missing or conflicting titles fall back to the episode number. The list can open from the existing title information if the refresh fails.
- Each confirmed season retains its original AniList offset when looking up a provider or recording progress. A changed binding or conflicting correction invalidates a stale lookup. Older device-only resume points for manually matched seasons require the same saved binding, TV identifiers and episode numbers. Onibi keeps those records separate from signed-in AniList profiles. The active resolver keeps one AniBridge row per entry and revision.
- The independent route checks identity, title or alias, file evidence and the requested number. An ID-specific manifest can corroborate a titled file. TorBox library files require their own edition evidence for verified status. Ambiguous suggestions require confirmation. Conflicting IDs, TV numbering without a mapping and wrong episodes cannot establish a match.
- Independently verified anime playback saves progress locally by viewer, AniList entry and episode. It supplies no invented IMDb ID and sends no Trakt scrobble. Unverified playback does not write progress. Updating an AniList account remains an explicit action.
- Native anime source selection stays manual in this checkpoint. Provider expansion, dub checks and autoplay are scheduled for Step 4. The next-episode player prompt belongs to Step 6.

## Build record

The two non-debuggable APKs target Android API 35 with a minimum of 26. The offline build used JDK 17, Gradle 8.9 and Android SDK Build Tools 35.0.0. The equivalent command with cached dependencies is

```sh
./gradlew --offline --console=plain --max-workers=4 :app:assembleRelease :app:assemblePlayback -x test -x lint -x lintVitalRelease -x lintVitalPlayback -x connectedAndroidTest
```

| Item | SHA-256 |
| --- | --- |
| Playback APK | `c1fb0436c289036c4ce7f6df57f445e5991e0d3f284b5aea045c030d2151a414` |
| Standard APK | `1ea5de17e21bec36e01fe7d76c9826f2c9b989a262ab8adf055a07f6168df2e5` |
| Signing certificate | `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940` |

## Deferred verification

Only assembly, signing and package inspection were performed. New offline regression cases are in `AnimeGuideTest.kt`. Automated tests, lint, live requests, emulator checks and Fire Stick testing remain deferred.

- Check the upgrade, list focus on a long series, jumps and return from playback.
- Check a split season, an explicit correction, a film, an OVA and an upcoming episode.
- Check a released entry without a TV mapping, a mismatched number and a viewer change. Confirm direct playback saves only verified local progress.
- Check TorBox selection, cooldowns, provider timing and the original mapped playback path.
