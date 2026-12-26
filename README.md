# openfuel

Spanish fuel prices on a map — **what each litre is made of, and what you actually pay.**

An Android app built on the Ministry's open data: every station of your region with
today's prices, a per-litre breakdown into VAT, hydrocarbon excise and the rest, the
loyalty discounts published for each station applied to the price, and the price
history of the last days. Offline-first, no keys, no accounts, no trackers.

> **Status:** Beta v0.3.0. Releases: [GitHub](https://github.com/PabloSoage/openfuel/releases).

## Screenshots

All of Spain downloaded (11,321 stations, diesel), prices of 26/11/2026.

**Android app**

<table>
<tr>
<td align="center"><img src="screenshots/app-map-spain.png" width="216" alt="Map of all of Spain"><br><sub>All of Spain: where labels collide, the cheaper station wins</sub></td>
<td align="center"><img src="screenshots/app-map-sevilla.png" width="216" alt="Map of Sevilla"><br><sub>Sevilla: brand logos, prices coloured cheap / middle / dear</sub></td>
<td align="center"><img src="screenshots/app-list.png" width="216" alt="List sorted by price"><br><sub>List sorted by price: the cheapest diesel in Spain</sub></td>
</tr>
<tr>
<td align="center"><img src="screenshots/app-repsol.png" width="216" alt="Repsol station sheet"><br><sub>Repsol: what the brand says about <i>Diesel e+ Neotech</i>, and what a litre is made of</sub></td>
<td align="center"><img src="screenshots/app-repsol-plans.png" width="216" alt="Repsol discount plans and history"><br><sub>Same station: published discount plans and the last 30 days</sub></td>
<td align="center"><img src="screenshots/app-moeve.png" width="216" alt="Moeve (Cepsa) station sheet"><br><sub>Moeve (Cepsa): claims for <i>Diésel MAX</i>, formerly <i>Óptima</i></sub></td>
</tr>
<tr>
<td align="center"><img src="screenshots/app-shell.png" width="216" alt="Shell station sheet"><br><sub>Shell: <i>FuelSave</i> and <i>V-Power</i></sub></td>
<td align="center"><img src="screenshots/app-petroprix.png" width="216" alt="Petroprix station sheet"><br><sub>Petroprix: margin over the cheapest station within 10 km</sub></td>
<td align="center"><img src="screenshots/app-search.png" width="216" alt="Search"><br><sub>Search answers from the downloaded stations, offline</sub></td>
</tr>
</table>

**Web version** ([pablosoage.github.io/openfuel](https://pablosoage.github.io/openfuel/))

<img src="screenshots/web-spain.png" alt="Web: all of Spain">

<table>
<tr>
<td><img src="screenshots/web-repsol.png" alt="Web: Repsol station in Sevilla"></td>
<td><img src="screenshots/web-moeve.png" alt="Web: Moeve (Cepsa) station in Sevilla"></td>
</tr>
<tr>
<td><img src="screenshots/web-shell.png" alt="Web: Shell station in Sevilla"></td>
<td><img src="screenshots/web-petroprix.png" alt="Web: Petroprix station in Sevilla, scrolled to the breakdown and history"></td>
</tr>
</table>

The red *could not be confirmed* line is deliberate: the schedule's period from October 2026
onwards is not marked as confirmed yet
([`tax-schedule.json`](core/src/main/resources/tax-schedule.json)), and the app says so.

## What it does

- **Map of your region** — download one or more communities or provinces (0.2–2 MB), or
  all of Spain (12 MB). Brand logos, prices coloured cheap / middle / dear, and where
  labels collide the cheaper station wins.
- **Station sheet** — every fuel sold, address, opening hours, *Open in Maps*, share.
- **What the brand says about each fuel** — commercial name (e.g. *Repsol Diesel e+* vs
  *e+10*, *bp Ultimate*, *Moeve MAX*) and the additive claims the brand makes, each with
  its source page and the date it was checked. Marketing statements, labelled as such
  ([`fuel-products.json`](core/src/main/resources/fuel-products.json)).
- **Tax breakdown** — VAT, *Impuesto sobre Hidrocarburos* and the rest, per litre, with
  the legal source of the rates. 2026 has a temporary, month-by-month regime whose rates
  sometimes depend on CPI thresholds; the schedule is data
  ([`tax-schedule.json`](core/src/main/resources/tax-schedule.json)) and installed apps
  pick up corrections without an update.
- **Discounts** — the plans each station publishes (percentage or cents per litre).
  Tick the ones you hold and the map ranks stations by the price *you* pay.
- **History** — the last 7 / 30 / 90 days of a station, downloaded per province and fuel
  only when you open it (~85 KB per day).
- **Comparisons** — how many cents per litre of margin a station keeps above the cheapest
  one nearby (exact: taxes and product cost are the same for both), the list of every
  station in that radius, and how today's price compares with its own recent average.
- **Search** a town, postcode, address or station: the downloaded stations answer as you
  type, with no network; any other address goes to OpenStreetMap when you submit. A place
  outside your region offers to add its province.
- **My location** on the map, list view, favourites, a brand filter (all, none, or just the
  ones you pick), English and Spanish.
- **Updates** — Settings shows when GitHub has a newer release, with its notes, and downloads
  and installs the APK for your phone. Checked when the app starts; can be turned off.
- **Web version** at [pablosoage.github.io/openfuel](https://pablosoage.github.io/openfuel/),
  no install, with the same features. Its discount plans come from a job that runs every
  3 hours (below).
- **Price history since 2007** — the average price now in Spain and in your region, the
  average of Spain or any province over 1 year, 5 years or since 2007, and the same for
  each station (with the national average behind it). Downloaded on demand from yearly
  packages in this repository's releases (`history-YYYY`) and kept on the phone.
- **When the Ministry does not answer**, the app and the web show the project's own copy
  of the latest prices (the `archive` branch) and say so in the status line.

## Where the data comes from

| Data | Source |
|---|---|
| Stations, prices, history | [Ministerio para la Transición Ecológica y el Reto Demográfico](https://sede.minetur.gob.es/es-ES/datosabiertos/catalogo/precios-carburantes), `ServiciosRestCarburantes` open-data service at `energia.serviciosmin.gob.es` |
| Price history since 2007 | The Ministry's historic service, packaged by year into the releases `history-2007` … (national and provincial daily averages, every station's daily prices; [`tools/history/`](tools/history/build.py)) |
| Fallback prices | This repository's `archive` branch (`stations.json`, `latest.json`), when the Ministry does not answer |
| Brand logos, discount plans | The backend of [geoportalgasolineras.es](https://geoportalgasolineras.es). Optional: when it fails the app says so and keeps what it had |
| Logos the geoportal lacks | [Wikimedia Commons](https://commons.wikimedia.org), listed in [`brands.json`](core/src/main/resources/brands.json). Ten are public domain; the [Ballenoil](https://commons.wikimedia.org/wiki/File:Logo_Ballenoil.svg) and [Petroprix](https://commons.wikimedia.org/wiki/File:Logo_Petroprix.svg) logos are by Autopistero20502020, [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/), credited in the app and the web |
| Additive claims | Each brand's own website, linked per product |
| Address search | [OpenStreetMap Nominatim](https://nominatim.openstreetmap.org), only when you submit a search, at most once a second |
| New versions | [GitHub releases](https://github.com/PabloSoage/openfuel/releases) of this repository, once per start unless turned off in Settings |
| Tax rates | BOE: Ley 38/1992 art. 50, Real Decreto-ley 7/2026, Real Decreto-ley 18/2026; INE CPI series for the conditional months |
| Map | © OpenStreetMap contributors, tiles by [OpenFreeMap](https://openfreemap.org), rendered with [MapLibre](https://maplibre.org) |

No logo is stored in the source tree. The app fetches them at runtime and keeps them on
the device; for the web, which the geoportal does not serve, a scheduled job caches them
with the discount plans on the `enrichment` branch.

The official data has its own mistakes: on 2026-09-23 three stations came at 0,0 and one
with latitude and longitude swapped. Swapped pairs are put right, the rest are skipped.

## Building

Requirements: JDK 21 (downloaded automatically through the toolchain resolver) and the
Android SDK with API 37.

```bash
./gradlew :core:test            # parsing, brands, tax maths, discounts — no device needed
./gradlew :android:assembleDebug
node tools/check-resources.mjs  # translations and placeholders, in a second
```

## Architecture

```
core/     Kotlin/JVM, no Android: API parsing, brand normalisation, tax schedule and
          breakdown, discounts, distances, comparisons. All the unit tests live here.
android/  Compose + Material 3, Room (offline-first: the UI only reads the database),
          DataStore, MapLibre Native.
tools/    Resource checker; daily price archive (and its container for a machine in
          Spain, tools/nas/); plans-and-logos enrichment.
web/      Browser version (no build step): the same data files, logic ported to core.js.
```

## Scheduled jobs

| Workflow | What | Where |
|---|---|---|
| `archive` | Compact snapshot of every station's prices, three times a day, so long-term history does not depend on how far back the official service goes. The Ministry does not answer GitHub's runners, so this job stores today's prices from the geoportal (marked as such); a container on a machine in Spain ([`tools/nas/`](tools/nas/)) replaces them with the official history of each closed day. Either one alone keeps the branch moving | `archive` branch |
| `enrich` | Discount plans and one logo per brand, for the web: a batch of 2,500 stations every 3 hours, least recently asked first. Brands with no plan at any station are only sampled (15 stations) | `enrichment` branch |
| `history` | Adds the `archive` branch's days to the current year's history package, three times a day; past years were built once from the Ministry | release `history-YYYY` |
| `pages` | Publishes `web/` with the data files and the enrichment under `data/` | GitHub Pages |

A source that does not answer (the geoportal, now and then) is a warning in the run, not a
failure: nothing is lost that the next run cannot fetch.

## Support

This is made in spare time and given away. If it is useful to you, you can
[buy me a coffee on Ko-fi](https://ko-fi.com/pablosoage) or
[sponsor me on GitHub](https://github.com/sponsors/PabloSoage). Nothing is locked behind it.

[![Ko-fi](https://img.shields.io/badge/Ko--fi-FF6433?style=for-the-badge&logo=kofi&logoColor=white)](https://ko-fi.com/pablosoage)
[![GitHub Sponsors](https://img.shields.io/badge/GitHub_Sponsors-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/PabloSoage)

## License

[MIT](LICENSE).
