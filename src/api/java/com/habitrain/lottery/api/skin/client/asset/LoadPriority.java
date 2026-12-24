package com.habitrain.lottery.api.skin.client.asset;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

/** Scheduling priority for asynchronous decode and render-thread GPU upload queues (lower ordinal = higher priority). */
@Environment(EnvType.CLIENT)
public enum LoadPriority {
    /** Currently selected 3D preview in wardrobe/warehouse/crate reveal. */
    IMMEDIATE_PREVIEW,
    /** Local player's held/worn skin during a match. */
    LOCAL_HELD,
    /** Other match participants' skins preloaded during STARTING or in-match delta. */
    MATCH_PLAYER,
    /** Current visible UI page icons or visible lobby players. */
    UI_CURRENT_PAGE,
    /** Next-page UI prefetch or low-priority background warm-up. */
    UI_PREFETCH,
    /** On-demand world fallback when an uncached skin is encountered during rendering. */
    DYNAMIC
}
