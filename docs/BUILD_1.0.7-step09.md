# Onibi 1.0.7 · Step 9

**Streaming home**

Put TV Shows, Movies, Anime, Live TV, Sports, Search and Settings on the main navigation. Bring progress shelves forward, combine the two anime tabs, and move saved titles, files and app shortcuts into horizontal rows.

## Navigation

Back from a shelf returns to its tab. Up from navigation can still reach Now Playing. Select Browse rows to jump to a populated row or manage the layout. Open Settings → Home rows and order for saved preferences and custom Trakt lists. Existing custom ordering takes priority over the new defaults.

The spotlight uses a wider image and a darker fade behind the text. Categories, app shortcuts and device files use scalable tile artwork. The Shortcuts shelf remains available while the catalogue is loading. Menu also opens the full library and pinned TV apps. The TV and movie shortcuts filter device lists by the active tab. The direct TorBox library remains separate from title search.

## Anime

The previous Anime Lists start setting opens Anime. The unified tab includes local resume positions, Next Up, Current, Rewatching, Plan to Watch, seasonal charts, trending, genres, most watched and search. The unique rows retain their hidden preferences. The shared rows use the original Anime preferences. Next Up and Current share one AniList query per refresh. Older local progress without a title uses the AniList identifier if there is no matching entry on a loaded shelf.

Sports and Live TV have permanent destinations. When both guide types are available, choose a source. The larger guide and channel import is scheduled after the episode browser.

## Packages

Built on 22 December 2026. Version name `1.0.7-step09`, Android version code `10013`. The previous build was [Step 6](BUILD_1.0.7-step06.md). The version code determines upgrade order, including when roadmap items are completed out of numerical order. Choose the package already installed.

| APK | Application ID | SHA-256 |
| --- | --- | --- |
| [Onibi-Playback-1.0.7-step09.apk](../dist/Onibi-Playback-1.0.7-step09.apk) | `tv.onibi.app.playback` | `15a83c91af80d7e08b856c6d6668b1419b77a592d0253f6d1f2a9bd9efeb23ae` |
| [Onibi-1.0.7-step09.apk](../dist/Onibi-1.0.7-step09.apk) | `tv.onibi.app` | `ef3953b38954a75ceaf911b3f3cb20364931027a7e2530635a559d74cc07ede8` |

Signing certificate SHA-256 `5baa7cf2bc26479172635f99e82833778341fa07a3e2be45e88f2cd0d28e7940`. Offline assembly and package metadata and signature checks only. [Testing](FIRE_TV_TEST.md) including lint, live services and Fire TV is pending approval.
