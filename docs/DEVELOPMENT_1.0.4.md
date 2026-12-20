# Onibi 1.0.4-dev · 20 December 2026

Version code 10004 · tv.onibi.app · local branch dev/provider-playback-anime

**Build update.** The owner subsequently approved assembly and a push to main. The [signed APK and build notes](BUILD_1.0.4.md) supersede the earlier source-only status. Keep automated tests, live provider or account calls and Fire Stick testing paused until explicit approval. Keep the installed app and Kodi available.

## Starting point

This work follows 1.0.3-dev at `76a01a30e1a7ef65dfb27fa894c04513501179c1`. The [previous handover](DEVELOPMENT_1.0.3.md) covers the earlier 1.0.0 reconciliation, source history, setup and service boundaries. The current source includes those changes. Do not apply older patches over it. Compare any later workspace or GitHub changes before merging. The external APK in project files is a reference only.

## Coverage

The [module inventory](PROVIDER_COVERAGE.csv) tracks 80 distinct IDs across the supplied CocoScrapers, GearsScrapers, Red Light and Otaku Testing sources and the newer Otaku registry. Counts refer to implementation in source. Network availability, account access, format compatibility and playback remain unverified.

| Route | IDs | What a result means |
| --- | ---: | --- |
| Built-in public indexes | 45 | 20 API or feed presets, 14 single-page presets, 10 release-page presets and 1 selected metadata preset. A compatible cached file is required. |
| Configured servers or manifests | 8 | Supply a compatible HTTPS search interface or install link. |
| Account libraries or member search | 6 | Five existing libraries and Easynews. Each needs its own account. |
| Local media | 2 | Selected folders or device video access. |
| Partial anime site support | 5 | The site may return only a title page or require an external browser. |
| No direct adapter | 9 | AniKoto, DaMagnet, DMM, EXT.to, NZB, RedeTorrent, Snowfl, TelegramBot and Torseek. |
| Dispatchers and inactive files | 5 | Two dispatchers and three inactive modules. These add no independent source. |

All new switches start on. Existing 1.0.3 exclusions and custom order remain effective. **Settings → Sources and libraries → Enable all sources and categories** restores the full set. **Jump to a source** opens an alphabetical menu. **Pause public indexes and anime sites** leaves custom endpoints, personal manifests and libraries in place. Active searches may send a title, identifier and episode to the enabled providers. Use only services and content you are authorized to access.

## Changes to playback and search

- **Easynews** uses an independent membership. Enter the login in the Easynews source settings. Saving stores it in the existing encrypted device store without signing in or playing a file. One member video query runs per applicable search. Only matching video records with a supported member download path are offered. Android receives a playback session and account scope. The media source adds the authorization header only for the selected member URL. A single HTTPS redirect to an Easynews subdomain can continue without that header. Seeks check the returned range, and rate limits pause the provider. A changed or forgotten login invalidates prior selections. Playing a file uses the member's data allowance. A different delivery host or a redirect requiring further authentication can fail.
- **ApacheTorrent and Zooqle** can present several releases for one result. The user selects a listing, reviews the releases and confirms one. Zooqle uses movie listings only. Onibi reads the hash from a link without visiting the download target. Other existing detail formats still require one hash.
- **NNMClub** searches mapped anime. On deliberate inspection it reads only one public v1 metadata document, limited to 2 MiB. The parser uses the original info bytes, bounds the file list and nesting, ignores trackers and web seeds, and rejects private or ambiguous releases. A unique matching video supplies the file name, index and size for the existing cached file check. Non-UTF-8 metadata, private trackers and v2-only documents are unsupported.
- **BitLord** uses a configurable HTTPS server returning named magnets. The reference supplied only an HTTP address, so the source remains in setup until an appropriate server is supplied.
- **TorBox** retains the existing direct library selection, shared request lock, persisted 429 pause and cached-only magnet resolution. Read library on Play stays independent. No speculative resolution, warming, new transfers, automatic library reads or background downloads were added. Selecting a listing for inspection cancels discovery. A separate user selection is required before a new index result reaches TorBox. Movies retain manual choice by default. Checked, released TV episodes keep the existing autoplay rules.

## Anime

The existing AniBridge mapping and manual corrections stay authoritative. The AniList response supplies the original title, romanized title and available MyAnimeList ID to discovery. A compatible manifest uses IMDb first. When that route is unavailable, the manifest must explicitly advertise a supported AniList, MyAnimeList or Kitsu prefix. A mapped series needs the AniList episode number. One route is chosen per manifest. The player and progress still use the original episode. Refresh a previously installed manifest to pick up changed rules.

**Anime provider IDs** is an optional public download of [Fribb's anime list](https://github.com/Fribb/anime-lists). It uses a bounded streaming reader, retains only unambiguous identifier pairs and writes a compact local index. The download sends no selected title or viewer information. Removing it leaves existing episode corrections and AniList metadata intact. No dataset is bundled.

**AnimePahe, AnimeWorld, HiAnime, AniMixPlay and WatchNixtoons2** have partial site support. Search is limited to mapped anime. Selecting a result inspects the displayed series. Some sites may yield only the title page. HiAnime can construct an episode page from a matching external ID and a series slug, which still requires review. Selecting an episode offers a browser or a deliberate check for a plain same-origin MP4, M4V, MKV or WebM video. Direct video selection is manual. The site media route rejects redirects. Onibi does not run site scripts, follow embeds, pass sign-in challenges or infer viewing progress from opening a browser. Many pages may therefore require a browser or yield no usable result. Existing supported HLS manifest streams use their original route.

## Next work

Keep the three-worker discovery limit, shared 20-second deadline and manual continuation for queued indexes and anime sites. Prioritize stable authorized provider interfaces and exact episode matching. A configured Zilean server does not establish direct DMM support. Existing saved TorBox Usenet files remain distinct from a new NZB index search. Do not assume a search or a browser handoff proves playback.

The [proposed validation plan](FIRE_TV_TEST.md) includes synthetic cases in `ProviderContinuationTest.kt`. No tests have run. Provider availability and device compatibility are pending. The new build uses a different signing certificate from the supplied 1.0.0 APK. Reference material used for this change includes the supplied GearsScrapers, Red Light and Otaku modules, [Otaku Testing](https://github.com/Goldenfreddy0703/Otaku-Testing) and the public identifier list linked above. No add-on code, private settings or credentials from the backup are included.
