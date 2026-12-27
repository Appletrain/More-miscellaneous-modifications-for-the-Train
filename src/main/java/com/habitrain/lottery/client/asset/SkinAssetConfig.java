package com.habitrain.lottery.client.asset;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.api.skin.client.asset.AssetBudgetHints;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Pure client-local preference store ({@code config/habitrain_lottery-client.json}) for the
 * on-demand skin streaming runtime, memory tier, standalone texture quality, and wardrobe
 * hat display mode.
 */
@Environment(EnvType.CLIENT)
public final class SkinAssetConfig {
    private static final long GIB = 1024L * 1024L * 1024L;
    private static final long MIB = 1024L * 1024L;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public enum HatVisibility {
        SHOW_ALL(0, false, false),
        OWN_ONLY(1, false, true),
        HIDE_ALL(2, true, false);

        private final int mode;
        private final boolean hideAllHats;
        private final boolean showOwnHatOnly;

        HatVisibility(int mode, boolean hideAllHats, boolean showOwnHatOnly) {
            this.mode = mode;
            this.hideAllHats = hideAllHats;
            this.showOwnHatOnly = showOwnHatOnly;
        }

        public int mode() {
            return mode;
        }

        public boolean hideAllHats() {
            return hideAllHats;
        }

        public boolean showOwnHatOnly() {
            return showOwnHatOnly;
        }

        public HatVisibility next() {
            HatVisibility[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }

        public static HatVisibility fromMode(int mode) {
            return switch (Math.floorMod(mode, 3)) {
                case 1 -> OWN_ONLY;
                case 2 -> HIDE_ALL;
                default -> SHOW_ALL;
            };
        }

        public static HatVisibility fromFlags(boolean hideAllHats, boolean showOwnHatOnly) {
            return hideAllHats ? HIDE_ALL : showOwnHatOnly ? OWN_ONLY : SHOW_ALL;
        }
    }

    public enum MemoryTier {
        AUTO,
        LOW,
        STANDARD,
        HIGH;

        public MemoryTier next() {
            MemoryTier[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }
    }

    public enum TextureQuality {
        AUTO,
        COMPACT_1024,
        FULL_2048;

        public TextureQuality next() {
            TextureQuality[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }
    }

    public record EffectiveBudget(
            MemoryTier resolvedTier,
            long vramLimitBytes,
            long heapLimitBytes,
            long idleTtlMillis,
            int maxTextureSize,
            boolean lowMemoryMode) {

        public AssetBudgetHints toHints() {
            return new AssetBudgetHints(maxTextureSize, lowMemoryMode);
        }
    }

    private static final class FileModel {
        boolean onDemandSkinAssets = true;
        String memoryTier = MemoryTier.AUTO.name();
        String skinTextureQuality = TextureQuality.AUTO.name();
        String hatVisibility;
    }

    private static volatile boolean loaded;
    private static volatile boolean onDemandSkinAssets = true;
    private static volatile MemoryTier memoryTier = MemoryTier.AUTO;
    private static volatile TextureQuality skinTextureQuality = TextureQuality.AUTO;
    private static volatile HatVisibility hatVisibility;
    private static volatile Path testConfigPathOverride;

    private SkinAssetConfig() {
    }

    public static synchronized void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        Path path = configPath();
        if (path == null || !Files.isRegularFile(path)) {
            return;
        }
        try {
            String raw = Files.readString(path, StandardCharsets.UTF_8);
            FileModel parsed = GSON.fromJson(raw, FileModel.class);
            if (parsed != null) {
                onDemandSkinAssets = parsed.onDemandSkinAssets;
                memoryTier = parseEnum(MemoryTier.class, parsed.memoryTier, MemoryTier.AUTO);
                skinTextureQuality = parseEnum(TextureQuality.class, parsed.skinTextureQuality, TextureQuality.AUTO);
                hatVisibility = parseEnum(HatVisibility.class, parsed.hatVisibility, null);
            }
        } catch (Exception e) {
            HabiLotteryMod.LOGGER.warn("Failed reading {}, keeping default skin streaming settings", path, e);
        }
    }

    public static boolean isOnDemandEnabled() {
        ensureLoaded();
        String sysOverride = System.getProperty("habitrain.skins.onDemand");
        if (sysOverride != null && !sysOverride.isBlank()) {
            return Boolean.parseBoolean(sysOverride);
        }
        return onDemandSkinAssets;
    }

    public static MemoryTier memoryTier() {
        ensureLoaded();
        return memoryTier;
    }

    public static TextureQuality textureQuality() {
        ensureLoaded();
        return skinTextureQuality;
    }

    /** Returns the persisted local hat display preference, or {@code null} when unset. */
    public static HatVisibility hatVisibility() {
        ensureLoaded();
        return hatVisibility;
    }

    public static synchronized void setOnDemandEnabled(boolean enabled) {
        ensureLoaded();
        if (onDemandSkinAssets == enabled) {
            return;
        }
        onDemandSkinAssets = enabled;
        save();
    }

    public static synchronized void setMemoryTier(MemoryTier tier) {
        ensureLoaded();
        MemoryTier next = tier == null ? MemoryTier.AUTO : tier;
        if (memoryTier == next) {
            return;
        }
        memoryTier = next;
        save();
    }

    public static synchronized void setTextureQuality(TextureQuality quality) {
        ensureLoaded();
        TextureQuality next = quality == null ? TextureQuality.AUTO : quality;
        if (skinTextureQuality == next) {
            return;
        }
        skinTextureQuality = next;
        save();
    }

    public static synchronized void setHatVisibility(HatVisibility visibility) {
        ensureLoaded();
        if (hatVisibility == visibility) {
            return;
        }
        hatVisibility = visibility;
        save();
    }

    /** Resets in-memory state and optionally redirects persistence to a temp path for unit tests. */
    public static synchronized void resetForTest(Path configPathOverride) {
        testConfigPathOverride = configPathOverride;
        loaded = false;
        onDemandSkinAssets = true;
        memoryTier = MemoryTier.AUTO;
        skinTextureQuality = TextureQuality.AUTO;
        hatVisibility = null;
    }

    public static EffectiveBudget effectiveBudget() {
        ensureLoaded();
        return computeBudget(Runtime.getRuntime().maxMemory(), memoryTier, skinTextureQuality);
    }

    /** Pure calculation exposed for headless unit tests. */
    public static EffectiveBudget computeBudget(long jvmMaxMemoryBytes, MemoryTier configuredTier, TextureQuality configuredQuality) {
        MemoryTier resolved;
        if (configuredTier == null || configuredTier == MemoryTier.AUTO) {
            if (jvmMaxMemoryBytes <= 4L * GIB) {
                resolved = MemoryTier.LOW;
            } else if (jvmMaxMemoryBytes < 8L * GIB) {
                resolved = MemoryTier.STANDARD;
            } else {
                resolved = MemoryTier.HIGH;
            }
        } else {
            resolved = configuredTier;
        }

        long vram;
        long heap;
        long ttlMs;
        int defaultMaxTex;
        switch (resolved) {
            case LOW -> {
                vram = 24L * MIB;
                heap = 16L * MIB;
                ttlMs = 30_000L;
                defaultMaxTex = 1024;
            }
            case HIGH -> {
                vram = 96L * MIB;
                heap = 64L * MIB;
                ttlMs = 180_000L;
                defaultMaxTex = 2048;
            }
            default -> {
                vram = 48L * MIB;
                heap = 32L * MIB;
                ttlMs = 60_000L;
                defaultMaxTex = 2048;
            }
        }

        int maxTex = switch (configuredQuality == null ? TextureQuality.AUTO : configuredQuality) {
            case COMPACT_1024 -> 1024;
            case FULL_2048 -> 2048;
            case AUTO -> defaultMaxTex;
        };
        boolean lowMem = resolved == MemoryTier.LOW || maxTex <= 1024;
        return new EffectiveBudget(resolved, vram, heap, ttlMs, maxTex, lowMem);
    }

    private static void save() {
        Path path = configPath();
        if (path == null) {
            return;
        }
        FileModel model = new FileModel();
        model.onDemandSkinAssets = onDemandSkinAssets;
        model.memoryTier = memoryTier.name();
        model.skinTextureQuality = skinTextureQuality.name();
        model.hatVisibility = hatVisibility == null ? null : hatVisibility.name();
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(model) + "\n", StandardCharsets.UTF_8);
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            HabiLotteryMod.LOGGER.warn("Failed saving client skin config to {}", path, e);
        }
    }

    private static Path configPath() {
        Path override = testConfigPathOverride;
        if (override != null) {
            return override;
        }
        try {
            return FabricLoader.getInstance().getConfigDir().resolve("habitrain_lottery-client.json");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String raw, E fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }
}
