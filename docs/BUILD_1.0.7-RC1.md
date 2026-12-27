# Onibi 1.0.7-RC1 · Step 12 integration review

Favourites now query the saved channel IDs directly on typical playlists. Very large sets still preserve playlist order and avoid allocating channel objects for unrelated stations. Android memory pressure now releases decoded channel artwork along with poster caches. Saved logos, settings and the guide stay on disk.

## Baseline and results

The unmodified Step 11.1 tree on main passed 254 Playback tests. The consolidated candidate passed 255 with zero failures, errors or skips. The new database regression checks group filtering, hidden favourites, ordering and a set of 1,050 saved stations. Both release variants assembled. The Android package names, version codes and signing certificates were checked on the signed outputs.

The test suite covers saved navigation, catalogues, provider selection, direct playback guards, episode continuation, progress and large guide imports. Inspected native Android test renders of Live TV, the grid, Spotlight, controls, Up Next and idle artwork. These are offline scenarios. Physical remote, memory pressure during real playback, live account writes and the owner's channel coverage are still device checks. Android lint was run separately from assembly.

## Follow-up from owner testing

Public Trakt calls reproduced two Horror results on the popular endpoint. The ABC numeric network filter also returned unrelated shows. Mapped anime can reach Trakt through the episode scrobble path. These are follow-up fixes for the next build. Avoid testing anime tracking on RC1. No history was modified.

## Packages

Version code 10021. Use the same application variant already installed. Both retain the previous certificate.

| APK | Application ID | SHA-256 |
| --- | --- | --- |
| [Onibi-Playback-1.0.7-RC1.apk](../dist/Onibi-Playback-1.0.7-RC1.apk) | `tv.onibi.app.playback` | `1ceb3ac0431354fe4616d16ce584d6fe5d4261b83d73e32956fb858f542b6610` |
| [Onibi-1.0.7-RC1.apk](../dist/Onibi-1.0.7-RC1.apk) | `tv.onibi.app` | `6485e3c5e50d3dde701af4de61b6c5c8821f11dffbd45238f164c19e081ba4f1` |

Signing certificate SHA-256 `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940`.
