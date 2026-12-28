#!/bin/bash
# Plays a script in the test build of the window, with the real core behind it, and keeps the pictures.
#   look.sh <window> <script.json> <folder for pictures>
# KEEP=<folder> keeps what the app wrote. EBBFLOW_JARS and EBBFLOW_JAVA say where the core is.
set -euo pipefail
window=$1 script=$(readlink -f "$2") pictures=$3; mkdir -p "$pictures"
home=${KEEP:-$(mktemp -d)}; [ -n "${KEEP:-}" ] || trap 'rm -rf "$home"' EXIT
export XDG_DATA_HOME=$home/data XDG_CONFIG_HOME=$home/config XDG_CACHE_HOME=$home/cache XDG_RUNTIME_DIR=$home/run; mkdir -p -m 700 "$home"/{data,config,cache,run}
here=$(cd "$(dirname "$0")/.." && pwd)
# A window that lies in a finished package uses the core beside it.
[ -d "$(dirname "$window")/core" ] || export EBBFLOW_JARS=${EBBFLOW_JARS:-$here/core/build/jars} EBBFLOW_JAVA=${EBBFLOW_JAVA:-$(command -v java)}
export EBBFLOW_LOOK=$home/script.json EBBFLOW_PICTURES=$(readlink -f "$pictures")
export GRID_UNIT_PX=${GRID_UNIT_PX:-16} LIBGL_ALWAYS_SOFTWARE=1 QT_QPA_PLATFORM=xcb TZ=${TZ:-Asia/Kolkata}
python3 "$here/tools/table.py" >"$home/table.csv"
# BROKEN=1 starts with a record that is no record.
[ -z "${BROKEN:-}" ] || { mkdir -p "$home/data/ebbflow.asoc/ebbflow"; seq 3000 >"$home/data/ebbflow.asoc/ebbflow/record.db"; }
sed "s|@HOME@|$home|g" "$script" >"$home/script.json"
timeout 100 xvfb-run -a -s "-screen 0 1800x2000x24" "$window" >"$home/said" 2>&1 || { cat "$home/said"; exit 1; }
# Off a phone there is no Content Hub and no sound service. Any other word from the window is a mistake in it.
if grep -v "PulseAudioService\|Lomiri.Content\|com.lomiri.content\|APP_ID isn't set\|Implicitly defined\|JAVA_TOOL_OPTIONS\|^look: done\|^$" "$home/said"; then echo "The window complained."; exit 1; fi
grep -q '^look: done' "$home/said"
