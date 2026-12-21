# Onibi 1.0.5-dev playback handover

21 December 2026 · Version code 10005 · [Signed packages](BUILD_1.0.5.md)

This pass starts from the 1.0.4-dev main tree at `860379b582bf636c069e78f9aae6b7828734345c`. It leaves the live TV interface and redesign for the next pass. The [provider inventory](PROVIDER_COVERAGE.csv) still separates partial adapters, account requirements and missing implementations.

## From the detail page to a playable file

- **Find the right title** replaces a dead end for catalogue titles missing a usable IMDb ID. Retry the original TMDb lookup, check the same ID through connected Trakt or search for an alternative spelling. The confirmation includes the year and IDs. Choosing a different edition opens its own history. Direct library and file browsing remain available.
- The source picker offers **Recommended**, **Provider priority**, **Highest resolution** and **Smallest file**. Unknown sizes sort last in size mode. Language and codec tags are hints. Only an unambiguous codec tag and a populated Android decoder list can trigger the missing decoder warning. Manual choice remains possible. Device support for a codec profile, bitrate, HDR and audio still needs confirmation.
- **Play best verified match** respects the filter, file status, resolution limit and edition check. A provider-only label or an unverified title can never authorize autoplay. Movies still open the picker by default. Enable automatic movie playback in Settings to change that.
- After ten seconds of actual playback on a checked file, Onibi remembers an opaque provider fingerprint for the edition or season. A custom provider order takes precedence. A manually preferred pack still requires a matching episode.
- The source picker remembers failed files for the current search and keeps other results available. **Retry one provider** is a manual action for a failed or timed-out index, anime site or manifest. Rate limits, account libraries and TorBox are excluded. Automatic fallback retains its original opt-in, attempt cap, and restrictions on errors, direct links and first frame.
- **Playback details** shows public title identifiers, episode numbering, time to first result, counts, decoder hints and the last classified error. The dialog omits provider labels, account details, file names and links. During playback, Up shows timing, selected formats and any classified error.

## Anime

- Reopening a released match can reuse the saved route when its mapping revision still applies. Corrections and confirmed seasons keep precedence. For a different episode, the active screen can reuse released rows from one recent season response for up to an hour. Every episode still requires matching coordinates. This does not fetch upcoming episodes in the background.
- If TMDb provides a title without an IMDb field, an explicit matching AniBridge entry can supply it. Conflicting IDs remain blocked. A match based solely on an alternate anime name in a TorBox library requires manual review.
- An unverified mapping offers **Find direct anime sources**. Only enabled anime sites and manifests that advertise compatible anime IDs can participate. Onibi requests one supported ID per manifest. It filters out magnets, pending links and direct TorBox hosts in this mode. The viewer confirms the result. The manual session cannot create a saved match, start autoplay, scrobble or update local episode progress.
- **Settings → Audio and subtitles → Anime** sets the preferred anime audio. English dub and Japanese with subtitles are options. Picking Japanese uses the existing subtitle order or English if none is configured. Forced and disabled subtitle modes still apply.
- The five partial site adapters now recognize explicit same-site HTTPS video and HLS sources, including query-bearing media links. Each playlist, key and segment must stay on the same origin. Selected local subtitles remain available. No script execution, embedded-player extraction or cross-site video forwarding is provided. Browser viewing stays outside Onibi progress.

## Guardrails and remaining work

The TorBox library and direct playback clients, request serialization, persisted cooldown, cached-file requirement and manual pack controls remain in place. No warming, background link resolution, automatic cache probing for each result or queued playback of a future episode was added. Public searches still send queries to enabled providers.

Build and package inspection only. The owner will handle device verification. Live availability, new and existing regression cases, playback recovery, account isolation, codec behavior and remote navigation are unverified. Keep the earlier installation. The UI and IPTV work follows separately.
