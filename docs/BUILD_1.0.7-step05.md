# Onibi 1.0.7 · Step 5

Built on 22 December 2026. Both packages use version code `10011` and version name `1.0.7-step05`. The application IDs and signing certificate match [Step 4](BUILD_1.0.7-step04.md). Use the variant already installed on your Fire Stick.

| Installed app | APK | Application ID |
| --- | --- | --- |
| Onibi Playback | [Onibi-Playback-1.0.7-step05.apk](../dist/Onibi-Playback-1.0.7-step05.apk) | `tv.onibi.app.playback` |
| Onibi | [Onibi-1.0.7-step05.apk](../dist/Onibi-1.0.7-step05.apk) | `tv.onibi.app` |

## Returning to a video

Back pauses a working on-demand video after the first picture and returns to browsing. The source picker closes with the player. TV and anime episode lists restore the selected episode. Back during startup still cancels. A failed source can still return to the picker.

Move up to **Now Playing** above the navigation and press Select. Onibi reattaches to the same player, including its position, speed and track selection. Resuming a paused video does not run a provider search, request another TorBox link or prepare a second player. Media3 can still buffer or read from the selected stream. A failed paused session closes and a TorBox 429 still applies the account cooldown.

The app keeps one session in memory. Stop, a different video, a changed account, memory pressure or closing the app can release it. After process loss, use saved progress for titles that support it. Stream URLs stay out of saved state. Live TV releases the stream while you browse. Now Playing tunes the last selected channel at its live edge.

| Remote | On demand | Live TV |
| --- | --- | --- |
| Select or Play/Pause | Pause or resume | Pause or resume |
| Left and Right | Seek on supported videos | Change channel |
| Down | Show controls | Open the channel list when available |
| Up or Info | Show playback details | Show playback details |
| Menu | All options including pack preferences | Show live controls |
| Back | Pause and browse, or dismiss an open dialog | Leave the stream and keep a channel shortcut |
| Stop | End the session | End the session |

In the control strip, use Left and Right to move, Select to choose and Up to return to the picture. More opens all playback options. Play/Pause in the browser resumes the parked session. In the live guide it continues to tune the highlighted station.

## Trakt widget changes

The earlier In Progress widget was derived entirely from pauses. Next Episodes checked three shows from recent history and hid any show with a pause. This left out series between episodes and older titles.

- **In Progress Episodes** uses paged playback records. Distinct pauses in one series stay visible.
- **In Progress** combines active series from watched progress, paused episodes and known next episodes. It includes series without a pause.
- **Next Episodes** combines Trakt’s Up Next and watched progress with locally known episodes. Future dates and finished episodes are excluded. Missing dates leave automatic playback disabled. A paused episode can carry its progress into the next row.
- **Browse Trakt** uses the same TV progress logic. The home screen draws up to 40 cards per row at once. Move through the boundary with Left or Right. The Trakt list has Previous and More controls.
- Episodes without a usable IMDb ID keep their other provider IDs for edition recovery. The changes do not authorize title-only autoplay or change AniList progress.

The implementation follows the [Mokumokuren progress change](https://github.com/nmo-afk/mokumokuren/commit/0a2db8845158eb7450bf3de90e28297545af7669) and [Trakt’s watched progress reference](https://developer.trakt.tv/?section=reference&operation=getSyncProgressWatched). It reads pagination headers and uses bulk progress instead of running a request for every show. A repeated page, unavailable feed, rate limit, or refresh deadline can leave a previous snapshot visible. Use Refresh later if the app reports missing lists. Completed series, hidden entries and TV specials are outside these regular progress rows.

## Package integrity

| Item | SHA-256 |
| --- | --- |
| Playback APK | `33b34dbb9e25ac5a2c693e9559d08f1e1970f99f655ba223ab0c94a9383ad0c5` |
| Standard APK | `4cf08d8e22cfc621163bbe425dc33b53ac473527b2607bfa7a4c014c0796f8fa` |
| Signing certificate | `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940` |

Both production variants assembled offline. Package metadata and signatures were checked. Automated suites, lint, live provider checks and Fire Stick testing remain deferred. The [pending checks](FIRE_TV_TEST.md) cover the new paths. The [release plan](ROADMAP.md) reserves the next-episode countdown, skip controls and continued-viewing prompt for Step 6.
