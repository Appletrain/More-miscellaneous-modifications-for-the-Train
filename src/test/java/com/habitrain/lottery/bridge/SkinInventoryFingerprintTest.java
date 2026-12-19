package com.habitrain.lottery.bridge;

import com.habitrain.lottery.bridge.DisguiseIdentityBridge.Resolution;
import com.habitrain.lottery.skin.SkinComponents;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Objects;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SkinInventoryFingerprintTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** Independent reference from the original positional scan. Only compiled in the test source set. */
    private static long original(Inventory inventory, Resolution identity) {
        long hash = 1125899906842597L;
        hash = hash * 31 + identity.kind().ordinal();
        hash = hash * 31 + (identity.psychoMode() ? 1 : 0);
        hash = hash * 31 + Objects.hashCode(identity.targetUuid());
        int size = inventory.getContainerSize();
        hash = hash * 31 + size;
        for (int i = 0; i < size; i++) {
            ItemStack stack = inventory.getItem(i);
            hash = hash * 31 + i;
            if (stack == null || stack.isEmpty()) continue;
            hash = hash * 31 + Item.getId(stack.getItem());
            hash = hash * 31 + stack.getCount();
            hash = hash * 31 + Objects.hashCode(stack.get(SkinComponents.SKIN));
            hash = hash * 31 + Objects.hashCode(stack.get(SkinComponents.CUSTOM_SOUND));
        }
        return hash;
    }

    @Test
    void everyTickMatchesAcrossSlotMovesAndInPlaceChanges() {
        var inventory = new Inventory(null);
        var states = new Resolution[]{Resolution.self(), Resolution.hidden(), Resolution.psycho(),
                Resolution.disguisedAs(new UUID(1, 2)), Resolution.disguisedAs(new UUID(1, 3))};
        var random = new Random(20261219);
        for (int tick = 0; tick < 6000; tick++) {
            int slot = tick % 41;
            ItemStack current = inventory.getItem(slot);
            switch (random.nextInt(7)) {
                case 0 -> inventory.setItem(slot, new ItemStack(Items.APPLE, random.nextInt(1, 65)));
                case 1 -> inventory.setItem(slot, new ItemStack(Items.STONE));
                case 2 -> inventory.setItem(slot, ItemStack.EMPTY);
                case 3 -> {
                    int other = random.nextInt(41);
                    inventory.setItem(slot, inventory.getItem(other));
                    inventory.setItem(other, current);
                }
                case 4 -> { if (!current.isEmpty()) current.setCount(random.nextInt(1, 65)); }
                case 5 -> { if (!current.isEmpty()) current.set(SkinComponents.SKIN, "knife/" + tick); }
                case 6 -> { if (!current.isEmpty()) current.set(SkinComponents.CUSTOM_SOUND, random.nextBoolean()); }
            }
            var identity = states[(tick / 20) % states.length];
            assertEquals(original(inventory, identity), SkinStateCoordinator.fingerprint(inventory, identity), "tick " + tick);
        }
    }

    @Test
    void customAccessorsRetainVirtualSlotsEvenAtVanillaSize() {
        for (int size : new int[]{41, 43}) {
            var inventory = new Inventory(null) {
                int reads;
                final ItemStack virtual = new ItemStack(Items.DIAMOND);
                @Override public int getContainerSize() { return size; }
                @Override public ItemStack getItem(int slot) {
                    reads++;
                    return slot == 0 ? null : slot == size - 1 ? virtual : super.getItem(slot);
                }
            };
            long expected = original(inventory, Resolution.self());
            inventory.reads = 0;
            assertEquals(expected, SkinStateCoordinator.fingerprint(inventory, Resolution.self()));
            assertEquals(size, inventory.reads);
        }
    }
}
