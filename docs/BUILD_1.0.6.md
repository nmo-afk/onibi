# Onibi 1.0.6 for Fire TV

21 December 2026 · Version code 10006 · Minimum API 26 · Target API 35

**Install [Onibi Playback](../dist/Onibi-Playback-1.0.6.apk) on the Fire Stick.** Keep the original 1.0.0 installation. You can skip 1.0.5-dev entirely. If you already installed Onibi Playback 1.0.5-dev, Android should offer an update and keep that app's data. A first installation of Playback starts with its own logins, settings and history.

| APK | Application ID | When to use it |
| --- | --- | --- |
| [Onibi Playback](../dist/Onibi-Playback-1.0.6.apk) | `tv.onibi.app.playback` | Alongside 1.0.0 or over Playback 1.0.5-dev |
| [Onibi](../dist/Onibi-1.0.6.apk) | `tv.onibi.app` | Fresh standard installation or over standard 1.0.5-dev |

Both packages contain the same features. The signing certificate matches the [1.0.5-dev build](BUILD_1.0.5.md). The standard APK cannot upgrade 1.0.0 or 1.0.4-dev in place because those versions have different signing certificates.

## SHA-256

| Item | Digest |
| --- | --- |
| Playback APK | `8b95efa55d7898d51cda25491e28e2fe625eb209bb5c3b35862f0768bf4a0b7a` |
| Standard APK | `a5fb69fb57a1173042b3235915d238b33d4c4876138355248e15b6959495e139` |
| Signing certificate | `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940` |

## Packaging

Both variants assembled with Gradle 8.9, JDK 17, Android SDK 35 and Build Tools 35.0.0. To repeat the assembly with cached dependencies and the [local configuration](../README.md), use the following command.

```sh
./gradlew --offline --console=plain --max-workers=4 :app:assembleRelease :app:assemblePlayback -x test -x lint -x lintVitalRelease -x lintVitalPlayback -x connectedAndroidTest
```

Sign the unsigned APKs from `app/build/outputs/apk` with the same private key for future updates. Keep signing credentials and local configuration outside version control.

Package metadata, TV launcher entries and signatures were inspected. No automated tests, lint, app launch, live service calls, ADB, deployment or Fire Stick checks ran for this build. See the [owner's checklist](FIRE_TV_TEST.md) and [feature notes](DEVELOPMENT_1.0.6.md).
