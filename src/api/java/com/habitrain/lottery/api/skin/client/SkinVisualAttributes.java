package com.habitrain.lottery.api.skin.client;

/** All offsets are applied once, before the selected back renderer. */
public record SkinVisualAttributes(float backLayerOffsetX, float backLayerOffsetY, float backLayerOffsetZ,
                                   boolean suppressCapeWhenEquipped, boolean disableWardrobePreviewBob,
                                   boolean suppressVanillaMuzzleFlash) {
    public static final SkinVisualAttributes DEFAULT = new SkinVisualAttributes(0, 0, 0, false, false, false);
    public SkinVisualAttributes {
        if (!Float.isFinite(backLayerOffsetX) || !Float.isFinite(backLayerOffsetY) || !Float.isFinite(backLayerOffsetZ)) {
            throw new IllegalArgumentException("Skin offsets must be finite");
        }
    }
}
