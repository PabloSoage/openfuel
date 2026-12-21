#!/bin/sh
# Every INTERVAL_HOURS: archive the official history of every past day still missing
# (or stored from the geoportal) and push it to the `archive` branch.
#
# The script itself comes from `main` on every cycle, so a change to
# tools/archive/snapshot.py reaches the NAS without rebuilding the image.
set -u

REPO=${REPO:-git@github.com:PabloSoage/openfuel.git}
INTERVAL_HOURS=${INTERVAL_HOURS:-3}
KEY=${KEY:-/ssh/id_ed25519}
DATA=/data

export GIT_SSH_COMMAND="ssh -i $KEY -o IdentitiesOnly=yes -o StrictHostKeyChecking=yes -o UserKnownHostsFile=/etc/openfuel/known_hosts"
git config --global user.name "${GIT_NAME:-PabloSoage}"
git config --global user.email "${GIT_EMAIL:-p.soage@udc.es}"

# A shallow, single-branch copy of `branch`, exactly as on GitHub.
sync() {
    dir=$1 branch=$2
    if [ -d "$dir/.git" ]; then
        git -C "$dir" fetch -q --depth 1 origin "$branch" \
            && git -C "$dir" reset -q --hard FETCH_HEAD \
            && git -C "$dir" clean -qfdx
    else
        rm -rf "$dir" && git clone -q --depth 1 --single-branch -b "$branch" "$REPO" "$dir"
    fi
}

cycle() {
    sync "$DATA/main" main || return 1
    # GitHub's job may push between our fetch and our push: start over from its commit.
    for attempt in 1 2 3; do
        sync "$DATA/archive" archive || return 1
        python3 "$DATA/main/tools/archive/snapshot.py" --out "$DATA/archive" --source official ${SINCE:+--since "$SINCE"}
        rc=$?
        git -C "$DATA/archive" add -A
        if git -C "$DATA/archive" diff --cached --quiet; then
            echo "Nothing new."
            return $rc
        fi
        days=$(git -C "$DATA/archive" diff --cached --name-only --diff-filter=AM -- prices \
            | xargs -rn1 basename | cut -d. -f1 | sort | paste -sd, - | sed 's/,/, /g')
        git -C "$DATA/archive" commit -q -m "Prices of ${days:-no new day} (official history, from the NAS)"
        if git -C "$DATA/archive" push -q origin HEAD:archive; then
            echo "Pushed: ${days:-no new day}"
            return $rc
        fi
        echo "Push rejected, GitHub wrote in the meantime: again (attempt $attempt)"
    done
    return 1
}

while true; do
    echo "$(date -Is) cycle starts"
    cycle
    rc=$?
    echo "$(date -Is) cycle ends, exit $rc"
    echo "$(date -Is) $rc" > "$DATA/last-cycle"
    sleep $((INTERVAL_HOURS * 3600))
done
