#!/bin/sh
# Builds and tests every supported Minecraft version from this one branch.
set -e
cd "$(dirname "$0")"
for mc in 26.2 26.3; do
	./gradlew -Pmc="$mc" clean test build --offline
done
echo
echo "Jars in dist/:"
ls -1 dist/tracescout-*.jar
