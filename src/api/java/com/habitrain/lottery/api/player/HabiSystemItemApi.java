package com.habitrain.lottery.api.player;

import net.minecraft.resources.ResourceLocation;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Server-thread API for persistent virtual rewards. No physical items are created. */
public final class HabiSystemItemApi {
    public static final int API_VERSION = 1;
    public record Definition(ResourceLocation id, String name, String description, ResourceLocation icon, int color) {
        public Definition {
            if (id == null || id.toString().length() > 128 || name == null || name.isBlank()
                    || name.length() > 256 || description == null || description.length() > 1024 || icon == null)
                throw new IllegalArgumentException("Invalid system item definition");
        }
    }

    /** Register display metadata once during mod initialization. Duplicate ids are rejected. */

    private HabiSystemItemApi() {}

    private static final class Holder {
        static final Backend INSTANCE = java.util.ServiceLoader.load(Backend.class, Backend.class.getClassLoader())
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing HabiSystemItemApi backend"));
    }

    public static void register(Definition definition) {
        Holder.INSTANCE.register(definition);
    }

    public static void replaceWorldDefinitions(Map<String, Definition> definitions) {
        Holder.INSTANCE.replaceWorldDefinitions(definitions);
    }

    public static Definition definition(String id) {
        return Holder.INSTANCE.definition(id);
    }

    public static Map<String, Definition> definitions() {
        return Holder.INSTANCE.definitions();
    }

    public static void clearForTest() {
        Holder.INSTANCE.clearForTest();
    }

    public static Map<String, Integer> balances(UUID uuid) {
        return Holder.INSTANCE.balances(uuid);
    }

    public static HabiAssetResult grant(UUID uuid, ResourceLocation id, int amount) {
        return Holder.INSTANCE.grant(uuid, id, amount);
    }

    public static HabiAssetResult consume(UUID uuid, ResourceLocation id, int amount) {
        return Holder.INSTANCE.consume(uuid, id, amount);
    }

    public interface Backend {
        void register(Definition definition);
        void replaceWorldDefinitions(Map<String, Definition> definitions);
        Definition definition(String id);
        Map<String, Definition> definitions();
        void clearForTest();
        Map<String, Integer> balances(UUID uuid);
        HabiAssetResult grant(UUID uuid, ResourceLocation id, int amount);
        HabiAssetResult consume(UUID uuid, ResourceLocation id, int amount);
    }
}
