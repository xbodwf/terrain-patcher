#!/usr/bin/env python3
"""
Generate rules.json for terrain-patcher.

This is a *build-time* tool: it derives the biome-delta rules by comparing
WWOO 2.3.4 (upstream) with the modified biome JSONs shipped in the
Mechanomania pack's kubejs folder.  The resulting rules.json contains only
deltas (feature ids / carver lists / spawner entries), not full biome files.

Run from the project root:  python3 tools/gen_rules.py
"""
import collections
import copy
import json
import os
import re
import sys
import zipfile

PACK = os.path.expanduser(
    "~/Games/Minecraft/.minecraft/versions/Mechanomania")
WWOO = PACK + "/mods/wwoo-2.3.4.jar"
KUBE = PACK + "/kubejs/data/minecraft/worldgen/biome"
OUT = os.path.join(os.path.dirname(os.path.dirname(
    os.path.abspath(__file__))), "rules.json")

GLOBAL_REMOVE = [
    "minecraft:monster_room",
    "minecraft:monster_room_deep",
    "minecraft:ore_dirt",
    "minecraft:ore_gravel",
]

# Biomes the pack ships but does not want trimmed: the End is not part of this
# terrain port, so the patcher must leave those files alone.
SKIP_DEFAULTS = [
    "minecraft:end_barrens",
    "minecraft:end_highlands",
    "minecraft:end_midlands",
    "minecraft:small_end_islands",
]


def load_wwoo(z, name):
    for n in z.namelist():
        if n.endswith("data/minecraft/worldgen/biome/" + name + ".json"):
            return json.loads(z.read(n))
    return None


def load_pack(name):
    raw = open(os.path.join(KUBE, name + ".json"), encoding="utf-8").read()
    try:
        return json.loads(raw)
    except Exception:
        # 5 files were left broken by the pack author (bare comma lines /
        # trailing commas).  Repair, same as the Python builder did.
        lines = [ln for ln in raw.splitlines() if ln.strip() != ","]
        return json.loads(re.sub(r",(\s*[\]}])", r"\1", "\n".join(lines)))


def feature_counter(biome):
    return collections.Counter(
        f for step in biome.get("features", []) for f in step)


def find_add_position(pack_biome, feature):
    for si, step in enumerate(pack_biome.get("features", [])):
        for fi, f in enumerate(step):
            if f == feature:
                if fi == 0:
                    return {"step": si, "index": 0}
                prev = step[fi - 1]
                return {"step": si, "after": prev}
    raise RuntimeError("cannot locate " + feature)


def build_rules():
    z = zipfile.ZipFile(WWOO)
    rules = {
        "meta": {
            "name": "mechanomania-terrain",
            "pack_format": 48,
            "sourceWwoo": "2.3.4",
            "generatedBy": "tools/gen_rules.py",
            "description": ("Mechanomania terrain only: Tectonic noise + "
                            "WWOO-merged biomes (structures/end/ore-vein "
                            "tweaks removed)"),
        },
        "globalRemoveFeatures": GLOBAL_REMOVE,
        # Applied to biomes that have no explicit entry below: biomes WWOO adds
        # in a later version, and biomes we add to our own pack.  Explicit rules
        # always win, so this never changes the 53 entries generated here.
        # NOTE: the client's kubejs/ is the upstream Mechanomania pack, so it is
        # deliberately not scanned; our own additions live in
        # config/terrainpatcher/data.
        "defaults": {
            "applyToUnlistedWwooBiomes": True,
            "applyToModpackBiomes": True,
            "modpackDirs": ["config/terrainpatcher/data"],
            "skipBiomes": SKIP_DEFAULTS,
            "removeFeatures": GLOBAL_REMOVE,
            "carvers": {"air": []},
        },
        "biomes": {},
    }
    total = 0
    for f in sorted(os.listdir(KUBE)):
        if not f.endswith(".json"):
            continue
        name = f[:-5]
        if name.startswith("end_") or name == "small_end_islands":
            continue  # End is not part of this port
        w = load_wwoo(z, name)
        if w is None:
            continue
        total += 1
        k = load_pack(name)
        wf, kf = feature_counter(w), feature_counter(k)
        remove = [x for x in (wf - kf).elements() if x not in GLOBAL_REMOVE]
        add = [x for x in (kf - wf).elements()]
        d = {}
        if remove:
            d["removeFeatures"] = remove
        if add:
            d["addFeatures"] = [dict(find_add_position(k, x), id=x)
                                for x in add]
        if k.get("carvers") != w.get("carvers"):
            d["carvers"] = k.get("carvers")
        spawn = {}
        ws = w.get("spawners", {})
        ks = k.get("spawners", {})
        for cat in sorted(set(ws) | set(ks)):
            # Store the whole ordered category when it differs.  Order matters
            # (e.g. the desert camel is inserted before the wolf), and these
            # are just vanilla spawner entries, so this stays a compact delta.
            if ws.get(cat, []) != ks.get(cat, []):
                spawn[cat] = ks.get(cat, [])
        if spawn:
            d["setSpawnCategories"] = spawn
        if d:
            rules["biomes"][name] = d
    print("WWOO biomes seen:", total, "| rule entries:", len(rules["biomes"]))
    return rules


def apply_rules(w, rules):
    b = copy.deepcopy(w)
    for rem in rules.get("removeFeatures", []):
        for step in b.get("features", []):
            if rem in step:
                step.remove(rem)
                break
    for add in rules.get("addFeatures", []):
        step = b["features"][add["step"]]
        if "index" in add:
            step.insert(add["index"], add["id"])
        elif "before" in add:
            step.insert(step.index(add["before"]), add["id"])
        elif "after" in add:
            step.insert(step.index(add["after"]) + 1, add["id"])
        else:
            step.append(add["id"])
    if "carvers" in rules:
        b["carvers"] = copy.deepcopy(rules["carvers"])
    sp = rules.get("setSpawnCategories")
    if sp:
        for cat, entries in sp.items():
            b.setdefault("spawners", {})[cat] = copy.deepcopy(entries)
    return b


def verify(rules):
    z = zipfile.ZipFile(WWOO)
    g = {"removeFeatures": rules["globalRemoveFeatures"]}
    ok = bad = 0
    bad_names = []
    for f in sorted(os.listdir(KUBE)):
        if not f.endswith(".json"):
            continue
        name = f[:-5]
        if name.startswith("end_") or name == "small_end_islands":
            continue
        w = load_wwoo(z, name)
        if w is None:
            continue
        br = copy.deepcopy(rules["biomes"].get(name, {}))
        per = dict(br)
        per["removeFeatures"] = list(g["removeFeatures"]) + list(
            br.get("removeFeatures", []))
        got = apply_rules(w, per)
        want = load_pack(name)
        if json.dumps(got, sort_keys=True) == json.dumps(want, sort_keys=True):
            ok += 1
        else:
            bad += 1
            bad_names.append(name)
    print("verify: identical", ok, "| different", bad, bad_names)


if __name__ == "__main__":
    rules = build_rules()
    with open(OUT, "w", encoding="utf-8") as fh:
        json.dump(rules, fh, indent=2, ensure_ascii=False, sort_keys=False)
        fh.write("\n")
    print("wrote", OUT)
    verify(rules)
