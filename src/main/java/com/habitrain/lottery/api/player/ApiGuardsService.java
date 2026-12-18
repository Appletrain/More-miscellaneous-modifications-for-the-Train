package com.habitrain.lottery.api.player;

import static com.habitrain.lottery.api.player.ApiGuards.*;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.storage.PlayerLotteryStore;
import com.habitrain.lottery.storage.WorldLotteryPaths;
import net.minecraft.server.MinecraftServer;

/**
 * Shared server-thread, world-readiness and deferred-flush guards for public player and daily APIs.
 */
public final class ApiGuardsService implements ApiGuards.Backend {
    private volatile Thread serverThreadOverrideForTest;

    public ApiGuardsService() {
    }

    /**
     * True when invoked on the active {@link MinecraftServer} thread, or when no server instance
     * is bound (such as headless unit tests).
     */
    @Override
    public boolean isOnServerThread() {
        Thread override = serverThreadOverrideForTest;
        if (override != null) {
            return Thread.currentThread() == override;
        }
        MinecraftServer server = HabiLotteryMod.getServer();
        return server == null || server.isSameThread();
    }

    /**
     * Validates that the caller is on the server thread, world paths are initialised, and
     * {@link PlayerLotteryStore} is not inside a deferred-flush window.
     *
     * @return {@code null} when ready for durable writes, or the failure reason otherwise
     */
    @Override
    public HabiFailure checkServerThreadAndReady() {
        if (!isOnServerThread()) {
            return HabiFailure.INVALID_OPERATION;
        }
        if (!WorldLotteryPaths.ready() || PlayerLotteryStore.get().isFlushDeferred()) {
            return HabiFailure.NOT_READY;
        }
        return null;
    }

    @Override
    public boolean isServerThreadAndReady() {
        return checkServerThreadAndReady() == null;
    }

    @Override
    public void setServerThreadForTest(Thread expectedServerThread) {
        serverThreadOverrideForTest = expectedServerThread;
    }
}
