#!/usr/bin/env python3
"""Daily archive of Spanish fuel prices (openfuel, phase 3).

Downloads one day of the official historic service for all of Spain and stores it
compactly in a directory that is the checkout of the `archive` branch:

    prices/YYYY/MM/YYYY-MM-DD.json.gz   {"date", "published", "fuels": {FUEL: {IDEESS: price}}}
    stations.json                       {IDEESS: {sign, lat, lon, ...}}, rewritten only if it changed
    README.md                           written once

Without --date it archives yesterday and any day of the last week still missing:
the Ministry resets connections from GitHub's runners now and then, and a day
lost that way is filled in by the next run.

Standard library only. Output is deterministic (sorted keys, gzip mtime 0), so a
re-run of the same day produces no diff.
"""
import argparse
import concurrent.futures
import datetime as dt
import gzip
import http.client
import json
import os
import random
import ssl
import sys
import time
import urllib.error
import urllib.request
from zoneinfo import ZoneInfo

BASE = "https://energia.serviciosmin.gob.es/ServiciosRestCarburantes/PreciosCarburantes"
GEOPORTAL = "https://geoportalgasolineras.es/geoportal/rest"
INTERMEDIATE = os.path.join(
    os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
    "enrich",
    "fnmt-ac-componentes-informaticos.pem",
)
USER_AGENT = "openfuel-archive (+https://github.com/PabloSoage/openfuel)"
CATCH_UP_DAYS = 7
# Seconds between attempts, about 12 minutes in all, for whatever else goes wrong.
RETRY_WAITS = (30, 60, 120, 240, 300)


def tls_context():
    """
    Measured 2026-09-28: at times the Ministry's server speaks only TLS 1.2 with RSA key
    exchange (AES256-GCM-SHA384). Python's default cipher list has no RSA key exchange
    since 3.10, so the server resets the handshake: "Connection reset by peer", which
    failed the archive on 26 and 27 September. curl and `openssl s_client` connect,
    because OpenSSL's own default still offers them. ECDHE stays first.
    """
    ctx = ssl.create_default_context()
    ctx.set_ciphers("ECDHE+AESGCM:ECDHE+CHACHA20:AES256-GCM-SHA384:AES128-GCM-SHA256")
    if os.path.exists(INTERMEDIATE):
        ctx.load_verify_locations(cafile=INTERMEDIATE)
    return ctx


CTX = tls_context()

# Same names as core/.../model/Fuel.kt, so the app and the archive agree.
FUELS = {
    "Precio Gasoleo A": "GOA",
    "Precio Gasoleo Premium": "GOA_PREMIUM",
    "Precio Gasolina 95 E5": "G95E5",
    "Precio Gasolina 95 E10": "G95E10",
    "Precio Gasolina 95 E5 Premium": "G95E5_PREMIUM",
    "Precio Gasolina 98 E5": "G98E5",
    "Precio Gasolina 98 E10": "G98E10",
    "Precio Biodiesel": "BIODIESEL",
    "Precio Gasoleo B": "GOB",
    "Precio Gases licuados del petróleo": "GLP",
    "Precio Gas Natural Comprimido": "GNC",
    "Precio Gas Natural Licuado": "GNL",
    "Precio Diésel Renovable": "DIESEL_RENOVABLE",
    "Precio Adblue": "ADBLUE",
    "Precio Gasolina 95 E85": "G95E85",
    "Precio Bioetanol": "BIOETANOL",
    "Precio Hidrogeno": "HIDROGENO",
    "Precio Gasolina 95 E25": "G95E25",
    "Precio Gasolina Renovable": "GASOLINA_RENOVABLE",
    "Precio Biogas Natural Comprimido": "BIOGAS_GNC",
    "Precio Biogas Natural Licuado": "BIOGAS_GNL",
}

STATION_FIELDS = {
    "sign": "Rótulo", "address": "Dirección", "locality": "Localidad", "municipality": "Municipio",
    "province": "Provincia", "provinceId": "IDProvincia", "ccaaId": "IDCCAA", "postalCode": "C.P.",
    "schedule": "Horario",
}

GEOPORTAL_PRODUCTS = (
    (4, "GOA"), (5, "GOA_PREMIUM"), (1, "G95E5"), (23, "G95E10"), (20, "G95E5_PREMIUM"),
    (3, "G98E5"), (21, "G98E10"), (8, "BIODIESEL"), (6, "GOB"), (17, "GLP"),
    (18, "GNC"), (19, "GNL"), (27, "DIESEL_RENOVABLE"), (26, "ADBLUE"), (25, "G95E85"),
    (16, "BIOETANOL"), (22, "HIDROGENO"), (24, "G95E25"), (28, "GASOLINA_RENOVABLE"),
    (31, "BIOGAS_GNC"), (32, "BIOGAS_GNL"),
)

PROVINCE_CCAA = {
    "01": "16", "02": "07", "03": "10", "04": "01", "05": "08", "06": "11", "07": "04", "08": "09",
    "09": "08", "10": "11", "11": "01", "12": "10", "13": "07", "14": "01", "15": "12", "16": "07",
    "17": "09", "18": "01", "19": "07", "20": "16", "21": "01", "22": "02", "23": "01", "24": "08",
    "25": "09", "26": "17", "27": "12", "28": "13", "29": "01", "30": "14", "31": "15", "32": "12",
    "33": "03", "34": "08", "35": "05", "36": "12", "37": "08", "38": "05", "39": "06", "40": "08",
    "41": "01", "42": "08", "43": "09", "44": "02", "45": "07", "46": "10", "47": "08", "48": "16",
    "49": "08", "50": "02", "51": "18", "52": "19",
}

README = """# openfuel archive

Daily snapshots of the prices of every road fuel station in Spain, from the official
historic service `EstacionesTerrestresHist/{dd-MM-yyyy}` of the Ministerio para la
Transición Ecológica y el Reto Demográfico. Written by `tools/archive/snapshot.py` on
the `main` branch; this branch holds data only.

- `prices/YYYY/MM/YYYY-MM-DD.json.gz` — `{"date", "published", "fuels": {FUEL: {IDEESS: price}}}`
  with prices in €/litre and fuel names as in `core/.../model/Fuel.kt`.
- `stations.json` — station metadata, rewritten only when it changes (see git history).
"""


def number(raw):
    raw = (raw or "").strip()
    if not raw:
        return None
    try:
        return float(raw.replace(",", "."))
    except ValueError:
        return None


def fetch(day, timeout=120, retry_waits=RETRY_WAITS):
    url = f"{BASE}/EstacionesTerrestresHist/{day.strftime('%d-%m-%Y')}"
    req = urllib.request.Request(url, headers={"Accept": "application/json", "User-Agent": USER_AGENT})
    for attempt, wait in enumerate((*retry_waits, None), start=1):
        try:
            with urllib.request.urlopen(req, timeout=timeout, context=CTX) as resp:
                body = resp.read().decode("utf-8-sig")
            break
        except urllib.error.HTTPError as e:
            if e.code < 500 or wait is None:
                raise
            error = f"HTTP {e.code}"
        except (OSError, http.client.HTTPException) as e:  # URLError, connection reset, timeout, IncompleteRead
            if wait is None:
                raise
            error = str(getattr(e, "reason", e))
        print(f"{day}: attempt {attempt} failed ({error}), retrying in {wait} s", file=sys.stderr)
        time.sleep(wait)
    data = json.loads(body)
    if data.get("ResultadoConsulta", "OK") != "OK":
        raise RuntimeError(f"ResultadoConsulta={data.get('ResultadoConsulta')}")
    return data


def fetch_geoportal():
    """Fetch current prices and station metadata from the geoportal (52 provinces x 21 products)."""
    url = f"{GEOPORTAL}/busquedaEstaciones"
    tasks = [(f"{pid:02d}", prod_id, fuel_key) for pid in range(1, 53) for prod_id, fuel_key in GEOPORTAL_PRODUCTS]

    def fetch_one(task):
        pid, prod_id, fuel_key = task
        payload = json.dumps({"tipoEstacion": "EESS", "idProvincia": pid, "idProducto": str(prod_id)}).encode("utf-8")
        req = urllib.request.Request(
            url,
            data=payload,
            headers={
                "Content-Type": "application/json; charset=UTF-8",
                "Accept": "application/json",
                "User-Agent": USER_AGENT,
            },
        )
        time.sleep(random.uniform(0.1, 0.25))
        for attempt, wait in enumerate((5, 15, 30, 60, 120, None), start=1):
            try:
                with urllib.request.urlopen(req, timeout=60, context=CTX) as resp:
                    data = json.loads(resp.read().decode("utf-8-sig"))
                return pid, fuel_key, data.get("estaciones") or []
            except urllib.error.HTTPError as e:
                if (e.code < 500 and e.code != 429) or wait is None:
                    raise
                error = f"HTTP {e.code}"
            except (OSError, http.client.HTTPException, json.JSONDecodeError) as e:
                if wait is None:
                    raise
                error = str(getattr(e, "reason", e))
            delay = round(wait * random.uniform(0.8, 1.3), 1)
            print(f"geoportal {pid}/{fuel_key}: attempt {attempt} failed ({error}), retrying in {delay} s", file=sys.stderr)
            time.sleep(delay)

    fuels, stations = {}, {}
    latest_ts = None
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
        for pid, fuel_key, items in pool.map(fetch_one, tasks):
            for item in items:
                e = item.get("estacion") or {}
                sid = str(e.get("id") or "").strip()
                lat, lon = e.get("coordenadaY_dec"), e.get("coordenadaX_dec")
                if not sid or lat is None or lon is None:
                    continue
                if sid not in stations:
                    stations[sid] = {
                        "sign": (e.get("rotulo") or "").strip(),
                        "address": (e.get("direccion") or "").strip(),
                        "locality": (e.get("localidad") or "").strip(),
                        "municipality": (e.get("municipio") or "").strip(),
                        "province": (e.get("provincia") or "").strip(),
                        "provinceId": pid,
                        "ccaaId": PROVINCE_CCAA[pid],
                        "postalCode": (e.get("codPostal") or "").strip(),
                        "schedule": (e.get("horario") or "").strip(),
                        "lat": float(lat),
                        "lon": float(lon),
                    }
                price = item.get("precio")
                if isinstance(price, (int, float)) and price > 0:
                    fuels.setdefault(fuel_key, {})[sid] = float(price)
                fp, hp = (e.get("fechaPvp") or "").strip(), (e.get("horaPvp") or "").strip()
                if fp and hp:
                    try:
                        ts = dt.datetime.strptime(f"{fp} {hp}", "%d/%m/%Y %H:%M")
                        if latest_ts is None or ts > latest_ts:
                            latest_ts = ts
                    except ValueError:
                        pass

    published = (latest_ts or dt.datetime.now(ZoneInfo("Europe/Madrid"))).strftime("%d/%m/%Y %H:%M:%S")
    return published, fuels, stations


def convert(data):
    fuels, stations = {}, {}
    for s in data.get("ListaEESSPrecio", []):
        sid = (s.get("IDEESS") or "").strip()
        lat, lon = number(s.get("Latitud")), number(s.get("Longitud (WGS84)"))
        if not sid or lat is None or lon is None:
            continue
        meta = {k: (s.get(v) or "").strip() for k, v in STATION_FIELDS.items()}
        meta["lat"], meta["lon"] = lat, lon
        stations[sid] = meta
        for field, fuel in FUELS.items():
            price = number(s.get(field))
            if price and price > 0:
                fuels.setdefault(fuel, {})[sid] = price
    return fuels, stations


def write_if_changed(path, text):
    if os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            if f.read() == text:
                return False
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)
    return True


def price_path(out, day):
    return os.path.join(out, "prices", f"{day:%Y}", f"{day:%m}", f"{day.isoformat()}.json.gz")


def missing_days(out, yesterday):
    """The days of the last week not archived yet (never before the first one), then yesterday."""
    archived = sorted(
        name[:10] for _, _, files in os.walk(os.path.join(out, "prices")) for name in files if name.endswith(".json.gz")
    )
    first = dt.date.fromisoformat(archived[0]) if archived else yesterday
    days = [yesterday - dt.timedelta(days=n) for n in range(CATCH_UP_DAYS, 0, -1)]
    return [d for d in days if d >= first and not os.path.exists(price_path(out, d))] + [yesterday]


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out", required=True, help="checkout of the archive branch")
    parser.add_argument("--date", help="dd-mm-yyyy; default: yesterday in Europe/Madrid, plus missing days")
    parser.add_argument("--source", choices=("auto", "official", "geoportal"), default="auto",
                        help="data source (default: auto, falls back to geoportal if official is unreachable)")
    args = parser.parse_args()

    today = dt.datetime.now(ZoneInfo("Europe/Madrid")).date()
    if args.source == "geoportal":
        published, fuels, stations = fetch_geoportal()
        return write_snapshot(args.out, today, published, fuels, stations, current=True)

    if args.date:
        days = [dt.datetime.strptime(args.date, "%d-%m-%Y").date()]
        prefetched = {}
    else:
        days = missing_days(args.out, today - dt.timedelta(days=1))
        prefetched = {}
        if args.source == "auto":
            try:
                prefetched[days[0]] = fetch(days[0], timeout=25, retry_waits=())
            except urllib.error.HTTPError as e:
                if e.code < 500:
                    raise
                print(f"official endpoint returned HTTP {e.code}, falling back to geoportal for {today}", file=sys.stderr)
                published, fuels, stations = fetch_geoportal()
                return write_snapshot(args.out, today, published, fuels, stations, current=True)
            except (OSError, http.client.HTTPException, json.JSONDecodeError) as e:
                print(f"official endpoint unreachable ({getattr(e, 'reason', e)}), falling back to geoportal for {today}", file=sys.stderr)
                published, fuels, stations = fetch_geoportal()
                return write_snapshot(args.out, today, published, fuels, stations, current=True)

    # One day failing must not cost the others: write what can be written, then fail the run.
    failed = []
    for day in days:
        try:
            if archive(args.out, day, current=not args.date and day == days[-1], data=prefetched.get(day)) != 0:
                failed.append(day)
        except Exception as e:  # reported below, and the run still fails
            print(f"{day}: {e}", file=sys.stderr)
            failed.append(day)
    if failed:
        print(f"not archived: {', '.join(d.isoformat() for d in failed)}", file=sys.stderr)
        return 1
    return 0


def archive(out, day, current, data=None):
    """Writes one day. Only the latest day (`current`) may rewrite stations.json."""
    if data is None:
        data = fetch(day)
    fuels, stations = convert(data)
    return write_snapshot(out, day, data.get("Fecha"), fuels, stations, current)


def write_snapshot(out, day, published, fuels, stations, current):
    if not stations or not fuels:
        print(f"{day}: empty response, nothing written", file=sys.stderr)
        return 2

    payload = json.dumps(
        {"date": day.isoformat(), "published": published, "fuels": fuels},
        ensure_ascii=False, sort_keys=True, separators=(",", ":"),
    ).encode("utf-8")
    path = price_path(out, day)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as raw, gzip.GzipFile(fileobj=raw, mode="wb", mtime=0, filename="") as gz:
        gz.write(payload)

    # stations.json describes the stations as they are now: a back-filled old
    # day must not roll it back, or the next daily run flips it again.
    stations_changed = False
    if current:
        stations_changed = write_if_changed(
            os.path.join(out, "stations.json"),
            json.dumps(stations, ensure_ascii=False, sort_keys=True, indent=0) + "\n",
        )
        write_if_changed(
            os.path.join(out, "latest.json"),
            payload.decode("utf-8") + "\n",
        )
    write_if_changed(os.path.join(out, "README.md"), README)

    size = os.path.getsize(path)
    print(f"{day}: {len(stations)} stations, {sum(len(v) for v in fuels.values())} prices, "
          f"{size} bytes gzipped, stations.json {'updated' if stations_changed else 'unchanged'}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
