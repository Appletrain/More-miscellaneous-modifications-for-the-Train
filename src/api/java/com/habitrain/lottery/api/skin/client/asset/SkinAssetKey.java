package com.habitrain.lottery.api.skin.client.asset;

import com.habitrain.lottery.api.skin.SkinDefinition;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;

/** Immutable identity passed to a {@link SkinAssetLoader}. */
@Environment(EnvType.CLIENT)
public record SkinAssetKey(String skinEntry, SkinDefinition definition) {
    public SkinAssetKey {
        Objects.requireNonNull(skinEntry, "skinEntry");
        Objects.requireNonNull(definition, "definition");
    }

    public String type() {
        return definition.type();
    }

    public String id() {
        return definition.id();
    }

    public ResourceLocation model() {
        return definition.model();
    }
}
