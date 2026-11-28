package dev.terrainpatcher;

import net.neoforged.fml.ModList;
import net.neoforged.neoforgespi.language.IModFileInfo;
import net.neoforged.neoforgespi.locating.IModFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Locates the biome JSON files inside the installed WWOO mod jar.
 *
 * <p>WWOO 2.3.x stores them at {@code data/minecraft/worldgen/biome}; the
 * newer multi-pack layout used by WWOO 2.6.x stores the main pack at
 * {@code resources/wwoo_main/data/minecraft/worldgen/biome}.  Both layouts are
 * supported, but the rules were generated against 2.3.4.</p>
 */
public final class WwooSource {
    private final Path biomeDir;
    private final String version;
    private final Map<String, Path> files = new LinkedHashMap<>();

    private WwooSource(Path biomeDir, String version) throws IOException {
        this.biomeDir = biomeDir;
        this.version = version;
        try (Stream<Path> stream = Files.list(biomeDir)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .forEach(p -> {
                        String fileName = p.getFileName().toString();
                        files.put(fileName.substring(0, fileName.length() - 5), p);
                    });
        }
    }

    public static WwooSource open() {
        if (!ModList.get().isLoaded("wwoo")) {
            return null;
        }
        IModFileInfo info = ModList.get().getModFileById("wwoo");
        if (info == null) {
            return null;
        }
        IModFile modFile = info.getFile();
        Path dir = modFile.findResource("data", "minecraft", "worldgen", "biome");
        if (!Files.isDirectory(dir)) {
            dir = modFile.findResource(
                    "resources", "wwoo_main", "data", "minecraft", "worldgen", "biome");
        }
        if (!Files.isDirectory(dir)) {
            TerrainPatcherMod.LOGGER.warn(
                    "WWOO is installed, but no biome directory was found inside {}",
                    modFile.getFileName());
            return null;
        }
        try {
            WwooSource source = new WwooSource(dir, info.versionString());
            TerrainPatcherMod.LOGGER.info(
                    "Found WWOO {} with {} biome files", source.version, source.files.size());
            return source;
        } catch (IOException e) {
            TerrainPatcherMod.LOGGER.warn("Could not list WWOO biomes", e);
            return null;
        }
    }

    public String version() {
        return version;
    }

    public boolean hasBiome(String name) {
        return files.containsKey(name);
    }

    public Set<String> biomeNames() {
        return new TreeSet<>(files.keySet());
    }

    public byte[] read(String name) throws IOException {
        Path path = files.get(name);
        return path == null ? null : Files.readAllBytes(path);
    }

    public Path directory() {
        return biomeDir;
    }
}
