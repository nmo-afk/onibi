# Onibi — Changelog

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
