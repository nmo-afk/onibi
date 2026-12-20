# Onibi 1.0.0 for Fire TV

**Personal sideload build, pending validation.** Keep Kodi installed until you have checked the services, editions, remote controls, subtitles and playback formats you use on your Fire TV Stick.

## Package

The application ID is **tv.onibi.app**, version code **10000**. The release variant disables debugging. The personal APK uses the same development certificate as the standard 0.5.1 sideload build for update compatibility. The separate Onibi Test app keeps its own data. A build signed by a different key cannot update this package in place. Do not uninstall an existing copy to bypass an update error without first accounting for local data.

The source and patch are alternatives. The patch applies to nmo-afk/onibi at **9e11db9d0c17942651a212981c90fdf37b0b79f1**. Signing material, local properties, Kodi backups and account credentials are excluded. The personal APK includes the configured public TMDb endpoint and public Trakt client ID. Set these two defaults locally for a comparable rebuild.

## Moving your daily viewing to Onibi

1. Open **Settings → Connections and start screen**. Choose TV, Movies or Anime for startup. Edit Home rows to put your preferred lists first.
2. Check the catalogue and connect Trakt for personal lists and progress. A direct TMDb token is available if the public endpoint does not cover a lookup.
3. Connect the services where your videos are available. Add a compatible HTTPS stream manifest to search beyond the saved library. Authorise TorBox separately for library files and cached selections. Xtream movie and series matches depend on a saved provider catalogue.
4. For live TV, use **Live TV** for Xtream or **Settings → Live playlists and guide** to add one M3U playlist. Enter a direct XMLTV address separately, then choose **Update XMLTV guide**. The grid, channel corrections and sports filters use those saved listings. Catch-up depends on the Xtream provider.
5. For anime, confirm the series, season, part and first episode. Update progress on an existing AniList entry only when you choose the episode and confirm. Trakt uses the original series numbering.
6. Press **Menu** on Home for **My library**. Save films and series locally with **Watch later**. Use **TV app shortcuts** to pin installed TV apps. The library also opens personal files and direct video addresses.

| Remote action | Result |
| --- | --- |
| Focus a poster | The spotlight follows the title. Selected posters with a backdrop expand after a short pause. |
| Menu on Home | Open My library. |
| Select during playback | Pause or resume. |
| Left or Right | Seek in compatible on-demand video. |
| Up | Toggle playback information. |
| Menu in the player | Select audio, subtitles or on-demand speed. For a matched title, switch sources while retaining progress. |
| Down during live playback | Choose a channel from the current block of up to 40. |
| Back | Return to the previous screen. |

## Sources and limits

- Movie and episode autoplay, automatic fallback and stream warming are off on a new installation. Warming is never scheduled. A new installation requires edition evidence for automatic selection. An existing installation retains its preferences.
- **Check TorBox library** is an explicit action. Selecting a provider magnet can add an already cached item to the account. A failed TorBox attempt stops automatic switching. Source counts are provider results, not proof that each file can play.
- Playlist import accepts named HTTP or HTTPS entries with EXTINF metadata, up to 20,000 channels subject to address and size limits. It leaves stream addresses encrypted on the device. Channel labels and guide data are stored in the local catalogue. Prefer HTTPS. A replacement address can change the associated favourites and guide.
- Individual files, folders and SRT or WebVTT subtitles use the system document picker where available. The optional device video browser asks for read access only when selected. Older devices may grant wider storage read access. External subtitles are limited to non-live, non-TorBox video. Codec and audio support depend on the Stick, the connected display and the media.
- Onibi runs native Fire TV screens and uses Media3. Kodi Python add-ons, Gears' individual scraper catalogue, Kodi settings and account tokens are not imported. No SMB or NFS browser is bundled. Fire TV Home remains unchanged.

[Validation plan](FIRE_TV_TEST.md) · [Build instructions](../README.md)
