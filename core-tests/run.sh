#!/bin/sh
# Runs the 136 protocol tests: crypto, key pinning, Opus/jitter/JPEG, group calls, and a full run against the real relay.
# Needs Node 20+, JDK 21+, `npm install` done in ../relay, and the Concentus jar:
#   CONCENTUS=/path/concentus-1.0.2.jar ./run.sh
set -e
cd "$(dirname "$0")"
: "${CONCENTUS:?set CONCENTUS to the concentus-1.0.2.jar path}"
rm -rf /tmp/hs-core && mkdir /tmp/hs-core
javac -proc:none -cp "$CONCENTUS" -d /tmp/hs-core $(find core-src -name '*.java') Harness.java
java -cp "/tmp/hs-core:$CONCENTUS" Harness
