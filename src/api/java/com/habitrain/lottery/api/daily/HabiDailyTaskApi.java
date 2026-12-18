package com.habitrain.lottery.api.daily;

import com.habitrain.lottery.api.player.ApiGuards;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Server-side extension point for the daily-task board. The lottery mod itself registers one
 * built-in task ({@code habitrain_lottery:daily_login}, the claimable daily login reward);
 * extensions may register their own definitions during mod initialization, then call
 * {@link #advance} on the server thread when a player makes progress. Progress and claims are
 * saved in the same world player file and reset at 00:00 UTC. A claim action must be durable and
 * idempotent for its player/task/day key; the board persists a retryable pending marker before
 * calling it.
 *
 * <p>API v2: OP-configured tasks from the world's {@code daily_tasks.json} are installed through
 * {@link #setConfiguredTasks}; {@link #tasksFor} returns one player's board (configured random-pool
 * tasks vary per player and day) and {@link #advanceAll} batches progress into one write.</p>
 */
public final class HabiDailyTaskApi {
    public static final int API_VERSION = 2;
    public static final String PROVIDES = "habitrain_lottery_daily_api";
    @FunctionalInterface
    public interface ClaimAction {
        /** Return true only after the reward has been durably issued. */
        boolean grant(ServerPlayer player, ResourceLocation taskId, long epochDayUtc);
    }

    /** Notified on the server thread after a claim has been durably recorded. */
    @FunctionalInterface
    public interface ClaimListener {
        void claimed(ServerPlayer player, ResourceLocation taskId);
    }

    public record Task(ResourceLocation id, String title, String description,
                       int target, String rewardLabel, ClaimAction claimAction) {
        public Task {
            if (id == null || id.toString().length() > 128 || title == null || title.isBlank()
                    || title.length() > 64 || target < 1 || target > 1_000_000
                    || description == null || description.length() > 120
                    || rewardLabel == null || rewardLabel.length() > 64 || claimAction == null) {
                throw new IllegalArgumentException("Invalid daily task definition");
            }
        }
    }


    private HabiDailyTaskApi() {}

    private static final class Holder {
        static final Backend INSTANCE = java.util.ServiceLoader.load(Backend.class, Backend.class.getClassLoader())
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing HabiDailyTaskApi backend"));
    }

    public static void register(Task task) {
        Holder.INSTANCE.register(task);
    }

    public static Map<ResourceLocation, Task> tasks() {
        return Holder.INSTANCE.tasks();
    }

    public static List<Task> tasksFor(ServerPlayer player) {
        return Holder.INSTANCE.tasksFor(player);
    }

    public static void setConfiguredTasks(java.util.Collection<Task> tasks,
                                                       java.util.function.BiPredicate<ServerPlayer, ResourceLocation> active) {
        Holder.INSTANCE.setConfiguredTasks(tasks, active);
    }

    public static void clearForTest() {
        Holder.INSTANCE.clearForTest();
    }

    public static void addClaimListener(ClaimListener listener) {
        Holder.INSTANCE.addClaimListener(listener);
    }

    public static void open(ServerPlayer player) {
        Holder.INSTANCE.open(player);
    }

    public static boolean advance(ServerPlayer player, ResourceLocation id, int amount) {
        return Holder.INSTANCE.advance(player, id, amount);
    }

    public static boolean advanceAll(ServerPlayer player, Map<ResourceLocation, Integer> amounts) {
        return Holder.INSTANCE.advanceAll(player, amounts);
    }

    public static boolean claim(ServerPlayer player, ResourceLocation id) {
        return Holder.INSTANCE.claim(player, id);
    }

    public static int progress(ServerPlayer player, ResourceLocation id) {
        return Holder.INSTANCE.progress(player, id);
    }

    public static boolean claimed(ServerPlayer player, ResourceLocation id) {
        return Holder.INSTANCE.claimed(player, id);
    }

    public interface Backend {
        void register(Task task);
        Map<ResourceLocation, Task> tasks();
        List<Task> tasksFor(ServerPlayer player);
        void setConfiguredTasks(java.util.Collection<Task> tasks,
                                                       java.util.function.BiPredicate<ServerPlayer, ResourceLocation> active);
        void clearForTest();
        void addClaimListener(ClaimListener listener);
        void open(ServerPlayer player);
        boolean advance(ServerPlayer player, ResourceLocation id, int amount);
        boolean advanceAll(ServerPlayer player, Map<ResourceLocation, Integer> amounts);
        boolean claim(ServerPlayer player, ResourceLocation id);
        int progress(ServerPlayer player, ResourceLocation id);
        boolean claimed(ServerPlayer player, ResourceLocation id);
    }
}
