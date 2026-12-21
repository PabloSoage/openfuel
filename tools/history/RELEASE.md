Price history of every road fuel station in Spain in YEAR, from the Ministry's official historic service (`EstacionesTerrestresHist`), packaged by [`tools/history/build.py`](https://github.com/PabloSoage/openfuel/blob/main/tools/history/build.py). The openfuel app downloads these files on demand; they are not an app release.

| File | Contents |
|---|---|
| `national.json.gz` | Daily national average and number of stations, per fuel |
| `provinces.json.gz` | Daily average per province and fuel |
| `01.json.gz` … `52.json.gz` | Every station of the province: sign, address, coordinates and its daily price per fuel |

One value per day of the year, in thousandths of a euro per litre, `0` where there is no price; `last` is the index of the last day with data. Fuel names as in `core/.../model/Fuel.kt`. The current year's files are updated several times a day.

Source: Ministerio para la Transición Ecológica y el Reto Demográfico, open data.
