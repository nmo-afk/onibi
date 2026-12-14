# Onibi — Changelog

## 0.5.0 — Playback and live TV preview

- Show source results progressively and keep up to four distinct attempts for autoplay. Manual selection, Back and the first video frame end automatic switching. Explicit HLS hints work with extensionless links.
- Check edition clues and episode codes, mark uncertain choices and allow an explicit season pack preference for TorBox magnet sources.
- Look for matching filenames in the connected TorBox library from the title picker. These suggestions require manual selection.
- Remember a working source by fingerprint after ten continuous seconds and save device progress on player exit. Trakt progress supplied by the caller takes precedence. Season lists can suggest a local resume point or the next numbered episode.
- Rank existing discovery candidates by genre overlap with recent local plays. Settings can clear viewing data. No viewing data is sent to a new recommendation service.
- Add a paged SQLite programme cache, separate My Sports and Sports menus with team aliases and competition filters, and a channel list that reuses the live player.

## 0.4.0 — Fire TV browsing

- Spotlight updates the title and position on each remote press. A separate worker loads the backdrop once the selection settles.
- A missing or failed backdrop can use a fitted poster over a softened copy of its colours. Cards can use the alternative image. Refresh retries failed artwork.
- Rows keep the selected poster near the left and show the previous card until the end of a row. Full mode can prepare up to two nearby images when browsing pauses.
- Added Auto, Light and Full browsing modes and session counters in Settings. Light reduces the image cache and skips background prefetch and animated row movement.
- Added optional TMDb logos on title details and QR codes for supported Trakt and TorBox activation pages.
- Added Android view tests for remote focus, rapid selection and fallback artwork. See the [Fire TV test guide](FIRE_TV_TEST.md).

## 0.3.0 — Fire TV test build

- Added public TV, movie and anime discovery with posters, backdrops, genre browsing and signed-out TV episode lookup.
- Updated Spotlight to follow the highlighted card. Rows appear as they arrive and retain focus by title and widget.
- Added a bounded cache for public discovery and artwork, manual refresh and a labelled sample fallback.
- Added an auto-hiding player panel, elapsed time, controlled repeated seeks, track selection, playback info and limited retries for transient failures.
- Added a test clip shortcut in Settings and an optional side-by-side debug package. See the [Fire TV test guide](FIRE_TV_TEST.md).

## Documentation updates — 10 December 2026

- Added a clearer project overview, feature table, technology badges and development status.
- Added the existing application icon, roadmap and changelog links.
- No application code or build configuration changes.

## 0.2.0 — Connected preview

The previous connected preview used version code 2.

The documented current scope includes:

- Native, remote-first Fire TV interface with 23 saved widget rows.
- Trakt and AniList discovery and account-connected lists, with sample catalogue rows identified.
- TMDb metadata and title search.
- Media3 playback for compatible sources, configurable source selection and resume.
- Live TV channel groups, favourites and programme listings when supplied by the provider.
- Device-side account configuration with Android Keystore encryption.

Live account sign-in and playback still require physical Fire TV verification. See [current scope and remaining work](../README.md#current-scope-and-remaining-work) and the [roadmap](ROADMAP.md).
