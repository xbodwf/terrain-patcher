# terrain-patcher

A small NeoForge 1.21.1 mod that patches **WWOO** at runtime.  It does not
modify Minecraft, the game jar, the WWOO jar, or any file on disk.

Put `terrain-patcher-1.0.0.jar` in the same `mods/` folder as
`wwoo-2.3.4.jar` and start the game.  On every launch the mod:

1. finds the installed WWOO jar;
2. reads its 53 overworld biome JSONs;
3. applies the deltas in `terrainpatcher/rules.json` **in memory**;
4. registers the result as a required, top-priority `SERVER_DATA` pack
   (`terrainpatcher:wwoo`);
5. also serves the bundled Tectonic / height / carver data.

Minecraft's `RegistryDataLoader` then reads the patched JSONs as if they had
always been there.  The game never sees the unpatched WWOO biome files.

## Patch lifecycle

There is **no persistent patched copy and no cache on disk**.  Every game
start rebuilds the patch from:

- the WWOO jar that is installed at that moment;
- the rules that are inside the patcher jar at that moment.

Within one game session each biome is parsed and patched once, then cached in
memory.  The next launch starts clean.

Consequences:

- If the patcher jar is replaced with a newer one that adds a biome rule, the
  next launch applies it automatically.
- If WWOO is updated, the next launch uses the new WWOO files as the base.
- If the pack adds a biome, the next launch picks it up and trims it with the
  `defaults` rules (see below).
- Nothing has to be deleted or invalidated, and no game restart is needed
  after the jar is in place.

The mod exposes:

- every `worldgen/biome/*.json` it decides to provide (see the next section);
- the bundled `tectonic`, `minecraft` (noise/carver/dimension_type) and
  `wythers` extras.

It does not replace other vanilla resources.

## Adding a biome to the pack

Three cases, in order of precedence.

**1. New biome id, added by us.**  Drop the file into
`config/terrainpatcher/data/<ns>/worldgen/biome/<name>.json` (relative to the
game directory; the same path works on the client and on the server).  The next
launch reads it from disk and applies the `defaults` block of `rules.json`:

- remove `monster_room`, `monster_room_deep`, `ore_dirt`, `ore_gravel`;
- replace the `air` carver list with `[]`.

No jar rebuild, no rule editing.  The launch log tells you what happened:

```text
Modpack biome files: 1 (1 trimmed with defaults, 0 explicit rule, 0 skipped, ...)
Biomes trimmed with defaults: [testmod:new_biome]
Default-trimmed biome testmod:new_biome: present=true, air-carvers=0
```

To leave a biome alone, put its id in `defaults.skipBiomes`.  To give it a
hand-written delta, add an entry to `biomes` (see case 3).

**2. New biome id, shipped by a WWOO update.**  A WWOO biome that has no rule
gets the same `defaults` treatment, so a WWOO update cannot silently bring back
monster rooms.

**3. An id that already has an explicit rule** (the current 53).  The explicit
rule wins, and the base is the WWOO file, because the rule is a delta against
WWOO.  If you also ship one of those 53 in `config/terrainpatcher/data`, the
patch shadows the file and the launch log warns:

```text
These modpack biome files are shadowed by an explicit rule and differ from it,
so their edits have no effect; move the change into rules.json: [minecraft:plains]
```

In that case move the change into `rules.json` (or regenerate the rules with
`tools/gen_rules.py` after editing the pack files).

A brand-new biome id also has to be reachable from a biome source (the
overworld multi-noise parameter list, or a mod's own source).  The patcher
never ships a parameter list, so it does not fight the pack over that file.

The policy itself lives in `rules.json`:

```json
"defaults": {
  "applyToUnlistedWwooBiomes": true,
  "applyToModpackBiomes": true,
  "modpackDirs": ["config/terrainpatcher/data"],
  "skipBiomes": ["minecraft:end_barrens", "minecraft:end_highlands",
                 "minecraft:end_midlands", "minecraft:small_end_islands"],
  "removeFeatures": ["minecraft:monster_room", "minecraft:monster_room_deep",
                     "minecraft:ore_dirt", "minecraft:ore_gravel"],
  "carvers": { "air": [] }
}
```

`modpackDirs` are relative to the game directory.  Only this folder is scanned:
the client's `kubejs/` belongs to the upstream Mechanomania pack, not to us, so
the patcher leaves it completely alone.

## What the rules do

Derived from WWOO 2.3.4 vs. the Mechanomania biome JSONs:

- remove `monster_room`, `monster_room_deep`, `ore_dirt`, `ore_gravel` from
  every patched biome;
- remove `disk_clay` / `disk_sand` / `disk_gravel` where the pack did;
- add `wythers:terrain/local/stone_cliffs` and
  `minecraft:patch_cactus_desert` where the pack did;
- clear the `air` carver list in 51 biomes, keep the deep-dark carvers;
- replace the changed spawner categories (bat counts, desert camel, ice-spike
  hoglin removal).

## Build

```bash
./build.sh
```

Output: `out/terrain-patcher-1.0.0.jar`.

The build uses the NeoForge 21.1.265 and Minecraft 1.21.1 jars from
`$MINECRAFT_LIB` (default: `$HOME/Projects/minecraft-fabric/libraries`).
Point that variable at any 1.21.1 NeoForge installation.  No Gradle project
is required.

## Offline self-test

```bash
GSON=/home/xbouo/Projects/minecraft-fabric/libraries/com/google/code/gson/gson/2.10.1/gson-2.10.1.jar
java -cp "build/classes:$GSON" dev.terrainpatcher.SelfTest \
  --wwoo input/wwoo-2.3.4.jar \
  --extras input/extras/data \
  --out out/selftest-pack \
  --compare /home/xbouo/Projects/minecraft-fabric/world/datapacks/mechanomania-terrain
```

The self-test writes the patched pack to `out/selftest-pack` and compares each
biome semantically with the datapack the server currently uses.  Expected:

```
patched 53/53 biomes
compare biomes: 53/53 identical
```

Add `--modpack <dir>` to also exercise the default policy against a folder of
`<namespace>/worldgen/biome/*.json` files:

```bash
java -cp "build/classes:$GSON" dev.terrainpatcher.SelfTest \
  --wwoo input/wwoo-2.3.4.jar --out out/selftest-pack \
  --modpack /tmp/opencode/modpack-test
```

It prints how many modpack biomes were trimmed with defaults, had an explicit
rule, or were skipped, and writes the result to `out/selftest-pack/modpack/`.

## Runtime test

`test-server/` is a throwaway NeoForge 21.1.265 server containing only
`wwoo-2.3.4.jar` and this mod (no terrain datapack).  With the same seed
(`-66931082791475073`) it produced the same `jagged_peaks` location as the
real server and the same sample chunk:

- chunk `-104, 68` (`block -1664, 1088`)
- section range `-4..29` → 544-block world height
- highest block `y=231`, `minecraft:snow`

The server log also contains the live-registry check:

```
Patch pack listed 53/53 biome resources; verifying the live registry
Registry check: plains air-carvers=0, desert has camel=true -> WWOO PATCH APPLIED
```

`plains` has no air carvers and `desert` has the camel only because the patch
was applied.  Those values are read back from the game's real biome registry.

The same instance was also used to test a pack-added biome: a copy of WWOO's
`plains` placed at
`config/terrainpatcher/data/testmod/worldgen/biome/new_biome.json`.  On the
next start (no rule, no jar change):

```
Modpack biome files: 1 (1 trimmed with defaults, 0 explicit rule, 0 skipped, ...)
Biomes trimmed with defaults: [testmod:new_biome]
Registered runtime patch: 54 biome resources (53 explicit rules, 1 default) from WWOO 2.3.4
Patch pack listed 54/54 biome resources; verifying the live registry
Registry check: plains air-carvers=0, desert has camel=true -> WWOO PATCH APPLIED
Default-trimmed biome testmod:new_biome: present=true, air-carvers=0
```

`present=true` and `air-carvers=0` are read from the live registry, i.e. the
new biome really was loaded from the in-memory pack and trimmed.  After the
fixture was removed, the next start was back to `53/53`.

## Licensing

- The mod code and rules are MIT.
- The bundled Tectonic-derived data is MIT; see
  `src/main/resources/terrainpatcher/LICENSES/Tectonic.txt`.
- **No WWOO data is bundled.**  The patcher reads the WWOO jar that the user
  already installed.  WWOO is CC BY-NC-ND 4.0; this private build is for
  personal use and is not redistributed.
