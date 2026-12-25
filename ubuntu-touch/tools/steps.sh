#!/bin/bash
# The window with a phone's step counter beside it: do the steps reach the record?   steps.sh <window>
# Needs root for /run/sensord.sock, python3-dbus and python3-gi.
set -euo pipefail
window=$1 here=$(cd "$(dirname "$0")/.." && pwd) home=$(mktemp -d)
cat >"$home/bus.conf" <<X
<busconfig><type>system</type><listen>unix:path=$home/bus</listen><auth>EXTERNAL</auth><policy context="default"><allow send_destination="*" eavesdrop="true"/><allow eavesdrop="true"/><allow own="*"/></policy></busconfig>
X
dbus-daemon --config-file="$home/bus.conf" --nofork 2>/dev/null & bus=$!
trap 'kill $bus ${fake:-} 2>/dev/null; rm -rf "$home" /run/sensord.sock' EXIT
export DBUS_SYSTEM_BUS_ADDRESS=unix:path=$home/bus; sleep .5
${PYTHON:-python3} "$here/tools/fake_sensord.py" >"$home/fake" & fake=$!
for _ in $(seq 30); do grep -q ready "$home/fake" && break; sleep .2; done
echo '[{"wait": 20}, {"do": "Steps.look()", "wait": 20}, {"do": "Steps.look()", "wait": 10, "shot": "70-steps"}, {"do": "push(\"About\", {})", "shot": "71-privacy"}]' >"$home/walk.json"
up=$(cut -d. -f1 /proc/uptime) now=$(date +%s); mkdir -p "$home/kept/config/ebbflow.asoc"
if [ -z "${STILL:-}" ]; then
  # The phone was looked at an hour before it last started: what the chip counted since then is new.
  seen="at=$(((now - up - 3600) * 1000)) up=90000 boot=1 count=500" want='1[0-9]{3}'
else
  # STILL=1: looked at since that start, no steps until five minutes ago, and the clock was set back two hours in between.
  seen="at=$(((now + 7200) * 1000)) up=$((up - 600)) still=$((up - 300)) boot=1 count=500" want='5[0-9]{2}'
fi
printf '[steps]\n%s\n' "${seen// /$'\n'}" >"$home/kept/config/ebbflow.asoc/ebbflow.ini"
KEEP=$home/kept "$here/tools/look.sh" "$window" "$home/walk.json" "${2:-$home/pictures}"
sqlite3 -readonly "$home/kept/data/ebbflow.asoc/ebbflow/record.db" "SELECT key, src, kind, COUNT(*), CAST(SUM(value) AS INT), (MAX(until) - MIN(at)) / 60000 FROM obs GROUP BY key" | tee "$home/told"
grep -Eq '^steps\|import:phone-steps\|PHONE\|[1-9][0-9]*\|'"$want" "$home/told"
