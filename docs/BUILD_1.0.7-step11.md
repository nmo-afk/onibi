# Onibi 1.0.7 · Step 11

## Trending screensaver

Leave a browsing page idle for two minutes. Onibi alternates full-screen HD landscapes from weekly trending films and TV series. Each includes the title, year where available and synopsis. Short passages stay up for seven seconds. Longer ones get up to nineteen seconds per passage. The photo stays in place until the plot is finished.

Open **Settings → Screensaver → Preview now** to see it immediately. Select **Start when idle** to cycle between one, two, five and ten minutes or Off. Press Select, Back or a direction once to return to the same browsing page.

The screensaver uses Onibi’s existing public TMDb discovery and artwork caches. Missing plots, low-resolution photos and portrait posters are skipped. Playback, parked sessions and device sleep keep their existing behavior. The tests used synthetic titles and local artwork to check the transitions, HD decoding, wake behavior, held keys, loss of focus and interrupted downloads.

## Verification

241 automated Playback tests passed offline with no failures, errors or skips. Android lint, live service checks and physical Fire TV testing were outside this run. See the [device checklist](FIRE_TV_TEST.md).

## Packages

Android version code **10019**. Both packages retain the previous application IDs and signing certificate. Choose the same variant already installed.

| Package | Application ID | SHA-256 |
| --- | --- | --- |
| [Onibi-Playback-1.0.7-step11.apk](../dist/Onibi-Playback-1.0.7-step11.apk) | `tv.onibi.app.playback` | `8238696ba547b4e4ce51a936d7da267108e0fb5742dc91d8640475feb06ca276` |
| [Onibi-1.0.7-step11.apk](../dist/Onibi-1.0.7-step11.apk) | `tv.onibi.app` | `d0b60ed1dda4da8ab16bfd96ce4fa34ae50fe5e06e618c59d7cfbda43d5a3a57` |

Signing certificate SHA-256 `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940`.
