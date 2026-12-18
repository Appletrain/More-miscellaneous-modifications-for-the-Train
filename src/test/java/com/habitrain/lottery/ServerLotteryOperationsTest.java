package com.habitrain.lottery;

import com.habitrain.lottery.api.skin.SkinQuality;
import com.habitrain.lottery.crate.CrateCatalog;
import com.habitrain.lottery.mail.LocalMailboxStore;
import com.habitrain.lottery.storage.PlayerLotteryStore;
import com.habitrain.lottery.storage.WorldLotteryPaths;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ServerLotteryOperationsTest {
    @TempDir Path temp;
    private final ServerLotteryOperations operations = new ServerLotteryOperations();

    @Test void unavailableInventoryDoesNotLookLikeAnEmptyAccount() {
        var player = UUID.randomUUID();
        assertTrue(operations.readInventory(player).isEmpty());
        assertEquals(java.util.Map.of(), operations.inventory(player));
        assertEquals(-1, operations.skinCopies(player, "gun", "test"));
    }

    @AfterEach void reset() {
        PlayerLotteryStore.get().reset();
        WorldLotteryPaths.clear();
    }

    @Test void aliasesAndCountsSurviveReloadAndCannotWrap() {
        UUID player = UUID.randomUUID();
        assertFalse(operations.adjustCopies(player, "gun", "test", 1));
        WorldLotteryPaths.initForTests(temp);
        assertTrue(operations.setCopies(player, "gun", "TEST", 2));
        assertTrue(operations.adjustCopies(player, "revolver", "test", 3));
        PlayerLotteryStore.get().reset();
        assertEquals(5, operations.skinCopies(player, "gun", "test"));
        assertTrue(operations.adjustCopies(player, "gun", "test", Integer.MAX_VALUE));
        assertEquals(Integer.MAX_VALUE, operations.skinCopies(player, "revolver", "test"));
        assertTrue(operations.adjustCopies(player, "gun", "test", Integer.MIN_VALUE));
        assertEquals(0, operations.skinCopies(player, "gun", "test"));
        assertFalse(operations.setCopies(player, "gun", "test", -1));
        assertEquals(-1, operations.skinCopies(null, "gun", "test"));
    }

    @Test void mailboxOnlyExposesImmutableDisplayData() {
        WorldLotteryPaths.initForTests(temp);
        UUID player = UUID.randomUUID();
        var mail = new LocalMailboxStore.MailJson();
        mail.id = UUID.randomUUID().toString();
        mail.title = "test";
        mail.content = "body";
        mail.sender = "server";
        mail.sentAt = 1L;
        mail.commands.add("example");
        assertTrue(LocalMailboxStore.save(player, List.of(mail), false));
        var messages = operations.inbox(player);
        assertEquals(mail.id, messages.getFirst().id());
        assertEquals("test", messages.getFirst().title());
        assertThrows(UnsupportedOperationException.class, messages::clear);
    }

    @Test void crateViewPreservesKeyAndNeverExposesMutableRewards() {
        var entry = new CrateCatalog.Entry("example", "box", "key", "minecraft:chest", 0, SkinQuality.GOLD, false);
        var view = ServerLotteryOperations.snapshot(entry);
        assertEquals(entry.keyItemId(), view.keyItemId());
        assertThrows(UnsupportedOperationException.class, view.rewards()::clear);
        assertEquals(0, operations.deductUses(null, 3));
    }
}
