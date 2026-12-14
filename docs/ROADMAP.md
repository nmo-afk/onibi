# Onibi — Roadmap

The current application version is 0.4.0 (version code 4), as recorded in [the Android build configuration](../app/build.gradle.kts). The [Fire TV test guide](FIRE_TV_TEST.md) covers first installation and playback checks.

## Device and integration verification

- [ ] Verify live account sign-in on Fire TV.
- [ ] Check signed-out public discovery, artwork, title search and cached fallback on Fire TV.
- [ ] Check personal rows after connecting Trakt and AniList.
- [ ] Verify playback and resume with an authorised, compatible media source.
- [ ] Compare Auto, Light and Full on a physical Fire TV Stick, including long rows, focus restoration and preview playback.
- [ ] Verify QR pairing and title logos on Fire TV.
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
