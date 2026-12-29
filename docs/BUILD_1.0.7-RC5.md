# Onibi 1.0.7 RC5

29 December 2026 · Version code 10025 · [Previous build](BUILD_1.0.7-RC4.md) · [Backend configuration](../backend/README.md)

The two packages now use Onibi's [dedicated metadata service](https://onibi-metadata.vercel.app/api/tmdb?path=%2Fonibi%2Fstatus). The APKs contain its public URL. Server credentials stay on Vercel. A personal TMDb token already saved on the Fire TV still takes precedence. Clearing it restores the dedicated endpoint. Other accounts and playback sources are unchanged.

**Production is active.** Onibi can load movie and TV data without a personal token on the device. Install the package matching your current app and keep your existing data.

| Package | Application ID | SHA-256 |
| --- | --- | --- |
| [Onibi-Playback-1.0.7-RC5.apk](../dist/Onibi-Playback-1.0.7-RC5.apk) | `tv.onibi.app.playback` | `58fa53991ed8400d2f67299c833ab308d6e31671a7c2a4c0c2a302d83bed3088` |
| [Onibi-1.0.7-RC5.apk](../dist/Onibi-1.0.7-RC5.apk) | `tv.onibi.app` | `20be3d192fa2f7590f87d6d50678206987eb5fbabb40a8ab1b9fd5c95981f504` |

## Checks

- Both build variants passed 295 tests each. Playback lint reported the same 69 warnings as RC4 and no errors. Both retain the RC4 certificate, application IDs and permissions. The embedded endpoint and the three directory resources were verified in both signed packages.
- Seven server tests covered allowed paths, discovery filters, regional providers, search, invalid input, unavailable credentials and upstream failures. The network routing check used simulated responses for 5,578 network IDs on service pages 1, 2 and 500.
- A replay passed previously recorded TMDb replies through the new function and the compiled Android client. HBO Max yielded 692 UK shows on 15 grids, 1,524 US shows on 32 grids, 1,030 UK movies on 22 grids and 2,049 US movies on 42 grids. The test confirmed distinct IDs, full intermediate grids and Back navigation. These are older snapshot counts.
- Physical Fire TV and personal account tests remain open. For device setup use **Settings → TMDb metadata → Verify read access**, then compare HBO Max under Providers in the US and GB markets with the distinct Networks selection. Test two identically named networks in different markets and check Previous page after opening a poster.

## Live HBO Max results on 29 December

The test fetched every result page for these five selections through the public Onibi service. The compiled RC5 client processed the replies in order, displayed each distinct ID once and returned to the first page without losing its contents. Each intermediate grid contained 49 posters. Counts can change as TMDb updates its catalogue.

| HBO Max selection | Type | API pages | Listings | Distinct titles | 7×7 pages |
| --- | --- | ---: | ---: | ---: | ---: |
| US network | TV | 10 | 194 | 194 | 4 |
| US provider | TV | 80 | 1,599 | 1,599 | 33 |
| UK provider | TV | 35 | 699 | 698 | 15 |
| US provider | Movie | 103 | 2,050 | 2,050 | 42 |
| UK provider | Movie | 52 | 1,031 | 1,029 | 21 |

Provider results reflect availability in a particular country. Network results use the network credited on the series. TMDb sometimes repeats a title on different pages. Onibi removes those repeats before filling each grid.

Production checks also passed for the provider directories, movie and series search, drama on page 2, Spanish-language releases within 2024, movie and TV details, and a full season. The Android directory parser produced 447 regional TV selections and 482 regional movie selections from the live feed alone. A local test confirmed that the server forwards each selection's region and provider IDs. Full live pagination was tested for the five selections above.
