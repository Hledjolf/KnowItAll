package hledjolf.knowitall.hytale;

import com.hypixel.hytale.assetstore.AssetPack;
import com.hypixel.hytale.server.core.asset.AssetModule;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.PluginBase;
import com.hypixel.hytale.server.core.plugin.PluginManager;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import knowitall.sidecar.Sidecars;

/**
 * Finds the {@code knowitall.sidecar} files (CONTRACT.md §6): every {@code knowitall/**.json} inside each loaded
 * mod's jar or folder, and inside data-only asset packs, as that mod's. A server owner's file at
 * {@code <data>/overrides/<Group>_<Name>/<path>} replaces the mod's file with the same path, or adds one (the same
 * convention as QuestGenerator's, until CommandDeck's shared loader exists). Files are read in path order.
 */
final class SidecarFiles {
    static final String DIR = "knowitall/";

    private SidecarFiles() {
    }

    static List<Sidecars.ModFiles> find(Path dataDir, Consumer<String> warn) {
        List<Sidecars.ModFiles> out = new ArrayList<>();
        TreeSet<String> seen = new TreeSet<>();
        for (PluginBase p : PluginManager.get().getPlugins()) {
            if (!(p instanceof JavaPlugin) || ((JavaPlugin) p).getFile() == null) continue;
            String mod = p.getIdentifier().toString();
            seen.add(mod.toLowerCase(Locale.ROOT));
            Map<String, String> files = new TreeMap<>();
            try {
                read(((JavaPlugin) p).getFile(), files);
            } catch (IOException | RuntimeException e) {
                warn.accept("can't read the KnowItAll files in " + ((JavaPlugin) p).getFile().getFileName() + ": " + e.getMessage());
                continue;
            }
            overrides(dataDir, mod, files, warn);
            if (!files.isEmpty()) out.add(new Sidecars.ModFiles(mod, files));
        }
        try {
            AssetModule am = AssetModule.get();
            if (am != null) {
                for (AssetPack pack : am.getAssetPacks()) {
                    String mod = pack.getName();
                    if (mod == null || pack.getRoot() == null || !seen.add(mod.toLowerCase(Locale.ROOT))) continue;
                    Map<String, String> files = new TreeMap<>();
                    try {
                        read(pack.getRoot(), files);
                    } catch (IOException | RuntimeException e) {
                        warn.accept("can't read the KnowItAll files in the pack " + mod + ": " + e.getMessage());
                        continue;
                    }
                    overrides(dataDir, mod, files, warn);
                    if (!files.isEmpty()) out.add(new Sidecars.ModFiles(mod, files));
                }
            }
        } catch (RuntimeException e) {
            warn.accept("can't list the asset packs: " + e);
        }
        return out;
    }

    private static void read(Path jarOrDir, Map<String, String> into) throws IOException {
        if (Files.isDirectory(jarOrDir)) {
            Path root = jarOrDir.resolve(DIR);
            if (!Files.isDirectory(root)) return;
            try (Stream<Path> walk = Files.walk(root)) {
                for (Path f : walk.filter(Files::isRegularFile).filter(x -> x.toString().endsWith(".json")).sorted().toList()) {
                    into.put(root.relativize(f).toString().replace('\\', '/'), Files.readString(f, StandardCharsets.UTF_8));
                }
            }
            return;
        }
        if (!Files.isRegularFile(jarOrDir)) return;
        try (ZipFile zf = new ZipFile(jarOrDir.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String name = e.getName();
                if (e.isDirectory() || !name.startsWith(DIR) || !name.endsWith(".json")) continue;
                try (InputStream in = zf.getInputStream(e)) {
                    into.put(name.substring(DIR.length()), new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
    }

    private static void overrides(Path dataDir, String mod, Map<String, String> into, Consumer<String> warn) {
        Path root = dataDir.resolve("overrides").resolve(mod.replace(':', '_'));
        if (!Files.isDirectory(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path f : walk.filter(Files::isRegularFile).filter(x -> x.toString().endsWith(".json")).sorted().toList()) {
                into.put(root.relativize(f).toString().replace('\\', '/'), Files.readString(f, StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            warn.accept("can't read the overrides for " + mod + ": " + e.getMessage());
        }
    }
}
