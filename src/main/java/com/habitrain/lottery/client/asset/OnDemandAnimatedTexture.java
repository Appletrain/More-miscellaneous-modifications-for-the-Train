package com.habitrain.lottery.client.asset;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.Util;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * Lightweight on-demand interpolated animated texture for {@code .png.mcmeta} sprites with
 * {@code interpolate: true}.
 *
 * <p>Allocates only a single-frame GPU texture and performs CPU linear frame blending +
 * {@code uploadSubImage} strictly on frames where the skin is actually drawn and the frame phase
 * has changed — zero CPU/GPU cost when off-screen or unused.</p>
 */
@Environment(EnvType.CLIENT)
public final class OnDemandAnimatedTexture extends AbstractTexture {
    private NativeImage strip;
    private NativeImage scratchFrame;
    private final int frameWidth;
    private final int frameHeight;
    private final int frameCount;
    private final int[] frameIndices;
    private final int[] frameDurationsTicks;
    private final int totalDurationTicks;
    private final boolean interpolate;

    private int lastUploadedKey = Integer.MIN_VALUE;
    private boolean initialized;
    private boolean closed;

    public OnDemandAnimatedTexture(
            NativeImage strip,
            int frameWidth,
            int frameHeight,
            int[] frameIndices,
            int[] frameDurationsTicks,
            boolean interpolate) {
        this.strip = strip;
        this.frameWidth = Math.max(1, frameWidth);
        this.frameHeight = Math.max(1, frameHeight);
        this.frameCount = Math.max(1, strip.getHeight() / this.frameHeight);
        this.frameIndices = frameIndices;
        this.frameDurationsTicks = frameDurationsTicks;
        int total = 0;
        for (int d : frameDurationsTicks) {
            total += Math.max(1, d);
        }
        this.totalDurationTicks = Math.max(1, total);
        this.interpolate = interpolate;
        this.scratchFrame = new NativeImage(strip.format(), this.frameWidth, this.frameHeight, false);
    }

    @Override
    public void load(ResourceManager resourceManager) {
        // Loaded explicitly from pre-decoded NativeImage on the render thread.
    }

    public void uploadInitialFrame() {
        if (closed || strip == null || scratchFrame == null) {
            return;
        }
        if (!initialized) {
            TextureUtil.prepareImage(this.getId(), 0, frameWidth, frameHeight);
            this.setFilter(false, false);
            initialized = true;
        }
        updateForCurrentTime();
    }

    /** Called by the standalone renderer right before emitting geometry for this animated texture. */
    public void updateForCurrentTime() {
        if (closed || strip == null || scratchFrame == null) {
            return;
        }
        if (!initialized) {
            uploadInitialFrame();
            return;
        }
        long millis = Util.getMillis();
        // Quantize sub-tick phase to 4 steps per tick (80 Hz max) to avoid redundant uploads at 240+ FPS.
        double ticks = millis / 50.0;
        double wrapped = ticks % totalDurationTicks;
        int slot = 0;
        double acc = 0.0;
        for (int i = 0; i < frameDurationsTicks.length; i++) {
            int dur = Math.max(1, frameDurationsTicks[i]);
            if (wrapped < acc + dur || i == frameDurationsTicks.length - 1) {
                slot = i;
                break;
            }
            acc += dur;
        }
        int dur = Math.max(1, frameDurationsTicks[slot]);
        double frac = interpolate ? Math.min(1.0, Math.max(0.0, (wrapped - acc) / dur)) : 0.0;
        int quantizedStep = interpolate ? (int) Math.round(frac * 16.0) : 0;
        int key = (slot << 5) | quantizedStep;
        if (key == lastUploadedKey) {
            return;
        }
        lastUploadedKey = key;

        int f0 = Math.floorMod(frameIndices[slot], frameCount);
        int f1 = Math.floorMod(frameIndices[(slot + 1) % frameIndices.length], frameCount);
        float alpha = quantizedStep / 16.0f;

        int baseY0 = f0 * frameHeight;
        int baseY1 = f1 * frameHeight;
        if (!interpolate || alpha <= 0.001f || f0 == f1) {
            for (int y = 0; y < frameHeight; y++) {
                for (int x = 0; x < frameWidth; x++) {
                    scratchFrame.setPixelRGBA(x, y, strip.getPixelRGBA(x, baseY0 + y));
                }
            }
        } else {
            int inv = Math.round((1.0f - alpha) * 256.0f);
            int cur = 256 - inv;
            for (int y = 0; y < frameHeight; y++) {
                for (int x = 0; x < frameWidth; x++) {
                    int c0 = strip.getPixelRGBA(x, baseY0 + y);
                    int c1 = strip.getPixelRGBA(x, baseY1 + y);
                    int r = (((c0 & 0xFF) * inv + (c1 & 0xFF) * cur) >>> 8) & 0xFF;
                    int g = ((((c0 >>> 8) & 0xFF) * inv + ((c1 >>> 8) & 0xFF) * cur) >>> 8) & 0xFF;
                    int b = ((((c0 >>> 16) & 0xFF) * inv + ((c1 >>> 16) & 0xFF) * cur) >>> 8) & 0xFF;
                    int a = ((((c0 >>> 24) & 0xFF) * inv + ((c1 >>> 24) & 0xFF) * cur) >>> 8) & 0xFF;
                    scratchFrame.setPixelRGBA(x, y, (a << 24) | (b << 16) | (g << 8) | r);
                }
            }
        }

        if (RenderSystem.isOnRenderThread()) {
            this.bind();
            scratchFrame.upload(0, 0, 0, 0, 0, frameWidth, frameHeight, false, false, false, false);
        }
    }

    public long estimatedVramBytes() {
        return (long) frameWidth * frameHeight * 4L;
    }

    public long estimatedHeapBytes() {
        // Off-heap NativeImage strip + single scratch frame tracked in budget.
        return ((long) frameWidth * frameHeight * frameCount + (long) frameWidth * frameHeight) * 4L;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (strip != null) {
            strip.close();
            strip = null;
        }
        if (scratchFrame != null) {
            scratchFrame.close();
            scratchFrame = null;
        }
        this.releaseId();
    }
}
