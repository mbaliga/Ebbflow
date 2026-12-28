#!/bin/bash
# What the package holds beside the window: the core's jars, SQLite and a Java runtime with only the parts the
# core uses. Runs on a machine of the package's own kind, with Java 21, after `gradlew -p ubuntu-touch/core jars`.
set -euo pipefail
here=$(cd "$(dirname "$0")/.." && pwd)
case $(uname -m) in aarch64) arch=arm64 ;; x86_64) arch=amd64 ;; *) echo "No package for $(uname -m)."; exit 1 ;; esac
to=$here/build/parts/$arch; rm -rf "$to"; mkdir -p "$to/native"
jdk=${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")}

cp -r "$here/core/build/jars" "$to/jars"
# sqlite-jdbc brings its library for every system there is. Only this one's goes along, as a file of its own.
sqlite=$(echo "$to"/jars/sqlite-jdbc-*.jar)
unzip -p "$sqlite" "org/sqlite/native/Linux/$(uname -m)/libsqlitejdbc.so" >"$to/native/libsqlitejdbc.so"
zip -qd "$sqlite" 'org/sqlite/native/*' >/dev/null
# Java checks an archive of loaded classes against the jars' dates, so these stay the same everywhere.
find "$to/jars" -type f -exec touch -d @1766448000 {} +

"$jdk/bin/jlink" --add-modules java.base,java.sql,java.xml,java.logging --generate-cds-archive --strip-java-debug-attributes --no-header-files --no-man-pages --compress=zip-6 --output "$to/jre"
strip --strip-debug "$to"/jre/lib/*.so "$to"/jre/lib/server/*.so 2>/dev/null || true
rm -f "$to/jre/bin/keytool" "$to/jre/bin/rmiregistry"
rm -f "$to/jre/lib/server/classes_nocoops.jsa" # for heaps larger than any phone
mkdir -p "$to/licences"; cp -rL "$to/jre/legal" "$to/licences/openjdk"; rm -rf "$to/jre/legal"

# The classes the core loads when it starts, set down once, so that it starts faster. The questions are those of a first look around.
try=$(mktemp -d)
printf '%s\n' '{"id":1,"op":"hello"}' '{"id":2,"op":"sample","args":{"on":true}}' '{"id":3,"op":"day"}' '{"id":4,"op":"habits"}' '{"id":5,"op":"links"}' '{"id":6,"op":"graph"}' '{"id":7,"op":"signal","args":{"key":"steps"}}' '{"id":8,"op":"sources"}' |
  "$to/jre/bin/java" -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:ArchiveClassesAtExit="$to/classes.jsa" -Xlog:disable -Xlog:all=error:stderr \
    -Dorg.sqlite.lib.path="$to/native" -Dorg.sqlite.lib.name=libsqlitejdbc.so -cp "$to/jars/ebbflow-touch.jar" ai.ebbflow.touch.MainKt "$try/data" "$try/cache" >"$try/said"
[ "$(grep -c '"ok"' "$try/said")" = 8 ] || { echo "The core did not answer every question:"; cut -c1-200 "$try/said"; exit 1; }
rm -rf "$try"
du -sh "$to"/* | sort -h
