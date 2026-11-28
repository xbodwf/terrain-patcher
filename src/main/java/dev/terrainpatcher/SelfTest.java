package dev.terrainpatcher;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Standalone harness used to prove the patch off-line, outside Minecraft.
 *
 * <pre>
 * java -cp terrain-patcher.jar:gson.jar dev.terrainpatcher.SelfTest \
 *      --wwoo input/wwoo-2.3.4.jar --extras input/extras/data \
 *      --out out/selftest-pack \
 *      --compare /path/to/world/datapacks/mechanomania-terrain
 * </pre>
 */
public final class SelfTest {
    private SelfTest() {
    }

    public static void main(String[] args) throws Exception {
        Path wwoo = null;
        Path out = Path.of("out/selftest-pack");
        Path extras = null;
        Path compare = null;
        Path modpack = null;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--wwoo" -> wwoo = Path.of(args[++i]);
                case "--out" -> out = Path.of(args[++i]);
                case "--extras" -> extras = Path.of(args[++i]);
                case "--compare" -> compare = Path.of(args[++i]);
                case "--modpack" -> modpack = Path.of(args[++i]);
                default -> throw new IllegalArgumentException("Unknown argument: " + args[i]);
            }
        }
        if (wwoo == null) {
            throw new IllegalArgumentException("--wwoo <jar> is required");
        }

        Rules rules = Rules.load();
        Files.createDirectories(out.resolve("data/minecraft/worldgen/biome"));

        int patched = 0;
        List<String> missing = new ArrayList<>();
        try (ZipFile zip = new ZipFile(wwoo.toFile())) {
            for (String name : rules.biomeNames()) {
                ZipEntry entry = findBiomeEntry(zip, name);
                if (entry == null) {
                    missing.add(name);
                    continue;
                }
                byte[] raw;
                try (InputStream in = zip.getInputStream(entry)) {
                    raw = in.readAllBytes();
                }
                Path target = out.resolve("data/minecraft/worldgen/biome/" + name + ".json");
                Files.write(target, rules.patch(name, raw));
                patched++;
            }
        }

        if (extras != null) {
            copyTree(extras, out.resolve("data"));
        }
        Files.writeString(out.resolve("pack.mcmeta"),
                "{\"pack\":{\"pack_format\":48,\"description\":\"terrain-patcher self test\"}}\n",
                StandardCharsets.UTF_8);

        System.out.println("patched " + patched + "/" + rules.biomeCount() + " biomes -> " + out);
        if (!missing.isEmpty()) {
            System.out.println("missing from WWOO: " + missing);
        }

        if (modpack != null) {
            int defaults = 0;
            int explicit = 0;
            int untouched = 0;
            for (Path namespaceDir : listDirs(modpack)) {
                String namespace = namespaceDir.getFileName().toString();
                Path biomeDir = namespaceDir.resolve("worldgen/biome");
                if (!Files.isDirectory(biomeDir)) {
                    continue;
                }
                for (Path file : listFiles(biomeDir)) {
                    String fileName = file.getFileName().toString();
                    if (!fileName.endsWith(".json")) {
                        continue;
                    }
                    String name = fileName.substring(0, fileName.length() - 5);
                    String key = rules.key(namespace, name);
                    byte[] raw = Files.readAllBytes(file);
                    byte[] result;
                    if (rules.hasBiome(key)) {
                        result = rules.patch(key, raw);
                        explicit++;
                    } else if (rules.isSkipped(key) || !rules.patchModpackBiomes()) {
                        result = raw;
                        untouched++;
                    } else {
                        result = rules.patchWithDefaults(raw);
                        defaults++;
                    }
                    Path target = out.resolve(
                            "modpack/" + namespace + "/worldgen/biome/" + name + ".json");
                    Files.createDirectories(target.getParent());
                    Files.write(target, result);
                }
            }
            System.out.println("modpack biomes: " + (defaults + explicit + untouched)
                    + " (default " + defaults + ", explicit " + explicit
                    + ", untouched " + untouched + ") -> " + out.resolve("modpack"));
        }

        if (compare != null) {
            int ok = 0;
            List<String> bad = new ArrayList<>();
            for (String name : rules.biomeNames()) {
                Path ours = out.resolve("data/minecraft/worldgen/biome/" + name + ".json");
                Path theirs = compare.resolve("data/minecraft/worldgen/biome/" + name + ".json");
                if (!Files.exists(theirs)) {
                    bad.add(name + " (missing in datapack)");
                    continue;
                }
                JsonElement a = JsonParser.parseString(Files.readString(ours, StandardCharsets.UTF_8));
                JsonElement b = JsonParser.parseString(Files.readString(theirs, StandardCharsets.UTF_8));
                if (a.equals(b)) {
                    ok++;
                } else {
                    bad.add(name);
                }
            }
            System.out.println("compare biomes: " + ok + "/" + rules.biomeCount()
                    + " identical" + (bad.isEmpty() ? "" : ", different: " + bad));
        }
    }

    private static java.util.List<Path> listDirs(Path dir) throws IOException {
        try (var stream = Files.list(dir)) {
            return stream.filter(Files::isDirectory).sorted().toList();
        }
    }

    private static java.util.List<Path> listFiles(Path dir) throws IOException {
        try (var stream = Files.list(dir)) {
            return stream.filter(Files::isRegularFile).sorted().toList();
        }
    }

    private static ZipEntry findBiomeEntry(ZipFile zip, String name) {        String file = "worldgen/biome/" + name + ".json";
        ZipEntry entry = zip.getEntry("data/minecraft/" + file);
        if (entry == null) {
            entry = zip.getEntry("resources/wwoo_main/data/minecraft/" + file);
        }
        return entry;
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (var stream = Files.walk(from)) {
            for (Path source : (Iterable<Path>) stream::iterator) {
                if (!Files.isRegularFile(source)) {
                    continue;
                }
                Path relative = from.relativize(source);
                Path target = to.resolve(relative.toString());
                Files.createDirectories(target.getParent());
                try (InputStream in = Files.newInputStream(source);
                     OutputStream output = Files.newOutputStream(target)) {
                    in.transferTo(output);
                }
            }
        }
    }
}
