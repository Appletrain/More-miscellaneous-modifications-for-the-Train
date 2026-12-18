package com.habitrain.lottery.api.player;

import net.minecraft.server.MinecraftServer;

/**
 * Shared server-thread, world-readiness and deferred-flush guards for public player and daily APIs.
 */
public final class ApiGuards {

    private ApiGuards() {}

    private static final class Holder {
        static final Backend INSTANCE = java.util.ServiceLoader.load(Backend.class, Backend.class.getClassLoader())
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing ApiGuards backend"));
    }

    public static boolean isOnServerThread() {
        return Holder.INSTANCE.isOnServerThread();
    }

    public static HabiFailure checkServerThreadAndReady() {
        return Holder.INSTANCE.checkServerThreadAndReady();
    }

    public static boolean isServerThreadAndReady() {
        return Holder.INSTANCE.isServerThreadAndReady();
    }

    public static void setServerThreadForTest(Thread expectedServerThread) {
        Holder.INSTANCE.setServerThreadForTest(expectedServerThread);
    }

    public interface Backend {
        boolean isOnServerThread();
        HabiFailure checkServerThreadAndReady();
        boolean isServerThreadAndReady();
        void setServerThreadForTest(Thread expectedServerThread);
    }
}
