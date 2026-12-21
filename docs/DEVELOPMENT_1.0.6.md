# Onibi 1.0.6 changes

This build carries forward the [1.0.5-dev playback changes](DEVELOPMENT_1.0.5.md), including direct TorBox playback, its request limits and the existing anime matching flow. The changes below focus on finding something to watch and moving around with a Fire TV remote.

## Live TV

- Open a group or favourites list to see current and upcoming programmes where guide data is available. M3U favourites stay within their playlist. Channels without artwork get a local badge. Optional logos load for visible channels from eligible HTTPS addresses on the provider's server.
- For Xtream, save the channel list and refresh guide data from search. For M3U, import the playlist and its XMLTV feed. A channel can appear by name or number even if its guide has no programme data.
- Search saved listings for a title or team. Choose what is on now, the next 24 hours or the next three days. Replay search covers up to seven days of past Xtream listings, limited by the channel's archive window. Actual availability depends on the provider.
- Open a result in the guide, jump by channel name or number, or use the daily schedule. Select a current programme to watch it. Press Menu for details.
- During live playback press Left or Right to switch channels. Press Down for the channel picker and Last channel after switching. The player keeps the selected list in memory, so the 40-channel page size no longer limits normal switching. The list contains channel information. Switching does not pre-play other streams.

## Home and episode browsing

- Jump to a row from Home and use Back to return to the tabs. The 44 configurable rows include new ways to browse by genre, decade, language, content rating and upcoming anime. Empty rows stay hidden.
- Sorting and filtered collections use titles already loaded. Coverage depends on the available catalogue and metadata. Trakt content ratings appear where supplied.
- Genre artwork, higher-resolution backdrops and AniList images improve browsing. Light mode displays episode thumbnails. For larger images in Light mode, open Settings → Browsing diagnostics → High detail backdrops.
- Season pages show a summary, artwork and episode count when available. Seasons longer than 12 episodes include a jump picker.

## Pending verification

The APKs are signed and assembled. Device performance, remote focus, playback, matching and live guide results still need owner verification. Consult the [Fire TV checklist](FIRE_TV_TEST.md) and [installation notes](BUILD_1.0.6.md) before testing.
