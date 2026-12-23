package com.habitrain.lottery.storage;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

public final class WorldLotteryPaths {
    public static final String ROOT_DIR = "habitrain_lottery";

    private record PathsSnapshot(Path root, Path configDir, Path playersDir, Path backupRoot, String backupDisplayPrefix) {
    }

    private static volatile PathsSnapshot CURRENT;

    private WorldLotteryPaths() {
    }

    public static void init(MinecraftServer server) {
        Path worldRoot = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        Path serverDir = server.getServerDirectory().toAbsolutePath().normalize();
        boolean dedicated = server.isDedicatedServer();
        Path backupRoot = resolveBackupRoot(serverDir, worldRoot, dedicated);
        String displayPrefix = backupDisplayPrefix(worldRoot, dedicated);
        applyRoot(worldRoot.resolve(ROOT_DIR).toAbsolutePath().normalize(), backupRoot, displayPrefix);
    }

    /** Test hook: use the given directory as the habitrain_lottery root. */
    public static void initForTests(Path lotteryRoot) {
        if (lotteryRoot == null) {
            throw new IllegalArgumentException("lotteryRoot");
        }
        Path norm = lotteryRoot.toAbsolutePath().normalize();
        applyRoot(norm, resolveUnder(norm, "test_backups/lottery"), "backups/lottery/");
    }

    /** Test hook: bind an explicit backup root alongside the habitrain_lottery root. */
    public static void initForTests(Path lotteryRoot, Path backupRoot) {
        if (lotteryRoot == null) {
            throw new IllegalArgumentException("lotteryRoot");
        }
        if (backupRoot == null) {
            throw new IllegalArgumentException("backupRoot");
        }
        applyRoot(lotteryRoot.toAbsolutePath().normalize(), backupRoot.toAbsolutePath().normalize(), "backups/lottery/");
    }

    /**
     * Test hook: set the world lottery root to {@code worldRoot/habitrain_lottery}
     * without a {@link MinecraftServer}.
     */
    public static void initForTest(Path worldRoot) {
        if (worldRoot == null) {
            throw new IllegalArgumentException("worldRoot");
        }
        Path norm = worldRoot.toAbsolutePath().normalize();
        applyRoot(norm.resolve(ROOT_DIR).toAbsolutePath().normalize(),
                resolveUnder(norm, "backups/lottery"), "backups/lottery/");
    }

    public static void clear() {
        LotteryPlayerSync.clear();
        com.habitrain.lottery.card.SelfSelectRoleConfigService.reset();
        CURRENT = null;
        // Shutdown flushes before unbinding. Never carry cached assets (or failure
        // flags) into another world, and never flush them against a new root.
        PlayerLotteryStore.get().reset();
        com.habitrain.lottery.title.LocalTitleStore.get().reset();
    }

    /** Alias for {@link #clear()} used by shutdown. */
    public static void reset() {
        clear();
    }

    private static void applyRoot(Path lotteryRoot, Path backupRoot, String backupDisplayPrefix) {
        Path normalizedRoot = lotteryRoot.toAbsolutePath().normalize();
        Path nextConfig = resolveUnder(normalizedRoot, "config");
        Path nextPlayers = resolveUnder(normalizedRoot, "players");
        try {
            Files.createDirectories(nextConfig);
            Files.createDirectories(nextPlayers);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot create habitrain_lottery world dirs", e);
        }
        clear();
        Path normalizedBackup = backupRoot == null ? null : backupRoot.toAbsolutePath().normalize();
        String prefix = backupDisplayPrefix == null || backupDisplayPrefix.isBlank()
                ? "backups/lottery/" : backupDisplayPrefix;
        CURRENT = new PathsSnapshot(normalizedRoot, nextConfig, nextPlayers, normalizedBackup, prefix);
    }

    public static Path root() {
        PathsSnapshot s = CURRENT;
        return s == null ? null : s.root();
    }

    public static Path configDir() {
        PathsSnapshot s = CURRENT;
        return s == null ? null : s.configDir();
    }

    public static Path playersDir() {
        PathsSnapshot s = CURRENT;
        return s == null ? null : s.playersDir();
    }

    public static Path playerFile(UUID uuid) {
        PathsSnapshot s = CURRENT;
        if (s == null || uuid == null) {
            return null;
        }
        return resolveChildFile(s.playersDir(), uuid.toString() + ".json");
    }

    public static Path configFile(String name) {
        PathsSnapshot s = CURRENT;
        if (s == null) {
            return null;
        }
        return resolveChildFile(s.configDir(), name);
    }

    public static boolean ready() {
        return CURRENT != null;
    }

    /** World save root (parent of habitrain_lottery). Null if not ready. */
    public static Path worldRoot() {
        PathsSnapshot s = CURRENT;
        return s == null ? null : s.root().getParent();
    }

    /**
     * Backup output directory outside {@code world/} to avoid recursive world-backup bloat:
     * {@code <server>/backups/lottery} on dedicated servers, or
     * {@code <gameDir>/backups/lottery/<world>} in singleplayer.
     */
    public static Path backupRoot() {
        PathsSnapshot s = CURRENT;
        return s == null ? null : s.backupRoot();
    }

    /** Relative display prefix shown to admins when reporting created backup archives. */
    public static String backupDisplayPrefix() {
        PathsSnapshot s = CURRENT;
        return s == null ? "backups/lottery/" : s.backupDisplayPrefix();
    }

    static Path resolveBackupRoot(Path serverDir, Path worldRoot, boolean dedicated) {
        Path base = serverDir != null ? serverDir.toAbsolutePath().normalize()
                : (worldRoot != null ? worldRoot.toAbsolutePath().normalize().getParent() : null);
        if (base == null) {
            return null;
        }
        Path backups = resolveUnder(base, "backups/lottery");
        if (dedicated) {
            return backups;
        }
        String worldSegment = safeWorldSegment(worldRoot);
        return resolveUnder(backups, worldSegment);
    }

    static String backupDisplayPrefix(Path worldRoot, boolean dedicated) {
        if (dedicated) {
            return "backups/lottery/";
        }
        return "backups/lottery/" + safeWorldSegment(worldRoot) + "/";
    }

    private static String safeWorldSegment(Path worldRoot) {
        if (worldRoot == null || worldRoot.getFileName() == null) {
            return "world";
        }
        String raw = worldRoot.getFileName().toString().trim();
        if (raw.isEmpty() || ".".equals(raw) || "..".equals(raw)) {
            return "world";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '/' || c == '\\' || c == ':' || c == '\0'
                    || c == '*' || c == '?' || c == '"' || c == '<' || c == '>' || c == '|') {
                sb.append('_');
            } else {
                sb.append(c);
            }
        }
        String cleaned = sb.toString().trim();
        while (cleaned.endsWith(".")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        }
        while (cleaned.contains("..")) {
            cleaned = cleaned.replace("..", "_");
        }
        return cleaned.isEmpty() ? "world" : cleaned;
    }

    public static Path resolveUnder(Path base, String child) {
        if (base == null || child == null || child.isBlank() || child.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Invalid child path: " + child);
        }
        Path baseAbs = base.toAbsolutePath().normalize();
        Path resolved = baseAbs.resolve(child.replace('\\', '/')).normalize();
        if (!resolved.startsWith(baseAbs) || resolved.equals(baseAbs)) {
            throw new IllegalArgumentException("Path escapes base directory: " + child);
        }
        return resolved;
    }

    public static Path resolveChildFile(Path dir, String fileName) {
        if (dir == null) {
            return null;
        }
        if (fileName == null || fileName.isBlank() || ".".equals(fileName) || "..".equals(fileName)
                || fileName.contains("..")) {
            throw new IllegalArgumentException("Unsafe file name: " + fileName);
        }
        for (int i = 0; i < fileName.length(); i++) {
            char c = fileName.charAt(i);
            if (c == '/' || c == '\\' || c == '\0' || c == ':') {
                throw new IllegalArgumentException("Unsafe file name: " + fileName);
            }
        }
        Path baseAbs = dir.toAbsolutePath().normalize();
        Path resolved = baseAbs.resolve(fileName).normalize();
        if (!resolved.startsWith(baseAbs) || !baseAbs.equals(resolved.getParent())) {
            throw new IllegalArgumentException("Path escapes directory: " + fileName);
        }
        return resolved;
    }
}
