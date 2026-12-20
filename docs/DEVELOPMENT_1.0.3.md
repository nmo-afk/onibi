# Onibi 1.0.3-dev · provider integration

20 December 2026 · version code 10003 · package `tv.onibi.app` · local branch `dev/provider-playback-anime`

**Development source only.** Keep builds, automated testing, lint, live provider or account checks, Fire Stick work and release activities paused until explicit approval. This checkpoint contains no APK. No change has been pushed to GitHub or installed. Keep the existing installation and Kodi.

## Start here

The local starting point was 1.0.2-dev at `fae05a2db7903f31733b5807f6e2d707e5267c40`. It incorporates the earlier 1.0.0 and 1.0.1 work. Follow the [previous handover](DEVELOPMENT_1.0.2.md) for reconciliation, source history, known Fire TV behavior and TorBox guarantees. Do not apply earlier patches over this tree. The separate GitHub main snapshot was older when last inspected.

The owner's newest preference supersedes all earlier source selections. Every available provider and supported category starts enabled on upgrade or first installation. The app uses new preference keys so the original install links and account records stay intact. Later individual changes persist. **Enable all sources and categories** clears those new exclusions. It preserves ordering, TVDB preferences, quality limits, authentication, media permissions, selected folders, M3U groups, autoplay settings and the separate **Read library on Play** choice.

## What a search sends

On a title search, the enabled public indexes may receive the title, external identifier and episode coordinates. **Pause built-in public indexes** leaves custom servers, saved manifests and libraries available. Grant access only to services you trust and use files you are authorized to play. Opening settings or saving an index address makes no search request. Adding or refreshing a manifest still reads the manifest on explicit request. A personal manifest on the same host replaces the public stream preset in the list. Removing it can expose the built-in preset again.

Search uses up to three workers and one 20-second deadline. One metadata request per index, no redirect following for index or saved account calls, a two MiB index response limit, no browser execution, no tracker calls and no media preflight. Custom indexes precede defaults unless reordered. Only matching categories are queried. A response can fail, time out or be skipped when the queue runs out of time. **Search details** explains each result. **Search remaining indexes** is a manual action for indexes that never started. It does not repeat a timeout or an account request. Move important sources to first if needed.

## Coverage inventory

The [CSV](PROVIDER_COVERAGE.csv) compares provider identifiers, independent of old user settings. Names and interfaces were read from the reference modules. No private Kodi settings, account secrets, original add-on files or backup archives are included.

| Reference | Modules considered |
| --- | --- |
| CocoScrapers 1.0.45 | 26, all also present in Gears |
| GearsScrapers 1.6.6 | 59, including the 26 above |
| Red Light 3.1.3 | 19, including its external dispatcher |
| Otaku Testing 5.3.4 | 15 page files, 12 registered |
| Otaku Testing 5.3.6 | 15 registered, adding SeaDex, Tsukihime and AnimeWorld to the older registry |

Of 80 distinct IDs, 42 have built-in public presets, 7 use configurable services or manifests, 5 map to account libraries, 2 map to local files, 19 have no direct adapter, 2 are dispatchers and 3 are inactive page files. These counts describe the source tree. No endpoint health, response or playback result has been verified. An indexer behind another server is never counted as direct integration.

- **42 presets.** Twenty use JSON, stream metadata or RSS. Fourteen use named hashes or magnets on a single HTML results page. Eight more return release pages that require explicit selection. Those pages can change or require a challenge and may return no playable metadata. The code ignores scripts and does not follow page resources, fetch torrent files or bypass sign-ins. Preset roots come from the reference integrations and may change. They are editable.
- **Inspect release.** 1337x, TheRARBG, Torlock, Torrent9, TorrentGalaxy, Torrentz2, TorrentProject2 and YourBittorrent have a separate result type. On selection, Onibi cancels automatic discovery and reads one release path on the same HTTPS origin. It rejects redirects, alternate hosts, unexpected paths, conflicting titles and pages that lack one unambiguous hash. A second confirmation is required before TorBox sees a selection. No bulk detail calls or automatic playback of unresolved rows. The UI groups incoming repaint requests and deduplicates results incrementally.
- **Server and manifest routes.** Prowlarr searches the configured server indexers with a separate API key. Zilean uses filtered search. Jackett and Bitmagnet can use the Torznab endpoint. RSS accepts an HTTPS search template with one `{query}` value. The AIOStreams search interface, StremThru Torz and Meteor require compatible server addresses. MediaFusion or other compatible services can use personal stream manifests. Up to 24 manifests and 32 custom index profiles can be saved. A setup row does not send requests until configured.
- **Saved services.** Existing Real-Debrid download links cover up to 200 records. Premiumize lists files and requests details for the chosen ID, name and size. AllDebrid requires confirmation before unlocking one existing saved link. Delayed unlocks and expired links require user action. Offcloud uses a bearer access token and only lists completed single videos with a recognized server and request identifier. Folders and archives are excluded. Each service uses its own encrypted token and session, and none creates transfers. Large libraries, service plan requirements and account-specific restrictions remain unverified.
- **Anime.** The six dedicated public presets are Nyaa, AnimeTosho, NekoBT, SubsPlease, Tsukihime and SeaDex. Searches split the canonical and available romanized titles across indexes without multiplying requests. SeaDex uses the mapped AniList ID and accepts only one matching video with a file length in a public release. Alias-only matches remain manual. No search result changes an episode mapping, progress or viewer identity.

## Playback boundaries

An index hit supplies a hash and possible file evidence. It does not establish a cached file. The app removes tracker URLs and merges normalized hash identities while keeping distinct file selections. Whole-release sizes do not stand in for individual file sizes. Listings without sufficient file evidence stay manual. Provider ID, edition or episode conflicts are excluded before playback. A supported direct manifest or library may play independently of TorBox.

Direct TorBox library playback, the single-request lock and the persisted 429 cooldown remain in place. **Read library on Play** defaults off. No speculative TorBox availability check, cache warming, future episode lookup, repeated resolution or background transfer was added. Manual interruption is available to check the TorBox library before the full index queue finishes when the library was not part of that search. The cached-only magnet route still checks the actual file before requesting its link. Keep the default single attempt for checked released TV episodes and manual movie choice.

## Continue development

Review [the coverage CSV](PROVIDER_COVERAGE.csv) before adding adapters. Target documented, authorized sources and real file matches. Do not treat a manifest slot as a native scraper or a service name as evidence of availability. A future approved pass should follow [the test plan](FIRE_TV_TEST.md). New offline examples are in `IndexCoverageTest.kt`. The empty-provider resume fixture explicitly pauses public presets. No fixture or build has been run.

Interface references include the [Otaku registry](https://github.com/Goldenfreddy0703/Otaku-Testing/blob/main/plugin.video.otaku.testing/resources/lib/pages/__init__.py), [Prowlarr API](https://github.com/Prowlarr/Prowlarr/blob/develop/src/Prowlarr.Api.V1/openapi.json), [Zilean](https://github.com/iPromKnight/zilean), [Torznab](https://torznab.github.io/spec-1.3-draft/torznab/Specification-v1.3.html), [Real-Debrid](https://api.real-debrid.com/), [Premiumize](https://www.premiumize.me/api), [Offcloud](https://github.com/Offcloud/offcloud-api) and [AllDebrid](https://docs.alldebrid.com/).
