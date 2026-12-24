package com.habitrain.lottery.bridge;

import com.habitrain.lottery.bridge.RestAreaStateBridge;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;

import java.util.ArrayList;
import java.util.List;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.storage.WorldLotteryPaths;
import com.habitrain.lottery.title.TitleService;

import java.lang.reflect.Proxy;

public final class LotteryTitleProvider {
    public static void registerIfSupported() {
        try {
            Class<?> spiClass = Class.forName("io.wifi.starrailexpress.contract.record.TitleProviderSpi");
            Object event = spiClass.getField("EVENT").get(null);
            LotteryTitleProvider delegate = new LotteryTitleProvider();
            Object proxy = Proxy.newProxyInstance(
                    spiClass.getClassLoader(),
                    new Class<?>[]{spiClass},
                    (p, method, args) -> switch (method.getName()) {
                        case "publicTitle" -> delegate.publicTitle();
                        case "changed" -> {
                            delegate.changed((Player) args[0]);
                            yield null;
                        }
                        case "prefix" -> delegate.prefix((Player) args[0], (String) args[1]);
                        default -> null;
                    });
            event.getClass().getMethod("register", Object.class).invoke(event, proxy);
        } catch (ClassNotFoundException ignored) {
            HabiLotteryMod.LOGGER.debug("Upstream TitleProviderSpi not present; skipping title SPI registration");
        } catch (Throwable failure) {
            HabiLotteryMod.LOGGER.warn("Failed registering optional TitleProviderSpi bridge", failure);
        }
    }

    public boolean publicTitle() { return true; }

    public void changed(Player player) {
        if (!(player instanceof ServerPlayer sp) || !WorldLotteryPaths.ready()
                || TitleService.isApplyingLocal() || TitleService.isForceSyncing()) return;
        TitleService.persistFromComponent(sp);
        TitleService.forceResync(sp);
    }

    public Component prefix(Player player, String current) {
        boolean resting = isResting(player);
        if (current == null || current.isBlank()) return resting ? Component.empty() : null;
        if (!needsLiteral(current) && !resting) return null;
        boolean trueSpectator = isTrueSpectator(player, resting);
        List<MutableComponent> parts = new ArrayList<>();
        if (trueSpectator) {
            parts.add(Component.translatable("starrailexpress.tag.spectator"));
        }
        if (needsLiteral(current)) {
            parts.add(Component.literal(current.replace('&', '§')));
        } else {
            parts.add(Component.translatable(current));
        }

        return ComponentUtils.formatList(parts, Component.literal(" "), c -> c).copy().append(" ");
    }

    private static boolean isResting(Player player) {
        if (!(player instanceof ServerPlayer sp)) {
            return false;
        }
        // 审核 B-01：经本模组的单一桥接调用核心公开层，不再越层 import 实现层服务。
        // 注意这是名牌渲染路径（非门禁）：桥接在核心缺失时的 fail-closed 会返回 true，
        // 此时直接退化为「不按休息处理」，避免整屏名牌在核心缺失时被误渲染。
        if (!RestAreaStateBridge.isAvailable()) {
            return false;
        }
        return RestAreaStateBridge.isResting(sp);
    }

    private static boolean isTrueSpectator(Player player, boolean resting) {
        if (player == null || resting) {
            return false;
        }
        if (player instanceof ServerPlayer sp) {
            try {
                return sp.gameMode.getGameModeForPlayer() == GameType.SPECTATOR;
            } catch (Throwable t) {
                return player.isSpectator();
            }
        }
        return player.isSpectator();
    }

    /**
     * Prefer literal for display strings; keep true translation keys as translatable.
     * Keys look like {@code namespace:path} or pure snake_case tokens without color/brackets.
     */
    private static boolean needsLiteral(String s) {
        if (s.indexOf('§') >= 0 || s.indexOf('&') >= 0 || s.indexOf('[') >= 0 || s.indexOf(' ') >= 0) {
            return true;
        }
        // Chinese / non-ascii display text
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c > 0x7F) {
                return true;
            }
        }
        // path-like keys stay translatable; anything else is treated as display text
        if (s.indexOf(':') >= 0) {
            return ResourceLocation.tryParse(s) == null;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == '_' || c == '.' || c == '-';
            if (!ok) {
                return true;
            }
        }
        return false;
    }
}
