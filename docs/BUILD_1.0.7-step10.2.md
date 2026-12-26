# Onibi 1.0.7 · Step 10.2

## Live TV

The top navigation now leads from Live TV straight to Search. The separate Sports tab, My Sports listings, team editor, spelling variants, league filters and related shortcuts have been removed from Xtream, M3U, Settings and the library. Onibi no longer reads the old team preferences or scans the guide for favorite teams. Existing data on the device is left in place.

Channels and groups that your provider calls Sports still appear. Search by channel name, number or programme title. The saved guide, Now & next, Favourites, reminders and channel switching remain available. Search and the guide share the same handling of accents and non-Latin text. The provider catalogue also uses the shared text comparison while retaining its ID, edition and year checks.

This checkpoint keeps the [Step 10.1 player changes](BUILD_1.0.7-step10.1.md). The next Live TV work focuses on large guide imports, saved listings and logos, then search and moving between results and the guide. Those improvements remain planned.

## Offline checks

All 205 tests passed in the Playback variant. Navigation checks covered the order of the home tabs, both first-use setup choices, Xtream search and guide routes, a provider group named Sports and the Settings shortcuts. Local guide tests covered search, duplicate feeds, different start times, programme reminders and channel selection beyond the first page. The tests use local data and simulated remote input.

## Packages

Built on 26 December 2026. Version name `1.0.7-step10.2`, Android version code `10016`. Use the variant that matches your [previous installation](BUILD_1.0.7-step10.1.md).

| APK | Application ID | SHA-256 |
| --- | --- | --- |
| [Onibi-Playback-1.0.7-step10.2.apk](../dist/Onibi-Playback-1.0.7-step10.2.apk) | `tv.onibi.app.playback` | `51ab7747d7880ab3c36cc15551c84049b4a42b89e647acfee0c1d64ff380cf0d` |
| [Onibi-1.0.7-step10.2.apk](../dist/Onibi-1.0.7-step10.2.apk) | `tv.onibi.app` | `b8240fbbb51482c85447caee224d89ab2d352a57632c740d14f8c193ad97a2e0` |

Signing certificate SHA-256 `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940`. Both APKs were built offline and checked for package ID, version and the same signing certificate as the previous checkpoint. Lint, Fire TV hardware and live service checks were outside this run. See the [device checklist](FIRE_TV_TEST.md) and [roadmap](ROADMAP.md).
