#!/usr/bin/env python3
"""Yearly price-history packages, published as GitHub releases `history-YYYY` (openfuel).

The Ministry's historic service goes back to 1 January 2007 (one request per day,
~8-12 MB of JSON, all of Spain). This script turns a year of it into a few small
files that the app downloads on demand:

    national.json.gz    {"year", "start", "days", "last", "average": {FUEL: [...]}, "count": {FUEL: [...]}}
    provinces.json.gz   {"year", "start", "days", "last", "average": {PP: {FUEL: [...]}}}
    PP.json.gz          one per province: {"year", "province", "start", "days", "last",
                         "stations": {IDEESS: {sign, address, locality, municipality, lat, lon,
                                               "prices": {FUEL: [...]}}}}

Every list has one value per day of the year, in thousandths of a euro per litre
(the Ministry's own precision), 0 where there is no price; averages are the plain
mean of the stations with a price that day, rounded the same way. "last" is the
index of the last day with data. Fuel names as in core/.../model/Fuel.kt.

Two ways to fill a year:

    official  --from 2007-01-01 --to 2026-12-20 --out DIR   from the Ministry (only
              answers from Spain: run it on the NAS); resumable per year
    archive   --year 2026 --archive ARCHIVE_CHECKOUT --base DIR --out DIR
              the days in the `archive` branch on top of an existing package (GitHub's
              daily job for the current year)

Standard library only.
"""
import argparse
import array
import concurrent.futures
import datetime as dt
import gzip
import json
import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "archive"))
import snapshot  # noqa: E402  (fetch, convert, the TLS context, fuel names)

META = ("sign", "address", "locality", "municipality", "lat", "lon")


def mills(price):
    return int(round(price * 1000))


class Year:
    """A year of prices: per station and fuel, one int per day (0 = none)."""

    def __init__(self, year):
        self.year = year
        self.start = dt.date(year, 1, 1)
        self.days = (dt.date(year + 1, 1, 1) - self.start).days
        self.series = {}  # sid -> {fuel: array('i')}
        self.meta = {}    # sid -> {provinceId, sign, ...}
        self.filled = set()  # day indices with data

    def put_day(self, day, fuels, stations):
        """fuels {FUEL: {sid: price €}}; stations {sid: meta} (may lack some sids)."""
        i = (day - self.start).days
        for sid, m in stations.items():
            pid = str(m.get("provinceId") or "").strip().zfill(2)
            if pid and pid != "00":
                self.meta[sid] = {"provinceId": pid, **{k: m.get(k) for k in META}}
        # Today's data replaces whatever the day held.
        for per_fuel in self.series.values():
            for values in per_fuel.values():
                values[i] = 0
        for fuel, prices in fuels.items():
            for sid, price in prices.items():
                if price and price > 0:
                    per_fuel = self.series.setdefault(sid, {})
                    values = per_fuel.get(fuel)
                    if values is None:
                        values = per_fuel[fuel] = array.array("i", bytes(4 * self.days))
                    values[i] = mills(price)
        self.filled.add(i)

    def load(self, directory):
        """An earlier package of this year, as written by write()."""
        for name in sorted(os.listdir(directory)):
            if len(name) != len("00.json.gz") or not name[:2].isdigit():
                continue
            with gzip.open(os.path.join(directory, name), "rt", encoding="utf-8") as f:
                data = json.load(f)
            if data.get("year") != self.year:
                raise ValueError(f"{name} is of {data.get('year')}, not {self.year}")
            pid = data["province"]
            for sid, s in data["stations"].items():
                self.meta[sid] = {"provinceId": pid, **{k: s.get(k) for k in META}}
                per_fuel = self.series.setdefault(sid, {})
                for fuel, values in s["prices"].items():
                    per_fuel[fuel] = array.array("i", values)
                    self.filled.update(i for i, v in enumerate(values) if v)
        return self

    def last(self):
        return max(self.filled) if self.filled else -1

    def write(self, out):
        os.makedirs(out, exist_ok=True)
        last = self.last()
        head = {"year": self.year, "start": self.start.isoformat(), "days": self.days, "last": last}
        by_province = {}
        for sid, per_fuel in self.series.items():
            pid = self.meta.get(sid, {}).get("provinceId")
            if pid and any(any(v) for v in per_fuel.values()):
                by_province.setdefault(pid, []).append(sid)

        national_sum, national_n, provinces = {}, {}, {}
        for pid, sids in sorted(by_province.items()):
            stations, p_sum, p_n = {}, {}, {}
            for sid in sorted(sids, key=lambda s: (len(s), s)):
                m = self.meta[sid]
                prices = {}
                for fuel, values in sorted(self.series[sid].items()):
                    if not any(values):
                        continue
                    prices[fuel] = values.tolist()
                    for acc_sum, acc_n in ((p_sum, p_n), (national_sum, national_n)):
                        s = acc_sum.setdefault(fuel, [0] * self.days)
                        n = acc_n.setdefault(fuel, [0] * self.days)
                        for i, v in enumerate(values):
                            if v:
                                s[i] += v
                                n[i] += 1
                stations[sid] = {**{k: m.get(k) for k in META}, "prices": prices}
            dump(os.path.join(out, f"{pid}.json.gz"), {**head, "province": pid, "stations": stations})
            provinces[pid] = {f: average(p_sum[f], p_n[f]) for f in sorted(p_sum)}
        dump(os.path.join(out, "provinces.json.gz"), {**head, "average": provinces})
        dump(os.path.join(out, "national.json.gz"), {
            **head,
            "average": {f: average(national_sum[f], national_n[f]) for f in sorted(national_sum)},
            "count": {f: national_n[f] for f in sorted(national_n)},
        })
        return len(by_province), sum(len(v) for v in by_province.values())


def average(sums, counts):
    return [int(round(s / n)) if n else 0 for s, n in zip(sums, counts)]


def dump(path, data):
    payload = json.dumps(data, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")
    tmp = path + ".tmp"
    with open(tmp, "wb") as raw, gzip.GzipFile(fileobj=raw, mode="wb", mtime=0, filename="", compresslevel=9) as gz:
        gz.write(payload)
    os.replace(tmp, path)


def safe_official_day(day):
    """(day, (fuels, stations)) from the Ministry, or (day, the exception)."""
    try:
        return day, snapshot.convert(snapshot.fetch(day))
    except Exception as e:
        return day, e


def cmd_official(args):
    first = dt.date.fromisoformat(args.date_from)
    last = dt.date.fromisoformat(args.date_to)
    failed_any = False
    for year in range(first.year, last.year + 1):
        out = os.path.join(args.out, str(year))
        marker = os.path.join(out, "complete.json")
        y_first = max(first, dt.date(year, 1, 1))
        y_last = min(last, dt.date(year, 12, 31))
        if os.path.exists(marker):
            with open(marker, encoding="utf-8") as f:
                done = json.load(f)
            if done.get("to") >= y_last.isoformat() and not done.get("missing"):
                print(f"{year}: already built up to {done['to']}", flush=True)
                continue
        y = Year(year)
        days = [y_first + dt.timedelta(days=n) for n in range((y_last - y_first).days + 1)]
        missing, empty = [], []
        started = dt.datetime.now()
        with concurrent.futures.ThreadPoolExecutor(args.workers) as pool:
            # map, not as_completed: it lets go of each day once consumed, while
            # as_completed keeps every finished future (a whole day of Spain each).
            for n, (d, result) in enumerate(pool.map(safe_official_day, days), 1):
                if isinstance(result, Exception):  # listed as missing; the year is retried later
                    print(f"{d}: {result}", file=sys.stderr, flush=True)
                    missing.append(d.isoformat())
                elif result[1]:
                    y.put_day(d, *result)
                else:  # the Ministry answers, with no station: it has nothing for that day (21-22/05/2025)
                    empty.append(d.isoformat())
                result = None
                if n % 30 == 0:
                    print(f"{year}: {n}/{len(days)} days, {(dt.datetime.now() - started).seconds} s", flush=True)
        provinces, stations = y.write(out)
        with open(marker, "w", encoding="utf-8") as f:
            json.dump({"from": y_first.isoformat(), "to": y_last.isoformat(), "missing": sorted(missing),
                       "empty": sorted(empty)}, f)
        print(f"{year}: {len(days) - len(missing) - len(empty)} days, {stations} stations in {provinces} provinces"
              f"{'; empty at the Ministry ' + ', '.join(sorted(empty)) if empty else ''}"
              f"{'; missing ' + ', '.join(sorted(missing)) if missing else ''}", flush=True)
        failed_any |= bool(missing)
    return 1 if failed_any else 0


def cmd_archive(args):
    year = args.year
    y = Year(year)
    if args.base and os.path.isdir(args.base) and any(n.endswith(".json.gz") for n in os.listdir(args.base)):
        y.load(args.base)
    prices_dir = os.path.join(args.archive, "prices", str(year))
    files = sorted(
        os.path.join(root, n) for root, _, names in os.walk(prices_dir) for n in names if n.endswith(".json.gz")
    ) if os.path.isdir(prices_dir) else []
    if not files:
        print(f"{year}: no day in the archive", flush=True)
        return 0
    first_day = dt.date.fromisoformat(os.path.basename(files[0])[:10])
    if not y.filled and first_day > y.start:
        # Without the backfilled package the year would start in the middle: do not publish that.
        print(f"::warning::{year}: no package to build on and the archive starts on {first_day}: skipped", flush=True)
        return 0
    with open(os.path.join(args.archive, "stations.json"), encoding="utf-8") as f:
        current = json.load(f)
    for path in files:
        day = dt.date.fromisoformat(os.path.basename(path)[:10])
        with gzip.open(path, "rt", encoding="utf-8") as f:
            fuels = json.load(f)["fuels"]
        sids = {sid for prices in fuels.values() for sid in prices}
        # The archive keeps station details only as they are now; known stations keep theirs.
        stations = {sid: current[sid] for sid in sids if sid in current and sid not in y.meta}
        y.put_day(day, fuels, stations)
    provinces, stations = y.write(args.out)
    print(f"{year}: {len(files)} days from the archive, last day {y.start + dt.timedelta(days=y.last())}; "
          f"{stations} stations in {provinces} provinces", flush=True)
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = parser.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("official", help="from the Ministry's historic service")
    p.add_argument("--from", dest="date_from", default="2007-01-01")
    p.add_argument("--to", dest="date_to", required=True)
    p.add_argument("--out", required=True, help="one directory per year is written inside")
    p.add_argument("--workers", type=int, default=2)
    p = sub.add_parser("archive", help="the archive branch's days on top of an existing package")
    p.add_argument("--year", type=int, required=True)
    p.add_argument("--archive", required=True, help="checkout of the archive branch")
    p.add_argument("--base", help="directory with the year's current package")
    p.add_argument("--out", required=True)
    args = parser.parse_args()
    return cmd_official(args) if args.cmd == "official" else cmd_archive(args)


if __name__ == "__main__":
    sys.exit(main())
