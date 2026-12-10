# Onibi — Changelog

This summary records the current documented application baseline and repository documentation changes. It is not a claim that every feature has been tested on a physical device.

## Documentation updates — 10 December 2026

- Added a clearer project overview, feature table, technology badges and development status.
- Added the existing application icon, roadmap and changelog links.
- No application code or build configuration changes.

## 0.2.0 — Current connected preview

Version name 0.2.0 and version code 2 are recorded in [app/build.gradle.kts](../app/build.gradle.kts). No GitHub release was present when this changelog was prepared.

The documented current scope includes:

- Native, remote-first Fire TV interface with 23 saved widget rows.
- Trakt and AniList discovery and account-connected lists, with sample catalogue rows identified.
- TMDb metadata and title search.
- Media3 playback for compatible sources, configurable source selection and resume.
- Live TV channel groups, favourites and programme listings when supplied by the provider.
- Device-side account configuration with Android Keystore encryption.

Live account sign-in and playback still require physical Fire TV verification. See [current scope and remaining work](../README.md#current-scope-and-remaining-work) and the [roadmap](ROADMAP.md).
