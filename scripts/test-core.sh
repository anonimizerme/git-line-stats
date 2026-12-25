#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
if [[ -n "${JAVA_HOME:-}" ]]; then JAVAC="$JAVA_HOME/bin/javac"; JAVA="$JAVA_HOME/bin/java"; else JAVAC=javac; JAVA=java; fi
"$JAVAC" --release 21 -encoding UTF-8 -d "$OUT" src/main/java/io/github/gitlinestats/GitStats.java src/test/java/io/github/gitlinestats/GitStatsTest.java
"$JAVA" -cp "$OUT" io.github.gitlinestats.GitStatsTest
