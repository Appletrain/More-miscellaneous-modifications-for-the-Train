package com.habitrain.lottery.client.gui;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WardrobeLayoutTest {
    @Test void controlsAndCardsStayInsideViewportAcrossGuiScales() {
        for (int width : new int[]{320, 427, 480, 640, 854, 1280, 1920}) {
            for (int height : new int[]{240, 270, 360, 480, 720, 1080}) {
                var l = WardrobeLayout.of(width, height);
                assertTrue(l.x() >= 8 && l.y() >= 8, () -> "Margins collapsed at " + width + "x" + height);
                assertTrue(l.right() <= width - 8 && l.bottom() <= height - 8);
                assertTrue(l.cardWidth() >= 80 && l.cardHeight() >= 70,
                        () -> "Card too small: " + l.cardWidth() + "x" + l.cardHeight() + " at " + width + "x" + height);
                assertTrue(l.detailWidth() >= 112 && l.contentHeight() >= 94);
                assertTrue(l.tabsY() >= l.y() + l.headerHeight() + 2);
                assertTrue(l.toolbarY() >= l.tabsY() + l.tabHeight() + 2);
                assertTrue(l.gridY() >= l.toolbarY() + l.toolbarHeight() + 3);
                assertTrue(l.gridX() + l.columns() * (l.cardWidth() + 6) - 6 <= l.detailX() - 10);
                assertTrue(l.gridY() + l.rows() * (l.cardHeight() + 6) - 6 <= l.footerY() - 6);
                assertTrue(l.footerY() + l.footerHeight() == l.bottom());
                assertTrue(l.detailX() + l.detailWidth() <= l.right() - l.padX());
            }
        }
    }

    @Test void standardHudSafeMarginsAndMinimumPaginationHold() {
        var scale3 = WardrobeLayout.of(640, 360);
        assertTrue(scale3.y() >= 20 && 360 - scale3.bottom() >= 20, "640x360 should keep HUD & hotbar clear");
        assertTrue(scale3.columns() >= 4 && scale3.rows() >= 2);

        var scale4 = WardrobeLayout.of(480, 270);
        assertTrue(scale4.columns() >= 3 && scale4.rows() >= 2);

        var min = WardrobeLayout.of(320, 240);
        assertEquals(1, min.pageSize());
    }
}

