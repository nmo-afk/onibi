# Onibi 1.0.7 · Step 10.1

## Playback controls

Press Down to open the controls on a movie or episode. The white icons sit over the video and a lavender circle marks the one with focus. The left side handles playback and the right side handles information, audio, subtitles and options. The timeline shows elapsed time, buffering and the total duration.

Next Episode and the remote Next key can request a verified successor before the credits or while paused. They share one metadata lookup. Stop and Back can cancel a pending request. The player keeps the current file open until it has a valid match, then releases it before the next source selection. TorBox request limits and the direct playback path stay in place.

When the controls are open, the countdown stays visible. Up opens the choices and Back cancels autoplay. A confirmed Play When Finished survives reopening the controls. Manual selection, the autoplay preference, the viewing confirmation and episode checks still apply.

## Other fixes

Episode lists explicitly switch to remote selection when focused. Provider install links with parent directory paths are rejected, including encoded forms. Updated tests cover hidden empty rows and same-site MP4 and HLS sources that require manual selection.

## Offline checks

All 202 tests passed in the Playback variant, including 30 player UI checks and 4 episode browser checks. The bundled clip exercised Media3 play, pause and stop commands. The continuation tests used controlled time, playback events and local episode data to check the prompt, cancellation, next-episode matching and a single handoff to the source picker. The 1080p and 720p player renders use bundled landscape art behind the actual controls. They do not verify hardware decoding or delivery of the next stream.

## Packages

Built on 26 December 2026. Version name `1.0.7-step10.1`, Android version code `10015`. Use the variant that matches your [previous installation](BUILD_1.0.7-step10.md).

| APK | Application ID | SHA-256 |
| --- | --- | --- |
| [Onibi-Playback-1.0.7-step10.1.apk](../dist/Onibi-Playback-1.0.7-step10.1.apk) | `tv.onibi.app.playback` | `ca9a9df55a730f6925a415faea53ac9ebba94d84369d6b99a56b8cd295954e08` |
| [Onibi-1.0.7-step10.1.apk](../dist/Onibi-1.0.7-step10.1.apk) | `tv.onibi.app` | `5d7dca6d8f610034dfc4e8c245f44d306fd006d0d0a8c5f9e99bb869e8d99d58` |

Signing certificate SHA-256 `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940`. Both APKs were built offline and checked for package ID, version and the same signing certificate as the previous checkpoint. Lint, Fire TV hardware and live service checks were outside this run. See the [device checklist](FIRE_TV_TEST.md) and [roadmap](ROADMAP.md).
