# Updating Onibi Playback on Fire TV

Enter **3067054** in Downloader or use the [permanent APK download](https://github.com/nmo-afk/onibi/releases/latest/download/onibi.apk). Choose **Install** over **Onibi Playback** and check the small version number under ONIBI. Keep your existing app installed so it retains your data. Save the original link or code, since the final redirect expires.

Starting with 1.1.0, Playback checks GitHub when the home screen gains focus. After a successful check it waits an hour before checking automatically again in the same process. New releases download in the background. Onibi checks the file size, SHA-256 digest, app identity, higher version code and matching signing certificate before offering the update. Choose **Install** or **Later**. If Fire TV asks, allow installs from Onibi Playback and confirm the update in the system installer. You can return to **Settings → Check for updates** to retry or use Downloader as a fallback.

This feed targets `tv.onibi.app.playback`. Standard Onibi uses `tv.onibi.app` with separate data and manual APK updates. Both can remain installed.

## Publishing

Every push to main starts [Publish Onibi Playback](../.github/workflows/playback-release.yml). The build job tests the backend, builds Playback and runs its Android tests and lint. The standard package and local builds retain their declared version. The workflow uses the higher of the source version code and the last published Playback code plus one. The 1.1.0 baseline is code 10031. Published Playback builds increment the last version component with the code, so 10032 becomes 1.1.1. Failed builds do not consume a version.

The publishing job starts on a clean runner. It checks the unsigned file digest, package name, Fire TV launcher, minimum SDK and version before signing. It verifies the existing Onibi signing certificate, alignment and signed manifest. It uploads `onibi.apk` to a draft with its own tag, then downloads the draft asset for a byte comparison. The job checks the branch head and current release code again before making the draft the latest public release.

Keep the latest release reserved for Playback. The workflow reads its `playback-<code>-…` tag and fails closed on an unexpected format. A failed run leaves the previous release in place. A failed upload can leave an unpublished draft. Review the [Actions log](https://github.com/nmo-afk/onibi/actions/workflows/playback-release.yml), correct the issue and rerun the workflow from main. A manual dispatch is also available on main.

## Credentials

Repository Actions secrets hold the original PKCS12 keystore as `ONIBI_SIGNING_P12_BASE64`, its password as `ONIBI_SIGNING_PASSWORD` and the existing public Trakt client ID as `ONIBI_TRAKT_CLIENT_ID`. Keep signing files and passwords out of Git and build artifacts. Keep an independent private backup of the original key. Restrict changes to the release workflow to trusted maintainers. The production TMDb read token stays on the dedicated backend.
