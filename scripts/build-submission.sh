#!/usr/bin/env bash
# Created for Adelaide University COMP3011 Assignment 3.
#
# Authors:
#   1. Thai Le, a1919965
#
# Copyright 2026 Thai Le

# Usage: scripts/build-submission.sh <output-folder>   (never overwrites)
set -u
ROOT="$(cd "$(dirname "$0")/.." && pwd)" || exit 1
[ $# -eq 1 ] || { echo "Usage: $0 <output-folder>" >&2; exit 2; }
mkdir -p "$1" || exit 1
OUT="$(cd "$1" && pwd)" || exit 1
TITAN="$OUT/titan.zip"
GRADESCOPE="$OUT/gradescope.zip"
for target in "$TITAN" "$GRADESCOPE"; do
    [ ! -e "$target" ] || { echo "Already exists, not overwriting: $target" >&2; exit 1; }
done

WORK="$(mktemp -d)" || exit 1
# Removes only the temporary folder created on the line above
cleanup() {
    [ -n "$WORK" ] || return 0
    [ -d "$WORK" ] || return 0
    rm -rf -- "$WORK"
}
trap cleanup EXIT

mkdir "$WORK/server" "$WORK/titan" "$WORK/player" "$WORK/server-zip" "$WORK/parts" || exit 1
cp -R "$ROOT/SubtitleServer/pom.xml" "$ROOT/SubtitleServer/src" "$WORK/server/" || exit 1
echo "Testing and building the server jar..."
(cd "$WORK/server" && mvn -q -o verify > build.log 2>&1) || { tail -30 "$WORK/server/build.log" >&2; exit 1; }

# TITAN: player pom.xml + src + exactly one jar at the top level
cp -R "$ROOT/VideoPlayer/pom.xml" "$ROOT/VideoPlayer/src" "$WORK/server/target/SubtitleServer.jar" \
    "$WORK/titan/" || exit 1
(cd "$WORK/titan" && zip -qrX "$TITAN" . -x '*.DS_Store') || exit 1

# Gradescope: a zip of the two project zips, each w/ its design explanation
cp -R "$ROOT/VideoPlayer/pom.xml" "$ROOT/VideoPlayer/src" "$ROOT/VideoPlayer/README.md" "$WORK/player/" || exit 1
cp -R "$ROOT/SubtitleServer/pom.xml" "$ROOT/SubtitleServer/src" "$ROOT/README.md" "$WORK/server-zip/" || exit 1
(cd "$WORK/player" && zip -qrX "$WORK/parts/VideoPlayer.zip" . -x '*.DS_Store') || exit 1
(cd "$WORK/server-zip" && zip -qrX "$WORK/parts/SubtitleServer.zip" . -x '*.DS_Store') || exit 1
(cd "$WORK/parts" && zip -qX "$GRADESCOPE" VideoPlayer.zip SubtitleServer.zip) || exit 1

echo "Built $TITAN"
echo "Built $GRADESCOPE"
