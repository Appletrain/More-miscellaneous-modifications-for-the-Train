package com.habitrain.lottery.api.player;

import com.habitrain.lottery.mail.MailDraft;
import com.habitrain.lottery.mail.MailReward;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Public API for delivering rewards through this mod's mailbox.
 *
 * <p>Mail is the recommended way for another mod to grant assets to a player
 * who may be offline: the reward is stored in the mailbox JSON and applied
 * exactly once when the player claims it. Online players also receive an
 * in-game notification.</p>
 *
 * <p>Public reward amounts must be positive ({@code amount > 0}), clamped at
 * {@link MailComposeLimits#MAX_REWARD_AMOUNT}, and at most
 * {@link MailComposeLimits#MAX_REWARDS} rewards per mail.</p>
 *
 * <p>Server thread only.</p>
 */
public final class HabiMailApi {
    public static final long NEVER_EXPIRES = 0L;

    private HabiMailApi() {}

    private static final class Holder {
        static final Backend INSTANCE = java.util.ServiceLoader.load(Backend.class, Backend.class.getClassLoader())
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing HabiMailApi backend"));
    }

    public static String resolveCrateId(String id) {
        return Holder.INSTANCE.resolveCrateId(id);
    }

    public static boolean send(UUID target, MailDraft draft) {
        return Holder.INSTANCE.send(target, draft);
    }

    public static boolean send(UUID target, String nameHint, MailDraft draft) {
        return Holder.INSTANCE.send(target, nameHint, draft);
    }

    public static boolean send(ServerPlayer target, MailDraft draft) {
        return Holder.INSTANCE.send(target, draft);
    }

    public static MailDraft draft(String sender, String title, String content, List<MailReward> rewards) {
        return Holder.INSTANCE.draft(sender, title, content, rewards);
    }

    public static MailDraft draft(String sender, String title, String content, long expiresAt,
                                  List<MailReward> rewards) {
        return Holder.INSTANCE.draft(sender, title, content, expiresAt, rewards);
    }

    public static MailDraft greenApples(String sender, String title, String content, int amount) {
        return Holder.INSTANCE.greenApples(sender, title, content, amount);
    }

    public static MailReward greenApples(int amount) {
        return Holder.INSTANCE.greenApples(amount);
    }

    public static MailReward factionCard(HabiCardKind kind, int amount) {
        return Holder.INSTANCE.factionCard(kind, amount);
    }

    public static MailReward selfSelectCard(int amount) {
        return Holder.INSTANCE.selfSelectCard(amount);
    }

    public static MailReward skin(String type, String id) {
        return Holder.INSTANCE.skin(type, id);
    }

    public static MailReward limitBreakCard(int amount) {
        return Holder.INSTANCE.limitBreakCard(amount);
    }

    public static MailReward crate(String crateId, int amount) {
        return Holder.INSTANCE.crate(crateId, amount);
    }

    public static MailReward key(String crateId, int amount) {
        return Holder.INSTANCE.key(crateId, amount);
    }

    public interface Backend {
        String resolveCrateId(String id);
        boolean send(UUID target, MailDraft draft);
        boolean send(UUID target, String nameHint, MailDraft draft);
        boolean send(ServerPlayer target, MailDraft draft);
        MailDraft draft(String sender, String title, String content, List<MailReward> rewards);
        MailDraft draft(String sender, String title, String content, long expiresAt,
                                  List<MailReward> rewards);
        MailDraft greenApples(String sender, String title, String content, int amount);
        MailReward greenApples(int amount);
        MailReward factionCard(HabiCardKind kind, int amount);
        MailReward selfSelectCard(int amount);
        MailReward skin(String type, String id);
        MailReward limitBreakCard(int amount);
        MailReward crate(String crateId, int amount);
        MailReward key(String crateId, int amount);
    }
}
