package com.habitrain.lottery.api.skin.client.asset;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

/**
 * Client-side budget hints supplied to {@link SkinAssetLoader} during background decoding.
 *
 * @param maxTextureSize maximum allowed single-frame texture dimension (e.g. {@code 1024} in compact
 *                       low-memory mode or {@code 2048} in full-quality mode)
 * @param lowMemoryMode  true when the client is running in low-memory / compact profile
 */
@Environment(EnvType.CLIENT)
public record AssetBudgetHints(int maxTextureSize, boolean lowMemoryMode) {
    public AssetBudgetHints {
        maxTextureSize = Math.max(64, maxTextureSize);
    }
}
