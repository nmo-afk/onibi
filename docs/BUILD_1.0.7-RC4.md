# Onibi 1.0.7 RC4

29 December 2026 · Version code 10024 · [Previous build](BUILD_1.0.7-RC3.md) · [Fire TV checks](FIRE_TV_TEST.md)

Install the variant that matches the current app. Both packages use the existing signing certificate. An in-place update keeps settings, accounts and viewing progress.

| Package | Application ID | SHA-256 |
| --- | --- | --- |
| [Onibi-Playback-1.0.7-RC4.apk](../dist/Onibi-Playback-1.0.7-RC4.apk) | `tv.onibi.app.playback` | `545de68dbf61de410c26f1487d40e55aaaa05febb179b452050160b22671db23` |
| [Onibi-1.0.7-RC4.apk](../dist/Onibi-1.0.7-RC4.apk) | `tv.onibi.app` | `4473d6b9ae3ecdea2e5000f6ba8a198749e8499913fd13bb0b0ebebee5306776` |

## What changed

- The Networks row opens from a bundled snapshot of all 5,578 Trakt network IDs and their corresponding TMDb IDs. One blank name uses its numeric ID as a label. Duplicate names get a country or ID where needed. A background refresh can add new entries without holding up Home.
- The bundled US and GB provider directories include all 184 missing combinations of market, service and media type found in the RC3 availability audit. The rows have 324 TV and 343 movie choices. A provider describes where a title is available. A network describes who broadcast or commissioned a show.
- TV and movie genres and US ratings have local backups. Not Rated and NR now share one movie choice. Language results must match the original language. Trakt lists and channel searches no longer stop at the old fixed counts.
- Large discovery queries keep their filters when the service reaches its 500-page limit. Oversized years, including years within a decade, split into smaller date ranges. On older proxies the app uses runtime ranges, including zero and an open upper range. Splitting can change the sort order. For an indivisible range, Onibi also checks the reverse order and reports a remaining source limit. Results are deduplicated across ranges.
- The built-in EZTV index has been removed. Its old settings are skipped without discarding other profiles. Onibi blocks known EZTV host labels, explicitly attributed aggregate results, and common archive and executable filenames on external result lists. Metadata checks cannot identify every mislabeled file.

## Shared metadata deployment

[The Mokumokuren change](https://github.com/nmo-afk/mokumokuren/commit/84c31558a438c2bd009e65abc4f07efcf94904d0) adds a version check, exact network and original language filters, date bounds, typed searches and regional provider directories. The local proxy test checked allowed requests, rejected paths and response headers.

At verification time the live shared endpoint returned HTTP 400 for the catalogue version check. The GitHub update still needs to reach the deployed service. Onibi detects support automatically. A direct TMDb connection already supports these filters. On the old shared service, networks use Trakt names, language results are filtered locally and mixed searches can require additional pages. Name matching cannot reliably distinguish every regional broadcaster. An unrelated global popularity chart is rejected when detected.

## Verification

- Both variants passed 294 tests each, with no failures, errors or skips. Playback lint reported 69 warnings and no errors. Checks covered APK alignment, package ID, version, certificate and the embedded directories.
- In the timed replay Home returned all 5,578 networks even when the network directory had completed zero requests. The audit checked each bundled network ID and all 184 missing provider entries against the 28 December snapshot.
- With simulated responses, each of the 5,578 network IDs routed to its own filter and paged through 101 titles as 49, 49 and 3. All 168 simulated anime selections passed the same page-size check.
- A separate sweep ran all 667 provider choices with 109 simulated titles each. Each retained the selected market and provider IDs across three grids. For each of the 32 oversized years in the audit, simulated date and runtime splits used the reported initial count. The 64 runs covered 22,142 grids and 1,083,058 synthetic entries with no gaps or duplicates.
- The replay of 6,997 selections used previously recorded public responses. Across 927 selections reaching a second grid, Back preserved the first page. No completed intermediate grid was short or repeated an ID. All 3,522 displayed language results matched the selected original language.
- The replay is partial. On the old Trakt path, 420 network selections lacked a reliable match, five lacked a recorded first response and 3,311 ended with no titles. The provider and genre snapshots also contained 89 and 11 empty selections respectively. Some other recordings end before the service list does. A short list can have fewer than 49 titles.
- Live TV-series checks returned 100 distinct HBO Max provider results in each of GB and the US across five service pages. The movie totals below come from recorded responses. No signed-in history was changed. Physical Fire TV playback, signed-in data and production network-ID filtering remain unverified.

### HBO Max replay

| Selection | Distinct titles | 7 × 7 pages | Last page |
| --- | ---: | ---: | ---: |
| TV provider, GB | 692 | 15 | 6 |
| TV provider, US | 1,524 | 32 | 5 |
| Movie provider, GB | 1,030 | 22 | 1 |
| Movie provider, US | 2,049 | 42 | 40 |
| TV network, Trakt name fallback | 215 | 5 | 19 |

Public catalogue totals change over time. These counts describe the recorded dataset.
