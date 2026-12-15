# Onibi roadmap

The current source milestone is **0.6.0-dev**, version code 7. See [the implementation notes](RELEASE_0.6.md) and [test plan](FIRE_TV_TEST.md).

## Before release

- [ ] Obtain approval for the test pass, then compile, run offline tests and review lint.
- [ ] Resolve any failures and verify account isolation, focus, edition checks and request limits with local fixtures.
- [ ] Confirm Fire TV remote navigation, playback, memory use, audio and recovery on the target Stick.
- [ ] Confirm supported provider features with authorised accounts. Record unsupported playback formats, guide gaps and archive behavior.
- [ ] Choose the final version, review signing and distribution settings, and produce a release package after validation.

## Follow-up decisions

- Consider a phone-assisted AniList sign-in if an appropriate registered application is available. Keep manual matching for ambiguous titles.
- Evaluate more replay routes only with a provider that documents them. Retain the one-connection default.
- Review device measurements before changing playback memory limits or adding another player. Keep recording, multiview and speculative downloads outside the current scope.
- Decide separately on native scraper integrations and Fire TV Home replacement.

