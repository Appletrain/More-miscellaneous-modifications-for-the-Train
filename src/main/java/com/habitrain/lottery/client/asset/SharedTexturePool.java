package com.habitrain.lottery.client.asset;

import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/**
 * Reference-counted standalone GPU texture pool shared across skin assets (such as multiple hats/backs
 * referencing the same PNG, or base and {@code _in_hand} variants sharing one texture).
 *
 * <p>Textures are only deleted via {@link TextureManager#release} once their reference count hits 0,
 * and deletions are paced to at most {@value #MAX_DELETES_PER_TICK} per client tick to avoid GPU driver stalls.</p>
 */
@Environment(EnvType.CLIENT)
public final class SharedTexturePool {
    public static final int MAX_DELETES_PER_TICK = 4;

    private static final class Handle {
        final ResourceLocation gpuId;
        final AbstractTexture texture;
        final long vramBytes;
        int refCount;
        boolean queuedForDelete;

        Handle(ResourceLocation gpuId, AbstractTexture texture, long vramBytes) {
            this.gpuId = gpuId;
            this.texture = texture;
            this.vramBytes = vramBytes;
            this.refCount = 1;
        }
    }

    private final Map<ResourceLocation, Handle> handles = new HashMap<>();
    private final ArrayDeque<ResourceLocation> pendingDeletes = new ArrayDeque<>();
    private long totalVramBytes;
    private long totalDeletedCount;

    /**
     * Acquires or uploads a static standalone texture. Must run on the render thread.
     * Ownership of {@code image} transfers into this pool (it is closed immediately if an existing
     * handle is reused, or owned by {@link DynamicTexture} if newly uploaded).
     */
    public synchronized ResourceLocation acquireStatic(
            TextureManager textures,
            ResourceLocation sourceKey,
            NativeImage image) {
        ResourceLocation gpuId = toGpuId(sourceKey);
        Handle existing = handles.get(gpuId);
        if (existing != null) {
            existing.refCount++;
            existing.queuedForDelete = false;
            image.close();
            return gpuId;
        }
        long bytes = (long) image.getWidth() * image.getHeight() * 4L;
        DynamicTexture dyn = new DynamicTexture(image);
        dyn.setFilter(false, false);
        textures.register(gpuId, dyn);
        handles.put(gpuId, new Handle(gpuId, dyn, bytes));
        totalVramBytes += bytes;
        return gpuId;
    }

    /**
     * Acquires or uploads an interpolated on-demand animated texture. Must run on the render thread.
     * Ownership of {@code strip} transfers into this pool.
     */
    public synchronized ResourceLocation acquireAnimated(
            TextureManager textures,
            ResourceLocation sourceKey,
            NativeImage strip,
            int frameWidth,
            int frameHeight,
            int[] frameIndices,
            int[] frameDurationsTicks,
            boolean interpolate) {
        ResourceLocation gpuId = toGpuId(sourceKey);
        Handle existing = handles.get(gpuId);
        if (existing != null) {
            existing.refCount++;
            existing.queuedForDelete = false;
            strip.close();
            return gpuId;
        }
        OnDemandAnimatedTexture anim = new OnDemandAnimatedTexture(
                strip, frameWidth, frameHeight, frameIndices, frameDurationsTicks, interpolate);
        anim.uploadInitialFrame();
        textures.register(gpuId, anim);
        long bytes = anim.estimatedVramBytes();
        handles.put(gpuId, new Handle(gpuId, anim, bytes));
        totalVramBytes += bytes;
        return gpuId;
    }

    /** Increments refCount if this GPU texture is already resident in the pool. */
    public synchronized boolean tryRetain(ResourceLocation gpuId) {
        Handle existing = handles.get(gpuId);
        if (existing == null) {
            return false;
        }
        existing.refCount++;
        existing.queuedForDelete = false;
        return true;
    }

    public synchronized @Nullable OnDemandAnimatedTexture getAnimated(ResourceLocation gpuId) {
        Handle handle = handles.get(gpuId);
        if (handle != null && handle.texture instanceof OnDemandAnimatedTexture anim) {
            return anim;
        }
        return null;
    }

    /** Decrements refCount; when reaching 0, queues the GPU texture for paced deletion. */
    public synchronized void release(ResourceLocation gpuId) {
        Handle handle = handles.get(gpuId);
        if (handle == null) {
            return;
        }
        handle.refCount = Math.max(0, handle.refCount - 1);
        if (handle.refCount == 0 && !handle.queuedForDelete) {
            handle.queuedForDelete = true;
            pendingDeletes.addLast(gpuId);
        }
    }

    /** Executes up to {@value #MAX_DELETES_PER_TICK} pending {@code glDeleteTextures} calls on the render thread. */
    public synchronized int drainPendingDeletes(TextureManager textures, int maxCount) {
        if (textures == null || pendingDeletes.isEmpty()) {
            return 0;
        }
        int budget = maxCount <= 0 ? Integer.MAX_VALUE : maxCount;
        int deleted = 0;
        while (deleted < budget && !pendingDeletes.isEmpty()) {
            ResourceLocation gpuId = pendingDeletes.pollFirst();
            Handle handle = handles.get(gpuId);
            if (handle == null || handle.refCount > 0) {
                continue;
            }
            handles.remove(gpuId);
            totalVramBytes = Math.max(0L, totalVramBytes - handle.vramBytes);
            try {
                textures.release(gpuId);
            } catch (Throwable ignored) {
                // Best effort during shutdown/reload.
            }
            deleted++;
            totalDeletedCount++;
        }
        return deleted;
    }

    /** Immediately releases every tracked texture (used on DISCONNECT or F3+T reload). */
    public synchronized int releaseAll(TextureManager textures) {
        int deleted = 0;
        if (textures != null) {
            for (ResourceLocation gpuId : handles.keySet()) {
                try {
                    textures.release(gpuId);
                } catch (Throwable ignored) {
                }
                deleted++;
                totalDeletedCount++;
            }
        }
        handles.clear();
        pendingDeletes.clear();
        totalVramBytes = 0L;
        return deleted;
    }

    public synchronized int liveTextureCount() {
        return handles.size();
    }

    public synchronized int pendingDeleteCount() {
        return pendingDeletes.size();
    }

    public synchronized long totalVramBytes() {
        return totalVramBytes;
    }

    public synchronized long totalDeletedCount() {
        return totalDeletedCount;
    }

    public static ResourceLocation toGpuId(ResourceLocation sourceTexture) {
        String safePath = "lazy_skin/" + sourceTexture.getNamespace() + "/" + sourceTexture.getPath();
        return ResourceLocation.fromNamespaceAndPath("habitrain_lottery", safePath);
    }
}
