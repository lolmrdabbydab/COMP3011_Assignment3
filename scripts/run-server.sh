#!/usr/bin/env bash
# Created for Adelaide University COMP3011 Assignment 3.
#
# Authors:
#   1. Thai Le, a1919965
#
# Copyright 2026 Thai Le

# Usage: scripts/run-server.sh <key-file> [extra server options]
set -u
ROOT="$(cd "$(dirname "$0")/.." && pwd)" || exit 1
[ $# -ge 1 ] || { echo "Usage: $0 <key-file> [extra server options]" >&2; exit 2; }
KEY_FILE="$1"
shift
[ -r "$KEY_FILE" ] || { echo "Cannot read key file: $KEY_FILE" >&2; exit 1; }
JAR="$ROOT/SubtitleServer/target/SubtitleServer.jar"

# Rebuild only if needed, offline first so a missing network can't stop a demo
if [ ! -f "$JAR" ] ||
    [ -n "$(find "$ROOT/SubtitleServer/src/main" "$ROOT/SubtitleServer/pom.xml" -newer "$JAR" -print -quit)" ]; then
    echo "Building the subtitle server..."
    (cd "$ROOT/SubtitleServer" && { mvn -q -o package -DskipTests || mvn -q package -DskipTests; }) || exit 1
fi

# The key's path is passed, never its contents; one cache folder wherever this is started from
exec java -jar "$JAR" "--openai.key-file=$KEY_FILE" "--subtitles.cache-dir=$ROOT/subtitle-cache" "$@"
