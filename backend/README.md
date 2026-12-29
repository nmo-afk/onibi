# Onibi metadata

Onibi uses a dedicated read-only Vercel Function at [onibi-metadata.vercel.app/api/tmdb](https://onibi-metadata.vercel.app/api/tmdb?path=%2Fonibi%2Fstatus). Its source and tests live in this repository. It has no dependency on another app's deployment, account store or access tokens.

## Configure and deploy

1. In the [Onibi Vercel project](https://vercel.com/nmo4/onibi-metadata/settings/environment-variables), create a **Production** secret named `TMDB_READ_TOKEN`. Use a [TMDb API Read Access Token](https://www.themoviedb.org/settings/api) without the `Bearer ` prefix. Keep it out of Android properties, Git and test fixtures.
2. Redeploy the production function after changing the secret. For a code update use the gateway source in this directory. The existing deployment uses `api/tmdb.js` and `package.json` only. Pushing the Android repository alone does not deploy the function.
3. Confirm [service status](https://onibi-metadata.vercel.app/api/tmdb?path=%2Fonibi%2Fstatus) reports `configured: true`. This checks presence only. Confirm [a movie lookup](https://onibi-metadata.vercel.app/api/tmdb?path=%2Fmovie%2F550) returns the requested ID and a title, then check [the catalogue version](https://onibi-metadata.vercel.app/api/tmdb?path=%2Fonibi%2Fcatalogue) and [a filtered TV query](https://onibi-metadata.vercel.app/api/tmdb?path=%2Fdiscover%2Ftv&with_networks=3186&page=1). A successful version check alone cannot establish upstream access.

## What the function accepts

The client sends a GET request with one `path` parameter and the filters for that route. The gateway handles movie and series details, TV seasons, recommendations, provider directories, discovery, weekly trending and search. The app fetches artwork directly from the image host. Trakt, AniList and playback sources continue to use their existing connections.

Only the listed TMDb paths and filters are accepted. The gateway fixes the upstream host, rejects redirects and duplicate parameters, and does not forward a caller's headers or cookies. Search responses and errors are not cached. Other public metadata may be cached briefly. A 429 response preserves a valid retry interval. An unconfigured service answers metadata requests with HTTP 503, so Android will not treat an unfiltered feed as a network match.

## Tests

Run `node --test` from this directory with Node.js 24 in a checkout of the full repository. The tests use synthetic replies and compare every bundled provider-and-market combination with its outgoing URL. They require no keys or network connections.
