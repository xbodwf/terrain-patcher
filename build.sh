#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
# Point MINECRAFT_LIB at any NeoForge 21.1.265 / Minecraft 1.21.1 install
# (the directory that contains net/, com/, org/ ...).
LIB="${MINECRAFT_LIB:-$HOME/Projects/minecraft-fabric/libraries}"

NEO="$LIB/net/neoforged/neoforge/21.1.265/neoforge-21.1.265-universal.jar"
MC="$LIB/net/minecraft/server/1.21.1-20240808.144430/server-1.21.1-20240808.144430-srg.jar"
FML="$LIB/net/neoforged/fancymodloader/loader/4.0.45/loader-4.0.45.jar"
BUS="$LIB/net/neoforged/bus/8.0.5/bus-8.0.5.jar"
GSON="$LIB/com/google/code/gson/gson/2.10.1/gson-2.10.1.jar"
SLF4J="$LIB/org/slf4j/slf4j-api/2.0.9/slf4j-api-2.0.9.jar"
DFU="$LIB/com/mojang/datafixerupper/8.0.16/datafixerupper-8.0.16.jar"
GUAVA="$LIB/com/google/guava/guava/32.1.2-jre/guava-32.1.2-jre.jar"
BRIGADIER="$LIB/com/mojang/brigadier/1.3.10/brigadier-1.3.10.jar"
DIST="$LIB/net/neoforged/api/distmarker/1.0.0/distmarker-1.0.0.jar"

if [ -f "$DIST" ]; then DIST_CP="$DIST"; else DIST_CP=""; fi

CP="$NEO:$MC:$FML:$BUS:$GSON:$SLF4J:$DFU:$GUAVA:$BRIGADIER:$DIST_CP"

cd "$ROOT"
rm -rf build/classes
mkdir -p build/classes out

find src/main/java -name '*.java' > build/sources.txt
javac -encoding UTF-8 --release 21 -cp "$CP" -d build/classes @build/sources.txt

# resources (rules, extras index/data, mod metadata)
cp -a src/main/resources/. build/classes/

cat > build/MANIFEST.MF <<'EOF'
Manifest-Version: 1.0
Main-Class: dev.terrainpatcher.SelfTest
EOF

rm -f out/terrain-patcher-1.0.0.jar
jar --create --file out/terrain-patcher-1.0.0.jar --manifest build/MANIFEST.MF -C build/classes .

echo "built $ROOT/out/terrain-patcher-1.0.0.jar"
ls -lh out/terrain-patcher-1.0.0.jar
