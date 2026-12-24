#!/bin/sh
# Builds the mod and puts the finished jar in ./dist. Needs Java 25 (https://adoptium.net).
set -e
cd "$(dirname "$0")"
if ! command -v java >/dev/null 2>&1; then echo "Java is not installed. Install Java 25 first (https://adoptium.net)."; exit 1; fi
major=$(java -version 2>&1 | head -1 | sed -E 's/.*"([0-9]+).*/\1/')
if [ "$major" -lt 25 ]; then echo "You have Java $major but this needs Java 25 or newer (https://adoptium.net)."; exit 1; fi
chmod +x ./gradlew
./gradlew build
mkdir -p dist
cp build/libs/handset-*.jar dist/ && rm -f dist/*-sources.jar
echo
echo "Done. Your mod is in the dist folder:"
ls dist
echo "Put it in your Minecraft mods folder together with Fabric API for 26.2."
