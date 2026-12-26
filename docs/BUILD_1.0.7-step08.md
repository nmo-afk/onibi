# Onibi 1.0.7 · Step 08

## Using this build

Use the Playback APK to update Onibi Playback in place. The standard APK belongs to the original application ID. Leave the existing app installed to retain its accounts, playback history and settings.

- Focus Spotlight and press Left or Right to step through the featured titles. Select opens the title shown. Providers, Recommended and Because You Watched precede in-progress titles on the default TV and movie pages. Saved row orders take precedence.
- Open a genre, network, service or title search. Each page holds up to 49 posters in seven columns. Scroll down to Previous page and Next page. Back from a title restores its poster. Global online search has TV, Movie and Anime tabs. Saved data, channels and listings retain their own result lists.
- Choose Full information in a title's details for the full available description. The compact preview still has a line limit. The ring and bar show progress, the check marks completion, the clock identifies upcoming titles and the play icon indicates what is next. An episode completion applies to that episode. Availability depends on the identifiers and history on file.
- Pause opens the transport strip with Play selected. Up Next stays out of the way during the pause. Direct TorBox playback, request limits and stream selection are unchanged.
- Select a Live TV group for the timeline or use Menu for the channel list. Search recognizes joined channel names as well as spaced ones. Refresh the lineup and guide to import previously missing logo URLs.

## Data and limits

TMDb and AniList supply catalogue pages and poster metadata. Direct TMDb uses a network ID where available. With the bundled metadata service, Onibi tries a matching Trakt network. Where the network lookup is unsupported it can show the service's regional availability from JustWatch via TMDb, labelled on screen. That catalogue can differ from the network's original productions. Some filters use saved titles. A partial provider response may return a short page with a retry button.

Provider icons and IDs use the [TMDb watch provider directory](https://developer.themoviedb.org/reference/watch-provider-tv-list). Service availability data comes from JustWatch. The app checks eligible playlist and XMLTV artwork before looking up recognized UK and US filenames in the [TV Logos directory](https://github.com/tv-logo/tv-logos). It only sends known static filenames to that directory. The channel name and initials remain available when artwork is unavailable. Provider-supplied logos may use HTTP on the same HTTP server and port as the playlist. Other hosts require HTTPS. The existing logo toggle and cache limits still apply.

## Verification

231 automated Playback tests passed with no failures, errors or skips. Offline checks cover 20-result catalogue batches, duplicate or empty pages, recovery after partial failure, the last partial page, category and poster metadata, Spotlight navigation, focus after reading a long synopsis, progress by episode, logo fallback, Live TV guide routing and player controls. UI fixtures use synthetic titles and local artwork. Lint, a physical Fire TV Stick and authenticated provider sessions were outside this run. Verify real poster and channel coverage, guide freshness, stream language and episode transitions with the [device checklist](FIRE_TV_TEST.md).

## Packages

Android version code **10018**. Both signatures and application IDs were checked against Step 7.

| Package | Application ID | SHA-256 |
| --- | --- | --- |
| [Onibi-Playback-1.0.7-step08.apk](../dist/Onibi-Playback-1.0.7-step08.apk) | `tv.onibi.app.playback` | `4f92b47844bcadcdd639daa4e452252d2dd0ba4155b20231d29bb3fbe625c29e` |
| [Onibi-1.0.7-step08.apk](../dist/Onibi-1.0.7-step08.apk) | `tv.onibi.app` | `652a2e06b71f85cef297edceb38c77ce42d2fac9d678826062bc054d0072fb60` |

Signing certificate SHA-256 `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940`.
