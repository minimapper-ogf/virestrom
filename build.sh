#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
JAR="${JAVA_HOME:+$JAVA_HOME/bin/}jar"
VIRESTROM_BUILD_DIR=$(mktemp -d /tmp/virestrom-build.XXXXXX)
trap 'rm -rf "$VIRESTROM_BUILD_DIR"' EXIT
mkdir -p dist
# Package only fresh classes. JOSM supplies JTS via Plugin-Requires: jts.
"$JAVAC" -classpath './josm-tested.jar:./jts-core-1.19.0.jar' --release 11 -d "$VIRESTROM_BUILD_DIR" $(find src -name '*.java')
"$JAR" cfm dist/virestrom-2.jar manifest.txt -C "$VIRESTROM_BUILD_DIR" .
echo 'Built dist/virestrom-2.jar'
if [[ "${1:-}" == '--install' ]]; then
    TARGET_DIR="${VIRESTROM_PLUGIN_DIR:-$HOME/.var/app/org.openstreetmap.josm/data/JOSM/plugins}"
    mkdir -p "$TARGET_DIR"
    cp dist/virestrom-2.jar "$TARGET_DIR/"
    echo "Installed to $TARGET_DIR"
fi
