package com.habitrain.lottery.api.skin.client;

import com.habitrain.lottery.api.skin.HabiSkinApi;
import com.habitrain.lottery.api.skin.SkinSounds;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

/** Client-thread access to the local shooter's server-confirmed sound preferences. */
@Environment(EnvType.CLIENT)
public final class SkinSoundPreferences {

    private SkinSoundPreferences() {}

    private static final class Holder {
        static final Backend INSTANCE = java.util.ServiceLoader.load(Backend.class, Backend.class.getClassLoader())
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing SkinSoundPreferences backend"));
    }

    public static boolean isEnabled(String type, String id) {
        return Holder.INSTANCE.isEnabled(type, id);
    }

    public static boolean requestEnabled(String type, String id, boolean enabled) {
        return Holder.INSTANCE.requestEnabled(type, id, enabled);
    }

    public interface Backend {
        boolean isEnabled(String type, String id);
        boolean requestEnabled(String type, String id, boolean enabled);
    }
}
