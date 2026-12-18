package com.habitrain.lottery.api.bridge;

import com.habitrain.lottery.api.skin.SkinQuality;
import com.habitrain.lottery.mail.MailDraft;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

/** Server-local integrations. Run mutations on the server thread. All returned views are snapshots. */
public final class LotteryOperations {
    private LotteryOperations() {}

    public record Message(String id, String sender, String title, String content,
                          boolean claimed, boolean read, long sentAt, long expiresAt) {}
    public record RewardPreview(String kind, String id, int amount, String quality) {}
    public record Crate(String id, String nameKey, String keyId, String keyItemId, String keyName,
                        int color, SkinQuality primary, boolean prism, boolean enabled, boolean archived, String rewardMode,
                        int skinDrawCount, int rollCount, int minimumSkinCount, String badge, List<RewardPreview> rewards) {
        public Crate { rewards = List.copyOf(rewards); }
    }
    public record Reward(String kind, String id, int amount) {}
    public record OpenResult(boolean success, String crateId, String keyId, String type, String skin, SkinQuality quality, String message,
                             int weeklyRemaining, int monthlyRemaining, List<Reward> rewards, long inventoryRevision) {
        public OpenResult { rewards = List.copyOf(rewards); }
    }

    public interface Inventory {
        List<Crate> crates();
        @Nullable Crate crate(String id);
        String crateItemId(String id);
        String keyItemId(String id);
        /** Absent on read failure. An empty map is a successful read of an empty account. */
        Optional<Map<String, Integer>> readInventory(UUID player);
        /** A negative result means the account could not be read, distinct from zero copies. */
        int skinCopies(UUID player, String type, String skin);
    }

    public interface Mail {
        List<Message> inbox(UUID player);
        boolean sendOnce(UUID recipient, String key, MailDraft draft);
        boolean claim(ServerPlayer player, String id);
        int claimAll(ServerPlayer player);
        void openMailbox(ServerPlayer player);
    }

    public interface Quota {
        int remainingUses(ServerPlayer player);
        /** Returns the number durably deducted, or zero if the operation could not commit. */
        int deductUses(ServerPlayer player, int amount);
    }

    /** Legacy facade and commands outside the three narrow views. */
    public interface Service extends Mail, Inventory, Quota {
        Map<String, Integer> inventory(UUID player);
        @Override default Optional<Map<String, Integer>> readInventory(UUID player) {
            return Optional.ofNullable(inventory(player)).map(Map::copyOf);
        }
        OpenResult open(ServerPlayer player, String crateId, String keyId);
        boolean roleTaken(ResourceLocation id);
        boolean hasSelection(UUID player);
        @Nullable ResourceLocation selection(UUID player);
        boolean adjustCopies(UUID player, String type, String skin, int delta);
        boolean setCopies(UUID player, String type, String skin, int count);
    }

    private static volatile Service backend;

    public static synchronized void install(Service value) {
        if (backend != null) throw new IllegalStateException("Lottery operations already installed");
        backend = Objects.requireNonNull(value);
    }

    public static boolean available() { return backend != null; }
    public static Mail mail() { return current(); }
    public static Inventory inventory() { return current(); }
    public static Quota quota() { return current(); }
    public static Service current() { return Objects.requireNonNull(backend, "Lottery operations not initialized"); }
}
