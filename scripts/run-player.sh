#!/usr/bin/env bash
# Created for Adelaide University COMP3011 Assignment 3.
#
# Authors:
#   1. Thai Le, a1919965
#
# Copyright 2026 Thai Le

# Usage: scripts/run-player.sh [player options] <media file>   (paths may contain spaces)
set -u
ROOT="$(cd "$(dirname "$0")/.." && pwd)" || exit 1
PLAYER="$ROOT/VideoPlayer"
CLASSPATH_FILE="$PLAYER/target/run-classpath.txt"

# Not javafx:run, which splits arguments at spaces
if [ ! -f "$CLASSPATH_FILE" ] ||
    [ -n "$(find "$PLAYER/src/main" "$PLAYER/pom.xml" -newer "$CLASSPATH_FILE" -print -quit)" ]; then
    echo "Building the video player..."
    GOALS="compile dependency:build-classpath -Dmdep.outputFile=target/run-classpath.txt -Dmdep.regenerateFile=true"
    # Word splitting of GOALS is intended
    (cd "$PLAYER" && { mvn -q -o $GOALS || mvn -q $GOALS; }) || exit 1
    touch "$CLASSPATH_FILE" || exit 1
fi

exec java --enable-native-access=ALL-UNNAMED -cp "$PLAYER/target/classes:$(cat "$CLASSPATH_FILE")" \
    comp3011.VideoPlayerAppLauncher "$@"
