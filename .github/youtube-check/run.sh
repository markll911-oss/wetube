#!/usr/bin/env bash
# Compiles and runs YoutubeCheck.java against the NewPipeExtractor jars in app/libs plus the
# runtime libraries the app declares in app/build.gradle.kts. Usage: run.sh [libs-dir]
set -euo pipefail
LIBS="${1:-app/libs}"
DIR=$(mktemp -d); mkdir -p "$DIR/jars"
M=https://repo1.maven.org/maven2
for a in org/jsoup/jsoup/1.24.1/jsoup-1.24.1 \
         com/google/code/findbugs/jsr305/3.0.2/jsr305-3.0.2 \
         com/google/protobuf/protobuf-javalite/4.36.2/protobuf-javalite-4.36.2 \
         org/mozilla/rhino/1.8.1/rhino-1.8.1 \
         org/mozilla/rhino-engine/1.8.1/rhino-engine-1.8.1 \
         org/jetbrains/kotlin/kotlin-stdlib/2.2.21/kotlin-stdlib-2.2.21; do
  for i in 1 2 3 4; do curl -fsSL -o "$DIR/jars/$(basename $a).jar" "$M/$a.jar" && break || sleep $((i*5)); done
  test -s "$DIR/jars/$(basename $a).jar"
done
CP="$LIBS/newpipe-extractor.jar:$LIBS/newpipe-timeago-parser.jar:$LIBS/nanojson.jar:$DIR/jars/*"
javac -encoding UTF-8 -d "$DIR/classes" -cp "$CP" "$(dirname "$0")/YoutubeCheck.java" \
  "$(dirname "$0")/../../app/src/main/java/com/wetube/app/data/FilteredSearch.java"
java -cp "$DIR/classes:$CP" YoutubeCheck
