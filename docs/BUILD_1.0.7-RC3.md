# Onibi 1.0.7 RC3

28 December 2026 · Version code 10023 · [Previous checkpoint](BUILD_1.0.7-RC2.md) · [Fire TV checks](FIRE_TV_TEST.md)

Use the variant already installed on your device. Both use the same signing certificate as RC2.

## Rows and poster pages

- Move Right through an online title row to load the next batch. The row keeps its initial order and appends unseen titles. Onibi only creates views for a moving window of cards so long lists remain usable on Fire TV.
- Left from the first card wraps to the final card in the row. On rows with **View all** this is a shortcut to the grid. Right on the final card wraps to the first. Moving vertically starts the destination row at its first card.
- Categories and searches use seven columns and seven rows per full page. Onibi carries excess results to the next page, keeps the previous pages for Back, and filters duplicates. Empty or heavily filtered service pages can take several requests. **Continue loading** keeps the current page and cursor. **Retry** resumes an interrupted request.
- A service can still run out of matches, return an unpaged list or restrict results by country, permissions or query shape. For large TMDb discovery queries whose reported page count exceeds 500, the app continues with the same filter by year and removes overlap. This can change sorting past that boundary. Year-specific and search queries remain subject to upstream limits. Local history, in-progress and saved items are limited to the available records.

## Providers, networks and other filters

**Providers** uses JustWatch availability via TMDb for the market shown on the tile. The shared metadata endpoint supports title searches. It uses a bundled directory with 238 TV and 245 movie tiles across the existing US and GB markets. The directory combines the regional examples in the [TMDb API specification](https://developer.themoviedb.org/openapi/tmdb-api.json) with the app's shortcuts and updated service IDs. An installation using a direct TMDb token refreshes provider directories from TMDb. Plans and regional listings can change, so the bundled directory can lag. No subscription credentials are bundled.

**Networks** uses the broadcaster or commissioning service. Onibi asks for the [Trakt network directory](https://developer.trakt.tv/?operation=getNetworksList&section=reference) independently of visible shows and retains common networks and additions from shelf data. A network and a streaming provider of the same name can legitimately contain different titles. A failed network query no longer switches to a streaming provider. The app also reads Trakt [genres](https://developer.trakt.tv/?operation=getGenresList&section=reference) and [US ratings](https://developer.trakt.tv/?operation=getCertificationsList&section=reference), language names from Android, and anime genres, eligible tags and studios from AniList.

In a public US TV metadata check, the old HBO Max provider ID 384 returned zero results. The updated query includes 1899 and 384. Replaying six public response pages each for TV and movies through the compiled app's provider and paging code returned two full 49-title pages in each section. Each set contained 98 distinct IDs, the previous page reopened in order, and both still offered more. The live checks also exposed stale Paramount+, NOW and Discovery+ IDs. Counts vary by date and catalog. These checks did not sign in to personal accounts, run playback or test every tile live.

## Episode playback

- TV and anime episodes show a known air date in the episode list. **Upcoming** stays as the fallback when the date is unknown.
- A released, verified anime episode opens the playback flow from the list. Resume, source, language and verification choices still apply. **Menu → Sources and episode details** opens the edition and manual controls.
- New verified anime episode progress reaches watched at 90%. Regular TV episodes and films retain 95%. Previously saved progress remains untouched until a new save or manual watched decision.
- Up Next uses recognized credits or outro times first. Without a marker, defaults are 30 seconds for TV and up to 90 seconds for anime, capped at the last tenth of a short anime episode. Saved countdown preferences take priority. Playback still waits for the end unless the viewer chooses Play Now.
- A resumed episode checks for a valid intro after the first frame and seeks. Onibi can reuse a validated interval for the same viewer, anime episode, source fingerprint and duration. Online markers are ignored with online timing disabled. Skip Intro still requires a seekable source and an active intro interval.

## Verification

A separate fixture exercised all 483 bundled provider tiles through the compiled discovery client. Each test used six simulated responses containing 109 titles. Every route kept its provider IDs, market and media type across requests and produced pages of 49, 49 and 11 titles in order. This verifies the app's query and page handling. It cannot establish how many live titles a provider offers.

Both Playback and standard builds passed 284 tests each with no skips, failures or errors. The tests include the Fire TV directional keys across multiple windows of providers, previous-page focus, 370 titles in one row, 151-title availability feeds, paging past filtered results and anime playback decisions. Android lint for Playback reported zero errors and 69 warnings, including localization and custom views. Both APKs passed signature, alignment, application ID and version checks.

Fire TV hardware, signed-in service results and the exact timing in the owner's files remain [device checks](FIRE_TV_TEST.md). No personal account data or history was changed during testing.

## Signed packages

| APK | Application ID | SHA-256 |
| --- | --- | --- |
| [Onibi-Playback-1.0.7-RC3.apk](../dist/Onibi-Playback-1.0.7-RC3.apk) | `tv.onibi.app.playback` | `4f5f9244aa4ca8093a3c04cf89a572012e97c1735388cac8a44a1e62d1173a10` |
| [Onibi-1.0.7-RC3.apk](../dist/Onibi-1.0.7-RC3.apk) | `tv.onibi.app` | `bd1f5e637afd6dad7ac3907d6652416d8e94007afd285c8fdd9a8c11405fe424` |

Signing certificate SHA-256 `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940`.
