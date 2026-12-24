package com.habitrain.lottery.api.skin.client.asset;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

/** Lease token representing a set of skin entries held alive under an {@link AssetScopeKind}. */
@Environment(EnvType.CLIENT)
public interface ScopeToken extends AutoCloseable {
    AssetScopeKind kind();

    boolean isReleased();

    void release();

    @Override
    default void close() {
        release();
    }
}
