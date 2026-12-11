package com.habitrain.lottery.client.gui;

/**
 * GUI-scaled geometry for the First-Class Dressing Trunk &amp; Showcase ({@link SkinWardrobeScreen}).
 *
 * <p>Preserves safe breathing margins around the trunk shell so the 35% dimmed lobby/carriage
 * backdrop remains gently visible and top HUD / bottom hotbar zones stay clear on standard scales
 * ({@code 640×360}, {@code 480×270}), while remaining rock-solid down to {@code 320×240}.</p>
 */
record WardrobeLayout(int x, int y, int width, int height,
                      int padX, int headerHeight,
                      int tabsY, int tabHeight,
                      int toolbarY, int toolbarHeight,
                      int gridX, int gridY, int gridWidth, int contentHeight,
                      int detailX, int detailWidth,
                      int footerY, int footerHeight,
                      int columns, int rows, int cardWidth, int cardHeight) {
    static final int CARD_GAP = 6;
    static final int SECTION_GAP = 10;

    static WardrobeLayout of(int screenWidth, int screenHeight) {
        int marginX = screenWidth >= 720 ? 28 : screenWidth >= 560 ? 22 : screenWidth >= 440 ? 14 : 8;
        int marginY = screenHeight >= 420 ? 28 : screenHeight >= 330 ? 22 : 8;

        int w = Math.min(860, Math.max(304, screenWidth - marginX * 2));
        w = Math.min(w, screenWidth - 16);
        int h = Math.min(520, Math.max(224, screenHeight - marginY * 2));
        h = Math.min(h, screenHeight - 16);

        int x = (screenWidth - w) / 2;
        int y = (screenHeight - h) / 2;
        int padX = w >= 420 ? 12 : 10;

        int headerH = 26;
        int tabH = 18;
        int toolbarH = 18;
        int footerH = 26;

        int tabsY = y + headerH + 4;
        int toolbarY = tabsY + tabH + 4;
        int gridY = toolbarY + toolbarH + 5;
        int footerY = y + h - footerH;

        int inner = w - padX * 2;
        int detail = Math.max(114, Math.min(254, Math.round(inner * 0.365f)));
        int grid = inner - detail - SECTION_GAP;
        int content = Math.max(94, (footerY - 6) - gridY);

        int cols = Math.max(1, (grid + CARD_GAP) / (80 + CARD_GAP));
        int maxFitRows = Math.max(1, (content + CARD_GAP) / (70 + CARD_GAP));
        int preferredRows = Math.max(2, (content + CARD_GAP) / (92 + CARD_GAP));
        int rows = Math.max(1, Math.min(maxFitRows, preferredRows));

        int cardW = (grid - (cols - 1) * CARD_GAP) / cols;
        int cardH = (content - (rows - 1) * CARD_GAP) / rows;

        return new WardrobeLayout(
                x, y, w, h,
                padX, headerH,
                tabsY, tabH,
                toolbarY, toolbarH,
                x + padX, gridY, grid, content,
                x + padX + grid + SECTION_GAP, detail,
                footerY, footerH,
                cols, rows, cardW, cardH
        );
    }

    int pageSize() { return columns * rows; }
    int right() { return x + width; }
    int bottom() { return y + height; }
    int innerWidth() { return width - padX * 2; }
}

