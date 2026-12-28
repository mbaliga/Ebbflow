#!/bin/bash
# Clickable runs this inside the Ubuntu Touch kit: it compiles the window and lays the package out in $INSTALL_DIR.
set -euo pipefail
here=$(cd "$(dirname "$0")/.." && pwd); parts=$here/build/parts/$ARCH
[ -d "$parts/jre" ] || { echo "Run package/parts.sh first."; exit 1; }
cmake -S "$here/app" -B "$BUILD_DIR/window" -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$INSTALL_DIR"
cmake --build "$BUILD_DIR/window" -j"$(nproc)"
cmake --install "$BUILD_DIR/window" --strip
mkdir -p "$INSTALL_DIR/core"
cp -a "$parts/jars" "$parts/native" "$parts/jre" "$parts/classes.jsa" "$INSTALL_DIR/core/"
cp -a "$parts/licences" "$INSTALL_DIR/licences"
cp "$here/../LICENSE" "$INSTALL_DIR/licences/ebbflow-Apache-2.0.txt"
cp "$here/app/fonts/OFL.txt" "$INSTALL_DIR/licences/hyle-grotesk-plus-OFL.txt"
cp "$here"/package/ebbflow.{png,desktop,apparmor} "$here/package/ebbflow-content.json" "$INSTALL_DIR/"
sed "s/@VERSION@/$(cat "$here/VERSION")/" "$here/package/manifest.json" >"$INSTALL_DIR/manifest.json"
chmod -R u+w "$INSTALL_DIR"
