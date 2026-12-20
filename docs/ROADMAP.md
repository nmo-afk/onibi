# Onibi roadmap

The current source is **1.0.4-dev**, version code 10004. [Development notes](DEVELOPMENT_1.0.4.md) list what changed. The previous personal package was **1.0.0**, version code 10000. See [the release notes](RELEASE_1.0.md) and [test plan](FIRE_TV_TEST.md).

The signed [1.0.4-dev package](BUILD_1.0.4.md) uses a new development certificate. Keep the original signing key requirement for in-place upgrades.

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

