package com.habitrain.lottery.client;

import com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline;
import com.habitrain.lottery.api.skin.client.SkinVisualAttributes;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CustomSkinRenderPipelineTest {
    @Test void wardrobeRestoresNestedRendersAndExceptions() {
        assertFalse(CustomSkinRenderPipeline.renderingWardrobe());
        assertThrows(IllegalStateException.class, () -> CustomSkinRenderPipeline.inWardrobe(() -> {
            CustomSkinRenderPipeline.inWardrobe(() -> assertTrue(CustomSkinRenderPipeline.renderingWardrobe()));
            assertTrue(CustomSkinRenderPipeline.renderingWardrobe());
            throw new IllegalStateException("interrupted render");
        }));
        assertFalse(CustomSkinRenderPipeline.renderingWardrobe());
    }

    @Test void rendererConflictsPreserveOriginalRegistrationAndAllowOtherTypes() {
        CustomSkinRenderPipeline.Item first = (r, s, c, l, p, b, i, o, m) -> true;
        CustomSkinRenderPipeline.Item second = (r, s, c, l, p, b, i, o, m) -> false;
        CustomSkinRenderPipeline.registerWeaponRenderer("knife/test_collision", first);
        CustomSkinRenderPipeline.registerWeaponRenderer("bat/test_collision", second);
        assertThrows(IllegalStateException.class,
                () -> CustomSkinRenderPipeline.registerWeaponRenderer("knife/test_collision", second));
        assertSame(first, CustomSkinRenderPipeline.getWeaponRenderer("knife/test_collision"));
        assertSame(second, CustomSkinRenderPipeline.getWeaponRenderer("bat/test_collision"));
        assertNull(CustomSkinRenderPipeline.getWeaponRenderer(null));
        assertFalse(CustomSkinRenderPipeline.attributes(null).suppressCapeWhenEquipped());
        assertThrows(IllegalArgumentException.class, () -> new SkinVisualAttributes(Float.NaN, 0, 0, true, true, true));
    }
}
