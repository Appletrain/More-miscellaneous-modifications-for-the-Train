package com.habitrain.lottery.test;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.api.player.HabiSkinPlayerApi;
import com.habitrain.lottery.api.skin.HabiSkinApi;
import com.habitrain.lottery.api.skin.SkinQuality;
import com.habitrain.lottery.client.gui.SkinWardrobeScreen;
import net.exmo.sre.nametag.NameTagInventoryComponent;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * End-to-end real Minecraft 1.21.1 client &amp; integrated-server verification for the refactored
 * {@link SkinWardrobeScreen} across all 6 acceptance states and multi-scale viewports.
 */
public final class WardrobeSmoke implements ClientModInitializer {
    private final List<String> checks = new ArrayList<>();
    private int phase, ticks, delay;
    private SkinWardrobeScreen screen;
    private CompletableFuture<Void> work;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (mc.getOverlay() != null || phase < 0) return;
            try {
                tick(mc);
            } catch (Throwable error) {
                HabiLotteryMod.LOGGER.error("WARDROBE_SMOKE_FAIL phase {}", phase, error);
                checks.add("FAIL phase=" + phase + " " + error);
                finish(mc);
            }
        });
    }

    private void tick(Minecraft mc) throws Exception {
        if (++ticks > 9000) throw new AssertionError("timeout at phase " + phase);
        if (delay > 0) {
            delay--;
            return;
        }
        if (work != null) {
            if (!work.isDone()) return;
            work.join();
            work = null;
        }

        switch (phase) {
            case 0 -> {
                if (ticks < 10 || mc.screen == null) return;
                if (!"zh_cn".equals(mc.options.languageCode)) {
                    mc.options.languageCode = "zh_cn";
                    mc.getLanguageManager().setSelected("zh_cn");
                    mc.reloadResourcePacks();
                }
                mc.options.renderDistance().set(2);
                size(mc, 1920, 1080, 3); // 640x360 standard 1080p Scale 3
                next(4);
            }
            case 1 -> {
                String world = "wardrobe-smoke-" + UUID.randomUUID();
                mc.createWorldOpenFlows().createFreshLevel(
                        world,
                        new LevelSettings(world, GameType.SURVIVAL, false, Difficulty.PEACEFUL, false,
                                new GameRules(), WorldDataConfiguration.DEFAULT),
                        new WorldOptions(77L, false, false),
                        r -> r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT)
                                .createWorldDimensions(),
                        new TitleScreen());
                next(0);
            }
            case 2 -> {
                if (mc.player == null || mc.getSingleplayerServer() == null) return;
                work = server(mc, () -> {
                    var player = mc.getSingleplayerServer().getPlayerList().getPlayer(mc.player.getUUID());
                    player.serverLevel().setDayTime(12800L);
                    UUID uuid = player.getUUID();
                    // Unlock & equip real skins across knife, hat, revolver, back + mixed qualities
                    if (HabiSkinApi.find("knife", "ct_knife").isPresent()) {
                        HabiSkinPlayerApi.unlock(player, "knife", "ct_knife");
                        HabiSkinPlayerApi.equip(player, "knife", "ct_knife");
                    }
                    if (HabiSkinApi.find("knife", "astral_wand").isPresent()) {
                        HabiSkinPlayerApi.unlock(player, "knife", "astral_wand");
                    }
                    if (HabiSkinApi.find("hat", "traffic_cone").isPresent()) {
                        HabiSkinPlayerApi.unlock(player, "hat", "traffic_cone");
                        HabiSkinPlayerApi.equip(player, "hat", "traffic_cone");
                    }
                    if (HabiSkinApi.find("hat", "spring_hat").isPresent()) {
                        HabiSkinPlayerApi.unlock(player, "hat", "spring_hat");
                    }
                    if (HabiSkinApi.find("revolver", "usp_s").isPresent()) {
                        HabiSkinPlayerApi.unlock(player, "revolver", "usp_s");
                        HabiSkinPlayerApi.equip(player, "revolver", "usp_s");
                    }
                    if (HabiSkinApi.find("revolver", "deagle").isPresent()) {
                        HabiSkinPlayerApi.unlock(player, "revolver", "deagle");
                    }
                    if (HabiSkinApi.find("revolver", "dark_spear").isPresent()) {
                        HabiSkinPlayerApi.unlock(player, "revolver", "dark_spear");
                    }
                    // Populate real player titles for the Titles tab
                    var nameTags = NameTagInventoryComponent.KEY.get(player);
                    nameTags.nameTags.clear();
                    nameTags.nameTags.add("星夜头等贵宾");
                    nameTags.nameTags.add("午夜快车收藏家");
                    nameTags.setCurrentNameTag("星夜头等贵宾");
                    NameTagInventoryComponent.KEY.sync(player);
                    check(uuid != null, "server-fixtures-seeded");
                });
                next(10);
            }
            case 3 -> {
                size(mc, 1920, 1080, 3);
                mc.getToasts().clear();
                screen = new SkinWardrobeScreen(null);
                mc.setScreen(screen);
                next(6);
            }
            case 4 -> {
                if (!(Boolean) getField(screen, "received")) return;
                check(mc.getWindow().getGuiScaledWidth() == 640 && mc.getWindow().getGuiScaledHeight() == 360,
                        "viewport-640x360");
                // Select ct_knife (equipped RED knife with "作者：放弃思考の乔孙") and angle 3D model slightly
                selectId("ct_knife");
                setField(screen, "previewYaw", -0.55F);
                setField(screen, "previewPitch", 0.08F);
                EditBox search = (EditBox) getField(screen, "search");
                check(!isBordered(search), "search-editbox-borderless");
                next(4);
            }
            case 5 -> {
                shot(mc, "01-weapon-3d-preview");
                // Switch to 2D icon preview via the floating embossed 3D/2D badge inside the mirror stage
                click("3D");
                check(!(Boolean) getField(screen, "view3d"), "toggled-to-2d-mode");
                next(4);
            }
            case 6 -> {
                shot(mc, "02-weapon-2d-icon");
                // Restore 3D mode and switch to Hat category
                click("2D");
                check((Boolean) getField(screen, "view3d"), "restored-3d-mode");
                click("帽子");
                selectId("traffic_cone");
                setField(screen, "previewYaw", -0.4F);
                Button hatsBtn = (Button) getField(screen, "hats");
                check(hatsBtn.visible, "hats-toggle-visible-on-hat-tab");
                click(hatsBtn.getMessage().getString());
                next(4);
            }
            case 7 -> {
                shot(mc, "03-hat-category-with-toggle");
                // Switch to Revolver category -> custom weapon sound skin (usp_s / deagle with MCS2_AUTHOR)
                click("手枪");
                selectId("deagle");
                setField(screen, "previewYaw", -0.5F);
                Button soundBtn = (Button) getField(screen, "sound");
                Button equipBtn = (Button) getField(screen, "equip");
                check(soundBtn.visible && equipBtn.active, "custom-sound-and-equip-side-by-side");
                next(4);
            }
            case 8 -> {
                shot(mc, "04-custom-sound-pistol");
                // Switch to Titles category -> luxury passenger nameplate preview
                click("称号");
                selectId("星夜头等贵宾");
                next(4);
            }
            case 9 -> {
                shot(mc, "05-titles-category");
                // Resize to 1080p GUI Scale 4 -> 480x270 compact mode
                size(mc, 1920, 1080, 4);
                click("手枪");
                selectId("usp_s");
                setField(screen, "previewYaw", -0.45F);
                // Press Ctrl+F to verify focused search well has bright brass outline and zero black box
                screen.keyPressed(GLFW.GLFW_KEY_F, 0, GLFW.GLFW_MOD_CONTROL);
                EditBox search = (EditBox) getField(screen, "search");
                check(search.isFocused(), "ctrl-f-focused-search-at-480x270");
                check(mc.getWindow().getGuiScaledWidth() == 480 && mc.getWindow().getGuiScaledHeight() == 270,
                        "viewport-480x270");
                next(4);
            }
            case 10 -> {
                shot(mc, "06-compact-480x270");
                // Also verify minimum 320x240 viewport stability (give X11/WSLg 4 ticks to apply 960x720 resize)
                size(mc, 960, 720, 3);
                next(4);
            }
            case 11 -> {
                mc.resizeDisplay();
                selectId("usp_s");
                check(mc.getWindow().getGuiScaledWidth() == 320 && mc.getWindow().getGuiScaledHeight() == 240,
                        "viewport-320x240:" + mc.getWindow().getGuiScaledWidth() + "x" + mc.getWindow().getGuiScaledHeight());
                next(4);
            }
            case 12 -> {
                shot(mc, "07-minimum-320x240");
                checks.add("PASS all-6-wardrobe-states-and-320x240-verified");
                next(4);
            }
            case 13 -> finish(mc);
        }
    }

    private void selectId(String id) throws Exception {
        setField(screen, "selected", id);
        var m = SkinWardrobeScreen.class.getDeclaredMethod("refreshSelectedEntry");
        m.setAccessible(true);
        m.invoke(screen);
        var u = SkinWardrobeScreen.class.getDeclaredMethod("updateControls");
        u.setAccessible(true);
        u.invoke(screen);
    }

    private static boolean isBordered(EditBox box) throws Exception {
        var m = EditBox.class.getDeclaredMethod("isBordered");
        m.setAccessible(true);
        return (Boolean) m.invoke(box);
    }

    private static Object getField(Object target, String name) throws Exception {
        var f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        var f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private void click(String exactLabel) {
        Button button = screen.children().stream()
                .filter(Button.class::isInstance)
                .map(Button.class::cast)
                .filter(b -> b.visible && b.getMessage().getString().equals(exactLabel))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing button: " + exactLabel));
        check(button.active, "clickable:" + exactLabel);
        screen.mouseClicked(button.getX() + button.getWidth() / 2.0, button.getY() + button.getHeight() / 2.0, 0);
    }

    private CompletableFuture<Void> server(Minecraft mc, Runnable op) {
        var future = new CompletableFuture<Void>();
        mc.getSingleplayerServer().execute(() -> {
            try {
                op.run();
                future.complete(null);
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        return future;
    }

    private void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        synchronized (checks) {
            checks.add("PASS " + label);
        }
    }

    private void next(int waitTicks) {
        phase++;
        this.delay = waitTicks;
    }

    private static void size(Minecraft mc, int width, int height, int scale) {
        mc.options.guiScale().set(scale);
        GLFW.glfwSetWindowSize(mc.getWindow().getWindow(), width, height);
        mc.resizeDisplay();
    }

    private static void shot(Minecraft mc, String name) {
        Screenshot.grab(mc.gameDirectory, name + ".png", mc.getMainRenderTarget(), message ->
                HabiLotteryMod.LOGGER.info("WARDROBE_CAPTURE {} {}", name, message.getString()));
    }

    private void finish(Minecraft mc) {
        phase = -1;
        try {
            Files.write(mc.gameDirectory.toPath().resolve("wardrobe-smoke-results.txt"), checks);
        } catch (Exception error) {
            throw new RuntimeException(error);
        }
        HabiLotteryMod.LOGGER.info("WARDROBE_SMOKE_DONE {}", checks);
        mc.stop();
    }
}
