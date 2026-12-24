package com.habitrain.lottery.api.skin.client.asset;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

/** Logical ownership scope for reference-counted skin assets. */
@Environment(EnvType.CLIENT)
public enum AssetScopeKind {
    /** Active match participants' skins preloaded during STARTING and held until round end. */
    MATCH,
    /** Lightweight 64x64 2D flat icons displayed in wardrobe, warehouse, crate or placement grids. */
    UI_ICON,
    /** Single selected 3D skin preview displayed in wardrobe mirror, warehouse drawer, placement preview or crate reveal. */
    UI_3D,
    /** Local player's and nearby visible players' lobby cosmetics (hat/back/placement). */
    LOBBY_VISIBLE,
    /** Fallback runtime scope for unexpected world-rendered skins (short TTL). */
    DYNAMIC_WORLD,
    /** Reserved scope for 3D match replay playback. */
    REPLAY
}
