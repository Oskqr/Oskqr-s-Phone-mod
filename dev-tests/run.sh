#!/bin/sh
# Compiles the whole mod against hand-written stubs of the Minecraft/Fabric API (signatures taken from Fabric's
# 26.2 source), then runs headless logic tests. This is NOT a substitute for building against the real game:
# it catches mistakes in this mod's own code, not mistakes in my memory of the game's API.
# Needs JDK 25 (or 21) and the Concentus jar:  CONCENTUS=/path/concentus-1.0.2.jar ./dev-tests/run.sh
set -e
cd "$(dirname "$0")/.."
: "${CONCENTUS:?set CONCENTUS to the concentus-1.0.2.jar path}"
rm -rf /tmp/hs-out /tmp/hs-cfg && mkdir -p /tmp/hs-out /tmp/hs-cfg
javac -proc:none -cp "$CONCENTUS" -d /tmp/hs-out $(find dev-tests/stubs -name '*.java') $(find src -name '*.java') dev-tests/Smoke.java
java -Dcfg=/tmp/hs-cfg -cp "/tmp/hs-out:$CONCENTUS" dev.handset.client.Smoke
