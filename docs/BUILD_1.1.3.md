# Onibi 1.1.3 · 2 January 2027

Playback and the standard app use separate package identities. Install the same variant you already use to keep its data. Playback builds from main through [the release workflow](PLAYBACK_UPDATES.md).

## Development checklist

| Items | Area | Coverage in this build |
| --- | --- | --- |
| 1–5 | Anime and browsing | Retained the consolidated genre and tag lists, On Hold and decade-first years. The retired Studios and Most Watched rows stay out of the home templates. |
| 6–9 | Appearance and home | Retained the Onibi gradient, proportionally fitted brand art and captions below the cards. The six actions remain accessible without a shortcut strip beneath Spotlight. |
| 10–11 | Previews | Retained title previews below Spotlight size and the compact layout for navigation, filters and episode rows. |
| 12–13 | Watched and watchlist | Retained the context actions and account separation. Anime uses AniList. TV and movies use Trakt. |
| 14–15, 39–40 | TV and anime | Fresh series selections open on Information in the combined browser. Episode targets and return positions stay separate. The anime season control is 51 dp tall. |
| 16–19 | Films and related titles | Kept the single movie page and action row. Down scrolls a long synopsis without related titles. A missing related poster can retry with that item's metadata. Selecting a card opens its own details. |
| 20–23 | Screensaver | Retained motion, off-centre zoom, available ratings and watched-title filtering. |
| 24–30 | Live TV | Retained navigation, search, Options, folder art, category walls and direct guide access. |
| 31–34, 36 | 24/7 and favourites | Kept dedicated 24/7 folders, direct playback and every quality variant. The sort key ignores one leading article while display text, search and channel identity stay intact. |
| 35 | UHD guides | Recognise additional 3840 × 2160 formats. Exact IDs retain priority. Ambiguous schedule matches remain unresolved. |
| 37 | Artwork | Replaced the shared illustration sheet. Added aliases, profile and collection checks, a versioned cache, guide and logo alternatives, and an edition picker scoped to the station. |
| 38 | Scroll position | The first focused row brings the heading back to offset zero on shared service screens, including Settings. |
| 41–42 | Replay and completion | A replay may advance through watched episodes. Normal Next Up still filters watched successors. A natural end releases the player once or preserves a decision. Lookup waits are bounded and cancelled when leaving. |

## Verification boundaries

The test suite uses local fixtures, Android simulations, a controlled Media3 player and synthetic feed identities. It covers selection, focus, tab sizing, release and account guards, metadata ambiguity and state transitions. Simulations cannot confirm the content of a provider stream. A photograph does not carry an authoritative stream ID, guide mapping or edition. A stable offline design signals that a card can render while identification is pending. It does not prove a correct production match.

Use [the Fire TV checks](FIRE_TV_TEST.md) to verify actual remote repeats, large text, signed-in catalogues, the live guide and stream completion. Private photos and account-level data are excluded from the repository.
