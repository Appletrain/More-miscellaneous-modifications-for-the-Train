package com.habitrain.lottery.client.gui;

import com.habitrain.lottery.api.skin.SkinQuality;
import net.minecraft.network.chat.Component;

/**
 * Shared quality palette across appearance browsers.
 *
 * <p>{@link #top} and {@link #bottom} remain available for legacy/shared callers, while the
 * {@code velvet*} and {@code crest*} methods provide the restrained midnight-velvet &amp; vintage-jewel
 * showcase palette used by the First-Class Dressing Trunk wardrobe.</p>
 */
public final class SkinQualityStyle {
    private static final int VELVET_IDLE_TOP = 0xF6111A30;
    private static final int VELVET_HOVER_TOP = 0xF81A2847;
    private static final int VELVET_IDLE_BOT = 0xFA090E1C;
    private static final int VELVET_HOVER_BOT = 0xFC0F172C;

    private SkinQualityStyle() {}

    public static int top(SkinQuality quality, float emphasis) {
        return GuiFx.mix(0xFF252B35, quality.color(), .38f + Math.clamp(emphasis, 0, 1) * .12f);
    }

    public static int bottom(SkinQuality quality) {
        return GuiFx.mix(0xFF1D232C, quality.color(), .18f);
    }

    /** Vintage jewel enamel color for the 3px top quality crest bar (desaturated to avoid neon glare). */
    public static int crestBand(SkinQuality quality) {
        if (quality == null) return 0xFF8A6A35;
        return switch (quality) {
            case WHITE -> 0xFFC5CDDC;
            case BLUE -> 0xFF437FD4;
            case PURPLE -> 0xFF8B58C7;
            case GOLD -> 0xFFDFAD45;
            case RED -> 0xFFC83A4B;
        };
    }

    /** Crisp 1px inner specular highlight paired with {@link #crestBand(SkinQuality)} and readable badge text. */
    public static int crestHighlight(SkinQuality quality) {
        if (quality == null) return 0xFFD0A658;
        return switch (quality) {
            case WHITE -> 0xFFECEFF6;
            case BLUE -> 0xFF84B6FA;
            case PURPLE -> 0xFFC19AF0;
            case GOLD -> 0xFFF7DC8A;
            case RED -> 0xFFF27B86;
        };
    }

    /** Deep midnight-velvet card upper tone: keeps 3D item icons crisp with almost zero color cast. */
    public static int velvetTop(SkinQuality quality, float emphasis) {
        float e = Math.clamp(emphasis, 0.0f, 1.0f);
        int base = GuiFx.mix(VELVET_IDLE_TOP, VELVET_HOVER_TOP, e);
        return quality == null ? base : GuiFx.mix(base, crestBand(quality), 0.035f + e * 0.025f);
    }

    /** Deep midnight-velvet card lower tone with a faint bottom jewel underglow (8%..13%). */
    public static int velvetBottom(SkinQuality quality, float emphasis) {
        float e = Math.clamp(emphasis, 0.0f, 1.0f);
        int base = GuiFx.mix(VELVET_IDLE_BOT, VELVET_HOVER_BOT, e);
        return quality == null ? base : GuiFx.mix(base, crestBand(quality), 0.085f + e * 0.045f);
    }

    public static Component label(SkinQuality quality) {
        return Component.translatable("skin.habitrain_lottery.quality.label",
                Component.translatable(quality.translationKey())).withColor(crestHighlight(quality) & 0xFFFFFF);
    }

    /** Compact jewel-tinted quality tier name without the "Quality:" prefix for tight showcase badges. */
    public static Component tierName(SkinQuality quality) {
        return Component.translatable(quality.translationKey()).withColor(crestHighlight(quality) & 0xFFFFFF);
    }
}

