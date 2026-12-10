# Onibi — Roadmap

The current application version is 0.2.0 (version code 2), as recorded in [the Android build configuration](../app/build.gradle.kts). The current README describes a connected preview rather than a fully verified production release.

## Device and integration verification

- [ ] Verify live account sign-in on Fire TV.
- [ ] Verify metadata enrichment and title search using configured TMDb and Trakt accounts.
- [ ] Verify playback and resume with an authorised, compatible media source.
- [ ] Check remote navigation, focus restoration and preview playback on the device.
- [ ] Verify live TV channel navigation, favourites and compatible streams.

See the [build and device instructions](../README.md#try-it-on-fire-tv).

## Remaining development

- [ ] Additional Kodi-derived discovery rows.
- [ ] AniList device pairing and episode/source matching.
- [ ] Full IPTV timeline guide and catch-up.
- [ ] Deeper playback compatibility.
- [ ] Native equivalents for individual scrapers and provider catalogue features.

Fire TV Home replacement remains a separate project track.

## Release preparation

When the device checks are complete, record the results and any remaining limitations before deciding whether to publish a release. No completion dates or new feature commitments are implied by this roadmap.
