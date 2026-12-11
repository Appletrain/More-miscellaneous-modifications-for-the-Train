package com.habitrain.lottery.client.record;

import com.habitrain.lottery.record.MatchDetailRecorder;
import net.exmo.sre.record.MatchRecord;
import net.exmo.sre.record.client.MatchRecordsScreen;
import net.exmo.sre.record.client.MatchRecordsScreen.LedgerMetricChip;
import net.exmo.sre.record.client.MatchRecordsScreen.LedgerSummaryRow;
import net.exmo.sre.record.client.RecordClientUtil;
import net.exmo.sre.record.client.VoyageLedgerArt;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Client-side presentation helper for {@link MatchRecordsScreen}, rendering the embedded
 * chamfered brass mode toggle capsule ({@code 详述模式 [D]} / {@code 精简模式 [D]}) inside the
 * verdict plaque and losslessly parsing {@code ECON_SUMMARY} events into structured KPI strips
 * and per-player economy/task settlement rows.
 */
public final class MatchRecordsDetailView {

    private static final String PLAYER_SUMMARY_KEY = "habitrain_lottery.records.player_summary";
    private static final int CAPSULE_H = 18;
    private static final int CAPSULE_H_COMPACT = 16;

    public record EconomyExtensionData(
            List<LedgerMetricChip> aggregateKpis,
            List<LedgerSummaryRow> playerRows
    ) {
    }

    private MatchRecordsDetailView() {
    }

    public static boolean isToggleHotkey(int keyCode) {
        return keyCode == GLFW.GLFW_KEY_D;
    }

    public static int computeReservedRightWidth(Font font, boolean compact) {
        if (font == null) {
            return 0;
        }
        int textW = Math.max(
                font.width(getCapsuleLabel(false, compact)),
                font.width(getCapsuleLabel(true, compact))
        );
        return textW + 22;
    }

    public static int[] computeCapsuleBounds(
            Font font,
            int verdictX,
            int verdictY,
            int verdictW,
            int verdictH,
            boolean compact
    ) {
        int bw = computeReservedRightWidth(font, compact);
        int bh = compact ? CAPSULE_H_COMPACT : CAPSULE_H;
        int bx = verdictX + verdictW - 7 - bw;
        int by = verdictY + (verdictH - bh) / 2;
        return new int[] { bx, by, bw, bh };
    }

    public static boolean isClickOnToggleButton(
            Font font,
            @Nullable String selectedMatchId,
            @Nullable MatchRecord selectedRecord,
            MatchRecordsScreen screen,
            double mouseX,
            double mouseY
    ) {
        if (selectedMatchId == null || selectedRecord == null || font == null || screen == null) {
            return false;
        }
        int[] b = computeCapsuleBounds(
                font,
                screen.getVerdictPlaqueX(),
                screen.getVerdictPlaqueY(),
                screen.getVerdictPlaqueW(),
                screen.getVerdictPlaqueH(),
                screen.isCompactLayout()
        );
        return mouseX >= b[0] && mouseX < b[0] + b[2] && mouseY >= b[1] && mouseY < b[1] + b[3];
    }

    public static void renderToggleButton(
            GuiGraphics g,
            Font font,
            @Nullable String selectedMatchId,
            @Nullable MatchRecord selectedRecord,
            MatchRecordsScreen screen,
            int mouseX,
            int mouseY,
            boolean showAllDetails
    ) {
        if (selectedMatchId == null || selectedRecord == null || font == null || screen == null) {
            return;
        }
        boolean compact = screen.isCompactLayout();
        int[] b = computeCapsuleBounds(
                font,
                screen.getVerdictPlaqueX(),
                screen.getVerdictPlaqueY(),
                screen.getVerdictPlaqueW(),
                screen.getVerdictPlaqueH(),
                compact
        );
        int bx = b[0];
        int by = b[1];
        int bw = b[2];
        int bh = b[3];

        boolean hovered = mouseX >= bx && mouseX < bx + bw && mouseY >= by && mouseY < by + bh;
        String label = getCapsuleLabel(showAllDetails, compact).getString();
        VoyageLedgerArt.drawModeToggleCapsule(g, font, bx, by, bw, bh, label, showAllDetails, hovered);

        if (hovered) {
            Component tooltip = showAllDetails
                    ? Component.translatableWithFallback(
                            "screen.habitrain_lottery.records.detail_tooltip_on",
                            "当前为详述模式（含经济任务摘要与全量流水）· 点击切换精简模式 [快捷键 D]")
                    : Component.translatableWithFallback(
                            "screen.habitrain_lottery.records.detail_tooltip_off",
                            "当前为精简模式 · 点击展开详述模式（自然经济、任务金币、商店购买等）[快捷键 D]");
            g.renderTooltip(font, tooltip, mouseX, mouseY);
        }
    }

    public static void applyExtensionToScreen(
            MatchRecordsScreen screen,
            @Nullable MatchRecord selectedRecord,
            boolean showAllDetails
    ) {
        if (screen == null) {
            return;
        }
        if (!showAllDetails || selectedRecord == null) {
            screen.configureDetailExtension(
                    false,
                    MatchDetailRecorder.ECON_SUMMARY_TYPE,
                    Collections.emptyList(),
                    Collections.emptyList()
            );
            return;
        }
        EconomyExtensionData ext = extractEconomyExtension(selectedRecord);
        screen.configureDetailExtension(
                true,
                MatchDetailRecorder.ECON_SUMMARY_TYPE,
                ext.aggregateKpis(),
                ext.playerRows()
        );
    }

    public static EconomyExtensionData extractEconomyExtension(@Nullable MatchRecord record) {
        if (record == null || record.events == null || record.events.isEmpty()) {
            return new EconomyExtensionData(Collections.emptyList(), Collections.emptyList());
        }
        List<Component> parsedComponents = new ArrayList<>();
        List<String> actorNames = new ArrayList<>();
        for (MatchRecord.MatchEvent ev : record.events) {
            if (ev == null || !MatchDetailRecorder.ECON_SUMMARY_TYPE.equals(ev.type)) {
                continue;
            }
            Component parsed = (ev.textJson != null && !ev.textJson.isBlank())
                    ? RecordClientUtil.parseComponent(ev.textJson)
                    : null;
            parsedComponents.add(parsed);
            actorNames.add(ev.actorName);
        }
        return extractEconomyExtensionFromComponents(parsedComponents, actorNames);
    }

    static EconomyExtensionData extractEconomyExtensionFromComponents(
            List<Component> summaryComponents,
            List<String> actorNames
    ) {
        if (summaryComponents == null || summaryComponents.isEmpty()) {
            return new EconomyExtensionData(Collections.emptyList(), Collections.emptyList());
        }

        int sumNatural = 0;
        int sumTaskCount = 0;
        int sumTaskCoins = 0;
        int sumKillAndSkill = 0;
        int sumShopCount = 0;
        int sumShopSpent = 0;
        boolean hasStructuredNumbers = false;

        List<LedgerSummaryRow> playerRows = new ArrayList<>();

        for (int i = 0; i < summaryComponents.size(); i++) {
            Component parsed = summaryComponents.get(i);
            String actor = (actorNames != null && i < actorNames.size()) ? actorNames.get(i) : null;
            ParsedPlayerEconomy econ = tryParsePlayerSummaryComponent(parsed, actor);
            if (econ != null) {
                hasStructuredNumbers = true;
                sumNatural += econ.naturalCoins;
                sumTaskCount += econ.taskCount;
                sumTaskCoins += econ.taskCoins;
                sumKillAndSkill += (econ.killAndPickupCoins + econ.otherGainCoins);
                sumShopCount += econ.shopBuyCount;
                sumShopSpent += econ.shopSpentCoins;
                playerRows.add(buildPlayerRow(econ, parsed));
            } else if (parsed != null && !parsed.getString().isBlank()) {
                Component actorComp = Component.literal(actor != null ? actor : "?");
                playerRows.add(new LedgerSummaryRow(
                        actorComp, "", "", Collections.emptyList(), parsed, parsed));
            }
        }

        List<LedgerMetricChip> kpis = new ArrayList<>(4);
        if (hasStructuredNumbers) {
            kpis.add(new LedgerMetricChip(
                    Component.translatableWithFallback("screen.habitrain_lottery.records.kpi.natural", "自然经济").getString(),
                    "+" + sumNatural,
                    VoyageLedgerArt.INK_VIGILANTE
            ));
            kpis.add(new LedgerMetricChip(
                    Component.translatableWithFallback("screen.habitrain_lottery.records.kpi.tasks", "任务赏金").getString(),
                    sumTaskCount + "次 · +" + sumTaskCoins,
                    VoyageLedgerArt.INK_NEUTRAL
            ));
            kpis.add(new LedgerMetricChip(
                    Component.translatableWithFallback("screen.habitrain_lottery.records.kpi.combat_skill", "击杀/技能").getString(),
                    "+" + sumKillAndSkill,
                    VoyageLedgerArt.INK_KILLER_NEUTRAL
            ));
            kpis.add(new LedgerMetricChip(
                    Component.translatableWithFallback("screen.habitrain_lottery.records.kpi.shop", "商店消费").getString(),
                    sumShopCount + "次 · -" + sumShopSpent,
                    VoyageLedgerArt.INK_KILLER
            ));
        }

        return new EconomyExtensionData(kpis, playerRows);
    }

    static record ParsedPlayerEconomy(
            Component playerLabel,
            int totalGain,
            int initialCoins,
            int naturalCoins,
            int taskCount,
            int taskCoins,
            int killAndPickupCoins,
            int otherGainCoins,
            int shopBuyCount,
            int shopSpentCoins,
            int otherSpentCoins,
            int finalBalance
    ) {
    }

    static @Nullable ParsedPlayerEconomy tryParsePlayerSummaryComponent(
            @Nullable Component parsed,
            @Nullable String fallbackActor
    ) {
        if (parsed == null) {
            return null;
        }
        if (parsed.getContents() instanceof TranslatableContents tc
                && PLAYER_SUMMARY_KEY.equals(tc.getKey())
                && tc.getArgs().length >= 12) {
            Object[] args = tc.getArgs();
            Component playerComp = (args[0] instanceof Component c)
                    ? c
                    : Component.literal(fallbackActor != null && !fallbackActor.isBlank() ? fallbackActor : String.valueOf(args[0]));
            Integer totalGain = parseArgInt(args[1]);
            Integer initial = parseArgInt(args[2]);
            Integer natural = parseArgInt(args[3]);
            Integer taskCount = parseArgInt(args[4]);
            Integer taskCoins = parseArgInt(args[5]);
            Integer killPickup = parseArgInt(args[6]);
            Integer otherGain = parseArgInt(args[7]);
            Integer shopCount = parseArgInt(args[8]);
            Integer shopSpent = parseArgInt(args[9]);
            Integer otherSpent = parseArgInt(args[10]);
            Integer finalBal = parseArgInt(args[11]);
            if (totalGain != null && initial != null && natural != null && taskCount != null
                    && taskCoins != null && killPickup != null && otherGain != null
                    && shopCount != null && shopSpent != null && otherSpent != null && finalBal != null) {
                return new ParsedPlayerEconomy(
                        playerComp, totalGain, initial, natural, taskCount, taskCoins,
                        killPickup, otherGain, shopCount, shopSpent, otherSpent, finalBal
                );
            }
        }
        return null;
    }

    private static @Nullable Integer parseArgInt(@Nullable Object arg) {
        if (arg == null) {
            return null;
        }
        if (arg instanceof Number n) {
            return n.intValue();
        }
        String raw = (arg instanceof Component c) ? c.getString() : arg.toString();
        if (raw == null) {
            return null;
        }
        String cleaned = raw.replaceAll("[^0-9-]", "");
        if (cleaned.isEmpty() || "-".equals(cleaned)) {
            return null;
        }
        try {
            return Integer.parseInt(cleaned);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static LedgerSummaryRow buildPlayerRow(ParsedPlayerEconomy e, @Nullable Component fullTooltip) {
        List<LedgerMetricChip> chips = new ArrayList<>(6);
        if (e.initialCoins > 0) {
            chips.add(new LedgerMetricChip(
                    Component.translatableWithFallback("screen.habitrain_lottery.records.chip.init", "初始").getString(),
                    "+" + e.initialCoins,
                    VoyageLedgerArt.TEXT_SILVER_BLUE
            ));
        }
        if (e.naturalCoins > 0) {
            chips.add(new LedgerMetricChip(
                    Component.translatableWithFallback("screen.habitrain_lottery.records.chip.natural", "自然").getString(),
                    "+" + e.naturalCoins,
                    VoyageLedgerArt.INK_VIGILANTE
            ));
        }
        if (e.taskCount > 0 || e.taskCoins > 0) {
            chips.add(new LedgerMetricChip(
                    Component.translatableWithFallback("screen.habitrain_lottery.records.chip.task", "任务").getString()
                            + "\u00D7" + e.taskCount,
                    "+" + e.taskCoins,
                    VoyageLedgerArt.INK_NEUTRAL
            ));
        }
        if (e.killAndPickupCoins > 0) {
            chips.add(new LedgerMetricChip(
                    Component.translatableWithFallback("screen.habitrain_lottery.records.chip.kill", "击杀/拾").getString(),
                    "+" + e.killAndPickupCoins,
                    VoyageLedgerArt.INK_KILLER
            ));
        }
        if (e.otherGainCoins > 0) {
            chips.add(new LedgerMetricChip(
                    Component.translatableWithFallback("screen.habitrain_lottery.records.chip.skill", "技能/词").getString(),
                    "+" + e.otherGainCoins,
                    VoyageLedgerArt.INK_KILLER_NEUTRAL
            ));
        }
        if (e.shopBuyCount > 0 || e.shopSpentCoins > 0) {
            chips.add(new LedgerMetricChip(
                    Component.translatableWithFallback("screen.habitrain_lottery.records.chip.shop", "商店").getString()
                            + "\u00D7" + e.shopBuyCount,
                    "-" + e.shopSpentCoins,
                    0xFFE58B94
            ));
        }
        if (e.otherSpentCoins > 0) {
            chips.add(new LedgerMetricChip(
                    Component.translatableWithFallback("screen.habitrain_lottery.records.chip.spend", "消耗").getString(),
                    "-" + e.otherSpentCoins,
                    VoyageLedgerArt.TEXT_MUTED_BLUE
            ));
        }
        if (chips.isEmpty()) {
            chips.add(new LedgerMetricChip(
                    Component.translatableWithFallback("screen.habitrain_lottery.records.chip.idle", "流水").getString(),
                    "0",
                    VoyageLedgerArt.TEXT_MUTED_BLUE
            ));
        }

        String totalGainStr = Component.translatableWithFallback(
                "screen.habitrain_lottery.records.row.total_gain", "总得 +%s", e.totalGain).getString();
        String finalBalStr = Component.translatableWithFallback(
                "screen.habitrain_lottery.records.row.final_bal", "结余 %s", e.finalBalance).getString();

        return new LedgerSummaryRow(e.playerLabel, totalGainStr, finalBalStr, chips, fullTooltip, null);
    }

    private static Component getCapsuleLabel(boolean showAllDetails, boolean compact) {
        if (compact) {
            return showAllDetails
                    ? Component.translatableWithFallback("screen.habitrain_lottery.records.mode_detail_short", "详述 [D]")
                    : Component.translatableWithFallback("screen.habitrain_lottery.records.mode_compact_short", "精简 [D]");
        }
        return showAllDetails
                ? Component.translatableWithFallback("screen.habitrain_lottery.records.mode_detail", "详述模式 [D]")
                : Component.translatableWithFallback("screen.habitrain_lottery.records.mode_compact", "精简模式 [D]");
    }
}

