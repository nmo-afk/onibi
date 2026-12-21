# Onibi 1.0.5-dev playback build

21 December 2026 · Android version code 10005 · Minimum API 26 · Target API 35

**Use [Onibi Playback](../dist/Onibi-Playback-1.0.5-dev.apk) alongside an existing install.** It has its own logins, permissions, local history and settings. Keep 1.0.0 and any earlier development copy in place. There is no need to uninstall them.

| Package | Application ID | Intended use |
| --- | --- | --- |
| [Onibi Playback](../dist/Onibi-Playback-1.0.5-dev.apk) | `tv.onibi.app.playback` | Separate install on the existing Fire Stick |
| [Onibi](../dist/Onibi-1.0.5-dev.apk) | `tv.onibi.app` | Fresh standard install |

Both packages are non-debuggable. They include the same playback code, public discovery endpoint and Trakt client ID. The previous private signing keys were unavailable. Both APKs use one new development certificate, which differs from the 1.0.0 and 1.0.4-dev certificates. The standard APK cannot update those packages in place. Future updates to either of these new packages need the same signing key. The local signing key, password and local configuration are excluded from Git.

## SHA-256

| Item | Digest |
| --- | --- |
| Onibi Playback APK | `3b869d6c0fceabbee6f7ea6dfd57a8d05b7aff9d358c8f37b3dfe6c8a21d3b66` |
| Standard APK | `76eff6d2004fe5a3ff91af768c06d3f5582701bdbef7f7b415d396f85337b519` |
| Signing certificate | `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940` |

## Build scope

Gradle 8.9, JDK 17, Android SDK 35 and Build Tools 35.0.0 assembled both variants. Package metadata and signatures were checked. No app launch, automated tests, lint, live provider calls, device deployment, ADB or Fire Stick testing took place. See [the playback handover](DEVELOPMENT_1.0.5.md) for the changes and limitations.

To assemble the unsigned variants with the same task selection, configure the public defaults in [the README](../README.md) and run the following command.

```sh
./gradlew --console=plain --max-workers=4 :app:assembleRelease :app:assemblePlayback -x test -x lint -x lintVitalRelease -x lintVitalPlayback -x connectedAndroidTest
```

Sign the APKs in `app/build/outputs/apk/release` and `app/build/outputs/apk/playback` with a key you control. Keep the key and its password in secure storage separate from the project.
