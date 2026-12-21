# Onibi 1.0.7 · Step 1

Built on 21 December 2026. This is the first development checkpoint in the [13-step plan](ROADMAP.md). Runtime verification is pending.

## Updating from 1.0.6

Use the package that matches the installed app. Both builds keep their respective 1.0.6 application IDs and signing certificate. They use version name `1.0.7-step01` and Android version code `10007`.

| Installed app | Update | Application ID |
| --- | --- | --- |
| Onibi Playback | [Onibi-Playback-1.0.7-step01.apk](../dist/Onibi-Playback-1.0.7-step01.apk) | `tv.onibi.app.playback` |
| Onibi | [Onibi-1.0.7-step01.apk](../dist/Onibi-1.0.7-step01.apk) | `tv.onibi.app` |

Playback and standard Onibi store settings separately. Use Playback if you have the original differently signed 1.0.0 installation alongside Playback 1.0.6. Leave installed apps in place to preserve their data.

## TorBox first

- **Choose a source** starts with the connected TorBox torrent library for eligible titles. The picker shows the matching file, quality, size and available format and match details. **Run Scrapers** starts the other enabled providers and keeps the library results available.
- **Autoplay** prefers a verified file from the saved season pack, then the highest allowed resolution and smallest known file at that resolution. A completed check with no eligible match lets other providers run. A failed lookup, timeout or cooldown cannot trigger that automatic expansion.
- The first check defaults to on. Explicitly disabled automatic reads, category exclusions and account boundaries still apply. Onibi reuses the account's ten-minute library snapshot when available. Scanning the snapshot considers later matches even when more than 30 files have matched.
- Direct TorBox playback and its request controls remain in place. Searching saved Usenet and web downloads still requires a separate action. The picker does not prefetch playback links or warm streams.

## Build record

Both packages are non-debuggable. Minimum Android API 26, target and compile API 35. The build used JDK 17, Gradle 8.9 and Android SDK Build Tools 35.0.0. With the Gradle distribution and dependencies cached, the equivalent wrapper command is

```sh
./gradlew --offline --console=plain --max-workers=4 :app:assembleRelease :app:assemblePlayback -x test -x lint -x lintVitalRelease -x lintVitalPlayback -x connectedAndroidTest
```

The signing key is kept outside the repository. Both APK signatures and package metadata were inspected and the signing certificate compared with the corresponding 1.0.6 package.

| Item | SHA-256 |
| --- | --- |
| Playback APK | `3d9472d47218f0c36ea60ce4c06250ce2e7a9e0d38ebb23bad87258320f9ae6c` |
| Standard APK | `01b1cf6d8bfe325d79b214c901c21c5a1dad5cee55954130fbc3c5d1b0585fd0` |
| Signing certificate | `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940` |

## Pending verification

No automated tests, lint, live provider requests, emulator sessions or Fire Stick checks were run for this checkpoint. The following owner checks are deferred until the planned testing stage.

- Open a matching episode in the picker. Confirm the saved pack opens the correct file and backing out starts no other provider searches.
- Open a title with no saved match. Confirm the picker waits for **Run Scrapers** and autoplay can search automatically after a successful lookup.
- Check that similarly named editions, wrong seasons and wrong episodes never autoplay. Check resolution limits and size ordering with multiple eligible files.
- Confirm explicit settings survive the update, a library error does not cause automatic retries and normal direct library playback remains available.
