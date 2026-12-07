package com.habitrain.lottery.util;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;

/**
 * 识别测试人偶、Carpet 假人等非真实玩家实体，避免对其执行持久化、发包或参与开局分配。
 */
public final class FakePlayerGuards {
    public static final String FAKE_PLAYER_TAG = "habitrain:fake_player";
    public static final String QIHAI_DUMMY_TAG = "qihai_training_dummy";

    private FakePlayerGuards() {}

    public static boolean isFakePlayer(@Nullable Entity entity) {
        if (entity == null) {
            return false;
        }
        if (entity instanceof FakePlayer) {
            return true;
        }
        if (!(entity instanceof ServerPlayer player)) {
            return false;
        }
        String connectionName = player.connection == null ? null : player.connection.getClass().getSimpleName();
        return isFakePlayerClassOrTag(player.getClass().getName(), connectionName, player.getTags());
    }

    public static boolean isFakePlayerClassOrTag(@Nullable String className,
                                                 @Nullable String connectionSimpleName,
                                                 @Nullable Collection<String> tags) {
        if (tags != null && (tags.contains(FAKE_PLAYER_TAG) || tags.contains(QIHAI_DUMMY_TAG))) {
            return true;
        }
        if (className != null && (className.equals("io.qihai.content.entity.TrainingDummyFakePlayer")
                || className.endsWith(".EntityPlayerMPFake"))) {
            return true;
        }
        return "DummyPlayPacketListener".equals(connectionSimpleName);
    }
}
