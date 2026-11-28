package dev.terrainpatcher;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.neoforged.neoforge.event.AddPackFindersEvent;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Registers the in-memory patch pack at the top of the SERVER_DATA pack list.
 */
public final class PatchedBiomePack {
    private static int expectedBiomes;
    private static final List<String> defaultTrimmed = new ArrayList<>();

    private PatchedBiomePack() {
    }

    public static void register(AddPackFindersEvent event) {
        if (event.getPackType() != PackType.SERVER_DATA) {
            return;
        }
        WwooSource wwoo = WwooSource.open();
        if (wwoo == null) {
            TerrainPatcherMod.LOGGER.warn(
                    "WWOO was not found; the terrain patch will not be applied");
            return;
        }
        Rules rules;
        try {
            rules = Rules.load();
        } catch (IOException e) {
            TerrainPatcherMod.LOGGER.error("Could not load terrainpatcher rules", e);
            return;
        }

        String sourceWwoo = rules.sourceWwoo();
        if (sourceWwoo != null && !wwoo.version().startsWith(sourceWwoo)) {
            TerrainPatcherMod.LOGGER.warn(
                    "Rules were generated from WWOO {}, but the installed WWOO is {}; "
                            + "the patch will still run, but the result may differ",
                    sourceWwoo, wwoo.version());
        }

        ModpackBiomes modpack = ModpackBiomes.scan(rules.modpackDirs());
        logModpackBiomes(rules, wwoo, modpack);

        Set<ResourceLocation> biomeIds = PatchedPackResources.plan(rules, wwoo, modpack);

        PackLocationInfo location = new PackLocationInfo(
                "terrainpatcher:wwoo",
                Component.literal("WWOO terrain patch"),
                PackSource.BUILT_IN,
                Optional.empty());

        Pack.ResourcesSupplier supplier = new Pack.ResourcesSupplier() {
            @Override
            public PackResources openPrimary(PackLocationInfo info) {
                return new PatchedPackResources(info, rules, wwoo, modpack, biomeIds);
            }

            @Override
            public PackResources openFull(PackLocationInfo info, Pack.Metadata metadata) {
                return new PatchedPackResources(info, rules, wwoo, modpack, biomeIds);
            }
        };

        Pack pack = Pack.readMetaAndCreate(
                location,
                supplier,
                PackType.SERVER_DATA,
                new PackSelectionConfig(true, Pack.Position.TOP, false));

        expectedBiomes = biomeIds.size();
        int explicit = 0;
        for (ResourceLocation id : biomeIds) {
            String name = id.getPath().substring(
                    "worldgen/biome/".length(), id.getPath().length() - ".json".length());
            if (rules.hasBiome(rules.key(id.getNamespace(), name))) {
                explicit++;
            }
        }
        event.addRepositorySource(consumer -> consumer.accept(pack));
        TerrainPatcherMod.LOGGER.info(
                "Registered runtime patch: {} biome resources ({} explicit rules, {} default) "
                        + "from WWOO {}, pack at TOP",
                biomeIds.size(), explicit, biomeIds.size() - explicit, wwoo.version());
    }

    /**
     * Tells the pack author what happened to the biome files the modpack ships
     * on disk: which ones get the default trimming, and which ones are silently
     * shadowed by an explicit rule.
     */
    private static void logModpackBiomes(Rules rules, WwooSource wwoo, ModpackBiomes modpack) {
        List<String> unlistedWwoo = new ArrayList<>();
        if (rules.patchUnlistedWwooBiomes()) {
            for (String name : wwoo.biomeNames()) {
                if (rules.usesDefaults(name)) {
                    unlistedWwoo.add("minecraft:" + name);
                }
            }
        }
        if (!unlistedWwoo.isEmpty()) {
            defaultTrimmed.addAll(unlistedWwoo);
            TerrainPatcherMod.LOGGER.info(
                    "WWOO biomes without a rule, trimmed with defaults: {}", unlistedWwoo);
        }

        if (modpack.isEmpty()) {
            TerrainPatcherMod.LOGGER.info(
                    "No modpack biome files found in {}", rules.modpackDirs());
            return;
        }

        List<String> defaults = new ArrayList<>();
        List<String> explicit = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        List<String> identical = new ArrayList<>();
        List<String> shadowed = new ArrayList<>();
        for (String fullId : modpack.ids()) {
            int colon = fullId.indexOf(':');
            String namespace = fullId.substring(0, colon);
            String name = fullId.substring(colon + 1);
            String key = rules.key(namespace, name);
            if (rules.hasBiome(key)) {
                if ("minecraft".equals(namespace) && wwoo.hasBiome(name)) {
                    try {
                        byte[] patched = rules.patch(key, wwoo.read(name));
                        if (Rules.jsonEquals(patched, modpack.read(fullId))) {
                            identical.add(fullId);
                        } else {
                            shadowed.add(fullId);
                        }
                    } catch (IOException e) {
                        shadowed.add(fullId);
                    }
                } else {
                    explicit.add(fullId);
                }
            } else if (rules.isSkipped(key)) {
                skipped.add(fullId);
            } else if (rules.patchModpackBiomes()) {
                defaults.add(fullId);
            } else {
                skipped.add(fullId);
            }
        }

        TerrainPatcherMod.LOGGER.info(
                "Modpack biome files: {} ({} trimmed with defaults, {} explicit rule, "
                        + "{} skipped, {} already match the patch)",
                modpack.size(), defaults.size(), explicit.size(), skipped.size(),
                identical.size());
        if (!defaults.isEmpty()) {
            defaultTrimmed.addAll(defaults);
            TerrainPatcherMod.LOGGER.info("Biomes trimmed with defaults: {}", defaults);
        }
        if (!skipped.isEmpty()) {
            TerrainPatcherMod.LOGGER.info("Biomes left untouched: {}", skipped);
        }
        if (!shadowed.isEmpty()) {
            TerrainPatcherMod.LOGGER.warn(
                    "These modpack biome files are shadowed by an explicit rule and differ "
                            + "from it, so their edits have no effect; move the change into "
                            + "rules.json: {}", shadowed);
        }
    }

    public static void logSummary(MinecraftServer server) {
        TerrainPatcherMod.LOGGER.info(
                "Patch pack listed {}/{} biome resources; verifying the live registry",
                PatchedPackResources.listedBiomes(), expectedBiomes);
        logRegistryCheck(server);
        logDefaultTrimmed(server);
    }

    /**
     * Confirms that biomes which only exist because of the default policy (a
     * biome the pack or WWOO added) really made it into the live registry.
     */
    private static void logDefaultTrimmed(MinecraftServer server) {
        if (defaultTrimmed.isEmpty()) {
            return;
        }
        try {
            Registry<Biome> biomes = server.registryAccess()
                    .registryOrThrow(Registries.BIOME);
            for (String id : defaultTrimmed) {
                Biome biome = biomes.get(ResourceLocation.parse(id));
                if (biome == null) {
                    TerrainPatcherMod.LOGGER.warn(
                            "Default-trimmed biome {} is missing from the live registry", id);
                    continue;
                }
                int carvers = 0;
                for (var ignored : biome.getGenerationSettings()
                        .getCarvers(GenerationStep.Carving.AIR)) {
                    carvers++;
                }
                TerrainPatcherMod.LOGGER.info(
                        "Default-trimmed biome {}: present=true, air-carvers={}", id, carvers);
            }
        } catch (RuntimeException e) {
            TerrainPatcherMod.LOGGER.warn("Could not check default-trimmed biomes", e);
        }
    }

    /**
     * Reads a couple of values back out of the live biome registry.  This is a
     * much stronger signal than a log line inside the pack: it shows what the
     * game actually ended up using.
     */
    private static void logRegistryCheck(MinecraftServer server) {
        try {
            Registry<Biome> biomes = server.registryAccess()
                    .registryOrThrow(Registries.BIOME);
            Biome plains = biomes.get(ResourceLocation.withDefaultNamespace("plains"));
            int airCarvers = -1;
            if (plains != null) {
                airCarvers = 0;
                for (var ignored : plains.getGenerationSettings()
                        .getCarvers(GenerationStep.Carving.AIR)) {
                    airCarvers++;
                }
            }
            Biome desert = biomes.get(ResourceLocation.withDefaultNamespace("desert"));
            boolean camel = desert != null
                    && desert.getMobSettings().getMobs(MobCategory.CREATURE)
                    .unwrap().stream()
                    .anyMatch(spawn -> spawn.type == EntityType.CAMEL);
            boolean applied = airCarvers == 0 && camel;
            if (applied) {
                TerrainPatcherMod.LOGGER.info(
                        "Registry check: plains air-carvers={}, desert has camel={} -> "
                                + "WWOO PATCH APPLIED",
                        airCarvers, camel);
            } else {
                TerrainPatcherMod.LOGGER.warn(
                        "Registry check: plains air-carvers={} (expected 0), "
                                + "desert has camel={} (expected true) -> "
                                + "WWOO PATCH NOT APPLIED",
                        airCarvers, camel);
            }
        } catch (RuntimeException e) {
            TerrainPatcherMod.LOGGER.warn("Could not read the live biome registry", e);
        }
    }
}
