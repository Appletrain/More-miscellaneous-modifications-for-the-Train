package com.habitrain.lottery.block;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.api.player.HabiAssetResult;
import com.habitrain.lottery.api.player.HabiSkinPlayerApi;
import com.habitrain.lottery.util.FakePlayerGuards;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerPlayer;

/**
 * Server-side reward claim logic for {@link ChristmasGiftBillboardBlock}:
 * grants {@code hat/chickenonhead} via {@link HabiSkinPlayerApi} once per player.
 */
public final class ChristmasGiftBillboardReward {
    public static final String SKIN_TYPE = "hat";
    public static final String SKIN_ID = "chickenonhead";

    public static final String MSG_CLAIMED = "message.habitrain_lottery.christmas_gift_billboard.claimed";
    public static final String MSG_ALREADY_CLAIMED = "message.habitrain_lottery.christmas_gift_billboard.already_claimed";
    public static final String MSG_UNAVAILABLE = "message.habitrain_lottery.christmas_gift_billboard.unavailable";
    public static final String MSG_FAILED = "message.habitrain_lottery.christmas_gift_billboard.failed";

    public enum Outcome {
        CLAIMED,
        ALREADY_CLAIMED,
        UNAVAILABLE,
        FAILED
    }

    private ChristmasGiftBillboardReward() {
    }

    public static Outcome claim(ServerPlayer player) {
        if (player == null || FakePlayerGuards.isFakePlayer(player)) {
            return Outcome.FAILED;
        }
        boolean registered = HabiSkinPlayerApi.isRegistered(SKIN_TYPE, SKIN_ID);
        boolean alreadyUnlocked = registered && HabiSkinPlayerApi.isUnlocked(player.getUUID(), SKIN_TYPE, SKIN_ID);
        Outcome outcome = evaluateAndClaim(
                registered,
                alreadyUnlocked,
                () -> HabiSkinPlayerApi.unlock(player, SKIN_TYPE, SKIN_ID));
        if (outcome == Outcome.UNAVAILABLE) {
            HabiLotteryMod.LOGGER.warn("ChristmasGiftBillboard reward skin {}/{} is not registered; player {} could not claim",
                    SKIN_TYPE, SKIN_ID, player.getGameProfile().getName());
        } else if (outcome == Outcome.FAILED) {
            HabiLotteryMod.LOGGER.warn("ChristmasGiftBillboard failed unlocking {}/{} for player {}",
                    SKIN_TYPE, SKIN_ID, player.getGameProfile().getName());
        }
        return outcome;
    }

    static Outcome evaluateAndClaim(boolean registered,
                                    boolean alreadyUnlocked,
                                    Supplier<HabiAssetResult> unlockAction) {
        if (!registered) {
            return Outcome.UNAVAILABLE;
        }
        if (alreadyUnlocked) {
            return Outcome.ALREADY_CLAIMED;
        }
        HabiAssetResult result = unlockAction == null ? null : unlockAction.get();
        return result != null && result.ok() ? Outcome.CLAIMED : Outcome.FAILED;
    }

    public static String messageKey(Outcome outcome) {
        return switch (outcome) {
            case CLAIMED -> MSG_CLAIMED;
            case ALREADY_CLAIMED -> MSG_ALREADY_CLAIMED;
            case UNAVAILABLE -> MSG_UNAVAILABLE;
            case FAILED -> MSG_FAILED;
        };
    }
}
