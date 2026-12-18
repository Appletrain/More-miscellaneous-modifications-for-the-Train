package com.habitrain.lottery.client.record;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.record.MatchDetailRecorder;
import com.mojang.blaze3d.platform.Window;
import io.wifi.starrailexpress.client.gui.TrainHudChrome;
import net.exmo.sre.record.MatchRecord;
import net.exmo.sre.record.client.ClientMatchRecordCache;
import net.exmo.sre.record.client.MatchRecordsScreen;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Opt-in real-client screenshot verification harness for {@link MatchRecordsScreen}.
 * Completely inert unless {@code -Dhabitrain.matchRecordsScreenshotDir=<dir>} is explicitly set.
 */
@Environment(EnvType.CLIENT)
public final class MatchRecordsScreenshotSelfTest {

    private static final String PROP = "habitrain.matchRecordsScreenshotDir";

    private enum Stage {
        WAIT_BOOT,
        EMPTY_STATE,
        COMPACT_MODE,
        DETAILED_MODE,
        DETAILED_TIMELINE_SCROLLED,
        UNAVAILABLE_FALLBACK,
        COMPACT_480X270,
        NEARBY_TABLE_BAR_DOCKED,
        NEARBY_TABLE_BAR_COLLAPSED,
        HD_720P_SCALE2,
        DONE
    }

    private static boolean initialized;
    private static Path outDir;
    private static Stage stage = Stage.WAIT_BOOT;
    private static int bootTicks;
    private static int stageFrames;

    private MatchRecordsScreenshotSelfTest() {
    }

    public static void initIfRequested() {
        String raw = System.getProperty(PROP);
        if (raw == null || raw.isBlank() || initialized) {
            return;
        }
        initialized = true;
        outDir = Path.of(raw).toAbsolutePath().normalize();
        HabiLotteryMod.LOGGER.info("[MatchRecordsScreenshotSelfTest] Enabled; saving screenshots to {}", outDir);

        ScreenEvents.AFTER_INIT.register((client, scr, scaledW, scaledH) -> {
            if (stage != Stage.DONE && scr instanceof MatchRecordsScreen ledger) {
                ScreenEvents.beforeRender(scr).register((renderedScr, g, mx, my, dt) ->
                        renderSimulatedLobbyWorldAndHud(client, g, renderedScr.width, renderedScr.height));
                ScreenEvents.afterRender(scr).register((renderedScr, g, mx, my, dt) ->
                        onAfterLedgerRender(client, ledger));
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(MatchRecordsScreenshotSelfTest::onEndTick);
    }

    private static void applyViewport(Minecraft mc, int winW, int winH, int guiScale) {
        try {
            Window win = mc.getWindow();
            if (win != null) {
                if (win.getWidth() != winW || win.getHeight() != winH) {
                    GLFW.glfwSetWindowSize(win.getWindow(), winW, winH);
                }
                GLFW.glfwSetCursorPos(win.getWindow(), 8.0, 8.0);
            }
            if (mc.options.guiScale().get() != guiScale) {
                mc.options.guiScale().set(guiScale);
            }
            mc.resizeDisplay();
        } catch (Throwable ignored) {
        }
    }

    /**
     * Renders a bright simulated station horizon, chat feed, bottom-right lobby hints,
     * top {@code LobbyPlayersRenderer} lines (y = 10 & y = 25), and bottom {@code TrainHudChrome}
     * 182x22 procedural brass hotbar underneath {@link MatchRecordsScreen} to verify zero HUD
     * overlap, zero hotbar collision, zero blur, and zero background bleed-through.
     */
    private static void renderSimulatedLobbyWorldAndHud(Minecraft mc, GuiGraphics g, int w, int h) {
        Font font = mc.font;
        // Simulated night-station sky + horizon line + warm platform lamps
        g.fillGradient(0, 0, w, h / 2, 0xFF1A2742, 0xFF2D3F63);
        g.fillGradient(0, h / 2, w, h, 0xFF232938, 0xFF121620);
        g.fill(0, h / 2 - 1, w, h / 2 + 2, 0xAA9E824C);

        // Simulated chat lines & bottom-right watermark text right behind the main shell area
        g.drawString(font, "[候车大厅] 星夜快车即将进站，请各位乘员核对乘车凭证。", 8, h - 88, 0xCCFFFFFF, true);
        g.drawString(font, "[系统] 上一班次行车日志已归档至乘务档案室。", 8, h - 76, 0xCCA8B8D0, true);
        String wm = "Lobby Hint: Press M to Vote · Press U for Role Archive";
        g.drawString(font, wm, w - font.width(wm) - 10, h - 56, 0xAAFFFFFF, true);

        // Exact top LobbyPlayersRenderer HUD coordinates (y = 10 and y = 25)
        String top1 = "当前准备人数: 10 / 12";
        String top2 = "您已报名参加下一班次对局";
        g.drawString(font, top1, (w - font.width(top1)) / 2, 10, 0xFFFFFFFF, false);
        g.drawString(font, top2, (w - font.width(top2)) / 2, 25, 0xFF00BC16, false);

        // Exact bottom simulated 124x4 brass stamina bar (y = h - 27) & 182x22 TrainHudChrome hotbar (y = h - 22)
        int sbX = w / 2 - 62;
        int sbY = h - 27;
        g.fill(sbX, sbY, sbX + 124, sbY + 4, 0xD80A1020);
        g.fill(sbX + 1, sbY + 1, sbX + 102, sbY + 3, 0xFFD0A658);
        int hbX = w / 2 - 91;
        int hbY = h - 22;
        TrainHudChrome.renderTrainHotbar(g, font, hbX, hbY, 182, 22, null);
        TrainHudChrome.renderTrainHotbarSelection(g, hbX - 1, hbY - 1, 24, 23);
        g.renderFakeItem(new ItemStack(Items.PAPER), hbX + 3, hbY + 3);
        g.renderFakeItem(new ItemStack(Items.COMPASS), hbX + 23, hbY + 3);
    }

    private static void onEndTick(Minecraft mc) {
        if (stage != Stage.WAIT_BOOT) {
            return;
        }
        try {
            if (mc.getOverlay() != null || mc.screen == null) {
                return;
            }
            if (bootTicks == 0) {
                applyViewport(mc, 1920, 1080, 3); // 1920x1080 @ GUI Scale 3 => 640x360
            }
            if (mc.getOverlay() != null) {
                return;
            }
            bootTicks++;
            if (bootTicks < 35) {
                return;
            }
            applyViewport(mc, 1920, 1080, 3);

            // Stage 1: Empty State (total == 0)
            MatchReplayTableBridge.setTestOverrideState(null);
            stageFrames = 0;
            stage = Stage.EMPTY_STATE;
            MatchRecordsScreen emptyScreen = MatchRecordsScreen.open(null);
            mc.setScreen(emptyScreen);
            ClientMatchRecordCache.resetWindows();
            ClientMatchRecordCache.applyWindow(0, 0, List.of());
            ClientMatchRecordCache.markPageRequested(0);
            emptyScreen.onWindowUpdated();
        } catch (Throwable t) {
            HabiLotteryMod.LOGGER.error("[MatchRecordsScreenshotSelfTest] Boot error", t);
            finishAndStop(mc);
        }
    }

    private static void onAfterLedgerRender(Minecraft mc, MatchRecordsScreen screen) {
        if (stage == Stage.WAIT_BOOT || stage == Stage.DONE) {
            return;
        }
        stageFrames++;
        if (stageFrames < 24) {
            return;
        }
        try {
            Files.createDirectories(outDir);
            switch (stage) {
                case EMPTY_STATE -> {
                    saveShot(mc, "01_empty_state_640x360.png");
                    stageFrames = 0;
                    stage = Stage.COMPACT_MODE;
                    MatchRecordsScreen next = MatchRecordsScreen.open(null);
                    mc.setScreen(next);
                    populateSampleLedgerData();
                    next.onWindowUpdated();
                }
                case COMPACT_MODE -> {
                    saveShot(mc, "02_compact_mode_640x360.png");
                    // Press 'D' to expand into Detailed Mode!
                    screen.keyPressed(GLFW.GLFW_KEY_D, 0, 0);
                    stageFrames = 0;
                    stage = Stage.DETAILED_MODE;
                }
                case DETAILED_MODE -> {
                    saveShot(mc, "03_detailed_mode_640x360.png");
                    // Scroll down right dossier to inspect Economy Player Chips + Chronological Event Rail
                    screen.mouseScrolled(screen.width * 0.72, screen.height * 0.55, 0.0, -7.0);
                    stageFrames = 0;
                    stage = Stage.DETAILED_TIMELINE_SCROLLED;
                }
                case DETAILED_TIMELINE_SCROLLED -> {
                    saveShot(mc, "03b_detailed_timeline_scrolled_640x360.png");
                    // Select match index 2 (which is not in cache) and simulate habitrain$recordUnavailable
                    screen.keyPressed(GLFW.GLFW_KEY_DOWN, 0, 0);
                    screen.keyPressed(GLFW.GLFW_KEY_DOWN, 0, 0);
                    if (screen instanceof MatchRecordClient.Status status) {
                        status.habitrain$recordUnavailable("match-missing-003");
                    }
                    stageFrames = 0;
                    stage = Stage.UNAVAILABLE_FALLBACK;
                }
                case UNAVAILABLE_FALLBACK -> {
                    saveShot(mc, "04_unavailable_fallback_640x360.png");
                    // Stage 5: 1920x1080 @ GUI Scale 4 => 480x270 Compact Viewport (1-column crew manifest)
                    applyViewport(mc, 1920, 1080, 4);
                    MatchReplayTableBridge.setTestOverrideState(null);
                    stageFrames = 0;
                    stage = Stage.COMPACT_480X270;
                    MatchRecordsScreen next = MatchRecordsScreen.open(null);
                    mc.setScreen(next);
                    populateSampleLedgerData();
                    next.onWindowUpdated();
                }
                case COMPACT_480X270 -> {
                    saveShot(mc, "05_compact_viewport_480x270.png");
                    // Stage 6: 640x360 with docked collapsible Nearby Replay Table Live-Sync Strip
                    applyViewport(mc, 1920, 1080, 3);
                    MatchReplayTableBridge.setTestOverrideState(new MatchReplayTableBridge.NearbyTableState(
                            "match-showcase-001", "东方快车·午夜餐车", 1480.0, 3600,
                            1.0f, false, false, false, "", "", false, true, 4.2
                    ));
                    stageFrames = 0;
                    stage = Stage.NEARBY_TABLE_BAR_DOCKED;
                    MatchRecordsScreen next = MatchRecordsScreen.open(null);
                    mc.setScreen(next);
                    populateSampleLedgerData();
                    next.onWindowUpdated();
                }
                case NEARBY_TABLE_BAR_DOCKED -> {
                    saveShot(mc, "06_nearby_table_docked_640x360.png");
                    // Click the rightmost collapse button '▴' inside the docked nearby table bar
                    double foldX = screen.getTopBannerSlotX() + screen.getTopBannerSlotW() - 12.0;
                    double foldY = screen.getTopBannerSlotY() + 8.0;
                    screen.mouseClicked(foldX, foldY, 0);
                    stageFrames = 0;
                    stage = Stage.NEARBY_TABLE_BAR_COLLAPSED;
                }
                case NEARBY_TABLE_BAR_COLLAPSED -> {
                    saveShot(mc, "06b_nearby_table_collapsed_640x360.png");
                    // Stage 7: 1280x720 @ GUI Scale 2 => 640x360
                    MatchReplayTableBridge.setTestOverrideState(null);
                    applyViewport(mc, 1280, 720, 2);
                    stageFrames = 0;
                    stage = Stage.HD_720P_SCALE2;
                    MatchRecordsScreen next = MatchRecordsScreen.open(null);
                    mc.setScreen(next);
                    populateSampleLedgerData();
                    next.onWindowUpdated();
                }
                case HD_720P_SCALE2 -> {
                    saveShot(mc, "07_hd_720p_scale2_640x360.png");
                    finishAndStop(mc);
                }
                default -> {
                }
            }
        } catch (Throwable t) {
            HabiLotteryMod.LOGGER.error("[MatchRecordsScreenshotSelfTest] Capture failure", t);
            finishAndStop(mc);
        }
    }

    private static void populateSampleLedgerData() {
        ClientMatchRecordCache.resetWindows();
        long baseTime = 1796953500000L;

        MatchRecord primary = buildRichMatchRecord("match-showcase-001", baseTime);
        ClientMatchRecordCache.putRecord(primary);

        MatchRecord second = buildRichMatchRecord("match-showcase-002", baseTime - 2_400_000L);
        second.winningTeam = "killer";
        second.winningTitleJson = toJson(Component.literal("杀手阵营获胜 · 暗夜终章").withStyle(ChatFormatting.RED));
        second.playerCount = 10;
        ClientMatchRecordCache.putRecord(second);

        List<MatchRecord.Summary> summaries = new ArrayList<>();
        summaries.add(primary.toSummary());
        summaries.add(second.toSummary());

        MatchRecord.Summary missing = new MatchRecord.Summary();
        missing.matchId = "match-missing-003";
        missing.createdAt = baseTime - 5_100_000L;
        missing.winningTeam = "vigilante";
        missing.winningTitleJson = toJson(Component.literal("义警阵营裁决胜利").withStyle(ChatFormatting.AQUA));
        missing.playerCount = 12;
        summaries.add(missing);

        MatchRecord.Summary neutralWin = new MatchRecord.Summary();
        neutralWin.matchId = "match-showcase-004";
        neutralWin.createdAt = baseTime - 8_700_000L;
        neutralWin.winningTeam = "neutral";
        neutralWin.winningTitleJson = toJson(Component.literal("愚者独立达成谢幕").withStyle(ChatFormatting.YELLOW));
        neutralWin.playerCount = 11;
        summaries.add(neutralWin);

        MatchRecord.Summary noWin = new MatchRecord.Summary();
        noWin.matchId = "match-showcase-005";
        noWin.createdAt = baseTime - 12_300_000L;
        noWin.winningTeam = null;
        noWin.winningTitleJson = null;
        noWin.playerCount = 8;
        summaries.add(noWin);

        MatchRecord.Summary accomWin = new MatchRecord.Summary();
        accomWin.matchId = "match-showcase-006";
        accomWin.createdAt = baseTime - 16_900_000L;
        accomWin.winningTeam = "neutral_for_killer";
        accomWin.winningTitleJson = toJson(Component.literal("同谋协力夺取列车").withStyle(ChatFormatting.LIGHT_PURPLE));
        accomWin.playerCount = 14;
        summaries.add(accomWin);

        // Total 18 so Page 0 (16 items) shows loaded cards + skeleton cards and activates fine 3px brass scrollbar
        ClientMatchRecordCache.applyWindow(0, 18, summaries);
        ClientMatchRecordCache.markPageRequested(0);
        ClientMatchRecordCache.markPageRequested(1);
    }

    private static MatchRecord buildRichMatchRecord(String matchId, long createdAt) {
        MatchRecord r = new MatchRecord();
        r.matchId = matchId;
        r.createdAt = createdAt;
        r.winningTeam = "innocent";
        r.winningTitleJson = toJson(Component.literal("乘客与义警阵营联合获胜").withStyle(ChatFormatting.GREEN));
        r.playerCount = 10;

        r.players.add(player("Mike", "starrailexpress:civilian", null, 1, true));
        r.players.add(player("Sakura", "noellesroles:accountant", null, 1, true));
        r.players.add(player("LinXia", "noellesroles:doctor", "starrailexpress:civilian", 1, false));
        r.players.add(player("Aoi", "starrailexpress:vigilante", "starrailexpress:civilian", 5, true));
        r.players.add(player("Kuro", "noellesroles:detective", null, 5, false));
        r.players.add(player("Vesper", "noellesroles:jester", null, 2, false));
        r.players.add(player("Nox", "noellesroles:conspirator", null, 3, false));
        r.players.add(player("Crimson", "starrailexpress:killer", null, 4, false));
        r.players.add(player("Phantom", "noellesroles:morphling", "starrailexpress:killer", 4, false));
        r.players.add(player("Echo", "starrailexpress:civilian", null, 1, true));

        // Economy summary events (hidden, parsed into KPI strip + structured player cards in Detail Mode [D])
        r.events.add(econSummary("Mike", "Mike (平民)", 420, 100, 120, 4, 200, 0, 0, 1, 150, 0, 270));
        r.events.add(econSummary("Aoi", "Aoi (义警)", 560, 100, 110, 3, 150, 150, 50, 2, 320, 0, 240));
        r.events.add(econSummary("Crimson", "Crimson (杀手)", 610, 150, 160, 0, 0, 220, 80, 3, 520, 40, 50));

        // Chronological events (mix of public key events + hidden store/task events)
        r.events.add(event("GAME_START", 0L, null, false,
                Component.literal("星夜快车已驶离站台，本班次共 10 名乘员登车").withStyle(ChatFormatting.AQUA)));
        r.events.add(event("TASK_COMPLETE", 34_000L, "Mike", true,
                Component.literal("Mike 完成了「读书」任务，获得 +50 金币").withStyle(ChatFormatting.YELLOW)));
        r.events.add(event("STORE_BUY", 58_000L, "Crimson", true,
                Component.literal("Crimson 在午夜补给匣购买了 匕首 ×1，花费 -180 金币").withStyle(ChatFormatting.YELLOW)));
        r.events.add(event("PLAYER_KILL", 83_000L, "Crimson", false,
                Component.literal("Crimson 使用 匕首 淘汰了 Kuro（侦探）").withStyle(ChatFormatting.RED)));
        r.events.add(event("CHANGE_ROLE", 96_000L, "Aoi", false,
                Component.literal("Aoi 拾取左轮手枪继承职责：平民 → 义警").withStyle(ChatFormatting.AQUA)));
        r.events.add(event("BLACKOUT_START", 128_000L, null, false,
                Component.literal("全车厢供电中断，应急灯进入 15 秒低照度状态").withStyle(ChatFormatting.GRAY)));
        r.events.add(event("PLAYER_POISONED", 149_000L, "Phantom", false,
                Component.literal("Phantom 使用 毒药瓶 暗算了 LinXia（医生）").withStyle(ChatFormatting.RED)));
        r.events.add(event("STORE_BUY", 165_000L, "Aoi", true,
                Component.literal("Aoi 在午夜补给匣购买了 防护怀表 ×1，花费 -200 金币").withStyle(ChatFormatting.YELLOW)));
        r.events.add(event("PLAYER_KILL", 194_000L, "Aoi", false,
                Component.literal("Aoi 使用 左轮手枪 精准制伏了 Crimson（杀手）").withStyle(ChatFormatting.GREEN)));
        r.events.add(event("GAME_END", 225_000L, null, false,
                Component.literal("航程终局裁决：乘客与义警阵营守护列车抵达终点站").withStyle(ChatFormatting.GOLD)));

        return r;
    }

    private static MatchRecord.MatchPlayer player(
            String name, String roleId, String oldRoleId, int faction, boolean alive) {
        MatchRecord.MatchPlayer p = new MatchRecord.MatchPlayer();
        p.uuid = java.util.UUID.nameUUIDFromBytes(name.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        p.name = name;
        p.roleId = roleId;
        p.oldRoleId = oldRoleId;
        p.faction = faction;
        p.alive = alive;
        return p;
    }

    private static MatchRecord.MatchEvent event(
            String type, long relMs, String actor, boolean hidden, Component text) {
        MatchRecord.MatchEvent e = new MatchRecord.MatchEvent();
        e.type = type;
        e.relativeTimestamp = relMs;
        e.actorName = actor;
        e.hidden = hidden;
        e.textJson = toJson(text);
        return e;
    }

    private static MatchRecord.MatchEvent econSummary(
            String actor, String label, int totalGain, int init, int nat,
            int taskCnt, int taskCoin, int killCoin, int skillCoin,
            int shopCnt, int shopSpent, int otherSpent, int finalBal) {
        Component summaryComp = Component.translatableWithFallback(
                "habitrain_lottery.records.player_summary",
                "%1$s：总获得 +%2$s 金币（初始 +%3$s · 自然 +%4$s · 任务×%5$s +%6$s · 击杀/拾取 +%7$s · 技能/其他 +%8$s）· 商店消费×%9$s -%10$s · 其他消耗 -%11$s · 结余 %12$s",
                Component.literal(label),
                Component.literal(String.valueOf(totalGain)),
                Component.literal(String.valueOf(init)),
                Component.literal(String.valueOf(nat)),
                Component.literal(String.valueOf(taskCnt)),
                Component.literal(String.valueOf(taskCoin)),
                Component.literal(String.valueOf(killCoin)),
                Component.literal(String.valueOf(skillCoin)),
                Component.literal(String.valueOf(shopCnt)),
                Component.literal(String.valueOf(shopSpent)),
                Component.literal(String.valueOf(otherSpent)),
                Component.literal(String.valueOf(finalBal))
        );
        return event(MatchDetailRecorder.ECON_SUMMARY_TYPE, 0L, actor, true, summaryComp);
    }

    private static String toJson(Component component) {
        return Component.Serializer.toJson(component, RegistryAccess.EMPTY);
    }

    private static void saveShot(Minecraft mc, String fileName) throws Exception {
        Path target = outDir.resolve(fileName);
        try (var img = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            img.writeToFile(target);
        }
        HabiLotteryMod.LOGGER.info("[MatchRecordsScreenshotSelfTest] Saved {} (scaled={}x{})",
                target, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
    }

    private static void finishAndStop(Minecraft mc) {
        MatchReplayTableBridge.setTestOverrideState(null);
        ClientMatchRecordCache.resetWindows();
        stage = Stage.DONE;
        mc.stop();
    }
}
