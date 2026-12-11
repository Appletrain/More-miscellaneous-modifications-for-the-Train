package com.habitrain.lottery.client.record;

import io.wifi.starrailexpress.client.gui.SleeperModalChrome;
import net.exmo.sre.record.client.MatchRecordsScreen;
import net.exmo.sre.record.client.VoyageLedgerArt;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Collapsible Star-Night Express live-sync strip seamlessly docked directly beneath
 * {@link MatchRecordsScreen}'s top nameplate header whenever the player stands within 16 blocks
 * of an active lobby 3D replay table.
 *
 * <p>Automatically pushes down the left and right ledger columns instead of floating above the
 * shell and colliding with lobby HUD text.</p>
 */
public final class MatchRecordsNearbyTableBar {
    private static final int EXPANDED_HEIGHT = 24;
    private static final int COLLAPSED_HEIGHT = 15;
    private static final int RAIL_H = 3;
    private static final int BTN_H = 13;
    private static final int BTN_GAP = 3;

    private boolean collapsed = false;
    private boolean scrubbing = false;
    private long lastSeekSendMs;
    private double previewScrubFraction = -1.0;

    private record PillButton(
            String id,
            int x,
            int y,
            int w,
            int h,
            String label,
            Component tooltip,
            VoyageLedgerArt.ButtonStyle style
    ) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private record Layout(
            int x,
            int y,
            int w,
            int h,
            int railX,
            int railY,
            int railW,
            List<PillButton> buttons,
            int infoMaxX,
            boolean collapsed
    ) {
    }

    public int desiredSlotHeight() {
        MatchReplayTableBridge.NearbyTableState state = MatchReplayTableBridge.pollNearbyTable();
        if (state == null) {
            scrubbing = false;
            previewScrubFraction = -1.0;
            return 0;
        }
        return collapsed ? COLLAPSED_HEIGHT : EXPANDED_HEIGHT;
    }

    public void render(GuiGraphics g, Font font, MatchRecordsScreen screen, int mouseX, int mouseY) {
        MatchReplayTableBridge.NearbyTableState state = MatchReplayTableBridge.pollNearbyTable();
        if (state == null || screen == null) {
            scrubbing = false;
            previewScrubFraction = -1.0;
            return;
        }
        Layout layout = computeLayout(font, state, screen);
        int bx = layout.x();
        int by = layout.y();
        int bw = layout.w();
        int bh = layout.h();

        // Seamlessly docked chamfered brass live-sync telemetry strip under the main header
        double pulse = SleeperModalChrome.isLowMotion()
                ? 0.88
                : (0.65 + 0.35 * Math.sin(Util.getMillis() / 340.0));
        int dotBase = state.preparing()
                ? VoyageLedgerArt.INK_NEUTRAL
                : (state.paused() || state.finishedHold() ? VoyageLedgerArt.BRASS_HI : VoyageLedgerArt.INK_INNOCENT);
        int dotColor = withAlpha(dotBase, state.paused() ? 0.88 : pulse);

        VoyageLedgerArt.Batch geo = VoyageLedgerArt.Batch.begin(g);
        geo.chamferOctagonV(bx, by, bw, bh, 2.4f, 0xF00F1932, 0xF6080E1E);
        geo.rectH(bx + 2.5f, by + 1.0f, bx + bw * 0.32f, by + bh - 1.0f,
                withAlpha(dotBase, 0.13), 0x00080E1E);
        geo.leftSpine(bx + 0.8f, by + 0.8f, 2.4f, bh - 1.6f, 1.4f,
                withAlpha(dotBase, 0.92), withAlpha(dotBase, 0.62));
        geo.chamferOutline(bx, by, bw, bh, 2.4f, 0.75f, 0x608A6A35, 0x748A6A35, 0x508A6A35);

        // Status indicator gem (static when F6 low motion is active)
        float gemCy = layout.collapsed() ? (by + bh * 0.5f - 0.5f) : (by + 9.0f);
        geo.diamond(bx + 9.2f, gemCy, 3.3f, 3.3f, withAlpha(dotBase, 0.28));
        geo.diamond(bx + 9.2f, gemCy, 2.0f, 2.0f, dotColor);

        // Bottom timeline rail (interactive 3px rail when expanded, subtle 1.5px hairline when collapsed)
        int rx = layout.railX();
        int ry = layout.railY();
        int rw = layout.railW();
        double fraction = (scrubbing && previewScrubFraction >= 0.0) ? previewScrubFraction : state.progress();
        float rh = layout.collapsed() ? 1.5f : RAIL_H;
        geo.rect(rx, ry, rx + rw, ry + rh, 0xCC050914);
        float fillW = (float) (rw * Math.clamp(fraction, 0.0, 1.0));
        if (fillW > 0.5f) {
            geo.rectH(rx, ry, rx + fillW, ry + rh,
                    state.paused() ? VoyageLedgerArt.BRASS_DIM : VoyageLedgerArt.BRASS,
                    state.paused() ? VoyageLedgerArt.BRASS : VoyageLedgerArt.BRASS_HI);
        }
        if (!layout.collapsed()) {
            float knobX = rx + Math.clamp(fillW, 1.0f, Math.max(1.0f, rw - 1.0f));
            geo.rect(knobX - 1.2f, ry - 1.0f, knobX + 1.4f, ry + rh + 1.0f, VoyageLedgerArt.TEXT_CHAMPAGNE);
        }
        geo.end();

        String titleText = buildStatusLine(state, screen.isCompactLayout());
        int textX = bx + 16;
        int availW = Math.max(28, layout.infoMaxX() - textX - 5);
        int textY = layout.collapsed() ? (by + (bh - 9) / 2) : (by + 5);
        g.drawString(font, VoyageLedgerArt.truncate(font, titleText, availW), textX, textY,
                VoyageLedgerArt.TEXT_CHAMPAGNE, false);

        Component hoveredTooltip = null;
        for (PillButton btn : layout.buttons()) {
            boolean hovered = !scrubbing && btn.contains(mouseX, mouseY);
            VoyageLedgerArt.drawChamferedButton(
                    g, font, btn.x(), btn.y(), btn.w(), btn.h(),
                    btn.label(), btn.style(), true, hovered
            );
            if (hovered) {
                hoveredTooltip = btn.tooltip();
            }
        }

        boolean railHovered = !layout.collapsed() && isOnRail(layout, mouseX, mouseY);
        if (hoveredTooltip == null && (scrubbing || railHovered) && state.durationTicks() > 0) {
            double hoverFrac = Math.clamp((mouseX - rx) / (double) Math.max(1, rw), 0.0, 1.0);
            double targetTick = hoverFrac * state.durationTicks();
            hoveredTooltip = Component.translatableWithFallback(
                    "screen.habitrain_lottery.records.nearby_table.seek_tip",
                    "拖动或点击同步定位回放桌进度：%1$s / %2$s",
                    formatClock(targetTick), formatClock(state.durationTicks()));
        } else if (hoveredTooltip == null && mouseX >= bx && mouseX < Math.min(layout.infoMaxX(), bx + 84)
                && mouseY >= by && mouseY < by + (layout.collapsed() ? bh : 15)) {
            hoveredTooltip = Component.translatableWithFallback(
                    "screen.habitrain_lottery.records.nearby_table.banner_tip",
                    "已自动连接 16 格内的大厅回放桌（距离 %1$s 格），可直接在此同步控制或直达导出",
                    String.format(Locale.ROOT, "%.1f", state.distanceBlocks()));
        }

        if (hoveredTooltip != null) {
            g.renderTooltip(font, font.split(hoveredTooltip, 210), mouseX, mouseY);
        }
    }

    public boolean mouseClicked(
            Screen screen,
            @Nullable Minecraft mc,
            Font font,
            MatchRecordsScreen ledgerScreen,
            double mouseX,
            double mouseY,
            int button
    ) {
        MatchReplayTableBridge.NearbyTableState state = MatchReplayTableBridge.pollNearbyTable();
        if (state == null || ledgerScreen == null) {
            return false;
        }
        Layout layout = computeLayout(font, state, ledgerScreen);
        if (mouseX < layout.x() || mouseX >= layout.x() + layout.w()
                || mouseY < layout.y() || mouseY >= layout.y() + layout.h()) {
            return false;
        }

        if (!layout.collapsed() && button == 0 && isOnRail(layout, mouseX, mouseY) && state.durationTicks() > 0) {
            scrubbing = true;
            sendScrub(layout, state, mouseX, true);
            playClick(mc);
            return true;
        }

        for (PillButton btn : layout.buttons()) {
            if (!btn.contains(mouseX, mouseY)) {
                continue;
            }
            if ("fold".equals(btn.id()) && button == 0) {
                collapsed = !collapsed;
                scrubbing = false;
                ledgerScreen.setTopBannerSlotHeight(desiredSlotHeight());
                playClick(mc);
                return true;
            }
            if (button != 0 && !(button == 1 && "follow".equals(btn.id()))) {
                continue;
            }
            boolean handled = handleButton(screen, mc, btn.id(), button);
            if (handled) {
                playClick(mc);
            }
            return handled;
        }

        if (layout.collapsed() && button == 0) {
            collapsed = false;
            ledgerScreen.setTopBannerSlotHeight(desiredSlotHeight());
            playClick(mc);
            return true;
        }
        return true;
    }

    public boolean mouseDragged(
            Font font,
            MatchRecordsScreen ledgerScreen,
            double mouseX,
            double mouseY,
            int button
    ) {
        if (!scrubbing || button != 0 || ledgerScreen == null) {
            return false;
        }
        MatchReplayTableBridge.NearbyTableState state = MatchReplayTableBridge.pollNearbyTable();
        if (state == null || state.durationTicks() <= 0) {
            scrubbing = false;
            previewScrubFraction = -1.0;
            return false;
        }
        Layout layout = computeLayout(font, state, ledgerScreen);
        sendScrub(layout, state, mouseX, false);
        return true;
    }

    public boolean mouseReleased(
            Font font,
            MatchRecordsScreen ledgerScreen,
            double mouseX,
            double mouseY,
            int button
    ) {
        if (!scrubbing) {
            return false;
        }
        MatchReplayTableBridge.NearbyTableState state = MatchReplayTableBridge.pollNearbyTable();
        if (state != null && state.durationTicks() > 0 && ledgerScreen != null) {
            Layout layout = computeLayout(font, state, ledgerScreen);
            sendScrub(layout, state, mouseX, true);
        }
        scrubbing = false;
        previewScrubFraction = -1.0;
        return true;
    }

    private void sendScrub(Layout layout, MatchReplayTableBridge.NearbyTableState state, double mouseX, boolean force) {
        double frac = Math.clamp((mouseX - layout.railX()) / (double) Math.max(1, layout.railW()), 0.0, 1.0);
        previewScrubFraction = frac;
        long now = Util.getMillis();
        if (force || now - lastSeekSendMs >= 80L) {
            lastSeekSendMs = now;
            MatchReplayTableBridge.control("seek", frac * state.durationTicks(), null, false);
        }
    }

    private boolean handleButton(Screen screen, @Nullable Minecraft mc, String id, int mouseButton) {
        return switch (id) {
            case "play_pause" -> MatchReplayTableBridge.control("toggle_pause", 0.0, null, false);
            case "speed" -> MatchReplayTableBridge.control("cycle_speed", 0.0, null, false);
            case "follow" -> {
                if (mouseButton == 1) {
                    yield MatchReplayTableBridge.control("follow", 0.0, "", false);
                }
                yield MatchReplayTableBridge.control("cycle_follow", 1.0, null, false);
            }
            case "end" -> MatchReplayTableBridge.control("end", 0.0, null, false);
            case "preview" -> {
                Screen next = MatchReplayTableBridge.openNearbyTablePreview(screen);
                if (next != null && mc != null) {
                    mc.setScreen(next);
                    yield true;
                }
                yield false;
            }
            case "export" -> {
                Screen next = MatchReplayTableBridge.openNearbyTableExport(screen);
                if (next != null && mc != null) {
                    mc.setScreen(next);
                    yield true;
                }
                yield false;
            }
            default -> false;
        };
    }

    private Layout computeLayout(
            Font font,
            MatchReplayTableBridge.NearbyTableState state,
            MatchRecordsScreen screen
    ) {
        int bx = screen.getTopBannerSlotX();
        int by = screen.getTopBannerSlotY();
        int bw = screen.getTopBannerSlotW();
        int bh = collapsed ? COLLAPSED_HEIGHT : EXPANDED_HEIGHT;

        List<PillButton> buttons = new ArrayList<>();
        int cursorRight = bx + bw - 5;

        if (collapsed) {
            String expandLabel = Component.translatableWithFallback(
                    "screen.habitrain_lottery.records.nearby_table.expand", "展开 ▾").getString();
            int fw = font.width(expandLabel) + 10;
            int fy = by + (bh - 11) / 2;
            buttons.add(new PillButton(
                    "fold",
                    cursorRight - fw,
                    fy,
                    fw,
                    11,
                    expandLabel,
                    Component.translatableWithFallback(
                            "screen.habitrain_lottery.records.nearby_table.expand_tip",
                            "展开实时桌台同步控制带"),
                    VoyageLedgerArt.ButtonStyle.ICON
            ));
            cursorRight -= fw + BTN_GAP;
            return new Layout(bx, by, bw, bh, bx + 6, by + bh - 2, Math.max(20, bw - 12), buttons, cursorRight, true);
        }

        List<PillSpec> specs = new ArrayList<>(7);
        specs.add(new PillSpec("play_pause",
                state.paused() || state.finishedHold() ? "▶" : "⏸",
                Component.translatableWithFallback("screen.habitrain_lottery.records.nearby_table.play_pause_tip",
                        state.paused() ? "继续桌面回放" : "暂停桌面回放"),
                VoyageLedgerArt.ButtonStyle.SECONDARY));
        specs.add(new PillSpec("speed",
                formatSpeed(state.speed()),
                Component.translatableWithFallback("screen.habitrain_lottery.records.nearby_table.speed_tip",
                        "切换回放桌倍速（0.5x / 1x / 2x / 4x）"),
                VoyageLedgerArt.ButtonStyle.SECONDARY));

        String followText = state.hasFollowPlayer()
                ? Component.translatableWithFallback("screen.habitrain_lottery.records.nearby_table.follow_short",
                        "跟随:%s", truncateName(state.followPlayerName(), 6)).getString()
                : Component.translatableWithFallback("screen.habitrain_lottery.records.nearby_table.global_short",
                        "全局").getString();
        specs.add(new PillSpec("follow",
                followText,
                Component.translatableWithFallback("screen.habitrain_lottery.records.nearby_table.follow_tip",
                        "左键切换下一位跟随玩家 · 右键恢复全局沙盘"),
                VoyageLedgerArt.ButtonStyle.SECONDARY));
        specs.add(new PillSpec("preview",
                Component.translatableWithFallback("screen.habitrain_lottery.records.nearby_table.sync_screen", "大屏同步").getString(),
                Component.translatableWithFallback("screen.habitrain_lottery.records.nearby_table.sync_screen_tip",
                        "在背包 3D 回放大屏直接同步预览并精调该桌面会话"),
                VoyageLedgerArt.ButtonStyle.SECONDARY));
        specs.add(new PillSpec("export",
                Component.translatableWithFallback("screen.habitrain_lottery.records.nearby_table.export", "导出视频").getString(),
                Component.translatableWithFallback("screen.habitrain_lottery.records.nearby_table.export_tip",
                        "一键将当前大厅回放桌对局直达视频导出界面"),
                VoyageLedgerArt.ButtonStyle.SECONDARY));
        specs.add(new PillSpec("end",
                Component.translatableWithFallback("screen.habitrain_lottery.records.nearby_table.end", "⏹结束").getString(),
                Component.translatableWithFallback("screen.habitrain_lottery.records.nearby_table.end_tip",
                        "结束附近回放桌本次播放并恢复待机雕塑"),
                VoyageLedgerArt.ButtonStyle.DANGER));
        specs.add(new PillSpec("fold",
                "▴",
                Component.translatableWithFallback("screen.habitrain_lottery.records.nearby_table.collapse_tip",
                        "收起实时桌台同步带为精简状态条"),
                VoyageLedgerArt.ButtonStyle.ICON));

        int btnY = by + 3;
        for (int i = specs.size() - 1; i >= 0; i--) {
            PillSpec spec = specs.get(i);
            int pw = Math.max(16, font.width(spec.label()) + 8);
            int px = cursorRight - pw;
            if (px < bx + 96 && buttons.size() >= 4) {
                break;
            }
            buttons.add(new PillButton(spec.id(), px, btnY, pw, BTN_H, spec.label(), spec.tooltip(), spec.style()));
            cursorRight = px - BTN_GAP;
        }
        int railX = bx + 6;
        int railW = Math.max(20, bw - 12);
        int railY = by + bh - RAIL_H - 2;
        return new Layout(bx, by, bw, bh, railX, railY, railW, buttons, cursorRight, false);
    }

    private record PillSpec(String id, String label, Component tooltip, VoyageLedgerArt.ButtonStyle style) {
    }

    private static boolean isOnRail(Layout layout, double mx, double my) {
        return mx >= layout.railX() - 2 && mx <= layout.railX() + layout.railW() + 2
                && my >= layout.railY() - 3 && my <= layout.y() + layout.h();
    }

    private static String buildStatusLine(MatchReplayTableBridge.NearbyTableState state, boolean compact) {
        String map = state.mapName().isEmpty()
                ? state.roundId().substring(0, Math.min(8, state.roundId().length()))
                : state.mapName();
        String clock = state.durationTicks() > 0
                ? formatClock(state.currentTick()) + "/" + formatClock(state.durationTicks())
                : "--:--";
        String stateTag = state.preparing()
                ? Component.translatableWithFallback("screen.habitrain_lottery.records.nearby_table.preparing", "载入中").getString()
                : state.finishedHold()
                ? Component.translatableWithFallback("screen.habitrain_lottery.records.nearby_table.finished", "终局").getString()
                : state.paused()
                ? Component.translatableWithFallback("screen.habitrain_lottery.records.nearby_table.paused", "暂停").getString()
                : "";
        String prefix = compact
                ? Component.translatableWithFallback(
                        "screen.habitrain_lottery.records.nearby_table.connected_short", "实时桌台同步").getString()
                : Component.translatableWithFallback(
                        "screen.habitrain_lottery.records.nearby_table.connected", "已连接附近大厅回放桌").getString();
        return stateTag.isEmpty()
                ? prefix + " · " + map + " " + clock
                : prefix + " · " + map + " " + clock + " [" + stateTag + "]";
    }

    private static String formatSpeed(float speed) {
        if (Math.abs(speed - Math.round(speed)) < 0.05f) {
            return Math.round(speed) + "x";
        }
        return String.format(Locale.ROOT, "%.1fx", speed);
    }

    private static String formatClock(double ticks) {
        int totalSec = Math.max(0, (int) Math.floor(ticks / 20.0));
        return String.format(Locale.ROOT, "%02d:%02d", totalSec / 60, totalSec % 60);
    }

    private static String truncateName(String name, int maxChars) {
        if (name == null || name.isEmpty()) {
            return "?";
        }
        return name.length() <= maxChars ? name : name.substring(0, Math.max(1, maxChars - 1)) + "…";
    }

    private static int withAlpha(int rgb, double alpha) {
        int a = (int) Math.round(Math.clamp(alpha, 0.0, 1.0) * 255.0);
        return (rgb & 0x00FFFFFF) | (a << 24);
    }

    private static void playClick(@Nullable Minecraft mc) {
        if (mc != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
        }
    }
}

