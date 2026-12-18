package com.habitrain.lottery.api.skin;

import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Public API for registering skins supplied by other Fabric mods. */
public final class HabiSkinApi {
    public static final int API_VERSION = 3;
    public static final String ENTRYPOINT = "habitrain_lottery_skins";

    /** Shared lock across all skin sub-registries and {@link SkinRegistrationTransaction}. */
    static final Object REGISTRY_LOCK = HabiSkinApi.class;

    private static final Map<String, SkinDefinition> DEFINITIONS = new LinkedHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<String, SkinDefinition> FAST_DEFINITIONS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicLong CATALOG_VERSION =
            new java.util.concurrent.atomic.AtomicLong();
    private static volatile List<SkinDefinition> REGISTRATIONS_SNAPSHOT = List.of();
    private static volatile Map<String, Map<String, SkinDefinition>> BY_TYPE_SNAPSHOT = Map.of();
    /**
     * Which entrypoint provider contributed each catalogue key. Used to roll one
     * provider's registrations back when its registrar throws halfway through.
     */
    private static final Map<String, String> PROVIDERS = new LinkedHashMap<>();
    private static final ThreadLocal<String> CURRENT_PROVIDER = new ThreadLocal<>();

    private HabiSkinApi() {
    }

    /** Monotonic counter incremented whenever registered skin definitions change. */
    public static long catalogVersion() {
        return CATALOG_VERSION.get();
    }

    private static void invalidateSnapshotsLocked() {
        CATALOG_VERSION.incrementAndGet();
        if (DEFINITIONS.isEmpty()) {
            REGISTRATIONS_SNAPSHOT = List.of();
            BY_TYPE_SNAPSHOT = Map.of();
        } else {
            REGISTRATIONS_SNAPSHOT = null;
            BY_TYPE_SNAPSHOT = null;
        }
    }

    private static void putDefinitionLocked(String key, SkinDefinition definition) {
        SkinDefinition before = DEFINITIONS.put(key, definition);
        FAST_DEFINITIONS.put(key, definition);
        invalidateSnapshotsLocked();
        SkinRegistrationTransaction.recordUndo(() -> {
            synchronized (REGISTRY_LOCK) {
                if (!java.util.Objects.equals(DEFINITIONS.get(key), definition)) {
                    return;
                }
                if (before == null) {
                    DEFINITIONS.remove(key);
                    FAST_DEFINITIONS.remove(key);
                } else {
                    DEFINITIONS.put(key, before);
                    FAST_DEFINITIONS.put(key, before);
                }
                invalidateSnapshotsLocked();
            }
        });
    }

    private static SkinDefinition removeDefinitionLocked(String key) {
        SkinDefinition previous = DEFINITIONS.remove(key);
        if (previous != null) {
            FAST_DEFINITIONS.remove(key);
            invalidateSnapshotsLocked();
            SkinRegistrationTransaction.recordUndo(() -> {
                synchronized (REGISTRY_LOCK) {
                    if (DEFINITIONS.containsKey(key)) {
                        return;
                    }
                    DEFINITIONS.put(key, previous);
                    FAST_DEFINITIONS.put(key, previous);
                    invalidateSnapshotsLocked();
                }
            });
        }
        return previous;
    }

    /**
     * Marks the provider whose entrypoint is currently running. Every successful
     * {@link #register(SkinDefinition)} while this is set is attributed to it, so
     * {@link #removeProvider(String)} can undo a half-finished registrar.
     *
     * @return the previously active provider, to be passed back to
     * {@link #endProvider(String)} (nesting safe)
     */
    public static String beginProvider(String providerId) {
        String previous = CURRENT_PROVIDER.get();
        CURRENT_PROVIDER.set(providerId);
        return previous;
    }

    /** Restores the provider set by {@link #beginProvider(String)}. */
    public static void endProvider(String previousProvider) {
        if (previousProvider == null) {
            CURRENT_PROVIDER.remove();
        } else {
            CURRENT_PROVIDER.set(previousProvider);
        }
    }

    /**
     * The entrypoint provider whose {@code registerSkins()} is currently running, or
     * {@code null} outside a registrar run.
     *
     * <p>Exposed so the sibling registries ({@link SkinEffects}) can attribute their own
     * entries to the same provider and be rolled back together with it.</p>
     */
    public static String currentProvider() {
        return CURRENT_PROVIDER.get();
    }

    /**
     * Registers a skin in the independent local catalog.
     *
     * @return {@code true} for a new registration, or {@code false} when the
     * exact same definition was already registered
     * @throws IllegalStateException when another definition already owns the same type/id
     */
    public static synchronized boolean register(SkinDefinition definition) {
        if (definition == null) {
            throw new IllegalArgumentException("Skin definition must not be null");
        }
        String key = key(definition.type(), definition.id());
        SkinDefinition current = DEFINITIONS.get(key);
        if (current != null) {
            if (current.equals(definition)) {
                return false;
            }
            throw new IllegalStateException("Conflicting skin registration for " + key);
        }
        if (DEFINITIONS.size() >= 4096) throw new IllegalStateException("Skin catalog limit is 4096");
        putDefinitionLocked(key, definition);
        String provider = CURRENT_PROVIDER.get();
        if (provider != null) {
            String beforeProvider = PROVIDERS.put(key, provider);
            SkinRegistrationTransaction.changed(PROVIDERS, key, beforeProvider, provider);
        }
        org.slf4j.LoggerFactory.getLogger("habitrain_lottery_skins").debug("Registered skin API entry {} model={}", key, definition.model());
        return true;
    }

    /**
     * Removes one catalogue entry. Used to roll back a registrar that failed
     * halfway through, so a broken provider never leaves a half-registered state.
     *
     * @return {@code true} when the entry existed and was removed
     */
    public static synchronized boolean unregister(String type, String id) {
        try {
            String normalizedType = SkinDefinition.normalizeType(type);
            String normalizedId = SkinDefinition.normalizeSkinId(id);
            if (normalizedId == null) {
                return false;
            }
            String key = key(normalizedType, normalizedId);
            SkinRegistrationTransaction.remove(PROVIDERS, key);
            SkinSounds.removeEntry(key);
            SkinCardText.removeEntry(key);
            SkinEffects.removeEntry(key);
            return removeDefinitionLocked(key) != null;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    /** Removes every catalogue entry contributed by one entrypoint provider. */
    public static synchronized int removeProvider(String providerId) {
        if (providerId == null) {
            return 0;
        }
        List<String> owned = new ArrayList<>();
        for (Map.Entry<String, String> entry : PROVIDERS.entrySet()) {
            if (providerId.equals(entry.getValue())) {
                owned.add(entry.getKey());
            }
        }
        for (String key : owned) {
            SkinRegistrationTransaction.remove(PROVIDERS, key);
            removeDefinitionLocked(key);
            SkinSounds.removeEntryIfOwnedOrUnowned(key, providerId);
            SkinCardText.removeEntryIfOwnedOrUnowned(key, providerId);
            SkinEffects.removeEntryIfOwnedOrUnowned(key, providerId);
        }
        SkinCardText.removeProvider(providerId);
        SkinEffects.removeProvider(providerId);
        SkinSounds.removeProvider(providerId);
        SkinItems.removeProvider(providerId);
        return owned.size();
    }

    /** Resets all independent skin sub-registries for isolated unit tests. */
    public static void clearForTest() {
        synchronized (REGISTRY_LOCK) {
            DEFINITIONS.clear();
            FAST_DEFINITIONS.clear();
            PROVIDERS.clear();
            CURRENT_PROVIDER.remove();
            invalidateSnapshotsLocked();
            SkinEffects.clearForTest();
            SkinSounds.clearForTest();
            SkinCardText.clearForTest();
            SkinItems.clearForTest();
        }
    }

    /** The entrypoint provider that contributed {@code type/id}, if any. */
    public static synchronized Optional<String> providerOf(String type, String id) {
        try {
            String normalizedType = SkinDefinition.normalizeType(type);
            String normalizedId = SkinDefinition.normalizeSkinId(id);
            if (normalizedId == null) {
                return Optional.empty();
            }
            return Optional.ofNullable(PROVIDERS.get(key(normalizedType, normalizedId)));
        } catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }

    public static Optional<SkinDefinition> find(String type, String id) {
        if (type == null || id == null) {
            return Optional.empty();
        }
        try {
            String normalizedType = SkinDefinition.normalizeType(type);
            String normalizedId = SkinDefinition.normalizeSkinId(id);
            if (normalizedId == null) {
                return Optional.empty();
            }
            return Optional.ofNullable(FAST_DEFINITIONS.get(key(normalizedType, normalizedId)));
        } catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }

    /** Returns a stable immutable snapshot in registration order. */
    public static List<SkinDefinition> registrations() {
        List<SkinDefinition> snapshot = REGISTRATIONS_SNAPSHOT;
        if (snapshot != null) {
            return snapshot;
        }
        synchronized (REGISTRY_LOCK) {
            snapshot = REGISTRATIONS_SNAPSHOT;
            if (snapshot == null) {
                snapshot = List.copyOf(DEFINITIONS.values());
                REGISTRATIONS_SNAPSHOT = snapshot;
            }
            return snapshot;
        }
    }

    public static int size() {
        return FAST_DEFINITIONS.size();
    }

    /**
     * Compatibility count of the current catalogue. Registrations are already
     * applied in-process; use {@code SkinRegistrar} replay (the
     * {@code /hlt skins reregister} command) when the entrypoints must be run again.
     */
    public static int reRegisterAll() {
        return FAST_DEFINITIONS.size();
    }

    /** Used by the client model bridge; external mods may also inspect the resolved model id. */
    public static Optional<ResourceLocation> model(String type, String id, boolean inHand) {
        return find(type, id).map(definition -> definition.model(inHand));
    }

    /** Provider-declared quality; absent when the skin is not registered. Since 1.1.26. */
    public static Optional<SkinQuality> quality(String type, String id) {
        return find(type, id).map(SkinDefinition::quality);
    }

    public static Map<String, SkinDefinition> getSkins(String type) {
        String canonical = com.habitrain.lottery.storage.SkinTypeKeys.canonical(type);
        if (canonical.isEmpty()) {
            return Map.of();
        }
        Map<String, Map<String, SkinDefinition>> byType = BY_TYPE_SNAPSHOT;
        if (byType == null) {
            synchronized (REGISTRY_LOCK) {
                byType = BY_TYPE_SNAPSHOT;
                if (byType == null) {
                    if (DEFINITIONS.isEmpty()) {
                        byType = Map.of();
                    } else {
                        Map<String, Map<String, SkinDefinition>> grouped = new LinkedHashMap<>();
                        for (SkinDefinition skin : DEFINITIONS.values()) {
                            grouped.computeIfAbsent(skin.type(), k -> new LinkedHashMap<>())
                                    .put(skin.id(), skin);
                        }
                        Map<String, Map<String, SkinDefinition>> frozen = new LinkedHashMap<>(grouped.size());
                        for (Map.Entry<String, Map<String, SkinDefinition>> entry : grouped.entrySet()) {
                            frozen.put(entry.getKey(), java.util.Collections.unmodifiableMap(entry.getValue()));
                        }
                        byType = java.util.Collections.unmodifiableMap(frozen);
                    }
                    BY_TYPE_SNAPSHOT = byType;
                }
            }
        }
        return byType.getOrDefault(canonical, Map.of());
    }

    public static java.util.Set<String> types() { return SkinDefinition.SUPPORTED_TYPES; }

    public static Optional<SkinDefinition> fromEntry(String entry) {
        if (entry == null) return Optional.empty();
        int slash = entry.indexOf('/');
        if (slash <= 0 || slash != entry.lastIndexOf('/') || slash == entry.length() - 1) {
            return Optional.empty();
        }
        SkinDefinition direct = FAST_DEFINITIONS.get(entry);
        if (direct != null) {
            return Optional.of(direct);
        }
        return find(entry.substring(0, slash), entry.substring(slash + 1));
    }

    private static String key(String type, String id) {
        return type + "/" + id;
    }
}
