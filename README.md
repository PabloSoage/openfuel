# openfuel archive

Daily snapshots of the prices of every road fuel station in Spain, from the official
historic service `EstacionesTerrestresHist/{dd-MM-yyyy}` of the Ministerio para la
Transición Ecológica y el Reto Demográfico. Written by `tools/archive/snapshot.py` on
the `main` branch; this branch holds data only.

- `prices/YYYY/MM/YYYY-MM-DD.json.gz` — `{"date", "published", "fuels": {FUEL: {IDEESS: price}}}`
  with prices in €/litre and fuel names as in `core/.../model/Fuel.kt`.
- `stations.json` — station metadata, rewritten only when it changes (see git history).
- `latest.json` — the newest day of `prices/`, uncompressed; the app and the web fall back
  to it when the Ministry does not answer them.

The official history is archived from a machine in Spain, since the Ministry does not
answer GitHub's runners. Until it has run, a day holds the prices that
geoportalgasolineras.es showed at the time of GitHub's last run, marked
`"source": "geoportal"`; the official history replaces it within a week.
