package com.habitrain.lottery.api.skin;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;

/** Client half of the skin API. A renderer can decline when its model is unavailable. */
@Environment(EnvType.CLIENT)
public final class ProjectileSkinRendererRegistry {
    private ProjectileSkinRendererRegistry() {}

    @FunctionalInterface public interface Renderer {
        boolean render(Entity entity, float yaw, float partialTick, PoseStack pose, MultiBufferSource buffers, int light);
    }
    private static final Map<String, Renderer> RENDERERS = new HashMap<>();

    public static void register(String entry, Renderer renderer) {
        if (RENDERERS.putIfAbsent(Objects.requireNonNull(entry), Objects.requireNonNull(renderer)) != null) {
            throw new IllegalArgumentException("Duplicate projectile skin renderer " + entry);
        }
    }

    public static boolean render(Entity entity, ItemStack stack, float yaw, float partialTick,
                                 PoseStack pose, MultiBufferSource buffers, int light) {
        if (RENDERERS.isEmpty() || stack.isEmpty()) return false;
        var renderer = RENDERERS.get(SkinItems.entryOf(stack));
        if (renderer == null) return false;
        pose.pushPose();
        try {
            return renderer.render(entity, yaw, partialTick, pose, buffers, light);
        } finally {
            pose.popPose();
        }
    }
}
