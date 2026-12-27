# Onibi 1.0.7 · Step 11.1

## Live TV

Search and guide controls stay above the scrolling channel list. Press **Left** from a group or channel to focus the top controls. **Down** returns to the previous row. **Rewind** still goes to Now Playing.

The first daily refresh after the upgrade rebuilds channel details and guide matches while keeping the saved guide available. Onibi accepts more Xtream time and icon fields, same-server XMLTV links advertised by M3U playlists and additional image URL formats. Manual guide choices take priority. Exact IDs win over name matching. The matcher uses channel and group regions to distinguish local editions, keeps time shifts separate and leaves ambiguous matches unresolved.

A short Xtream schedule can fill missing current listings. A failed channel lookup no longer stops the remaining channels on the page. Rate limits still apply. Missing or blocked logos use the guide artwork, known channel artwork or initials. Provider coverage, daily refresh timing and availability of individual station images need confirmation on Fire TV.

## Catalogue navigation

The existing seven-column grid builds pages of up to 49 distinct titles. Short, mixed or overlapping provider responses can contribute to the same page. Earlier pages stay stable when you return from details. A partial page can continue from the last successful response.

- Browse genres, providers, networks, years, decades, content ratings, languages, sorting and title searches with the available metadata services. Decades work through the relevant years.
- Choose **View all** at the end of a shelf. Trakt, AniList, custom lists, Watch later, saved title results and history use the same grid.
- Choose **Browse by studio** on a matched film or series. Anime has an additional Studios row and paged charts, seasons and upcoming airings.
- Each service’s own catalogue limits, account access, region and availability still apply. Local collections only show saved titles. An unavailable remote catalogue can fall back to labelled saved results.

## Spotlight

At the 960 × 540 dp test size, expanded Spotlight grows from 202 to 404 dp. It keeps the artwork, synopsis, selection and carousel behavior and makes room for the shelf when focus moves down.

## Coverage

The offline tests include fixture requests for the built-in TV and film genres, networks and providers, studio and date filters, mixed search pages, missing and ambiguous guide IDs, logo fallbacks, interrupted imports, deep remote navigation and large provider files. Native Android renders cover Spotlight and channel navigation. The player, source resolution and TorBox request safeguards were left unchanged.

## Verification

254 automated Playback tests passed offline with no failures, errors or skips. Android lint, live service checks and physical Fire TV testing were outside this run. See the [device checklist](FIRE_TV_TEST.md).

## Packages

Android version code **10020**. Both packages retain the previous application IDs and signing certificate. Choose the same variant already installed.

| Package | Application ID | SHA-256 |
| --- | --- | --- |
| [Onibi-Playback-1.0.7-step11.1.apk](../dist/Onibi-Playback-1.0.7-step11.1.apk) | `tv.onibi.app.playback` | `8174272e93813709105905fbd4df620fb533e3f2637615c9b3156b65f51752f1` |
| [Onibi-1.0.7-step11.1.apk](../dist/Onibi-1.0.7-step11.1.apk) | `tv.onibi.app` | `79e5649710ac31202edfd35566ba54f31acc6e13bf7dc8b40e6e27ef44d659cd` |

Signing certificate SHA-256 `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940`.
