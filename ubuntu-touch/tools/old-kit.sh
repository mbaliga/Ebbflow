#!/bin/bash
# Every screen on Ubuntu Touch 20.04's own Qt 5.12 and libraries, with the core from the finished package.
#   old-kit.sh <the 20.04 .click file> <folder for pictures>
set -euo pipefail
here=$(cd "$(dirname "$0")/.." && pwd) click=$(readlink -f "$1"); mkdir -p "$2"; pictures=$(readlink -f "$2"); arch=$(dpkg --print-architecture)
docker run --rm -v "$here:/src:ro" -v "$click:/app.click:ro" -v "$pictures:/pictures" "clickable/$arch-20.04-$arch" bash -euc '
  cp -r /src /tmp/src; dpkg-deb -x /app.click /tmp/app
  cmake -S /tmp/src/app -B /tmp/window -DLOOK=ON >/dev/null; cmake --build /tmp/window -j4 >/dev/null; cp /tmp/window/ebbflow /tmp/app/ebbflow
  status=0; for look in sample own large light; do /tmp/src/tools/look.sh /tmp/app/ebbflow /tmp/src/tools/looks/$look.json /pictures || status=1; done
  chown -R '"$(id -u):$(id -g)"' /pictures; exit $status'
