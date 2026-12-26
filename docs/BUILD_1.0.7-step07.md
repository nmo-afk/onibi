# Onibi 1.0.7 · Step 07

## Returning to the player

While browsing with a saved playback session, press **Rewind** to jump directly to **Now Playing**. Press **Select** to return to the video, **Right** for Stop or **Down** to restore the previous row. The player retains normal seek controls. The TV guide still uses Play/Pause to tune the highlighted channel. Returning to live TV reconnects at the live edge.

## Live TV

- Open a connected playlist and choose **Manage categories**. Filter names, tick or untick rows and press **Right** to reach **Save and refresh**. **Reset defaults** updates the draft before saving. Choices are stored separately for each connection.
- The [Strong 8K reference list](https://ottiptvprovider.com/8k-strong-gold-71/channels) contained 794 categories. The offline check enabled 175 by default, including 86 US, 81 UK, LA Colombia, three 4K groups, two tennis groups, horse racing and Relax. The other 619 were excluded. Individual subscriptions may differ. Unknown categories start enabled. Asia-labelled and on-demand groups stay excluded. Additional checks cover 8K Sports and CS Christmas.
- Add or remove a channel in the list, in search results or through **Menu** in the guide. Select **Favourites** to browse saved channels. An individual favourite can be kept when its group is disabled.
- IPTV supplies live TV, the programme guide and supported catch-up. The IPTV movie and series sources, catalogue, playback routes and configuration options have been removed. Scheduled 24/7 channels remain live TV. TorBox request safeguards are unchanged.

## Refresh and storage

Fire OS schedules a daily job for configured live connections. Onibi also checks for overdue data at startup and while the home screen is active. Automatic refresh is on by default and can be disabled in Settings. Job timing depends on network access and Fire OS. Live streams are opened only on demand.

Onibi reads the provider feed in batches, keeps the previous usable data through incomplete imports and stores matching XMLTV listings for up to seven days back and three days ahead. A provider can still send the whole channel list or XMLTV file. Filtering reduces local storage and guide work. The decompressed limits are 512 MiB for a live playlist and 2 GiB for XMLTV. Staging requires free local storage. Static HTTPS logos from the playlist or XMLTV are cached up to 24 MiB per connection. The initial refresh preloads a small set of eligible logos and more are fetched as they appear.

## Verification

223 automated Playback checks passed offline with no failures, errors or skips. Generated inputs covered 50,001 Xtream channels, 20,001 M3U channels and 300,001 XMLTV listings. The suite also covers old database migration, interruption recovery, filtering, favourite persistence, category editing, remote focus on a second page of live channels and playback regression checks. Actual channel availability, logo coverage and Fire TV behaviour require the device and subscription.

## Packages

Built on 26 December 2026. Version name `1.0.7-step07`, Android version code `10017`. Use the variant that matches your [previous installation](BUILD_1.0.7-step10.2.md).

| APK | Application ID | SHA-256 |
| --- | --- | --- |
| [Onibi-Playback-1.0.7-step07.apk](../dist/Onibi-Playback-1.0.7-step07.apk) | `tv.onibi.app.playback` | `e714a2ab614b0889552cd0a6d309f16d2bec5c6625c6e1f9da746300bcdd20f9` |
| [Onibi-1.0.7-step07.apk](../dist/Onibi-1.0.7-step07.apk) | `tv.onibi.app` | `e1277b94abf1ff803816e4d6454523640d2dcf6fcdc9d59d2ab8174b74334b04` |

Signing certificate SHA-256 `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940`. Both APKs were built offline and checked for package ID, version and the same signing certificate as the previous checkpoint. Lint, Fire TV hardware and live service checks were outside this run. See the [device checklist](FIRE_TV_TEST.md) and [roadmap](ROADMAP.md).
