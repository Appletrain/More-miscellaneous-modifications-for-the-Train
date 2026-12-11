package com.habitrain.lottery.client.record;

import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class MatchRecordsDetailViewTest {

    @Test
    void extractsStructuredEconomyKpisAndPlayerRowsLosslessly() {
        Component p1 = Component.translatableWithFallback(
                "habitrain_lottery.records.player_summary",
                "%1$s: +%2$s",
                Component.literal("Mike (Detective)"),
                Component.literal("420"),
                Component.literal("100"),
                Component.literal("120"),
                Component.literal("4"),
                Component.literal("200"),
                Component.literal("0"),
                Component.literal("0"),
                Component.literal("1"),
                Component.literal("150"),
                Component.literal("0"),
                Component.literal("270")
        );
        Component p2 = Component.translatableWithFallback(
                "habitrain_lottery.records.player_summary",
                "%1$s: +%2$s",
                Component.literal("Crimson (Killer)"),
                Component.literal("500"),
                Component.literal("100"),
                Component.literal("80"),
                Component.literal("0"),
                Component.literal("0"),
                Component.literal("220"),
                Component.literal("100"),
                Component.literal("2"),
                Component.literal("400"),
                Component.literal("30"),
                Component.literal("70")
        );

        MatchRecordsDetailView.EconomyExtensionData ext =
                MatchRecordsDetailView.extractEconomyExtensionFromComponents(
                        List.of(p1, p2), List.of("Mike", "Crimson"));
        assertEquals(4, ext.aggregateKpis().size());
        assertEquals("+200", ext.aggregateKpis().get(0).value());
        assertEquals("4次 · +200", ext.aggregateKpis().get(1).value());
        assertEquals("+320", ext.aggregateKpis().get(2).value());
        assertEquals("3次 · -550", ext.aggregateKpis().get(3).value());

        assertEquals(2, ext.playerRows().size());
        var row1 = ext.playerRows().get(0);
        assertNull(row1.rawFallback());
        assertFalse(row1.chips().isEmpty());
        assertNotNull(row1.fullTooltip());
    }

    @Test
    void preservesLegacyNonTranslatableSummaryViaFallback() {
        Component legacy = Component.literal("LegacyPlayer earned +300 coins");
        MatchRecordsDetailView.EconomyExtensionData ext =
                MatchRecordsDetailView.extractEconomyExtensionFromComponents(
                        List.of(legacy), List.of("LegacyPlayer"));
        assertEquals(0, ext.aggregateKpis().size());
        assertEquals(1, ext.playerRows().size());
        assertNotNull(ext.playerRows().get(0).rawFallback());
    }
}

