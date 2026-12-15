# Onibi 0.6.0-dev

This is an unbuilt development snapshot. The patch uses the 0.5.0 playback branch as its base and includes the later 0.5.1 request safeguards. The source archive contains the whole project. Use one delivery format. Local configuration, account details, build output and signing keys are excluded.

## Watching a film or series

Search all groups channels, programmes, provider titles, films, series and anime. The saved-data option uses the local catalogues. Online search sends the query to AniList and to TMDb when configured. Search results stay separated by service and type.

Choose a source opens a picker with incremental provider results. Saved Xtream candidates require confirmation. Onibi checks available IMDb and TMDb identifiers, series release year and episode coordinates. Titles without reliable evidence can still be mislabelled. Strict edition evidence is available in Settings. The two Ghosts and Avatar editions have extra rules even with that setting off.

TorBox library search is explicit. Selecting a cached magnet can still add it to the account. The resolver sends one cached-only request, checks availability once and requests a link only for a single eligible file. It never schedules polling or a new attempt when a cooldown expires. Other applications and third-party providers can independently generate requests. Account enforcement is controlled by the service.

The player stores temporary locations in process memory. A lost session returns to source selection. Menu offers embedded track choices and a source change with resume for tracked titles. A preferred pack is saved only on request. Ten seconds of advancing playback qualifies a recent source. Info shows timing, stalls, dropped frames and available format details.

## Progress and lists

Local playback saves position and duration at 15-second viewing intervals and on pause or exit. The completion threshold is 95%. The next episode prompt requires a saved, released successor. It does not fetch media. Trakt progress and history are compared by timestamp. The home feed can ask Trakt about up to three recently completed shows per refresh, with a short per-show cache.

Pending Trakt changes lists unsent updates. Retry checks history and playback for newer state before resending playback changes. Add and remove apply the chosen watchlist state. Disconnecting clears the connection’s pending changes, local playback records and personal rows. Local progress, guide data and pending actions live in private app storage. Credentials use Android Keystore.

Choose Home rows and personal lists in Settings to move or hide rows, restore a tab or add a personal Trakt list. The network row uses network names returned by Trakt. Provider groups come from the saved Xtream catalogue. Recommendation reasons use recent viewing and genre overlap on this device.

## Anime

Select Match series and episodes, choose the correct TV edition, then confirm the season and inclusive episode range. For Part 2 that begins at episode 13 and contains 12 episodes, enter 13 and 12. Select whether the provider counts from season 1 episode 1 or uses TV numbering. Tracking uses episodes 13 through 24. Forgetting a mapping invalidates that mapping’s requests. Mapped sources always require selection. AniList is read-only. Films, specials and parts spanning several canonical seasons need separate handling.

## Live TV

Download the guide explicitly to save XMLTV listings. Onibi retains up to seven days of history and three days ahead where available. A failed or oversized import rolls back. If a listing is missing near the current time, the guide can request short listings for visible channels. Use Menu on a channel to map its guide, adjust displayed time in 30-minute steps or reset it. Replay uses the original time and the server time zone. Availability depends on archive flags, retention and support for the configured timeshift route.

Down in live video opens saved Now and Next for the current page. Highlighting a channel does not start it. Select changes channel in the same player. A live response containing a playlist can reopen once as HLS. A backup login is optional and separate. Choose Backup feed on a channel to look for same-name alternatives on that server. Regional, time-shifted and conflicting guide IDs are kept separate.

My Sports covers saved teams and major fights. Top 5 has domestic football leagues, with separate European and international competitions. Event matches rely on supplied programme names and times. Use Manage My Sports to edit aliases. In-app reminders appear during browsing and do not wake the device.

