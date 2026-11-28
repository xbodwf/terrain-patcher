package dev.terrainpatcher;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The biome delta rules.
 *
 * <p>These rules are derived from the difference between the upstream WWOO
 * biome JSON and the deliberately trimmed biome JSON used by the Mechanomania
 * server.  Only deltas live here: feature ids to delete, a handful of feature
 * insertions, the carver list and the spawner categories that changed.  No
 * WWOO biome file is bundled with this mod.</p>
 */
public final class Rules {
    private static final Gson GSON = new Gson();

    private final JsonObject root;
    private final Map<String, JsonObject> biomes = new LinkedHashMap<>();
    private final List<String> order = new ArrayList<>();
    private final List<String> globalRemoveFeatures = new ArrayList<>();

    /** Delta applied to biomes that have no explicit entry (may be empty). */
    private final JsonObject defaultDelta = new JsonObject();
    private boolean defaultForUnlistedWwoo;
    private boolean defaultForModpack;
    private final Set<String> skipDefaults = new LinkedHashSet<>();
    private final List<String> modpackDirs = new ArrayList<>();

    private Rules(JsonObject root) {
        this.root = root;
        if (root.has("globalRemoveFeatures")) {
            for (JsonElement e : root.getAsJsonArray("globalRemoveFeatures")) {
                globalRemoveFeatures.add(e.getAsString());
            }
        }
        JsonObject biomeObject = root.getAsJsonObject("biomes");
        if (biomeObject != null) {
            for (Map.Entry<String, JsonElement> entry : biomeObject.entrySet()) {
                biomes.put(entry.getKey(), entry.getValue().getAsJsonObject());
                order.add(entry.getKey());
            }
        }
        readDefaults(root.getAsJsonObject("defaults"));
    }

    private void readDefaults(JsonObject defaults) {
        if (defaults == null) {
            // An older rules file: new biomes are left untouched, as before.
            return;
        }
        defaultForUnlistedWwoo = flag(defaults, "applyToUnlistedWwooBiomes", true);
        defaultForModpack = flag(defaults, "applyToModpackBiomes", true);
        for (String key : new String[]{"removeFeatures", "addFeatures",
                "carvers", "setSpawnCategories"}) {
            if (defaults.has(key)) {
                defaultDelta.add(key, defaults.get(key).deepCopy());
            }
        }
        if (defaults.has("skipBiomes")) {
            for (JsonElement e : defaults.getAsJsonArray("skipBiomes")) {
                skipDefaults.add(normalize(e.getAsString()));
            }
        }
        if (defaults.has("modpackDirs")) {
            for (JsonElement e : defaults.getAsJsonArray("modpackDirs")) {
                modpackDirs.add(e.getAsString());
            }
        }
        if (modpackDirs.isEmpty()) {
            // Only our own drop-in folder.  The client's kubejs/ belongs to the
            // upstream Mechanomania pack and is not scanned.
            modpackDirs.add("config/terrainpatcher/data");
        }
    }

    private static boolean flag(JsonObject object, String key, boolean fallback) {
        return object.has(key) ? object.get(key).getAsBoolean() : fallback;
    }

    /** {@code minecraft:plains} and {@code plains} are the same rule key. */
    private static String normalize(String key) {
        return key.startsWith("minecraft:") ? key.substring("minecraft:".length()) : key;
    }

    /**
     * Rule key for a biome id.  Minecraft biomes keep the historical bare-name
     * form ({@code plains}); other namespaces use {@code namespace:name}.
     */
    public String key(String namespace, String name) {
        return "minecraft".equals(namespace) ? name : namespace + ":" + name;
    }

    public static Rules load() throws IOException {
        try (InputStream in = Rules.class.getResourceAsStream("/terrainpatcher/rules.json")) {
            if (in == null) {
                throw new IOException("terrainpatcher/rules.json is missing from the mod jar");
            }
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                return new Rules(JsonParser.parseReader(reader).getAsJsonObject());
            }
        }
    }

    public Set<String> biomeNames() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(order));
    }

    public boolean hasBiome(String name) {
        return biomes.containsKey(name);
    }

    public int biomeCount() {
        return order.size();
    }

    public String description() {
        JsonObject meta = root.getAsJsonObject("meta");
        return meta != null && meta.has("description")
                ? meta.get("description").getAsString()
                : "WWOO terrain patch";
    }

    /** WWOO version the deltas were generated from, or null if unknown. */
    public String sourceWwoo() {
        JsonObject meta = root.getAsJsonObject("meta");
        return meta != null && meta.has("sourceWwoo")
                ? meta.get("sourceWwoo").getAsString()
                : null;
    }

    public boolean patchUnlistedWwooBiomes() {
        return defaultForUnlistedWwoo;
    }

    public boolean patchModpackBiomes() {
        return defaultForModpack;
    }

    public List<String> modpackDirs() {
        return Collections.unmodifiableList(modpackDirs);
    }

    /**
     * Whether the default delta should be applied to a biome with this rule
     * key, i.e. it has no explicit entry and is not listed in
     * {@code defaults.skipBiomes}.
     */
    public boolean usesDefaults(String key) {
        return !biomes.containsKey(key) && !skipDefaults.contains(key);
    }

    public boolean isSkipped(String key) {
        return skipDefaults.contains(key);
    }

    /**
     * Applies the delta rules to a raw WWOO biome JSON.
     */
    public byte[] patch(String name, byte[] raw) {
        JsonObject delta = biomes.get(name);
        return delta == null ? raw : apply(raw, delta);
    }

    /**
     * Applies the default delta ({@code defaults.removeFeatures},
     * {@code defaults.carvers}, ...) to a biome that has no explicit entry.
     */
    public byte[] patchWithDefaults(byte[] raw) {
        return apply(raw, defaultDelta);
    }

    private byte[] apply(byte[] raw, JsonObject delta) {
        JsonElement parsed = JsonParser.parseString(new String(raw, StandardCharsets.UTF_8));
        if (!parsed.isJsonObject()) {
            return raw;
        }
        JsonObject biome = parsed.getAsJsonObject();

        for (String id : globalRemoveFeatures) {
            removeFeature(biome, id);
        }
        if (delta.has("removeFeatures")) {
            for (JsonElement e : delta.getAsJsonArray("removeFeatures")) {
                removeFeature(biome, e.getAsString());
            }
        }
        if (delta.has("addFeatures")) {
            for (JsonElement e : delta.getAsJsonArray("addFeatures")) {
                addFeature(biome, e.getAsJsonObject());
            }
        }
        if (delta.has("carvers")) {
            biome.add("carvers", delta.getAsJsonObject("carvers").deepCopy());
        }
        if (delta.has("setSpawnCategories")) {
            JsonObject spawners = biome.has("spawners") && biome.get("spawners").isJsonObject()
                    ? biome.getAsJsonObject("spawners")
                    : new JsonObject();
            for (Map.Entry<String, JsonElement> entry
                    : delta.getAsJsonObject("setSpawnCategories").entrySet()) {
                spawners.add(entry.getKey(), entry.getValue().deepCopy());
            }
            biome.add("spawners", spawners);
        }

        return GSON.toJson(biome).getBytes(StandardCharsets.UTF_8);
    }

    /** Semantic JSON comparison, used to detect files the patch shadows. */
    public static boolean jsonEquals(byte[] a, byte[] b) {
        try {
            return JsonParser.parseString(new String(a, StandardCharsets.UTF_8))
                    .equals(JsonParser.parseString(new String(b, StandardCharsets.UTF_8)));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static void removeFeature(JsonObject biome, String id) {
        JsonArray steps = biome.getAsJsonArray("features");
        if (steps == null) {
            return;
        }
        for (JsonElement stepElement : steps) {
            if (!stepElement.isJsonArray()) {
                continue;
            }
            JsonArray step = stepElement.getAsJsonArray();
            for (int i = 0; i < step.size(); i++) {
                JsonElement feature = step.get(i);
                if (feature.isJsonPrimitive() && feature.getAsString().equals(id)) {
                    step.remove(i);
                    return;
                }
            }
        }
    }

    private static void addFeature(JsonObject biome, JsonObject add) {
        JsonArray steps = biome.getAsJsonArray("features");
        if (steps == null) {
            steps = new JsonArray();
            biome.add("features", steps);
        }
        int stepIndex = add.has("step") ? add.get("step").getAsInt() : steps.size();
        if (stepIndex < 0) {
            stepIndex = 0;
        }
        while (steps.size() <= stepIndex) {
            steps.add(new JsonArray());
        }
        JsonArray step = steps.get(stepIndex).getAsJsonArray();
        String id = add.get("id").getAsString();

        if (add.has("index")) {
            int index = Math.max(0, Math.min(add.get("index").getAsInt(), step.size()));
            step.add(new com.google.gson.JsonPrimitive(id));
            // JsonArray has no insert(); shift the tail manually.
            for (int i = step.size() - 1; i > index; i--) {
                step.set(i, step.get(i - 1));
            }
            step.set(index, new com.google.gson.JsonPrimitive(id));
            return;
        }
        if (add.has("before")) {
            int index = indexOf(step, add.get("before").getAsString());
            if (index >= 0) {
                step.add(new com.google.gson.JsonPrimitive(id));
                for (int i = step.size() - 1; i > index; i--) {
                    step.set(i, step.get(i - 1));
                }
                step.set(index, new com.google.gson.JsonPrimitive(id));
                return;
            }
        }
        if (add.has("after")) {
            int index = indexOf(step, add.get("after").getAsString());
            if (index >= 0) {
                step.add(new com.google.gson.JsonPrimitive(id));
                for (int i = step.size() - 1; i > index + 1; i--) {
                    step.set(i, step.get(i - 1));
                }
                step.set(index + 1, new com.google.gson.JsonPrimitive(id));
                return;
            }
        }
        step.add(new com.google.gson.JsonPrimitive(id));
    }

    private static int indexOf(JsonArray array, String value) {
        for (int i = 0; i < array.size(); i++) {
            JsonElement element = array.get(i);
            if (element.isJsonPrimitive() && element.getAsString().equals(value)) {
                return i;
            }
        }
        return -1;
    }
}
