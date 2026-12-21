# The archive's official history, from the NAS

Since 11 December 2026 the Ministry's host (`energia.serviciosmin.gob.es`) does not accept
connections from GitHub's runners, but answers from Spain in seconds. This container runs on the
owner's NAS, in Spain. Every 3 hours it archives the official history of every past day still
missing, or stored from the geoportal, and pushes it to the `archive` branch as PabloSoage.

GitHub's `archive` workflow keeps running as before. When the Ministry does not answer it, it
stores today's prices from the geoportal. So the archive, and the app's and the web's fallback
(`latest.json`), keep moving when the NAS is off or offline. The NAS replaces those days with the
official history once it is back, within a week (`SINCE` to go further back).

- `Dockerfile`: `python:3.12-slim` with git, ssh and tzdata, plus GitHub's published host key
  (strict checking).
- `run.sh`: the loop. On each cycle it takes `tools/archive/snapshot.py` from `main`, so a change
  to the script needs no rebuild. It makes shallow single-branch clones in `data/`, and if
  GitHub pushed in the meantime it starts over from GitHub's commit.
- `compose.yml`: the NAS's SSH key mounted read-only, 512 MB, rotated logs.

Install or update (on the NAS):

```sh
mkdir -p /Volume1/Kaminari/Docker/OpenfuelArchive && cd $_
# copy Dockerfile, run.sh and compose.yml here, then:
docker compose up -d --build
docker logs -f openfuel-archive      # cat data/last-cycle: time and exit code of the last cycle
```
