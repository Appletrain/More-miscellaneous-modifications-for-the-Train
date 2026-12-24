package com.habitrain.lottery.api.skin;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collection;
import java.util.function.Consumer;

/**
 * Server-side hook invoked when a match enters preloading ({@code STARTING}) or needs a snapshot
 * of all skins that will be visible during the match.
 *
 * <p>External skin addons (for example custom placement cosmetics or special animated weapons)
 * can push additional canonical skin entries ({@code "<type>/<id>"}) into {@code sink}.</p>
 */
public final class MatchSkinCollector {
    private MatchSkinCollector() {
    }

    @FunctionalInterface
    public interface Collector {
        void collect(ServerLevel level, Collection<ServerPlayer> players, Consumer<String> sink);
    }

    public static final Event<Collector> EVENT = EventFactory.createArrayBacked(Collector.class,
            listeners -> (level, players, sink) -> {
                for (Collector listener : listeners) {
                    listener.collect(level, players, sink);
                }
            });
}
