#!/bin/bash
# Uses the window as a person would, with a pointer and a keyboard: makes a habit, ticks it, unticks it, ticks it again,
# closes the window, and looks in the record.   use.sh <window>
set -euo pipefail
here=$(cd "$(dirname "$0")/.." && pwd)
if [ "${1:-}" != inside ]; then exec timeout 90 xvfb-run -a -s "-screen 0 1000x1700x24" "$0" inside "$(readlink -f "$1")"; fi
window=$2 home=$(mktemp -d); trap 'kill ${app:-} ${wm:-} 2>/dev/null; rm -rf "$home"' EXIT
export XDG_DATA_HOME=$home/data XDG_CONFIG_HOME=$home/config XDG_CACHE_HOME=$home/cache XDG_RUNTIME_DIR=$home/run; mkdir -p -m 700 "$home"/{data,config,cache,run}
export EBBFLOW_JARS=${EBBFLOW_JARS:-$here/core/build/jars} EBBFLOW_JAVA=${EBBFLOW_JAVA:-$(command -v java)} GRID_UNIT_PX=16 LIBGL_ALWAYS_SOFTWARE=1 QT_QPA_PLATFORM=xcb
openbox & wm=$!; sleep 1; "$window" >"$home/said" 2>&1 & app=$!
id=$(xdotool search --sync --onlyvisible --name '^Ebbflow$' | tail -1); xdotool windowactivate --sync "$id" windowsize --sync "$id" 800 1600; sleep 3
press() { xdotool mousemove --window "$id" "$1" "$2" click 1; sleep "${3:-1.2}"; }
press 493 1540        # Habits
press 155 360         # Add a habit
press 200 515         # its name
xdotool type --delay 40 'Evening walk'; sleep .5
press 126 1063 2       # Keep
press 707 212; press 707 212; press 707 212 2
[ -z "${2:-}" ] || xdotool getwindowname "$id" >/dev/null
xdotool windowclose "$id" 2>/dev/null || true; for _ in $(seq 20); do kill -0 $app 2>/dev/null || break; sleep .2; done
db=$home/data/ebbflow.asystemofcells/ebbflow/record.db
grep -v 'PulseAudio\|Lomiri\|Implicitly\|JAVA_TOOL\|^$' "$home/said" || true
sqlite3 -readonly "$db" "SELECT text FROM texts WHERE name = 'mine'" | tee "$home/mine"; sqlite3 -readonly "$db" "SELECT COUNT(*), SUM(retracted IS NULL) FROM obs" | tee "$home/rows"
grep -q '"label":"Evening walk"' "$home/mine" && grep -qx '2|1' "$home/rows"
