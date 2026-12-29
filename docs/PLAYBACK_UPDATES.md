# Updating Onibi Playback on Fire TV

Use the [permanent APK download](https://github.com/nmo-afk/onibi/releases/latest/download/onibi.apk) in Downloader. Bookmark that address or create one code for it. The subsequent redirects point to a particular release and expire, so keep the original address. Run Downloader again to get each update and choose **Install** over the existing **Onibi Playback** app. Keep the app installed to preserve its data.

This download targets `tv.onibi.app.playback`. The standard Onibi app uses `tv.onibi.app` and keeps separate data. Both can remain installed. A new release changes the file that Downloader retrieves. Fire TV still asks you to install the update.

## Publishing

Every push to main starts [Publish Onibi Playback](../.github/workflows/playback-release.yml). The build job tests the backend, builds Playback and runs its Android tests and lint. The standard package and local builds retain their declared version. The workflow uses the higher of the source version code and the last published Playback code plus one.

The publishing job starts on a clean runner. It checks the unsigned file digest, package name, Fire TV launcher, minimum SDK and version before signing. It verifies the RC4 and RC5 signing certificate, alignment and signed manifest. It uploads `onibi.apk` to a draft with its own tag, then downloads the draft asset for a byte comparison. The job checks the branch head and current release code again before making the draft the latest public release.

Keep the latest release reserved for Playback. The workflow reads its `playback-<code>-…` tag and fails closed on an unexpected format. A failed run leaves the previous release in place. A failed upload can leave an unpublished draft. Review the [Actions log](https://github.com/nmo-afk/onibi/actions/workflows/playback-release.yml), correct the issue and rerun the workflow from main. A manual dispatch is also available on main.

## Credentials

Repository Actions secrets hold the original PKCS12 keystore as `ONIBI_SIGNING_P12_BASE64`, its password as `ONIBI_SIGNING_PASSWORD` and the existing public Trakt client ID as `ONIBI_TRAKT_CLIENT_ID`. Keep signing files and passwords out of Git and build artifacts. Keep an independent private backup of the original key. Restrict changes to the release workflow to trusted maintainers. The production TMDb read token stays on the dedicated backend.
