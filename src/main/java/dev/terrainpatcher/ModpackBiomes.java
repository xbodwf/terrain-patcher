package dev.terrainpatcher;

import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Biome JSONs that the modpack itself ships on disk (KubeJS data, or the
 * {@code config/terrainpatcher/data} drop-in folder).
 *
 * <p>These are read from the game directory, not from a mod jar, so a biome
 * added to the pack is picked up on the next launch without touching the
 * patcher jar.</p>
 */
public final class ModpackBiomes {
    private static final String BIOME_DIR = "worldgen/biome";

    private final Map<String, Path> files = new LinkedHashMap<>();

    private ModpackBiomes() {
    }

    public static ModpackBiomes scan(List<String> roots) {
        ModpackBiomes result = new ModpackBiomes();
        Path gameDir = FMLPaths.GAMEDIR.get();
        for (String root : roots) {
            Path base = gameDir.resolve(root);
            if (!Files.isDirectory(base)) {
                continue;
            }
            result.scanRoot(base);
        }
        return result;
    }

    private void scanRoot(Path base) {
        List<Path> namespaces;
        try (Stream<Path> stream = Files.list(base)) {
            namespaces = stream.filter(Files::isDirectory).toList();
        } catch (IOException e) {
            TerrainPatcherMod.LOGGER.warn("Could not list {}", base, e);
            return;
        }
        for (Path namespaceDir : namespaces) {
            Path biomeDir = namespaceDir.resolve(BIOME_DIR);
            if (!Files.isDirectory(biomeDir)) {
                continue;
            }
            String namespace = namespaceDir.getFileName().toString();
            List<Path> biomeFiles;
            try (Stream<Path> stream = Files.list(biomeDir)) {
                biomeFiles = stream.filter(Files::isRegularFile).toList();
            } catch (IOException e) {
                TerrainPatcherMod.LOGGER.warn("Could not list {}", biomeDir, e);
                continue;
            }
            for (Path file : biomeFiles) {
                String fileName = file.getFileName().toString();
                if (!fileName.endsWith(".json")) {
                    continue;
                }
                String name = fileName.substring(0, fileName.length() - ".json".length());
                files.putIfAbsent(namespace + ":" + name, file);
            }
        }
    }

    public boolean isEmpty() {
        return files.isEmpty();
    }

    public int size() {
        return files.size();
    }

    /** All ids as {@code namespace:name}. */
    public Set<String> ids() {
        return Collections.unmodifiableSet(new TreeSet<>(files.keySet()));
    }

    public boolean contains(String id) {
        return files.containsKey(id);
    }

    public Path path(String id) {
        return files.get(id);
    }

    public byte[] read(String id) throws IOException {
        Path path = files.get(id);
        return path == null ? null : Files.readAllBytes(path);
    }
}
