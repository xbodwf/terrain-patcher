# Runtime test result

Test instance: `terrain-patcher/test-server`
NeoForge 21.1.265 / Minecraft 1.21.1
Mods: `wwoo-2.3.4.jar` + `terrain-patcher-1.0.0.jar`
Data packs: none (no `mechanomania-terrain` datapack)
Seed: `-66931082791475073`

## Log

```
[terrainpatcher/]: Found WWOO 2.3.4 with 53 biome files
[terrainpatcher/]: Registered runtime WWOO patch: 53 biomes from WWOO 2.3.4, pack at TOP
[minecraft/MinecraftServer]: Found new data pack terrainpatcher:wwoo, loading it automatically
...
[terrainpatcher/]: Patch pack listed 53/53 biome resources; verifying the live registry
[terrainpatcher/]: Registry check: plains air-carvers=0, desert has camel=true -> WWOO PATCH APPLIED
```

`plains` having zero air carvers and `desert` having the camel are both direct
reads from the live `Registry<Biome>` after the server started.  They are the
result of the runtime patch, not of any file on disk.

## Generated terrain

`/locate biome minecraft:jagged_peaks` -> `[-1664, 267, 1088]`, same location
as the real server.

Chunk `-104, 68` (block `-1664, 1088`) after generation:

```
status minecraft:full
sections: 34  Y range: -4..29  => world height 544
highest blocks: [(231, minecraft:snow), (223, minecraft:andesite), ...]
```

This matches the real server's sample chunk exactly (544 height, top block
`y=231` snow).

## Offline comparison

`SelfTest` against `world/datapacks/mechanomania-terrain`:

```
patched 53/53 biomes
compare biomes: 53/53 identical
```

So the runtime patch is semantically identical to the datapack currently
installed on the real server.

## Pack-added biome (default policy)

Fixture: a copy of WWOO `plains` placed at
`config/terrainpatcher/data/testmod/worldgen/biome/new_biome.json` (a biome id
that has no rule and does not exist in WWOO).  One restart, no rule edit, no
rebuilt jar:

```
Modpack biome files: 1 (1 trimmed with defaults, 0 explicit rule, 0 skipped, 0 already match the patch)
Biomes trimmed with defaults: [testmod:new_biome]
Registered runtime patch: 54 biome resources (53 explicit rules, 1 default) from WWOO 2.3.4, pack at TOP
Patch pack listed 54/54 biome resources; verifying the live registry
Registry check: plains air-carvers=0, desert has camel=true -> WWOO PATCH APPLIED
Default-trimmed biome testmod:new_biome: present=true, air-carvers=0
```

Offline output for the same file (`SelfTest --modpack`):

```
in  : monster_room present, ore_dirt present, air carvers 3
out : monster_room removed, ore_dirt removed, air carvers 0
```

Two more fixtures were checked in the same run:

- `minecraft:end_barrens` (listed in `defaults.skipBiomes`) →
  `Biomes left untouched: [minecraft:end_barrens]`
- `minecraft:plains` (has an explicit rule, but the file differs from the
  patched output) →
  `WARN ... shadowed by an explicit rule and differ from it ... [minecraft:plains]`

A third copy was put at `kubejs/data/testmod/worldgen/biome/from_kubejs.json`
to prove the client's upstream KubeJS folder is not scanned: the summary stayed
at `Modpack biome files: 1`, and `testmod:from_kubejs` never appeared.

After removing `config/terrainpatcher`, the next start returned to
`53/53` biome resources with `WWOO PATCH APPLIED`, i.e. the default policy is
a no-op when the pack has no extra biomes.
