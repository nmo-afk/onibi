# Onibi 1.0.1-dev

19 December 2026 · Local branch `dev/provider-playback-anime` · `tv.onibi.app` · version code 10001

**Source only.** The owner has deferred compilation, tests, account access and device validation. No APK was produced from this revision. Keep Kodi installed. The instructions below describe intended behavior pending validation.

## Starting point

All 98 tracked files in the supplied 1.0.0 source matched the existing local tree at `5044f87162982cb4cb9f9e230d74b37401cf14ec`. The saved 1.0.0 patch and APK matched the handover copies. The patch was already represented in that source. The local branch starts there.

At the read-only GitHub check, `nmo-afk/onibi` main was `9e11db9d0c17942651a212981c90fdf37b0b79f1` (0.6.0-dev). The three older Codex branches were behind main. The divergent Fire TV branch added only an older test binary. The only published release seen was v0.2.0. No remote branch or release was changed.

| Original handover file | SHA-256 |
| --- | --- |
| Onibi-1.0.0-source.zip | `08b5cda415d47b6456bd427a5181b87d421b94b1bcd8dbdcda714f627a8b7db7` |
| Onibi-1.0.0.patch | `d14426ac819950d472b72dc5ba91a9ad6d10770ee62fbbce7f0811ca7c32a32d` |
| Onibi-1.0.0.apk | `fe2ff342ae34fd45235c1531ab6f08c94e66d0142fccbf49513224c5b253ef4c` |

The user reported successful direct TorBox playback. The installed package, signing certificate and exact relationship to the previous APK are unconfirmed. The IPTV Deck reference APK was excluded.

## Finding a video

Open **Settings → Sources and libraries**. Select a service to see setup, move it or disable it. The last search result is local. Opening settings performs no stream probes. A catalogue connection supplies metadata. The selected video still has to exist in an accessible library or provider.

| Source | Setup and discovery | Playback limits |
| --- | --- | --- |
| TorBox | Open your account library or choose **Check TorBox library**. Available file metadata can be reused for ten minutes in memory, scoped to the account. Reading the list automatically on Play is opt-in. | The account's direct file path remains available. A magnet requires an already cached item. The final file is checked against the pack, episode and supplied file hints. |
| Xtream | Connect, then save movies or series in the provider catalogue. Search uses that catalogue. A single identified show can trigger its episode metadata request. | Exact parent identity and one matching episode are needed for autoplay. Confirm weaker candidates manually. |
| Jellyfin | Use a trusted HTTPS base address and sign in. The encrypted session is saved locally. Forget the session on the TV and revoke the device on the server if needed. | One direct-play file with a matching provider ID. No transcoding, redirects or multi-version selection. Seeking requires server support for byte ranges. |
| Device videos | Grant permission through the file browser, then opt in to title matching. The newest 5,000 indexed entries are considered. | Readable MediaStore files only. Single files and folders remain available through the existing picker. |
| HTTPS manifests | Add an authorised Stremio-compatible stream manifest. Existing manifests and their enabled flags are retained. | The service receives a title identifier and episode coordinates. HTTPS links can play directly. Cached magnet results use the guarded TorBox path. |

Search runs up to three discovery workers with a shared 20-second deadline. Back cancels the current search or resolution. The UI distinguishes unavailable providers, rate limits, stale catalogues, empty lists, conflicts and filtering. Resolution caps are applied before automatic choice. Unknown resolution requires manual choice when a cap is enabled. A matching episode name alone is insufficient.

Fresh defaults allow one attempt for a verified, released episode. Movies open the picker. Explicit stored choices take precedence. Optional fallback applies to eligible direct links after a permanent startup error before the first frame. Manual choices, transient errors and TorBox playback stop for user action. Source preference is remembered only after playback has advanced. Season pack preference is explicit. Onibi neither preloads future files nor warms streams. The TorBox request lock, persisted cooldown, minimum 60-second pause and longer Retry-After remain in place. One selection can require several distinct API calls.

## Anime

Open **Anime → Next Up**, or select an anime from search. Current list entries carry the next AniList number. A signed-in public selection without a position can read it from AniList. The mapping screen checks TMDb identity, IMDb identity where supplied, the exact episode and known release limits. Play and Choose a source remain separate actions. A confirmed individual correction takes precedence over an existing manually matched season and the dataset. Removing it restores normal lookup.

The bundled table contains 1,898 AniList IDs with TMDb targets from the [AniBridge edits](https://github.com/anibridge/anibridge-mappings/blob/ab62b67149339573a5b0642a7260051c5ba07e45/mappings.edits.yaml). It retains only forward AniList targets for TMDb, IMDb and TVDB. See the [MIT licence](../app/src/main/assets/licenses/anibridge.txt). The optional [full v3 dataset](https://github.com/anibridge/anibridge-mappings/releases/tag/v3) is a user-initiated download. The importer bounds the download, processes records incrementally, and replaces the installed index only after parsing the full file. An installed release takes precedence over the bundled subset. No timed refresh is configured.

For example, the bundled One Piece mapping for AniList 21 places 539 at TMDb 37854 season 14 episode 539 and TVDB 81797 season 15 episode 23. These are dataset coordinates. A successful metadata response and an actual playable match are still required. A provider query uses an explicit IMDb episode order when available, then the mapped TVDB order, otherwise the TMDb order. A file found only under the alternate TMDb order in a library requires confirmation. Explicit absolute file numbers require edition evidence for autoplay.

Ambiguous overlaps, missing identifiers, combined episode ratios and unconfirmed dates stay outside automatic playback. Specials and films need their own mapped targets. Progress for new mappings is stored by account, original AniList identity, absolute episode, edition and mapping. Different or uncorroborated TV orders suppress automatic Trakt reports for newly mapped series. AniList writes require a watched episode, confirmation and a forward change to an existing list entry.

Phone sign-in uses the [AniList implicit flow](https://docs.anilist.co/guide/auth/implicit) with your registered public client ID. The locally generated QR opens the public authorisation page. You still paste the resulting token into the protected TV field. Never enter an application secret.

## Kodi layout comparison

The 20 November backup `202611200447.zip` contains four home widget files under `script.skinvariables/nodes/skin.arctic.fuse.3`. The first three sets already had templates in 1.0.0. The fourth set, seven rows from 1103, was missing. This revision keeps the existing three tabs and adds **Anime Lists** with its own visibility, ordering and startup options. These are native Onibi templates. Content depends on the connected services and empty rows stay hidden.

| Saved page | Row in saved order | Current data or difference |
| --- | --- | --- |
| TV | Networks | Networks in the loaded titles and saved provider groups |
| TV | TV Shows Recommended | Trakt recommendations or public discovery |
| TV | Random Because You Watched TV Shows | Discovery and local viewing history |
| TV | Genres | Genres on loaded shelves |
| TV | In Progress Episodes | Device and Trakt progress |
| TV | Next Episodes | Saved episodes and eligible Trakt progress |
| TV | In Progress | Series derived from paused episodes |
| TV | TV Shows Watchlist | Trakt |
| TV | Search TV Shows | TMDb or section search |
| Movies | Trending Recent | TMDb or Trakt |
| Movies | Providers | Saved Xtream groups |
| Movies | Movies Recommended | Trakt or public discovery |
| Movies | Genres | Genres on loaded shelves |
| Movies | Random Because You Watched Movies | Discovery and local viewing history |
| Movies | In Progress | Device and Trakt progress |
| Movies | Movies Watchlist | Trakt |
| Movies | Search Movies | TMDb or section search |
| Anime | Airing This Season | AniList |
| Anime | Next Up | AniList progress. Trending substitutes when signed out. |
| Anime | Current | AniList. Top Rated substitutes when signed out. |
| Anime | Rewatching | AniList |
| Anime | Plan to Watch | AniList |
| Anime | Genres & Tags | Genres on loaded shelves. Full tag catalogue remains open. |
| Anime Lists | Anime Trending | AniList trending |
| Anime Lists | Anime In Progress Episodes | Mapped episodes paused on this device |
| Anime Lists | Anime Next Episodes | AniList Next Up |
| Anime Lists | Anime Watchlist | AniList Plan to Watch |
| Anime Lists | Anime Genres | Genres on loaded shelves |
| Anime Lists | Anime Most Watched | Count of locally recorded completed episodes, subject to history retention |
| Anime Lists | Search Anime | Dedicated AniList search |

The extra page uses different data from the former Kodi plugin. Full submenu parity remains open, including TV language, decade and certification menus, the airing calendar, and music search. No Kodi script, skin artwork, account, backup or database is included in the app. The Otaku interaction and mapping references informed the design. Provider screenshots do not establish working integrations.

## Live TV and navigation

Live TV, Xtream groups, M3U groups and the guide menu open a saved channel and programme search. Programme results cover the next 24 hours. Import XMLTV explicitly for coverage. Existing sports filters, aliases, reminders, replay and favourites are retained. Guide schema 3 adds a nullable logo column. Refresh channel metadata after upgrade for available logos. The guide menu can opt in to visible static HTTPS logos from the same host, with a bounded memory cache. Other images are omitted.

Use **Audio and subtitle defaults** to order up to five choices, remove languages or choose an optional custom code. Existing forced and off modes and player controls remain. Season browsing uses available series artwork, episode summaries and TMDb stills. The lighter mode skips the new pictures.

## Remaining release work

The [validation plan](FIRE_TV_TEST.md) starts only with approval. Check signing continuity and preserve settings before any in-place install. Validate the public TMDb backend's season routes, registered sign-in, each enabled library, episode orders, direct playback, remote focus, artwork and memory on hardware. Check the guide migration before relying on it. Device-specific playback, external provider availability and exact Kodi parity are unresolved. No public release or change to GitHub main is implied.
