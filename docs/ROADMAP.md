# Onibi roadmap

The current source is **1.0.5-dev**, version code 10005. See [playback changes](DEVELOPMENT_1.0.5.md) and [install options](BUILD_1.0.5.md). Leave the existing Fire Stick installation intact and use Onibi Playback alongside it.

## Next development pass

- Address TV navigation, image clarity, genre icons, season and episode presentation and missing home categories.
- Expand IPTV channel and programme search, channel logos, per-list guides and channel switching. Keep the playback changes separate for device feedback.

## Before switching over from Kodi

- [ ] Obtain approval for the test pass, then run offline tests and review lint.
- [ ] Resolve any failures and verify account isolation, focus, edition checks and request limits with local fixtures.
- [ ] Confirm Fire TV remote navigation, playback, memory use, audio and recovery on the target Stick.
- [ ] Confirm supported provider features with authorised accounts. Record unsupported playback formats, guide gaps and archive behavior.
- [ ] Review any missing provider coverage and final signing requirements before broader distribution.

- [ ] Verify the new download search against authorised TorBox account responses and compare the original direct path with the previous app.
- [ ] Check scoped folder access and M3U permissions, season preference changes, and mixed TVDB and TMDb orders on actual server metadata.
- [ ] Check combined releases, dated absolute episodes, saved progress after account changes, releases with multiple direct files, and servers requiring transcoding.

## Follow-up decisions

- Validate QR-assisted sign-in with a registered app and investigate reducing the remaining token entry step.
- Review combined and split episode files against confirmed mappings. Validate numbering with actual library metadata.
- Compare the remaining Kodi submenu functions and genre icons with the remote workflow. Check hero art at device resolution.
- Evaluate more replay routes only with a provider that documents them. Retain the one-connection default.
- Review device measurements before changing playback memory limits or adding another player. Keep recording, multiview and speculative downloads outside the current scope.
- Track the nine remaining modules with no adapter and the five partial anime integrations in [the coverage file](PROVIDER_COVERAGE.csv). Prefer documented search interfaces and a supported indexer where available. Review saved account scope, direct formats and anime coverage before expanding searches.
- Decide separately on Fire TV Home replacement.

