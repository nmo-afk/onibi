# Onibi

<img src="app/src/main/res/drawable-nodpi/onibi_icon.png" alt="Onibi application icon" width="100">

**A native, remote-first media application for Fire TV.**

![Status](https://img.shields.io/badge/Status-Development_source-orange)
![Version](https://img.shields.io/badge/Version-0.6.0--dev-blue)
![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white)
![Platform](https://img.shields.io/badge/Platform-Fire_TV-232F3E)
![Android](https://img.shields.io/badge/Android-SDK_35-3DDC84?logo=android&logoColor=white)
![Media3](https://img.shields.io/badge/Playback-AndroidX_Media3-555555)
![Gradle](https://img.shields.io/badge/Build-Gradle-02303A?logo=gradle&logoColor=white)

## About the Project

Onibi is a personal media application for Fire TV designed around the remote. Movies, television, anime and live TV share one application, with 23 original home rows and an Otaku-derived anime layout.

**0.6.0-dev is a source milestone.** The build and device test pass is pending approval. Existing 0.5.1 APKs predate these changes.

Onibi integrates with external media services for discovery, metadata, watchlists and viewing progress. It also provides configurable playback through AndroidX Media3 for compatible media sources. With a configured TMDb connection, TV Shows and Movies load trending and popular titles before sign-in. Anime uses public AniList data. Personal lists appear after connecting the relevant account. The home screen labels offline samples.

## Features

| Area | Functionality |
| --- | --- |
| Movies and television | Public TMDb discovery, Trakt watchlists, recommendations and viewing progress |
| Anime | AniList discovery, account lists, confirmed season and part mappings |
| Metadata | TMDb artwork, poster fallback, title logos, summaries, ratings, genres and search |
| Live TV | Saved XMLTV guide, channel corrections, catch-up, sports filters, reminders, channel switching and an optional backup login |
| Playback | Media3, progressive source selection, startup fallback, local resume, audio and subtitle controls, and playback stats |
| TV navigation | Search all, personal lists, editable home rows, focus restoration and browsing diagnostics |
| Account configuration | Device-based connections with Android Keystore encryption |

**Settings → Browsing diagnostics** shows recent remote navigation times, image failures and cache usage. Auto selects a lighter mode on devices with limited memory. You can also choose Light or Full manually. This only changes browsing.

## Choosing the right version

Onibi checks available IMDb IDs, release years, version labels and episode numbers. *Ghosts* (US and UK) and *Avatar: The Last Airbender* (animated and live action) have extra rules. Their uncertain matches remain manual. **Provider match** means Onibi is relying on the provider’s response to the title query. Enable **Require edition evidence for all autoplay** in Settings to restrict autoplay across the whole catalogue.

For a confirmed TorBox magnet source, open **Menu** during playback and prefer that pack for the season. Onibi saves a fingerprint tied to the IMDb title and season. This helps when the same pack appears again. It does not preload episodes. Metadata checks cannot guarantee the content of a mislabelled link.

## TorBox and autoplay

On a fresh install, autoplay and **Try another source if playback cannot start** are off. With autoplay on and fallback off, Onibi tries a single source. A TorBox magnet selection can add an already cached torrent to the account, read its files once and request one playback link. The player asks for an explicit new choice if that fails. Onibi never warms a stream or queues a future episode. Resolving one file can require several API calls. If you previously switched fallback on, turn it off in Settings to keep the single-source limit.

Onibi sends one TorBox API request at a time per installation. After HTTP 429 it stops automatic selection and pauses TorBox API access for at least one minute, honouring longer Retry-After values. When the wait ends, another request requires a new action. The player also stops on a 429 from the video server. Other apps, devices and third-party providers can still use the same account.

## Sports on live TV

**My Sports** looks for Liverpool, San Francisco 49ers, Colombia, Boston Red Sox, LA Lakers, Real Madrid, Atlético Nacional, Borussia Dortmund, Formula 1 and major combat cards. Numbered UFC cards and labelled headline fights are included. Use **Manage My Sports** to disable a default team or add your own names and spelling variants.

**Sports** has NFL, NBA, MLB, UFC, Boxing, other combat sports, Formula 1, European competitions and international football. **Top 5** combines the Premier League, La Liga, Bundesliga, Serie A and Ligue 1. You can also open a single league.

Use **All saved listings** for the full sports board. Choose the next 24 hours, live now or the next two hours. Select an upcoming event to toggle a reminder. Reminders appear in Onibi browsing screens from five minutes before kickoff.

For a smaller lookup, choose a channel group or Favourites. Each page checks eight channels, using up to twelve short guide entries per channel for the next 24 hours. Next channels checks the next eight. Results depend on listing coverage. Alternate spellings, accents and abbreviations are recognised where possible. Competition filters work best with explicit league labels. Select a listing to see its feeds.

## Current Development Status

The [development notes](docs/RELEASE_0.6.md) explain the new settings, saved data and remaining dependencies. The [test plan](docs/FIRE_TV_TEST.md) separates offline checks from device and account checks. No results have been recorded for this development version.

## Project Documentation

[Fire TV test guide](docs/FIRE_TV_TEST.md) · [Roadmap](docs/ROADMAP.md) · [Changelog](docs/CHANGELOG.md)

## Getting Started

- [Connect your services](#connect-your-services)
- [Build locally on Windows](#build-locally-on-windows)
- [Try it on Fire TV](#try-it-on-fire-tv)
- [Current scope and remaining work](#current-scope-and-remaining-work)

Only configure services and media sources you are authorised to access. Enter credentials on the device rather than committing them to the repository.

---

## Connect your services

Open **Settings** from Onibi’s top bar. Connections are encrypted on the Fire TV with Android Keystore. Enter credentials on the device.

1. **TMDb metadata.** If your build has a configured backend, choose **Verify read access** in TMDb settings. For a direct connection, enter your **API Read Access Token** from [TMDb API settings](https://www.themoviedb.org/settings/api). Onibi adds available posters, backdrops, summaries, ratings, and genres to titles from Trakt. Public rows supply poster and backdrop paths for the full page. Trakt cards can load missing art as they come into view. Episode cards retain their own episode details. **Search Movies** and **Search TV Shows** also look up titles in TMDb once connected.
2. **Trakt.** Register a Development app at [Trakt’s developer settings](https://app.trakt.tv/settings/apps/api/new). Use `urn:ietf:wg:oauth:2.0:oob` as the redirect URI. Enter the public client ID and the exact registered URI in Onibi, then authorise the device code on your phone. Watchlist, recommendations, trending and in-progress lists are available from **Browse Trakt**. Play tracks progress in Trakt once the stream starts. In-progress entries can resume their saved position.
3. **TorBox.** For a paid plan, choose **Get a device code**, enter the code on your phone, then select **Check authorisation** on the TV. You can also enter your existing API key for features included in your plan. You can browse and play available video files in your TorBox torrent library.
4. **Stream providers.** Add the HTTPS manifest URL for each compatible Stremio stream provider you use. You can enable, disable, or reorder providers. Choose **Play** to use your movie or episode autoplay preference, or **Choose a source** for manual selection. Playback preferences also cover a resolution cap and a fallback for failed resolution or permanent startup errors. Autoplay prefers the configured order by default. Enable fastest provider in Settings to use results as they arrive. Check TorBox library offers manual file matches. HTTPS streams go to the player directly. Magnet or hash results need an available cached file through TorBox.
5. **Xtream Codes.** Enter your provider’s server URL, username, and password in Onibi. The **Live TV** tab opens channel groups, favourites and listings. Down opens the channel list during live playback. Menu opens audio and subtitle controls. Choose an HTTPS server URL when the provider offers one.
6. **AniList.** The single **Anime** section follows the saved Otaku layout. Seasonal, trending, popularity, ratings, favourites, and genre discovery are public. Enter an OAuth access token from your registered AniList app for **Next Up**, **Current**, **Rewatching**, and **Plan to Watch**. For series, confirm a TMDb match, season, first episode and part length. Onibi keeps the provider episode number separate from the number sent to Trakt.

For Trakt and TorBox, scan the activation QR code when shown or open the displayed address on your phone. Enter the user code and choose **Check authorisation** on the TV. Onibi generates the QR locally using [ZXing Core](https://github.com/zxing/zxing).

Trakt device codes and token refresh use `auth.trakt.tv`. Watchlists and viewing progress use `api.trakt.tv`. The TV flow needs your device approval and public client ID.

Media3 plays the bundled preview, resolved HTTPS media, and compatible live Xtream streams. Use **Select** to pause or resume, left and right to seek in on-demand media, and **Back** to return.

## Build locally on Windows

Install Android Studio and use SDK Manager to install Android 15 (API 35), Android SDK Build-Tools 35.0.0, and Android SDK Platform-Tools. Use JDK 17 for Gradle. Open this checkout in Android Studio or set `ANDROID_HOME` and `JAVA_HOME` in your terminal.

From the repository root, run this command in PowerShell.

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

On Linux or macOS, run `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`. The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`.

The first run of the Android view tests downloads the Robolectric Android runtime. The tests use local fixtures.

To prefill a public Trakt client ID in your debug APK, add `traktClientId=YOUR_PUBLIC_CLIENT_ID` to `.onibi-local.properties` at the repository root. The file is ignored by Git and the ID is included in the debug APK.

Add `tmdbBackendUrl=https://YOUR-SITE.netlify.app/api/tmdb` to the same file to configure a Mokumokuren-compatible metadata backend for your debug APK. The backend reads its `TMDB_READ_TOKEN` from its server environment. Onibi needs the HTTPS URL and uses the backend for discovery, title details, catalogue search and episode browsing. Saving a token on the Fire TV selects direct TMDb access, which also supports lookups by IMDb ID.

## Try it on Fire TV

Enable ADB debugging on the Fire TV Stick. Connect to the device on your local network, accept the prompt on the TV, then install the APK.

```powershell
adb connect FIRE_TV_IP:5555
adb install -r .\app\build\outputs\apk\debug\app-debug.apk
```

Open **Onibi** from Apps. The optional debug build with `-PonibiSideBySide=true` installs as **Onibi Test** and keeps separate settings. Use [the Fire TV test guide](docs/FIRE_TV_TEST.md) for installation, first launch, focus checks and the player controls.

## Current scope and remaining work

Configure the stream providers you use after installing Onibi. This build implements the configurable title search, ranking, source selection, and TorBox handoff through the supported provider interface. Native equivalents for Gears’ individual scrapers and its provider catalogue are still open.

To check metadata on the Fire Stick, open a trending movie with TMDb configured. Connect Trakt to check a personal **Movies Watchlist** entry. To verify the same title through playback, use a configured provider with a matching source and authorise TorBox if it returns a cached file. The independent **TorBox library** screen can verify playback of an available file in your account.

Live sign-in, playback, catch-up routes and device performance need verification on the target Fire TV Stick. AniList sign-in still uses a user-supplied OAuth token. Fire TV Home replacement is a separate project track.

## References

[ARVIO](https://github.com/ProdigyV21/ARVIO) informed the source picker, cached guide, playback recovery, sports, progress and home row designs. These features use Onibi’s Kotlin and Media3 code. No ARVIO binaries, artwork or hosted services are included.

[Aura TV](https://github.com/cookedzera/aura-tv) informed the browsing delay, image fallback, low-memory mode and remote navigation tests. Onibi uses its own Kotlin implementation. The [ZXing licence](app/src/main/assets/licenses/zxing-core.txt) is included in the APK.
