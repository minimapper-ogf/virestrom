#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p validation
VIRESTROM_TEST_DIR=$(mktemp -d /tmp/virestrom-tests.XXXXXX)
trap 'rm -rf "$VIRESTROM_TEST_DIR"' EXIT
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
"$JAVAC" --release 11 -cp josm-tested.jar:jts-core-1.19.0.jar -d "$VIRESTROM_TEST_DIR" $(find src tests -name '*.java')
"$JAVA" -Xmx768m -Djava.awt.headless=true -cp "$VIRESTROM_TEST_DIR:josm-tested.jar:jts-core-1.19.0.jar" org.openstreetmap.josm.plugins.virestrom.buildings.GenerationChecks

"$JAVA" -Xmx768m -Djava.awt.headless=true -cp "$VIRESTROM_TEST_DIR:josm-tested.jar:jts-core-1.19.0.jar" org.openstreetmap.josm.plugins.virestrom.parcels.ParcelChecks

"$JAVA" -Xmx768m -Djava.awt.headless=true -cp "$VIRESTROM_TEST_DIR:josm-tested.jar:jts-core-1.19.0.jar" org.openstreetmap.josm.plugins.virestrom.rural.RuralChecks

"$JAVA" -Xmx768m -Djava.awt.headless=true -cp "$VIRESTROM_TEST_DIR:josm-tested.jar:jts-core-1.19.0.jar" org.openstreetmap.josm.plugins.virestrom.tagging.TaggingChecks

"$JAVA" -Xmx768m -Djava.awt.headless=true -cp "$VIRESTROM_TEST_DIR:josm-tested.jar:jts-core-1.19.0.jar" org.openstreetmap.josm.plugins.virestrom.neighbourhood.NeighbourhoodChecks

"$JAVA" -Xmx768m -Djava.awt.headless=true -cp "$VIRESTROM_TEST_DIR:josm-tested.jar:jts-core-1.19.0.jar" org.openstreetmap.josm.plugins.virestrom.PopulationStatisticsChecks
