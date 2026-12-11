package com.habitrain.lottery.client.gui;

import com.habitrain.lottery.api.skin.SkinQuality;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;

import java.util.Arrays;

/**
 * Procedural 2D Art-Deco hardware, chamfered brass frames, velvet vitrine plaques, and arched
 * dressing-mirror showcase rendering for {@link SkinWardrobeScreen} ("First-Class Dressing Trunk").
 *
 * <p>100% textureless immediate-mode vector geometry ({@code blocks.png-atlas} impact: 0 pixels),
 * strictly 1.0x integer-pixel typography.</p>
 */
final class WardrobeChrome {
    /** 35% pure-black neutral dim backdrop (alpha = 89/255 ≈ 34.9%), zero Gaussian blur. */
    static final int BACKDROP_DIM_ALPHA = 0x59;

    // ---- Trunk Shell & Compartments ----
    static final int TRUNK_TOP = 0xF4121C32;
    static final int TRUNK_BOTTOM = 0xF8090F1D;
    static final int TRUNK_SHEEN = 0x20273D6B;
    static final int HEADER_TOP = 0xFF070B16;
    static final int HEADER_BOTTOM = 0xFF0B1224;
    static final int FOOTER_TOP = 0xEC070C18;
    static final int FOOTER_BOTTOM = 0xF6050811;
    static final float TRUNK_CHAMFER = 6.0f;

    // ---- Brushed Brass & Antique Bronze Hardware ----
    static final int BRASS_HI = 0xFFF4D894;
    static final int BRASS = 0xFFD0A658;
    static final int BRASS_DIM = 0xFF8A6A35;
    static final int BRASS_INNER = 0x668A6A35;
    static final int BRASS_FAINT = 0x388A6A35;

    // ---- Typography Hierarchy ----
    static final int TEXT_IVORY = 0xFFFFF4DA;
    static final int TEXT_CHAMPAGNE = 0xFFF4EAD2;
    static final int TEXT_SECONDARY = 0xFFAAB9DA;
    static final int TEXT_MUTED = 0xFF8D8677;
    static final int TEXT_SLATE = 0xFF7B869E;
    static final int TEXT_CORAL = 0xFFE58C8C;

    // ---- Vintage Emerald Seal & Status Accents ----
    static final int EMERALD_HI = 0xFF7AE2B3;
    static final int EMERALD = 0xFF39A87B;
    static final int EMERALD_DEEP = 0xFF144F3A;
    static final int EMERALD_BG_TOP = 0xF2123328;
    static final int EMERALD_BG_BOT = 0xF80A1E17;

    // ---- Recessed Search Well ----
    static final int SEARCH_WELL_TOP = 0xC4050811;
    static final int SEARCH_WELL_BOT = 0xB8080E1C;
    static final int SEARCH_BORDER_IDLE = 0x888A6A35;
    static final int SEARCH_BORDER_FOCUS = 0xFFF4D894;
    static final int SEARCH_BORDER_EMPTY = 0xFFD46A6A;

    enum ButtonRole {
        CATEGORY_TAB,
        TOOLBAR_FILTER,
        TOOLBAR_SORT,
        HEADER_HATS,
        HEADER_CLOSE,
        EQUIP_PRIMARY,
        EQUIP_EQUIPPED,
        EQUIP_LOCKED,
        EQUIP_MISSING,
        SOUND_TOGGLE,
        VIEW_BADGE,
        FOOTER_NAV
    }

    private WardrobeChrome() {}

    static boolean isLowMotion() {
        try {
            Minecraft mc = Minecraft.getInstance();
            return mc != null && mc.options != null && mc.options.screenEffectScale().get() <= 0.01;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Draws the 35% neutral black dim backdrop without native fullscreen blur. */
    static void drawBackdrop(GuiGraphics g, int screenW, int screenH, long openedAtMs) {
        float fade = 1.0f;
        if (!isLowMotion() && openedAtMs > 0L) {
            float t = Mth.clamp((Util.getMillis() - openedAtMs) / 115.0f, 0.0f, 1.0f);
            fade = GuiFx.easeOutCubic(t);
        }
        int alpha = Math.round(BACKDROP_DIM_ALPHA * fade);
        if (alpha > 0) {
            g.fill(0, 0, screenW, screenH, alpha << 24);
        }
    }

    /**
     * Draws the First-Class Dressing Trunk shell: 45-degree octagonal chamfer, deep sapphire-midnight
     * gradient, header nameplate crown with Art-Deco rail filigree, integrated footer dock, double
     * brushed-brass bevel, and four-corner brass trunk brackets with micro-rivets.
     */
    static void drawTrunkShell(GuiGraphics g, WardrobeLayout l, float railSpanLeft, float railSpanRight) {
        float x = l.x(), y = l.y(), w = l.width(), h = l.height();
        float c = TRUNK_CHAMFER;

        QuadBatch geo = QuadBatch.begin(g);

        // 1) Multi-layer soft ambient drop shadow around octagonal trunk
        for (int i = 4; i >= 1; i--) {
            float sp = i * 2.0f;
            int sa = Math.round(32.0f * (5 - i) / 4.0f);
            geo.chamferOctagonV(x - sp * 0.45f, y + sp * 0.65f + 1.0f, w + sp * 0.9f, h + sp * 0.6f,
                    c + sp * 0.4f, sa << 24, sa << 24);
        }

        // 2) Main midnight-sapphire leather body (>= 95% opacity)
        geo.chamferOctagonV(x, y, w, h, c, TRUNK_TOP, TRUNK_BOTTOM);

        // 3) Top header nameplate bar (0xFF070B16) fitted to top chamfers
        float headerH = l.headerHeight();
        geo.topCrownOctagonV(x + 1.0f, y + 1.0f, w - 2.0f, headerH - 1.0f, Math.max(1.5f, c - 0.8f),
                HEADER_TOP, HEADER_BOTTOM);
        geo.rectV(x + 2.0f, y + headerH, x + w - 2.0f, y + headerH + 12.0f, TRUNK_SHEEN, 0x00121C32);

        // Header bottom brass rail divider + center diamond clasp
        float hy = y + headerH;
        geo.rect(x + 3.0f, hy - 0.5f, x + w - 3.0f, hy + 0.5f, 0xC4D0A658);
        geo.rect(x + 3.0f, hy + 0.5f, x + w - 3.0f, hy + 1.5f, 0x66000000);
        geo.rect(x + 6.0f, hy + 1.5f, x + w - 6.0f, hy + 2.1f, 0x528A6A35);
        geo.diamond(x + w * 0.5f, hy + 0.5f, 2.6f, 2.6f, BRASS_HI);

        // Art-Deco double rail & sleeper filigree across open header span
        if (railSpanRight - railSpanLeft >= 28.0f) {
            drawHeaderRailOrnament(geo, railSpanLeft, railSpanRight, y + headerH * 0.5f);
        }

        // 4) Integrated bottom footer dock fitted to bottom chamfers + 1px dark-brass top separator
        float fy = l.footerY();
        float fh = l.footerHeight();
        geo.bottomCrownOctagonV(x + 1.0f, fy, w - 2.0f, fh - 1.0f, Math.max(1.5f, c - 0.8f),
                FOOTER_TOP, FOOTER_BOTTOM);
        geo.rect(x + 3.0f, fy - 1.0f, x + w - 3.0f, fy, 0x58000000);
        geo.rect(x + 3.0f, fy, x + w - 3.0f, fy + 1.0f, 0x7A8A6A35);
        geo.diamond(x + w * 0.5f, fy + 0.5f, 2.0f, 2.0f, BRASS);

        // 5) Double-layer brushed-brass octagonal bevel (bright outer gold + warm inner bronze hairline)
        geo.chamferOutline(x, y, w, h, c, 1.15f, BRASS, BRASS_HI, BRASS_DIM);
        geo.chamferOutline(x + 2.5f, y + 2.5f, w - 5.0f, h - 5.0f, Math.max(1.5f, c - 1.5f), 0.7f,
                BRASS_INNER, BRASS_INNER, BRASS_INNER);

        // 6) Four-corner Art-Deco trunk L-brackets & embossed brass micro-rivets
        drawTrunkCornerHardware(geo, x + 5.5f, y + 5.5f, 1.0f, 1.0f);
        drawTrunkCornerHardware(geo, x + w - 5.5f, y + 5.5f, -1.0f, 1.0f);
        drawTrunkCornerHardware(geo, x + 5.5f, y + h - 5.5f, 1.0f, -1.0f);
        drawTrunkCornerHardware(geo, x + w - 5.5f, y + h - 5.5f, -1.0f, -1.0f);

        geo.end();
    }

    private static void drawTrunkCornerHardware(QuadBatch geo, float ox, float oy, float dx, float dy) {
        int bracket = 0x94B58D49;
        geo.line(ox, oy + dy * 3.2f, ox, oy + dy * 11.0f, 0.85f, bracket);
        geo.line(ox + dx * 3.2f, oy, ox + dx * 11.0f, oy, 0.85f, bracket);
        geo.line(ox + dx * 2.2f, oy + dy * 4.8f, ox + dx * 2.2f, oy + dy * 8.4f, 0.65f, BRASS_INNER);
        geo.line(ox + dx * 4.8f, oy + dy * 2.2f, ox + dx * 8.4f, oy + dy * 2.2f, 0.65f, BRASS_INNER);

        // Embossed brass micro-rivet (drop shadow + warm brass dome + specular pinpoint)
        float rx = ox + dx * 2.1f;
        float ry = oy + dy * 2.1f;
        geo.disc(rx, ry + 0.45f, 1.45f, 0x8802040A);
        geo.disc(rx, ry, 1.2f, 0xE0D0A658);
        geo.rect(rx - 0.45f, ry - 0.45f, rx + 0.25f, ry + 0.25f, 0xCCFFF4DA);
    }

    private static void drawHeaderRailOrnament(QuadBatch geo, float x0, float x1, float cy) {
        float span = x1 - x0;
        float cx = (x0 + x1) * 0.5f;
        float half = Math.min(64.0f, span * 0.46f);
        if (half < 12.0f) return;

        int railMain = 0x52D0A658;
        int railFade = 0x00D0A658;
        int tieCol = 0x348A6A35;

        // Left & right double parallel Art-Deco rails fading outward from central emblem
        for (int side = -1; side <= 1; side += 2) {
            float s = cx + side * 6.5f;
            float e = cx + side * half;
            float left = Math.min(s, e);
            float right = Math.max(s, e);
            int cL = side < 0 ? railFade : railMain;
            int cR = side < 0 ? railMain : railFade;
            geo.rectH(left, cy - 1.7f, right, cy - 1.0f, cL, cR);
            geo.rectH(left, cy + 1.0f, right, cy + 1.7f, cL, cR);
            for (float tx = s + side * 2.5f; side < 0 ? tx > e + 3.0f : tx < e - 3.0f; tx += side * 4.5f) {
                geo.rect(tx - 0.45f, cy - 2.5f, tx + 0.45f, cy + 2.5f, tieCol);
            }
        }
        geo.diamondOutline(cx, cy, 3.6f, 3.0f, 0.7f, 0x99D0A658);
        geo.diamond(cx, cy, 1.6f, 1.4f, BRASS_HI);
    }

    /** Draws the header left diamond crest + crisp 1.0x title & subtle Art-Deco subtitle. */
    static float drawHeaderTitle(GuiGraphics g, Font font, WardrobeLayout l, Component title,
                                 Component subtitle, int maxRightX) {
        int crestX = l.x() + l.padX() + 3;
        int cy = l.y() + l.headerHeight() / 2;

        QuadBatch geo = QuadBatch.begin(g);
        geo.diamondOutline(crestX, cy, 4.0f, 4.0f, 0.8f, BRASS);
        geo.diamond(crestX, cy, 1.9f, 1.9f, BRASS_HI);
        geo.end();

        int tx = crestX + 8;
        int ty = l.y() + (l.headerHeight() - 8) / 2;
        String mainTitle = title.getString();
        g.drawString(font, mainTitle, tx, ty, TEXT_CHAMPAGNE, false);
        int cursor = tx + font.width(mainTitle);

        String sub = subtitle.getString();
        if (!sub.isEmpty()) {
            String sep = "  ·  ";
            int needed = font.width(sep) + font.width(sub);
            if (cursor + needed + 10 <= maxRightX) {
                g.drawString(font, sep, cursor, ty, BRASS_DIM, false);
                g.drawString(font, sub, cursor + font.width(sep), ty, TEXT_MUTED, false);
                cursor += needed;
            }
        }
        return cursor;
    }

    /** Draws the header collection progress micro-badge with an inlaid 2px brushed-brass progress bar. */
    static void drawCollectionBadge(GuiGraphics g, Font font, int x, int y, int w, int h,
                                    String label, float ratio, boolean showBar, boolean hovered) {
        int border = hovered ? BRASS : 0x888A6A35;
        QuadBatch geo = QuadBatch.begin(g);
        geo.chamferOctagonV(x, y, w, h, 2.5f, 0xD8050812, 0xE8080F1E);
        geo.rect(x + 2.5f, y + 1.0f, x + w - 2.5f, y + 2.0f, 0x50000000);
        geo.chamferOutline(x, y, w, h, 2.5f, 0.8f, border, border, border);

        // Left jewel diamond
        geo.diamond(x + 6.5f, y + (showBar ? (h - 2) * 0.5f : h * 0.5f), 1.8f, 1.8f, BRASS_HI);

        if (showBar && w >= 24) {
            float barX = x + 4.0f;
            float barW = w - 8.0f;
            float barY = y + h - 3.0f;
            geo.rect(barX, barY, barX + barW, barY + 1.5f, 0xB0020409);
            float fillW = barW * Mth.clamp(ratio, 0.0f, 1.0f);
            if (fillW > 0.5f) {
                geo.rectH(barX, barY, barX + fillW, barY + 1.5f, BRASS, BRASS_HI);
            }
        }
        geo.end();

        int textY = y + ((showBar ? h - 2 : h) - 8) / 2;
        g.drawString(font, label, x + 11, textY, TEXT_CHAMPAGNE, false);
    }

    /**
     * Draws the sunken deep-midnight search well around the borderless {@code EditBox},
     * with a procedural vector magnifying glass icon and clear button.
     */
    static void drawSearchWell(GuiGraphics g, Font font, int x, int y, int w, int h,
                               boolean focused, boolean hasText, boolean noMatch, boolean clearHovered) {
        int border = noMatch ? SEARCH_BORDER_EMPTY : (focused ? SEARCH_BORDER_FOCUS : SEARCH_BORDER_IDLE);
        int bgTop = noMatch ? 0xC41A0B11 : SEARCH_WELL_TOP;
        int bgBot = noMatch ? 0xB812080D : SEARCH_WELL_BOT;

        QuadBatch geo = QuadBatch.begin(g);
        if (focused && !noMatch) {
            geo.chamferOctagonV(x - 1.0f, y - 1.0f, w + 2.0f, h + 2.0f, 3.2f, 0x24F4D894, 0x14D0A658);
        }
        geo.chamferOctagonV(x, y, w, h, 2.5f, bgTop, bgBot);
        geo.rect(x + 2.5f, y + 1.0f, x + w - 2.5f, y + 2.3f, 0x5C000000);
        geo.chamferOutline(x, y, w, h, 2.5f, focused ? 1.05f : 0.85f, border, border, border);

        // Left procedural pixel/vector magnifying glass icon
        float gx = x + 8.5f;
        float gy = y + h * 0.5f - 0.7f;
        int iconCol = noMatch ? SEARCH_BORDER_EMPTY : (focused ? BRASS_HI : BRASS_DIM);
        geo.ring(gx, gy, 2.2f, 3.2f, 12, iconCol);
        geo.line(gx + 2.1f, gy + 2.1f, gx + 4.5f, gy + 4.5f, 1.1f, iconCol);
        geo.end();

        if (hasText) {
            String xGlyph = "\u00D7";
            int cx = x + w - 9 - font.width(xGlyph) / 2;
            int cy = y + (h - 8) / 2;
            g.drawString(font, xGlyph, cx, cy, clearHovered ? BRASS_HI : TEXT_MUTED, false);
        }
    }

    /** Draws the recessed midnight-velvet tray behind the left collection vitrine grid. */
    static void drawVitrineTray(GuiGraphics g, int gx, int gy, int gw, int gh) {
        int x = gx - 3, y = gy - 3, w = gw + 6, h = gh + 6;
        QuadBatch geo = QuadBatch.begin(g);
        geo.chamferOctagonV(x, y, w, h, 3.5f, 0x8204070E, 0x94060B16);
        geo.rect(x + 3.0f, y + 1.0f, x + w - 3.0f, y + 2.5f, 0x52000000);
        // Subtle velvet weave horizontal lines (alpha <= 4%)
        for (int ly = y + 9; ly < y + h - 7; ly += 12) {
            geo.rect(x + 5.0f, ly, x + w - 5.0f, ly + 0.6f, 0x0AD0A658);
        }
        geo.chamferOutline(x, y, w, h, 3.5f, 0.8f, BRASS_FAINT, BRASS_FAINT, BRASS_FAINT);
        geo.end();
    }

    /**
     * Draws a single Collection Vitrine Card:
     * Midnight-velvet body + 3px vintage-jewel top quality band + 1px inner specular highlight +
     * recessed item medallion + double brass border &amp; 4 corner gold micro-dots when selected +
     * top-right vintage emerald &amp; gilt diamond seal when equipped.
     */
    static void drawVitrineCard(GuiGraphics g, int x, int y, int w, int h,
                                SkinQuality quality, boolean picked, boolean hovered,
                                boolean focused, boolean equipped, boolean owned) {
        float emphasis = picked ? 1.0f : (hovered ? 0.65f : 0.0f);
        float lift = (!isLowMotion() && (hovered || picked)) ? 1.0f : 0.0f;
        float fy = y - lift;
        float c = 3.0f;

        int bodyTop = SkinQualityStyle.velvetTop(quality, emphasis);
        int bodyBot = SkinQualityStyle.velvetBottom(quality, emphasis);
        int bandCol = SkinQualityStyle.crestBand(quality);
        int bandHi = SkinQualityStyle.crestHighlight(quality);

        QuadBatch geo = QuadBatch.begin(g);

        // Ambient card elevation shadow
        if (hovered || picked) {
            geo.chamferOctagonV(x - 1.0f, fy + 1.5f, w + 2.0f, h + 1.5f, c + 0.6f, 0x3C000000, 0x1A000000);
        }

        // 1) Deep midnight-velvet card plaque body
        geo.chamferOctagonV(x, fy, w, h, c, bodyTop, bodyBot);

        // 2) Top 3px vintage jewel quality crest band + 1px inner specular highlight + soft downward sheen
        float bandH = quality != null ? 3.0f : 2.0f;
        geo.topCrownOctagonV(x + 1.0f, fy + 1.0f, w - 2.0f, bandH, Math.max(1.0f, c - 0.8f),
                quality != null ? bandCol : 0x998A6A35,
                quality != null ? GuiFx.shade(bandCol, -0.18f) : 0x668A6A35);
        geo.rect(x + c, fy + 1.0f, x + w - c, fy + 1.8f,
                GuiFx.alpha(bandHi, quality != null ? 190 : 110));
        if (quality != null) {
            geo.rectV(x + 1.5f, fy + 1.0f + bandH, x + w - 1.5f, fy + 10.0f,
                    GuiFx.alpha(bandCol, 34), 0x00000000);
        }

        // 3) Subtle recessed dark velvet medallion behind the 3D skin icon
        float iconZoneTop = fy + 5.0f;
        float iconZoneBot = fy + h - 27.0f;
        float medW = Math.min(w - 16.0f, Math.max(24.0f, (iconZoneBot - iconZoneTop) + 8.0f));
        float medH = Math.max(16.0f, iconZoneBot - iconZoneTop - 2.0f);
        if (medW >= 18.0f && medH >= 14.0f) {
            float mx = x + (w - medW) * 0.5f;
            float my = iconZoneTop + (iconZoneBot - iconZoneTop - medH) * 0.5f;
            geo.chamferOctagonV(mx, my, medW, medH, 3.0f, 0x3E04070E, 0x26050914);
            geo.chamferOutline(mx, my, medW, medH, 3.0f, 0.55f, 0x248A6A35, 0x1A8A6A35, 0x2E8A6A35);
        }

        // 4) Crisp 1px antique-brass divider separating 3D icon compartment from 1.0x label plate
        float labelDivY = fy + h - 27.0f;
        geo.rect(x + 4.0f, labelDivY, x + w - 4.0f, labelDivY + 0.75f,
                picked ? 0x66D0A658 : 0x2E8A6A35);

        // 5) Card border: double brass hairline + 4 corner gold micro-dots when picked!
        if (picked || focused) {
            int outerTop = focused ? TEXT_IVORY : BRASS_HI;
            int outerSide = BRASS;
            geo.chamferOutline(x, fy, w, h, c, 1.15f, outerSide, outerTop, BRASS);
            geo.chamferOutline(x + 2.0f, fy + 2.0f, w - 4.0f, h - 4.0f, Math.max(1.2f, c - 1.2f), 0.65f,
                    0x90D0A658, 0xAAEAD096, 0x788A6A35);
            // Four corner micro gold diamonds
            float inset = 4.2f;
            geo.diamond(x + inset, fy + inset, 1.25f, 1.25f, BRASS_HI);
            geo.diamond(x + w - inset, fy + inset, 1.25f, 1.25f, BRASS_HI);
            geo.diamond(x + inset, fy + h - inset, 1.25f, 1.25f, BRASS_HI);
            geo.diamond(x + w - inset, fy + h - inset, 1.25f, 1.25f, BRASS_HI);
        } else {
            int bdr = hovered ? BRASS : (owned ? 0x748A6A35 : 0x4A6B675E);
            geo.chamferOutline(x, fy, w, h, c, hovered ? 1.0f : 0.8f, bdr, hovered ? BRASS_HI : bdr, bdr);
        }

        // 6) Top-right Vintage Emerald & Gilt Diamond Seal ("穿戴中" seal) when equipped
        if (equipped) {
            float sx = x + w - 9.0f;
            float sy = fy + 9.5f;
            geo.diamond(sx, sy + 0.5f, 5.5f, 5.5f, 0x88020605);
            geo.diamond(sx, sy, 4.7f, 4.7f, BRASS_HI);
            geo.diamond(sx, sy, 3.6f, 3.6f, EMERALD_DEEP);
            geo.diamond(sx, sy, 2.5f, 2.5f, EMERALD);
            geo.diamond(sx, sy, 1.1f, 1.1f, TEXT_IVORY);
        }

        geo.end();
    }

    /**
     * Draws the Right-Hand First-Class Dressing Mirror Showcase Cabinet &amp; Arched Mirror Stage
     * (including radial dark-velvet vignette, stepped brass arch shoulders, and elliptical brass
     * standing pedestal beneath the 3D player model).
     */
    static void drawShowcaseCabinet(GuiGraphics g, int x, int y, int w, int h,
                                    int stageX, int stageTop, int stageW, int stageBottom,
                                    SkinQuality quality, boolean showPedestal) {
        float c = 4.0f;
        int bandCol = SkinQualityStyle.crestBand(quality);
        int bandHi = SkinQualityStyle.crestHighlight(quality);

        QuadBatch geo = QuadBatch.begin(g);

        // 1) Outer cabinet housing
        geo.chamferOctagonV(x, y, w, h, c, 0xF20D1528, 0xF8070B16);
        if (quality != null) {
            geo.topCrownOctagonV(x + 1.0f, y + 1.0f, w - 2.0f, 2.5f, Math.max(1.2f, c - 0.8f),
                    bandCol, GuiFx.shade(bandCol, -0.2f));
            geo.rect(x + c, y + 1.0f, x + w - c, y + 1.8f, GuiFx.alpha(bandHi, 185));
            geo.rectV(x + 2.0f, y + 3.5f, x + w - 2.0f, y + 16.0f, GuiFx.alpha(bandCol, 26), 0x00000000);
        } else {
            geo.topCrownOctagonV(x + 1.0f, y + 1.0f, w - 2.0f, 2.0f, Math.max(1.2f, c - 0.8f),
                    0x888A6A35, 0x558A6A35);
        }
        geo.chamferOutline(x, y, w, h, c, 1.0f, 0xAA8A6A35, BRASS, 0x888A6A35);
        geo.chamferOutline(x + 2.2f, y + 2.2f, w - 4.4f, h - 4.4f, Math.max(1.4f, c - 1.2f), 0.6f,
                0x3A8A6A35, 0x448A6A35, 0x308A6A35);

        // 2) Arched Dressing-Mirror Stage
        float sx = stageX;
        float sy = stageTop;
        float sw = stageW;
        float sh = Math.max(20.0f, stageBottom - stageTop);
        float arch = Math.min(9.0f, Math.min(sw * 0.12f, sh * 0.16f));
        float botCut = 2.5f;

        // Deep midnight velvet mirror interior
        geo.archedStageV(sx, sy, sw, sh, arch, botCut, 0xFF050812, 0xFF0C152B, 0xFF060913);

        // Subtle vertical vignette & restrained center spotlight behind the 3D model
        float cx = sx + sw * 0.5f;
        float spotCy = sy + sh * 0.46f;
        int glowRgb = quality != null ? bandCol : BRASS;
        for (int ring = 3; ring >= 1; ring--) {
            float k = ring / 3.0f;
            float rx = sw * 0.34f * k;
            float ry = sh * 0.36f * k;
            int a = Math.round((1.0f - k * 0.72f) * 18.0f);
            geo.ellipse(cx, spotCy, rx, ry, 18, GuiFx.alpha(glowRgb, a));
        }

        // 3) Perspective Brushed-Brass Elliptical Standing Pedestal
        if (showPedestal && sh >= 42.0f) {
            float pedCy = stageBottom - Math.max(7.5f, sh * 0.088f);
            float pedRx = Math.min(54.0f, sw * 0.34f);
            float pedRy = Math.min(7.0f, Math.max(3.2f, sh * 0.058f));

            // Floor shadow & subtle plinth trapezoid
            geo.ellipse(cx, pedCy + 1.4f, pedRx * 1.08f, pedRy * 1.22f, 20, 0x6802040A);
            geo.quad(cx - pedRx * 0.88f, pedCy + pedRy * 0.55f, 0x26D0A658,
                    cx + pedRx * 0.88f, pedCy + pedRy * 0.55f, 0x26D0A658,
                    cx + pedRx * 1.04f, stageBottom - 1.5f, 0x068A6A35,
                    cx - pedRx * 1.04f, stageBottom - 1.5f, 0x068A6A35);
            geo.ellipse(cx, pedCy, pedRx * 0.96f, pedRy * 0.92f, 20, 0x44121E3A);

            // Outer & inner elliptical brass turntable rings
            geo.ellipseRing(cx, pedCy, pedRx - 0.95f, pedRx, pedRy - 0.75f, pedRy, 24, 0xA8D0A658);
            geo.ellipseRing(cx, pedCy, pedRx * 0.72f - 0.65f, pedRx * 0.72f,
                    pedRy * 0.68f - 0.55f, pedRy * 0.68f, 20, 0x64F4D894);

            // Cardinal brass diamond indices on the pedestal rim
            geo.diamond(cx - pedRx, pedCy, 1.5f, 1.2f, BRASS_HI);
            geo.diamond(cx + pedRx, pedCy, 1.5f, 1.2f, BRASS_HI);
            geo.diamond(cx, pedCy + pedRy, 1.6f, 1.2f, BRASS_HI);
        }

        // 4) Double-layer Arched Brass Mirror Bezel + Stepped Art-Deco Arch Shoulders
        geo.archedOutline(sx, sy, sw, sh, arch, botCut, 1.0f, BRASS, BRASS_HI, 0x998A6A35);
        if (sw >= 60 && sh >= 40) {
            geo.archedOutline(sx + 2.2f, sy + 2.2f, sw - 4.4f, sh - 4.4f,
                    Math.max(2.0f, arch - 1.4f), Math.max(1.0f, botCut - 0.8f),
                    0.6f, 0x4E8A6A35, 0x66F4D894, 0x3E8A6A35);
            // Top-center mirror crest jewel
            geo.diamond(cx, sy + 0.5f, 2.2f, 2.0f, BRASS_HI);
            // Stepped Art-Deco shoulder ticks
            geo.line(sx + 2.5f, sy + arch + 4.5f, sx + 5.5f, sy + arch + 4.5f, 0.7f, 0x88D0A658);
            geo.line(sx + sw - 5.5f, sy + arch + 4.5f, sx + sw - 2.5f, sy + arch + 4.5f, 0.7f, 0x88D0A658);
        }

        // 5) Unbroken full-width brass sill divider at the base of the mirror stage
        float sillY = stageBottom + 2.5f;
        geo.rect(x + 8.0f, sillY, x + w - 8.0f, sillY + 0.85f, 0x88D0A658);
        geo.diamond(cx, sillY + 0.4f, 1.9f, 1.9f, BRASS_HI);

        geo.end();
    }

    /** Draws a luxury chamfered brass nameplate preview inside the mirror stage for the Titles tab. */
    static void drawTitleStagePlaque(GuiGraphics g, Font font, int stageX, int stageTop, int stageW, int stageBottom,
                                     Component titleDisplay, boolean isNoTitle, String playerName) {
        int stageH = stageBottom - stageTop;
        int plaqueW = Math.max(76, stageW - 16);
        int plaqueH = Math.min(34, Math.max(24, stageH / 3));
        int px = stageX + (stageW - plaqueW) / 2;
        int py = stageTop + Math.max(8, (stageH - plaqueH) * 2 / 3);

        QuadBatch geo = QuadBatch.begin(g);
        geo.chamferOctagonV(px, py, plaqueW, plaqueH, 3.0f, 0xF015223E, 0xF80B1224);
        geo.chamferOutline(px, py, plaqueW, plaqueH, 3.0f, 0.9f, BRASS, BRASS_HI, BRASS_DIM);
        geo.diamond(px + 5.5f, py + plaqueH * 0.5f, 1.7f, 1.7f, BRASS_HI);
        geo.diamond(px + plaqueW - 5.5f, py + plaqueH * 0.5f, 1.7f, 1.7f, BRASS_HI);
        geo.end();

        Component sample = isNoTitle
                ? Component.literal(playerName).withColor(TEXT_CHAMPAGNE & 0xFFFFFF)
                : Component.literal("[").withColor(BRASS & 0xFFFFFF)
                        .append(titleDisplay.copy())
                        .append(Component.literal("] ").withColor(BRASS & 0xFFFFFF))
                        .append(Component.literal(playerName).withColor(TEXT_CHAMPAGNE & 0xFFFFFF));
        String plain = sample.getString();
        int maxW = Math.max(20, plaqueW - 18);
        int ty = py + (plaqueH - 8) / 2;
        if (font.width(sample) <= maxW) {
            g.drawString(font, sample, px + (plaqueW - font.width(sample)) / 2, ty, TEXT_CHAMPAGNE, false);
        } else {
            String clipped = clipPlain(font, plain, maxW);
            g.drawString(font, clipped, px + (plaqueW - font.width(clipped)) / 2, ty,
                    isNoTitle ? TEXT_SECONDARY : BRASS_HI, false);
        }
    }

    /** Renders every chamfered brass button variant with crisp 1.0x integer-pixel labels & vector glyphs. */
    static void drawButton(GuiGraphics g, Font font, int x, int y, int w, int h,
                           Component message, ButtonRole role, boolean active, boolean chosen,
                           boolean hovered, boolean focused, int subState) {
        if (role == ButtonRole.CATEGORY_TAB) {
            drawCategoryTab(g, font, x, y, w, h, message, chosen, hovered, focused);
            return;
        }

        boolean hi = active && (hovered || focused);
        float c = (role == ButtonRole.VIEW_BADGE || role == ButtonRole.HEADER_CLOSE || role == ButtonRole.HEADER_HATS)
                ? 2.2f : 2.8f;

        int top, bot, bdrTop, bdrSide, bdrBot, txt;
        switch (role) {
            case EQUIP_PRIMARY -> {
                top = hi ? 0xF62B4272 : 0xF020335B;
                bot = hi ? 0xFA1A2A4D : 0xF613203C;
                bdrTop = BRASS_HI;
                bdrSide = hi ? BRASS_HI : BRASS;
                bdrBot = BRASS;
                txt = hi ? TEXT_IVORY : TEXT_CHAMPAGNE;
            }
            case EQUIP_EQUIPPED -> {
                top = EMERALD_BG_TOP;
                bot = EMERALD_BG_BOT;
                bdrTop = EMERALD_HI;
                bdrSide = EMERALD;
                bdrBot = 0xFF237355;
                txt = EMERALD_HI;
            }
            case EQUIP_LOCKED -> {
                top = 0xCC0D1220;
                bot = 0xDC080C16;
                bdrTop = 0x666E685C;
                bdrSide = 0x555E5A50;
                bdrBot = 0x444D4A42;
                txt = TEXT_SLATE;
            }
            case EQUIP_MISSING -> {
                top = 0xD81F1016;
                bot = 0xE6140A0E;
                bdrTop = 0xAAC96B6B;
                bdrSide = 0x88B35959;
                bdrBot = 0x668C4343;
                txt = TEXT_CORAL;
            }
            case SOUND_TOGGLE -> {
                if (!active) {
                    top = 0x990C1220;
                    bot = 0xAA080C16;
                    bdrTop = bdrSide = bdrBot = 0x486E6452;
                    txt = TEXT_SLATE;
                } else if (chosen) {
                    top = hi ? 0xF21A3B34 : 0xEA132E28;
                    bot = hi ? 0xF8102621 : 0xF20B1C18;
                    bdrTop = hi ? BRASS_HI : EMERALD_HI;
                    bdrSide = EMERALD;
                    bdrBot = 0xFF247557;
                    txt = hi ? TEXT_IVORY : EMERALD_HI;
                } else {
                    top = hi ? 0xEA1B2947 : 0xDC111A30;
                    bot = hi ? 0xF210192E : 0xE80B1020;
                    bdrTop = hi ? BRASS_HI : 0x998A6A35;
                    bdrSide = hi ? BRASS : 0x808A6A35;
                    bdrBot = 0x668A6A35;
                    txt = hi ? TEXT_CHAMPAGNE : TEXT_SECONDARY;
                }
            }
            case VIEW_BADGE -> {
                top = hi ? 0xEE22355E : 0xDC131E38;
                bot = hi ? 0xF414213E : 0xE80A1122;
                bdrTop = chosen || hi ? BRASS_HI : BRASS;
                bdrSide = chosen || hi ? BRASS : 0x998A6A35;
                bdrBot = 0x888A6A35;
                txt = chosen || hi ? BRASS_HI : TEXT_CHAMPAGNE;
            }
            case HEADER_CLOSE -> {
                top = hi ? 0xE6381C28 : 0xB80D1426;
                bot = hi ? 0xF0241019 : 0xCC080D19;
                bdrTop = hi ? BRASS_HI : 0x908A6A35;
                bdrSide = bdrBot = hi ? BRASS : 0x788A6A35;
                txt = hi ? TEXT_IVORY : TEXT_SECONDARY;
            }
            default -> {
                if (!active) {
                    top = 0x880B101E;
                    bot = 0x98070B15;
                    bdrTop = bdrSide = bdrBot = 0x426E6452;
                    txt = 0xFF5A6275;
                } else {
                    top = hi ? 0xEC1F3056 : (chosen ? 0xE61B2A4C : 0xDC121C33);
                    bot = hi ? 0xF4131E38 : (chosen ? 0xEE101A32 : 0xE80B1121);
                    bdrTop = (hi || chosen) ? BRASS_HI : 0x968A6A35;
                    bdrSide = (hi || chosen) ? BRASS : 0x808A6A35;
                    bdrBot = (hi || chosen) ? BRASS_DIM : 0x688A6A35;
                    txt = hi ? TEXT_IVORY : (chosen ? BRASS_HI : TEXT_SECONDARY);
                }
            }
        }

        QuadBatch geo = QuadBatch.begin(g);
        geo.chamferOctagonV(x, y, w, h, c, top, bot);
        geo.chamferOutline(x, y, w, h, c, (hi || role == ButtonRole.EQUIP_PRIMARY || role == ButtonRole.EQUIP_EQUIPPED) ? 1.0f : 0.8f,
                bdrSide, bdrTop, bdrBot);

        // Role-specific hardware accents & micro-icons
        int iconReserveLeft = 0;
        float cy = y + h * 0.5f;
        if (role == ButtonRole.EQUIP_PRIMARY && w >= 72) {
            geo.diamond(x + 7.0f, cy, 1.8f, 1.8f, BRASS_HI);
            geo.diamond(x + w - 7.0f, cy, 1.8f, 1.8f, BRASS_HI);
        } else if (role == ButtonRole.EQUIP_EQUIPPED && w >= 68) {
            geo.diamond(x + 8.0f, cy, 2.2f, 2.2f, EMERALD_HI);
            iconReserveLeft = 8;
        } else if (role == ButtonRole.EQUIP_LOCKED && w >= 68) {
            // Tiny procedural brass/slate padlock glyph
            float lx = x + 8.5f;
            geo.ring(lx, cy - 1.4f, 1.3f, 2.1f, 8, TEXT_SLATE);
            geo.rect(lx - 2.3f, cy - 0.8f, lx + 2.3f, cy + 2.6f, TEXT_SLATE);
            iconReserveLeft = 9;
        } else if (role == ButtonRole.TOOLBAR_FILTER && w >= 48) {
            int dotCol = subState == 1 ? EMERALD_HI : (subState == 2 ? TEXT_SLATE : BRASS_HI);
            geo.diamond(x + 7.5f, cy, 2.1f, 2.1f, dotCol);
            iconReserveLeft = 9;
        } else if (role == ButtonRole.TOOLBAR_SORT && w >= 48) {
            int barCol = hi ? BRASS_HI : BRASS;
            geo.rect(x + 5.5f, cy - 2.6f, x + 11.5f, cy - 1.6f, barCol);
            geo.rect(x + 5.5f, cy - 0.5f, x + 9.8f, cy + 0.5f, barCol);
            geo.rect(x + 5.5f, cy + 1.6f, x + 8.0f, cy + 2.6f, barCol);
            iconReserveLeft = 10;
        } else if (role == ButtonRole.SOUND_TOGGLE && w >= 48) {
            int spkCol = !active ? TEXT_SLATE : (chosen ? EMERALD_HI : BRASS_DIM);
            float sx = x + 6.0f;
            geo.rect(sx, cy - 1.3f, sx + 1.8f, cy + 1.3f, spkCol);
            geo.tri(sx + 1.5f, cy - 1.3f, spkCol, sx + 4.0f, cy - 3.0f, spkCol, sx + 4.0f, cy + 3.0f, spkCol);
            geo.tri(sx + 1.5f, cy - 1.3f, spkCol, sx + 4.0f, cy + 3.0f, spkCol, sx + 1.5f, cy + 1.3f, spkCol);
            if (chosen && active) {
                geo.line(sx + 5.2f, cy - 2.0f, sx + 5.2f, cy + 2.0f, 0.8f, EMERALD_HI);
            } else {
                geo.line(sx + 4.8f, cy - 2.0f, sx + 6.8f, cy + 2.0f, 0.8f, TEXT_CORAL);
            }
            iconReserveLeft = 10;
        } else if (role == ButtonRole.HEADER_HATS && w >= 64) {
            int hatCol = subState == 0 ? EMERALD_HI : (subState == 1 ? BRASS_HI : TEXT_SLATE);
            geo.diamond(x + 7.0f, cy, 2.0f, 2.0f, hatCol);
            iconReserveLeft = 8;
        } else if (role == ButtonRole.VIEW_BADGE && w >= 28) {
            geo.diamond(x + 5.5f, cy, 1.5f, 1.5f, chosen ? BRASS_HI : TEXT_SECONDARY);
            iconReserveLeft = 6;
        }
        geo.end();

        int pad = role == ButtonRole.HEADER_CLOSE || role == ButtonRole.FOOTER_NAV && w <= 28 ? 2 : 6;
        int availX = x + pad + iconReserveLeft;
        int availW = Math.max(8, w - pad * 2 - iconReserveLeft);
        String shown = clipPlain(font, message.getString(), availW);
        int tx = availX + (availW - font.width(shown)) / 2;
        int ty = y + (h - 8) / 2;
        g.drawString(font, shown, tx, ty, txt, false);
    }

    /** Draws one of the 7 chamfered brass trunk-tag category tabs. */
    private static void drawCategoryTab(GuiGraphics g, Font font, int x, int y, int w, int h,
                                        Component message, boolean chosen, boolean hovered, boolean focused) {
        boolean hi = hovered || focused;
        float lift = chosen ? 1.5f : (hi && !isLowMotion() ? 0.8f : 0.0f);
        float fy = y - lift;
        float fh = h + lift;
        float c = 2.8f;

        int top = chosen ? 0xF8233762 : (hi ? 0xEE1A294B : 0xE210192E);
        int bot = chosen ? 0xFC14213E : (hi ? 0xF4101A32 : 0xEE0A101F);
        int bdrTop = chosen || focused ? BRASS_HI : (hi ? BRASS : 0x7A8A6A35);
        int bdrSide = chosen ? BRASS : (hi ? 0xCCA88344 : 0x688A6A35);
        int bdrBot = chosen ? BRASS_HI : 0x588A6A35;

        QuadBatch geo = QuadBatch.begin(g);
        if (chosen) {
            geo.chamferOctagonV(x - 0.8f, fy + 1.0f, w + 1.6f, fh + 0.8f, c + 0.5f, 0x34000000, 0x16000000);
        }
        geo.chamferOctagonV(x, fy, w, fh, c, top, bot);
        geo.chamferOutline(x, fy, w, fh, c, chosen ? 1.1f : 0.8f, bdrSide, bdrTop, bdrBot);

        if (chosen) {
            // Top & bottom fine gold highlight bars + center micro-diamond
            geo.rect(x + c + 1.0f, fy + 1.0f, x + w - c - 1.0f, fy + 1.9f, 0xAAFFF4DA);
            geo.rect(x + 4.0f, fy + fh - 2.2f, x + w - 4.0f, fy + fh - 1.0f, BRASS_HI);
            geo.diamond(x + w * 0.5f, fy + fh - 1.5f, 1.6f, 1.4f, TEXT_IVORY);
        } else if (w >= 54) {
            geo.diamond(x + 6.5f, fy + fh * 0.5f, 1.3f, 1.3f, hi ? BRASS : 0x558A6A35);
        }
        geo.end();

        int txtCol = chosen ? TEXT_IVORY : (hi ? TEXT_CHAMPAGNE : TEXT_SECONDARY);
        String shown = clipPlain(font, message.getString(), Math.max(12, w - 8));
        int tx = x + (w - font.width(shown)) / 2;
        int ty = Math.round(fy + (fh - 8) * 0.5f);
        g.drawString(font, shown, tx, ty, txtCol, chosen);
    }

    /** Draws the recessed page counter pill between `<` and `>` in the footer dock. */
    static void drawPagePill(GuiGraphics g, Font font, int x, int y, int w, int h, String pageText) {
        QuadBatch geo = QuadBatch.begin(g);
        geo.chamferOctagonV(x, y, w, h, 2.2f, 0xB8050811, 0xCC080E1C);
        geo.chamferOutline(x, y, w, h, 2.2f, 0.7f, 0x588A6A35, 0x588A6A35, 0x588A6A35);
        geo.end();
        g.drawString(font, pageText, x + (w - font.width(pageText)) / 2, y + (h - 8) / 2, TEXT_CHAMPAGNE, false);
    }

    /** Draws a tiny status diamond indicator next to the footer notice message. */
    static void drawStatusJewel(GuiGraphics g, float cx, float cy, int color) {
        QuadBatch geo = QuadBatch.begin(g);
        geo.diamondOutline(cx, cy, 3.0f, 3.0f, 0.65f, 0x88D0A658);
        geo.diamond(cx, cy, 1.6f, 1.6f, color);
        geo.end();
    }

    static String clipPlain(Font font, String text, int maxWidth) {
        if (text == null || text.isEmpty() || maxWidth <= 0) return "";
        if (font.width(text) <= maxWidth) return text;
        String ellipsis = "…";
        int ew = font.width(ellipsis);
        if (maxWidth <= ew) return font.plainSubstrByWidth(text, maxWidth);
        return font.plainSubstrByWidth(text, maxWidth - ew) + ellipsis;
    }

    // =====================================================================
    // Immediate-Mode Single-Pass 2D Vector Quad Batcher
    // =====================================================================

    static final class QuadBatch {
        private final GuiGraphics graphics;
        private final Matrix4f pose;
        private float[] pos = new float[512];
        private int[] col = new int[256];
        private int count;

        private QuadBatch(GuiGraphics g) {
            g.flush();
            this.graphics = g;
            this.pose = new Matrix4f(g.pose().last().pose());
        }

        static QuadBatch begin(GuiGraphics g) {
            return new QuadBatch(g);
        }

        void end() {
            if (count == 0) return;
            BufferBuilder builder = Tesselator.getInstance()
                    .begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            for (int i = 0; i < count; i++) {
                builder.addVertex(pose, pos[i * 2], pos[i * 2 + 1], 0.0f).setColor(col[i]);
            }
            MeshData mesh = builder.build();
            if (mesh == null) return;
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();
            RenderSystem.disableDepthTest();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            try {
                BufferUploader.drawWithShader(mesh);
            } finally {
                RenderSystem.defaultBlendFunc();
                RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
                RenderSystem.enableCull();
                RenderSystem.enableDepthTest();
                RenderSystem.disableBlend();
            }
            graphics.flush();
        }

        private void v(float x, float y, int argb) {
            if (count == col.length) {
                col = Arrays.copyOf(col, col.length * 2);
                pos = Arrays.copyOf(pos, pos.length * 2);
            }
            pos[count * 2] = x;
            pos[count * 2 + 1] = y;
            col[count++] = argb;
        }

        void quad(float x0, float y0, int c0, float x1, float y1, int c1,
                  float x2, float y2, int c2, float x3, float y3, int c3) {
            v(x0, y0, c0);
            v(x1, y1, c1);
            v(x2, y2, c2);
            v(x3, y3, c3);
        }

        void tri(float x0, float y0, int c0, float x1, float y1, int c1, float x2, float y2, int c2) {
            quad(x0, y0, c0, x1, y1, c1, x2, y2, c2, x2, y2, c2);
        }

        void rect(float x0, float y0, float x1, float y1, int c) {
            quad(x0, y0, c, x1, y0, c, x1, y1, c, x0, y1, c);
        }

        void rectV(float x0, float y0, float x1, float y1, int top, int bot) {
            quad(x0, y0, top, x1, y0, top, x1, y1, bot, x0, y1, bot);
        }

        void rectH(float x0, float y0, float x1, float y1, int left, int right) {
            quad(x0, y0, left, x1, y0, right, x1, y1, right, x0, y1, left);
        }

        void line(float x0, float y0, float x1, float y1, float width, int c) {
            float dx = x1 - x0;
            float dy = y1 - y0;
            float len = Mth.sqrt(dx * dx + dy * dy);
            if (len < 1.0e-4f) return;
            float nx = -dy / len * (width * 0.5f);
            float ny = dx / len * (width * 0.5f);
            quad(x0 + nx, y0 + ny, c, x1 + nx, y1 + ny, c, x1 - nx, y1 - ny, c, x0 - nx, y0 - ny, c);
        }

        void diamond(float cx, float cy, float rx, float ry, int c) {
            quad(cx, cy - ry, c, cx + rx, cy, c, cx, cy + ry, c, cx - rx, cy, c);
        }

        void diamondOutline(float cx, float cy, float rx, float ry, float width, int c) {
            line(cx, cy - ry, cx + rx, cy, width, c);
            line(cx + rx, cy, cx, cy + ry, width, c);
            line(cx, cy + ry, cx - rx, cy, width, c);
            line(cx - rx, cy, cx, cy - ry, width, c);
        }

        void disc(float cx, float cy, float r, int c) {
            ellipse(cx, cy, r, r, 12, c);
        }

        void ellipse(float cx, float cy, float rx, float ry, int segs, int c) {
            for (int i = 0; i < segs; i++) {
                float a0 = i * Mth.TWO_PI / segs;
                float a1 = (i + 1) * Mth.TWO_PI / segs;
                tri(cx, cy, c, cx + Mth.cos(a0) * rx, cy + Mth.sin(a0) * ry, c,
                        cx + Mth.cos(a1) * rx, cy + Mth.sin(a1) * ry, c);
            }
        }

        void ring(float cx, float cy, float rIn, float rOut, int segs, int c) {
            ellipseRing(cx, cy, rIn, rOut, rIn, rOut, segs, c);
        }

        void ellipseRing(float cx, float cy, float rxIn, float rxOut, float ryIn, float ryOut, int segs, int c) {
            for (int i = 0; i < segs; i++) {
                float a0 = i * Mth.TWO_PI / segs;
                float a1 = (i + 1) * Mth.TWO_PI / segs;
                float c0 = Mth.cos(a0), s0 = Mth.sin(a0);
                float c1 = Mth.cos(a1), s1 = Mth.sin(a1);
                quad(cx + c0 * rxOut, cy + s0 * ryOut, c,
                        cx + c1 * rxOut, cy + s1 * ryOut, c,
                        cx + c1 * rxIn, cy + s1 * ryIn, c,
                        cx + c0 * rxIn, cy + s0 * ryIn, c);
            }
        }

        void chamferOctagonV(float x, float y, float w, float h, float c, int top, int bot) {
            float k = Math.min(c, Math.min(w, h) * 0.48f);
            if (k <= 0.1f) {
                rectV(x, y, x + w, y + h, top, bot);
                return;
            }
            int upper = lerpArgb(top, bot, k / Math.max(1.0f, h));
            int lower = lerpArgb(top, bot, (h - k) / Math.max(1.0f, h));
            quad(x + k, y, top, x + w - k, y, top, x + w, y + k, upper, x, y + k, upper);
            quad(x, y + k, upper, x + w, y + k, upper, x + w, y + h - k, lower, x, y + h - k, lower);
            quad(x, y + h - k, lower, x + w, y + h - k, lower, x + w - k, y + h, bot, x + k, y + h, bot);
        }

        void topCrownOctagonV(float x, float y, float w, float h, float c, int top, int bot) {
            float k = Math.min(c, Math.min(w * 0.45f, h * 0.9f));
            int upper = lerpArgb(top, bot, k / Math.max(1.0f, h));
            quad(x + k, y, top, x + w - k, y, top, x + w, y + k, upper, x, y + k, upper);
            if (h > k) {
                quad(x, y + k, upper, x + w, y + k, upper, x + w, y + h, bot, x, y + h, bot);
            }
        }

        void bottomCrownOctagonV(float x, float y, float w, float h, float c, int top, int bot) {
            float k = Math.min(c, Math.min(w * 0.45f, h * 0.9f));
            int lower = lerpArgb(top, bot, (h - k) / Math.max(1.0f, h));
            if (h > k) {
                quad(x, y, top, x + w, y, top, x + w, y + h - k, lower, x, y + h - k, lower);
            }
            quad(x, y + h - k, lower, x + w, y + h - k, lower, x + w - k, y + h, bot, x + k, y + h, bot);
        }

        void chamferOutline(float x, float y, float w, float h, float c, float thickness,
                            int sideColor, int topColor, int botColor) {
            float k = Math.min(c, Math.min(w, h) * 0.48f);
            line(x + k, y, x + w - k, y, thickness, topColor);
            line(x + w - k, y, x + w, y + k, thickness, topColor);
            line(x + w, y + k, x + w, y + h - k, thickness, sideColor);
            line(x + w, y + h - k, x + w - k, y + h, thickness, botColor);
            line(x + w - k, y + h, x + k, y + h, thickness, botColor);
            line(x + k, y + h, x, y + h - k, thickness, botColor);
            line(x, y + h - k, x, y + k, thickness, sideColor);
            line(x, y + k, x + k, y, thickness, topColor);
        }

        void archedStageV(float x, float y, float w, float h, float topArch, float botCut,
                          int topCol, int midCol, int botCol) {
            float ta = Math.min(topArch, Math.min(w * 0.45f, h * 0.45f));
            float bc = Math.min(botCut, Math.min(w * 0.45f, h * 0.45f));
            float midY = y + h * 0.52f;
            int archLower = lerpArgb(topCol, midCol, ta / Math.max(1.0f, h * 0.52f));
            int botUpper = lerpArgb(midCol, botCol, 1.0f - bc / Math.max(1.0f, h * 0.48f));
            quad(x + ta, y, topCol, x + w - ta, y, topCol, x + w, y + ta, archLower, x, y + ta, archLower);
            quad(x, y + ta, archLower, x + w, y + ta, archLower, x + w, midY, midCol, x, midY, midCol);
            quad(x, midY, midCol, x + w, midY, midCol, x + w, y + h - bc, botUpper, x, y + h - bc, botUpper);
            quad(x, y + h - bc, botUpper, x + w, y + h - bc, botUpper, x + w - bc, y + h, botCol, x + bc, y + h, botCol);
        }

        void archedOutline(float x, float y, float w, float h, float topArch, float botCut,
                           float thickness, int sideColor, int topColor, int botColor) {
            float ta = Math.min(topArch, Math.min(w * 0.45f, h * 0.45f));
            float bc = Math.min(botCut, Math.min(w * 0.45f, h * 0.45f));
            line(x + ta, y, x + w - ta, y, thickness, topColor);
            line(x + w - ta, y, x + w, y + ta, thickness, topColor);
            line(x + w, y + ta, x + w, y + h - bc, thickness, sideColor);
            line(x + w, y + h - bc, x + w - bc, y + h, thickness, botColor);
            line(x + w - bc, y + h, x + bc, y + h, thickness, botColor);
            line(x + bc, y + h, x, y + h - bc, thickness, botColor);
            line(x, y + h - bc, x, y + ta, thickness, sideColor);
            line(x, y + ta, x + ta, y, thickness, topColor);
        }

        private static int lerpArgb(int c0, int c1, float t) {
            float k = Mth.clamp(t, 0.0f, 1.0f);
            int a0 = (c0 >>> 24) & 0xFF, r0 = (c0 >>> 16) & 0xFF, g0 = (c0 >>> 8) & 0xFF, b0 = c0 & 0xFF;
            int a1 = (c1 >>> 24) & 0xFF, r1 = (c1 >>> 16) & 0xFF, g1 = (c1 >>> 8) & 0xFF, b1 = c1 & 0xFF;
            int a = Mth.clamp(Math.round(a0 + (a1 - a0) * k), 0, 255);
            int r = Mth.clamp(Math.round(r0 + (r1 - r0) * k), 0, 255);
            int g = Mth.clamp(Math.round(g0 + (g1 - g0) * k), 0, 255);
            int b = Mth.clamp(Math.round(b0 + (b1 - b0) * k), 0, 255);
            return (a << 24) | (r << 16) | (g << 8) | b;
        }
    }
}
