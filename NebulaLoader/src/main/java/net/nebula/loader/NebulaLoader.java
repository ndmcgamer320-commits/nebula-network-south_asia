package net.nebula.loader;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.zip.GZIPInputStream;
import java.time.Instant;

public final class NebulaLoader extends JavaPlugin {
    private static final String PAYLOAD_RESOURCE = "nebula-payload.tar.gz";
    private static final String MARKER_NAME = ".nebula-local-bundle-installed";
    private boolean installedThisBoot = false;
    private boolean installFailed = false;

    @Override
    public void onLoad() {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        Path marker = root.resolve(MARKER_NAME);

        if (Files.isRegularFile(marker)) {
            getLogger().info("Nebula local bundle is already installed; leaving existing files untouched.");
            return;
        }

        try {
            getLogger().info("First startup detected. Installing the saved Nebula Network worlds and plugins...");
            try (InputStream resource = getResource(PAYLOAD_RESOURCE)) {
                if (resource == null) {
                    throw new IOException("Embedded Nebula payload is missing from this JAR.");
                }
                extractPayload(resource, root);
            }

            String note = """
                    Nebula Network local bundle installed.
                    Snapshot: 48276911137
                    Minecraft: Paper 1.21.11 / Java 21
                    Excluded: AuthMe accounts, player inventories, player stats, advancements,
                    per-player Nebula profile records, OP/whitelist/ban lists, Playit and Minekube.
                    """;
            Files.writeString(root.resolve("NEBULA-LOCAL-INSTALL.txt"), note,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            Files.writeString(marker, "installed=" + Instant.now() + System.lineSeparator(),
                    StandardOpenOption.CREATE_NEW);
            installedThisBoot = true;
            getLogger().info("Nebula bundle extracted. One restart is required so Paper can load the included plugins.");
        } catch (Exception ex) {
            installFailed = true;
            getLogger().severe("Nebula bundle installation failed: " + ex.getClass().getSimpleName()
                    + ": " + ex.getMessage());
            getLogger().severe("The server will stop safely. Check plugins/NebulaLoader/ for any diagnostic log.");
            try {
                Path diagnostics = getDataFolder().toPath();
                Files.createDirectories(diagnostics);
                Files.writeString(diagnostics.resolve("install-error.txt"),
                        ex.toString() + System.lineSeparator(),
                        StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            } catch (IOException ignored) {
                // The server log still contains the installation failure.
            }
        }
    }

    private void extractPayload(InputStream source, Path root) throws IOException {
        try (TarArchiveInputStream tar = new TarArchiveInputStream(new GZIPInputStream(new BufferedInputStream(source)))) {
            TarArchiveEntry entry;
            long filesWritten = 0;
            long bytesWritten = 0;

            while ((entry = tar.getNextTarEntry()) != null) {
                String name = normalizeEntryName(entry.getName());
                if (name.isBlank() || isExcluded(name)) {
                    continue;
                }

                Path destination = root.resolve(name).normalize();
                if (!destination.startsWith(root)) {
                    throw new IOException("Unsafe archive entry rejected: " + name);
                }

                if (entry.isDirectory()) {
                    Files.createDirectories(destination);
                    continue;
                }

                if (!entry.isFile()) {
                    continue;
                }

                Path parent = destination.getParent();
                if (parent != null) Files.createDirectories(parent);

                // Existing local files are never overwritten. This makes a retry safe
                // and prevents a bundle install from replacing unrelated user files.
                if (Files.exists(destination)) {
                    continue;
                }

                long copied = Files.copy(tar, destination);
                filesWritten++;
                bytesWritten += copied;
            }

            getLogger().info("Extracted " + filesWritten + " files (" + bytesWritten + " bytes).");
        }
    }

    private String normalizeEntryName(String raw) throws IOException {
        String name = raw.replace('\\', '/');
        while (name.startsWith("./")) name = name.substring(2);
        if (name.startsWith("/") || name.matches("(^|.*/)\\.\\.(/.*|$)")) {
            throw new IOException("Unsafe archive path rejected: " + raw);
        }
        return name;
    }

    private boolean isExcluded(String name) {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        String[] segments = lower.split("/");
        for (String segment : segments) {
            if (segment.equals("playerdata") || segment.equals("stats") || segment.equals("advancements")
                    || segment.equals("playit") || segment.equals("connect") || segment.equals("authme")
                    || segment.equals("vitaminmcp")) {
                return true;
            }
        }

        if (lower.startsWith("plugins/connect") || lower.startsWith("plugins/vitaminmcp")
                 || lower.equals("plugins/authme") || lower.startsWith("plugins/authme/") || lower.startsWith("plugins/multiverse-inventories/")
                || lower.contains("playit") || lower.endsWith("/network-data.yml")
                || lower.endsWith("/last-survival.yml")) {
            return true;
        }

        return lower.equals("ops.json") || lower.equals("usercache.json")
                || lower.equals("whitelist.json") || lower.equals("banned-players.json")
                || lower.equals("banned-ips.json");
    }

    @Override
    public void onEnable() {
        if (installedThisBoot || installFailed) {
            Bukkit.getScheduler().runTask(this, () -> {
                getLogger().warning("Stopping this first startup. Restart the server to enable Nebula and its included dependencies.");
                Bukkit.shutdown();
            });
        } else {
            getLogger().info("Nebula local bundle is installed and ready.");
        }
    }
}
