package dev.terrainpatcher;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.MetadataSectionSerializer;
import net.minecraft.server.packs.metadata.pack.PackMetadataSection;
import net.minecraft.server.packs.resources.IoSupplier;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A tiny read-only data pack that exists only in memory.
 *
 * <p>It exposes:</p>
 * <ul>
 *   <li>the {@code worldgen/biome/*.json} files that WWOO provides, rewritten
 *       by {@link Rules} (explicit delta, or the default delta for biomes that
 *       have no rule);</li>
 *   <li>biome JSONs that the modpack itself ships on disk, rewritten the same
 *       way, so a newly added biome is trimmed without editing the jar;</li>
 *   <li>the Tectonic / height / carver data bundled under
 *       {@code terrainpatcher/extras}.</li>
 * </ul>
 * <p>Nothing else is exposed, so vanilla resources are never replaced and the
 * WWOO jar on disk is never touched.</p>
 */
public final class PatchedPackResources implements PackResources {
    static final int PACK_FORMAT = 48;
    private static final String BIOME_PREFIX = "worldgen/biome/";
    private static final String BIOME_SUFFIX = ".json";
    private static final String EXTRAS_ROOT = "terrainpatcher/extras/";
    private static final byte[] EMPTY = new byte[0];
    private static final Set<String> LISTED_BIOMES = ConcurrentHashMap.newKeySet();

    private final PackLocationInfo location;
    private final Rules rules;
    private final WwooSource wwoo;
    private final ModpackBiomes modpack;
    private final Set<ResourceLocation> biomeIds;
    private final Map<String, byte[]> patchedCache = new ConcurrentHashMap<>();
    private final Map<ResourceLocation, String> extras = new LinkedHashMap<>();
    private final Set<String> namespaces = new LinkedHashSet<>();
    private final byte[] packMcmeta;

    PatchedPackResources(PackLocationInfo location, Rules rules, WwooSource wwoo,
                         ModpackBiomes modpack, Set<ResourceLocation> biomeIds) {
        this.location = location;
        this.rules = rules;
        this.wwoo = wwoo;
        this.modpack = modpack;
        this.biomeIds = biomeIds;
        for (ResourceLocation id : biomeIds) {
            namespaces.add(id.getNamespace());
        }
        loadExtrasIndex();
        this.packMcmeta = ("{\"pack\":{\"pack_format\":" + PACK_FORMAT
                + ",\"description\":\"WWOO terrain patch (runtime)\"}}")
                .getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Works out which biome resources this pack will provide.
     *
     * <p>Explicit rules always win.  Everything else depends on
     * {@code defaults} in {@code rules.json}: WWOO biomes that have no rule and
     * biomes the modpack added on disk get the default delta unless they are
     * listed in {@code defaults.skipBiomes}.</p>
     */
    static Set<ResourceLocation> plan(Rules rules, WwooSource wwoo, ModpackBiomes modpack) {
        Set<ResourceLocation> ids = new LinkedHashSet<>();

        for (String name : rules.biomeNames()) {
            if (wwoo.hasBiome(name)) {
                ids.add(biomeId("minecraft", name));
            }
        }
        if (rules.patchUnlistedWwooBiomes()) {
            for (String name : wwoo.biomeNames()) {
                if (rules.usesDefaults(name)) {
                    ids.add(biomeId("minecraft", name));
                }
            }
        }
        for (String fullId : modpack.ids()) {
            int colon = fullId.indexOf(':');
            String namespace = fullId.substring(0, colon);
            String name = fullId.substring(colon + 1);
            String key = rules.key(namespace, name);
            if (rules.hasBiome(key)
                    || (rules.patchModpackBiomes() && rules.usesDefaults(key))) {
                ids.add(biomeId(namespace, name));
            }
        }
        return ids;
    }

    private static ResourceLocation biomeId(String namespace, String name) {
        return ResourceLocation.fromNamespaceAndPath(
                namespace, BIOME_PREFIX + name + BIOME_SUFFIX);
    }

    private void loadExtrasIndex() {
        InputStream in = PatchedPackResources.class
                .getResourceAsStream("/" + EXTRAS_ROOT + "index.txt");
        if (in == null) {
            TerrainPatcherMod.LOGGER.warn("terrainpatcher extras index is missing");
            return;
        }
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab <= 0) {
                    continue;
                }
                String namespace = line.substring(0, tab);
                String path = line.substring(tab + 1);
                ResourceLocation id = ResourceLocation.fromNamespaceAndPath(namespace, path);
                extras.put(id, EXTRAS_ROOT + "data/" + namespace + "/" + path);
                namespaces.add(namespace);
            }
        } catch (IOException e) {
            TerrainPatcherMod.LOGGER.warn("Could not read terrainpatcher extras index", e);
        }
    }

    @Override
    public IoSupplier<InputStream> getRootResource(String... elements) {
        if (elements.length == 1 && "pack.mcmeta".equals(elements[0])) {
            return () -> new ByteArrayInputStream(packMcmeta);
        }
        return null;
    }

    @Override
    public IoSupplier<InputStream> getResource(PackType type, ResourceLocation id) {
        if (type != PackType.SERVER_DATA) {
            return null;
        }
        if (biomeIds.contains(id)) {
            byte[] bytes = patchedBiome(id);
            return bytes == null || bytes.length == 0
                    ? null
                    : () -> new ByteArrayInputStream(bytes);
        }
        return extraSupplier(id);
    }

    private IoSupplier<InputStream> extraSupplier(ResourceLocation id) {
        String extra = extras.get(id);
        if (extra == null) {
            return null;
        }
        return () -> PatchedPackResources.class.getResourceAsStream("/" + extra);
    }

    public static int listedBiomes() {
        return LISTED_BIOMES.size();
    }

    private byte[] patchedBiome(ResourceLocation id) {
        String cacheKey = id.toString();
        byte[] cached = patchedCache.get(cacheKey);
        if (cached != null) {
            return cached == EMPTY ? null : cached;
        }
        byte[] patched = compute(id);
        patchedCache.put(cacheKey, patched == null ? EMPTY : patched);
        return patched;
    }

    private byte[] compute(ResourceLocation id) {
        String name = biomeName(id);
        if (name == null) {
            return null;
        }
        String fullId = id.getNamespace() + ":" + name;
        String key = rules.key(id.getNamespace(), name);
        boolean explicit = rules.hasBiome(key);
        boolean inWwoo = "minecraft".equals(id.getNamespace()) && wwoo.hasBiome(name);
        boolean inModpack = modpack.contains(fullId);
        try {
            if (inWwoo && explicit) {
                byte[] raw = wwoo.read(name);
                return raw == null ? null : rules.patch(key, raw);
            }
            if (inWwoo && rules.patchUnlistedWwooBiomes() && rules.usesDefaults(key)) {
                byte[] raw = wwoo.read(name);
                return raw == null ? null : rules.patchWithDefaults(raw);
            }
            if (inModpack && explicit) {
                return rules.patch(key, modpack.read(fullId));
            }
            if (inModpack && rules.patchModpackBiomes() && rules.usesDefaults(key)) {
                return rules.patchWithDefaults(modpack.read(fullId));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read biome " + fullId, e);
        }
        return null;
    }

    private static String biomeName(ResourceLocation id) {
        String path = id.getPath();
        if (!path.startsWith(BIOME_PREFIX) || !path.endsWith(BIOME_SUFFIX)) {
            return null;
        }
        String name = path.substring(BIOME_PREFIX.length(), path.length() - BIOME_SUFFIX.length());
        return name.isEmpty() || name.indexOf('/') >= 0 ? null : name;
    }

    @Override
    public void listResources(PackType type, String namespace, String path,
                              ResourceOutput output) {
        if (type != PackType.SERVER_DATA) {
            return;
        }
        for (ResourceLocation id : biomeIds) {
            if (!id.getNamespace().equals(namespace) || !under(path, id.getPath())) {
                continue;
            }
            byte[] bytes = patchedBiome(id);
            if (bytes != null && bytes.length > 0) {
                LISTED_BIOMES.add(id.toString());
                output.accept(id, () -> new ByteArrayInputStream(bytes));
            }
        }
        for (Map.Entry<ResourceLocation, String> entry : extras.entrySet()) {
            ResourceLocation id = entry.getKey();
            if (!id.getNamespace().equals(namespace) || !under(path, id.getPath())) {
                continue;
            }
            IoSupplier<InputStream> resource = extraSupplier(id);
            if (resource != null) {
                output.accept(id, resource);
            }
        }
    }

    private static boolean under(String directory, String path) {
        return directory.isEmpty()
                || path.equals(directory)
                || path.startsWith(directory + "/");
    }

    @Override
    public Set<String> getNamespaces(PackType type) {
        return type == PackType.SERVER_DATA ? namespaces : Set.of();
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T getMetadataSection(MetadataSectionSerializer<T> serializer) {
        if (serializer == PackMetadataSection.TYPE) {
            return (T) new PackMetadataSection(
                    Component.literal("WWOO terrain patch (runtime)"),
                    PACK_FORMAT,
                    Optional.empty());
        }
        return null;
    }

    @Override
    public PackLocationInfo location() {
        return location;
    }

    @Override
    public void close() {
        // Nothing to close: everything is in memory.
    }
}
