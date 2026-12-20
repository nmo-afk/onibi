# Onibi 1.0.4-dev build

20 December 2026 · Android version code 10004 · Fire TV · Built and signed, application testing pending

[Download the standard APK](../dist/Onibi-1.0.4-dev.apk)

The standard APK uses `tv.onibi.app`. This is a non-debuggable Android release build signed with a new local development certificate. It includes the public discovery endpoint and Trakt client ID from the supplied 1.0.0 build. Personal account credentials, the local properties file and signing keys stay outside the repository.

**Keep the existing installation.** The supplied 1.0.0 APK has a different signing certificate. Android cannot install this build over that APK. An in-place upgrade requires the original signing key. Do not uninstall 1.0.0 to work around the mismatch. The separate Onibi Test APK uses `tv.onibi.app.test` and its own app data. It can coexist with the standard app. It cannot inherit the standard app's logins or watch history.

## Package details

| Item | Value |
| --- | --- |
| Standard APK SHA-256 | `74f14501d59b6ead55e915bb0ee0615b9c4d1e15a8e6d03fce7527977a02cc00` |
| Side-by-side APK SHA-256 | `48706804d4200cc4f46d542c309117511072abfa58433dfef1b4218902d562e0` |
| Current signing certificate SHA-256 | `062a3555ec81db49acd6aa3ccbb5c706b2fbf2dd8400d3761518f375f2ad7b59` |
| Supplied 1.0.0 certificate SHA-256 | `8830f00853065c6ce010604528ad4a1f675b771b60a9f8e37769fcb93de1bb60` |
| Build tools | JDK 17, Gradle 8.9, Android SDK 35, Build Tools 35.0.0 |
| Android API levels | Minimum 26, target 35 |

## Build scope

The owner approved packaging and a push to main. The build assembled the standard release and the optional side-by-side debug package. APK metadata and signing certificates were inspected. No automated tests, lint, app launch, provider calls, ADB, Fire Stick checks or deployment took place. The source includes the pending regression tests. The offline playback clip and browsing diagnostics remain available from Settings.

To assemble the same two variants without running the test suite, provide the public defaults locally as described in the [README](../README.md) and run the following command with JDK 17.

```sh
./gradlew -PonibiSideBySide=true :app:assembleDebug :app:assembleRelease -x test -x lint -x lintVitalRelease -x connectedAndroidTest
```

The release task produces an unsigned APK. Sign that output with the intended installation's key using Android Build Tools. A new build can have a different digest. See [the development handover](DEVELOPMENT_1.0.4.md) for provider limitations and [the test plan](FIRE_TV_TEST.md) for deferred work.
