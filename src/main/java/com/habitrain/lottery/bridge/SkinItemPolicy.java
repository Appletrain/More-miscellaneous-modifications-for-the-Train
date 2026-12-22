package com.habitrain.lottery.bridge;

import com.habitrain.lottery.skin.SkinComponents;
import io.wifi.starrailexpress.content.item.DerringerItem;
import io.wifi.starrailexpress.index.SREDataComponentTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/** Keeps the Derringer and Saber's own appearance despite upstream weapon inheritance. */
public final class SkinItemPolicy {
    private static final ResourceLocation SP_KNIFE_ID = ResourceLocation.fromNamespaceAndPath("noellesroles", "sp_knife");

    private SkinItemPolicy() {}

    public static boolean excludesSkin(ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && (stack.getItem() instanceof DerringerItem
                        || SP_KNIFE_ID.equals(BuiltInRegistries.ITEM.getKey(stack.getItem())));
    }

    public static void clearSkin(ItemStack stack) {
        stack.remove(SREDataComponentTypes.SKIN);
        stack.remove(SkinComponents.SKIN);
        stack.remove(SkinComponents.CUSTOM_SOUND);
    }
}
