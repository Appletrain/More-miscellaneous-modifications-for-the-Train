package com.habitrain.lottery.mixin.client;

import com.habitrain.lottery.client.record.MatchRecordClient;
import com.habitrain.lottery.client.record.MatchRecordsDetailView;
import com.habitrain.lottery.client.record.MatchRecordsNearbyTableBar;
import com.habitrain.lottery.client.record.MatchReplayTableBridge;
import net.exmo.sre.record.MatchRecord;
import net.exmo.sre.record.client.ClientMatchRecordCache;
import net.exmo.sre.record.client.MatchRecordsScreen;
import net.exmo.sre.record.client.VoyageLedgerArt;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Integrates {@code habitrain_lottery}'s detail-mode toggle capsule, structured economy/task
 * settlement band, docked collapsible nearby-replay-table bar, and procedural chamfered brass
 * 3D-replay / video-export dock buttons into {@link MatchRecordsScreen} (zero vanilla MC stone widgets).
 */
@Mixin(MatchRecordsScreen.class)
public abstract class MatchRecordsScreenMixin extends Screen implements MatchRecordClient.Status {

    @Shadow(remap = false)
    private String selectedMatchId;

    @Shadow(remap = false)
    private int selectedIndex;

    @Shadow(remap = false)
    private MatchRecord selectedRecord;

    @Shadow(remap = false)
    private int detailScrollOffset;

    @Shadow(remap = false)
    private int listScrollOffset;

    @Shadow(remap = false)
    private void rebuildDetailLines() {
    }

    @Shadow(remap = false)
    private void selectIndex(int index) {
    }

    @Shadow(remap = false)
    public abstract void showRecord(MatchRecord record);

    @Unique
    private boolean habi$showAllDetails = false;

    @Unique
    private boolean habi$recordUnavailable = false;

    @Unique
    private final MatchRecordsNearbyTableBar habi$nearbyTableBar = new MatchRecordsNearbyTableBar();

    @Unique
    private int habi$viewBtnX, habi$viewBtnY, habi$viewBtnW, habi$viewBtnH;

    @Unique
    private int habi$exportBtnX, habi$exportBtnY, habi$exportBtnW, habi$exportBtnH;

    protected MatchRecordsScreenMixin(Component title) {
        super(title);
    }

    @Unique
    private MatchRecordsScreen habi$self() {
        return (MatchRecordsScreen) (Object) this;
    }

    @Inject(method = "init", at = @At("HEAD"))
    private void habi$refreshOnFirstOpen(CallbackInfo ci) {
        if (this.selectedMatchId == null && this.selectedIndex < 0) {
            ClientMatchRecordCache.resetWindows();
        }
        habi$self().setDetailToggleHintInstalled(true);
    }

    @Inject(method = "init", at = @At("RETURN"))
    private void habi$syncSlotsOnInit(CallbackInfo ci) {
        habi$syncSlotGeometry();
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void habi$prepareDynamicSlots(GuiGraphics g, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        habi$syncSlotGeometry();
    }

    @Unique
    private void habi$syncSlotGeometry() {
        MatchRecordsScreen screen = habi$self();
        screen.setDetailToggleHintInstalled(true);
        screen.setTopBannerSlotHeight(this.habi$nearbyTableBar.desiredSlotHeight());

        boolean compact = screen.isCompactLayout();
        if (this.selectedMatchId != null && this.selectedRecord != null) {
            screen.setVerdictRightReservedWidth(
                    MatchRecordsDetailView.computeReservedRightWidth(this.font, compact));
        } else {
            screen.setVerdictRightReservedWidth(0);
        }

        Component viewLabel = Component.translatableWithFallback(
                "screen.habitrain_core.replay_history.view_button", "查看 3D 回放");
        Component exportLabel = Component.translatableWithFallback(
                "screen.habitrain_core.replay_history.export", "导出视频");

        int btnH = compact ? 16 : 18;
        int gap = compact ? 5 : 6;
        int viewPad = compact ? 14 : 20;
        int exportPad = compact ? 12 : 16;

        habi$viewBtnW = Math.max(compact ? 68 : 82, this.font.width(viewLabel) + viewPad);
        habi$exportBtnW = Math.max(compact ? 54 : 64, this.font.width(exportLabel) + exportPad);
        habi$viewBtnH = habi$exportBtnH = btnH;

        int dockRight = screen.getActionDockX() + screen.getActionDockW();
        int btnY = screen.getActionDockY() + (screen.getActionDockH() - btnH) / 2;

        habi$exportBtnX = dockRight - habi$exportBtnW;
        habi$exportBtnY = btnY;
        habi$viewBtnX = habi$exportBtnX - gap - habi$viewBtnW;
        habi$viewBtnY = btnY;

        screen.setActionDockReservedWidth(habi$viewBtnW + gap + habi$exportBtnW);
    }

    @Unique
    private void habi$openReplay(boolean export) {
        if (this.minecraft != null && this.selectedMatchId != null) {
            this.minecraft.setScreen(MatchReplayTableBridge.openReplay(this, this.selectedMatchId, export));
        }
    }

    @Inject(method = "rebuildDetailLines", at = @At("HEAD"), remap = false)
    private void habi$configureDetailExtension(CallbackInfo ci) {
        MatchRecordsScreen screen = habi$self();
        screen.setRecordUnavailableState(this.habi$recordUnavailable);
        MatchRecordsDetailView.applyExtensionToScreen(screen, this.selectedRecord, this.habi$showAllDetails);
    }

    @Override
    public void habitrain$acceptRecord(MatchRecord record) {
        if (record != null && record.matchId != null && record.matchId.equals(this.selectedMatchId)) {
            this.habi$recordUnavailable = false;
            habi$self().setRecordUnavailableState(false);
            this.showRecord(record);
        }
    }

    @Override
    public void habitrain$recordUnavailable(String matchId) {
        if (matchId != null && matchId.equals(this.selectedMatchId) && this.selectedRecord == null) {
            this.habi$recordUnavailable = true;
            habi$self().setRecordUnavailableState(true);
            this.rebuildDetailLines();
        }
    }

    @Inject(method = "selectIndex", at = @At("HEAD"), remap = false)
    private void habi$clearLoadError(int index, CallbackInfo ci) {
        this.habi$recordUnavailable = false;
        habi$self().setRecordUnavailableState(false);
    }

    @Inject(method = "triggerRefresh", at = @At("HEAD"), remap = false)
    private void habi$clearErrorOnRefresh(CallbackInfo ci) {
        this.habi$recordUnavailable = false;
    }

    @Inject(method = "retrySelectedRecord", at = @At("HEAD"), remap = false)
    private void habi$clearErrorOnRetry(CallbackInfo ci) {
        this.habi$recordUnavailable = false;
    }

    @Inject(method = "onWindowUpdated", at = @At("RETURN"), remap = false)
    private void habi$selectWhenPageArrives(CallbackInfo ci) {
        var summary = ClientMatchRecordCache.getAt(this.selectedIndex);
        if (summary != null && summary.matchId != null && !summary.matchId.equals(this.selectedMatchId)) {
            this.selectIndex(this.selectedIndex);
        }
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void habi$renderLedgerExtensions(
            GuiGraphics guiGraphics,
            int mouseX,
            int mouseY,
            float partialTick,
            CallbackInfo ci
    ) {
        MatchRecordsScreen screen = habi$self();

        // 1) Verdict Plaque right-side detail mode toggle capsule
        MatchRecordsDetailView.renderToggleButton(
                guiGraphics,
                this.font,
                this.selectedMatchId,
                this.selectedRecord,
                screen,
                mouseX,
                mouseY,
                this.habi$showAllDetails
        );

        // 2) Integrated Bottom Action Dock right-side custom chamfered brass buttons
        boolean hasSelection = this.selectedMatchId != null;
        boolean viewHov = habi$isInButton(mouseX, mouseY, habi$viewBtnX, habi$viewBtnY, habi$viewBtnW, habi$viewBtnH);
        boolean exportHov = habi$isInButton(mouseX, mouseY, habi$exportBtnX, habi$exportBtnY, habi$exportBtnW, habi$exportBtnH);

        String viewLabel = Component.translatableWithFallback(
                "screen.habitrain_core.replay_history.view_button", "查看 3D 回放").getString();
        String exportLabel = Component.translatableWithFallback(
                "screen.habitrain_core.replay_history.export", "导出视频").getString();

        VoyageLedgerArt.drawChamferedButton(
                guiGraphics, this.font,
                habi$viewBtnX, habi$viewBtnY, habi$viewBtnW, habi$viewBtnH,
                viewLabel, VoyageLedgerArt.ButtonStyle.PRIMARY, hasSelection, viewHov
        );
        VoyageLedgerArt.drawChamferedButton(
                guiGraphics, this.font,
                habi$exportBtnX, habi$exportBtnY, habi$exportBtnW, habi$exportBtnH,
                exportLabel, VoyageLedgerArt.ButtonStyle.SECONDARY, hasSelection, exportHov
        );

        // 3) Collapsible nearby 3D replay table live-sync strip docked beneath top nameplate
        this.habi$nearbyTableBar.render(guiGraphics, this.font, screen, mouseX, mouseY);

        // 4) Action dock tooltips (shown even in disabled state so players understand selection requirement)
        if (viewHov) {
            Component tip = hasSelection
                    ? Component.translatableWithFallback(
                            "screen.habitrain_core.replay_history.view_tip", "在 3D 沙盘场景中完整回放所选班次")
                    : Component.translatableWithFallback(
                            "screen.habitrain_lottery.records.action_disabled_tip", "请先在左侧选择一趟历史班次");
            guiGraphics.renderTooltip(this.font, tip, mouseX, mouseY);
        } else if (exportHov) {
            Component tip = hasSelection
                    ? Component.translatableWithFallback(
                            "screen.habitrain_core.replay_history.export_tip", "将所选班次导出为视频文件")
                    : Component.translatableWithFallback(
                            "screen.habitrain_lottery.records.action_disabled_tip", "请先在左侧选择一趟历史班次");
            guiGraphics.renderTooltip(this.font, tip, mouseX, mouseY);
        }
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void habi$handleExtensionClicks(
            double mouseX,
            double mouseY,
            int button,
            CallbackInfoReturnable<Boolean> cir
    ) {
        MatchRecordsScreen screen = habi$self();
        if (this.habi$nearbyTableBar.mouseClicked(
                this,
                this.minecraft,
                this.font,
                screen,
                mouseX,
                mouseY,
                button
        )) {
            cir.setReturnValue(true);
            return;
        }
        if (button != 0) {
            return;
        }
        if (MatchRecordsDetailView.isClickOnToggleButton(
                this.font,
                this.selectedMatchId,
                this.selectedRecord,
                screen,
                mouseX,
                mouseY
        )) {
            this.habi$toggleDetailMode();
            cir.setReturnValue(true);
            return;
        }
        if (habi$isInButton(mouseX, mouseY, habi$viewBtnX, habi$viewBtnY, habi$viewBtnW, habi$viewBtnH)) {
            if (this.selectedMatchId != null) {
                habi$playClick();
                habi$openReplay(false);
            }
            cir.setReturnValue(true);
            return;
        }
        if (habi$isInButton(mouseX, mouseY, habi$exportBtnX, habi$exportBtnY, habi$exportBtnW, habi$exportBtnH)) {
            if (this.selectedMatchId != null) {
                habi$playClick();
                habi$openReplay(true);
            }
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseDragged", at = @At("HEAD"), cancellable = true)
    private void habi$dragNearbyTableBar(
            double mouseX,
            double mouseY,
            int button,
            double dragX,
            double dragY,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (this.habi$nearbyTableBar.mouseDragged(this.font, habi$self(), mouseX, mouseY, button)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseReleased", at = @At("HEAD"), cancellable = true)
    private void habi$releaseNearbyTableBar(
            double mouseX,
            double mouseY,
            int button,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (this.habi$nearbyTableBar.mouseReleased(this.font, habi$self(), mouseX, mouseY, button)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void habi$hotkeyDetailToggle(
            int keyCode,
            int scanCode,
            int modifiers,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (keyCode == GLFW.GLFW_KEY_R) {
            this.habi$recordUnavailable = false;
        } else if (this.selectedRecord != null && MatchRecordsDetailView.isToggleHotkey(keyCode)) {
            this.habi$toggleDetailMode();
            cir.setReturnValue(true);
        }
    }

    @Unique
    private void habi$toggleDetailMode() {
        this.habi$showAllDetails = !this.habi$showAllDetails;
        this.detailScrollOffset = 0;
        habi$self().resetDetailScroll();
        habi$playClick();
        this.rebuildDetailLines();
    }

    @Unique
    private void habi$playClick() {
        if (this.minecraft != null) {
            this.minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
        }
    }

    @Unique
    private static boolean habi$isInButton(double mx, double my, int x, int y, int w, int h) {
        return w > 0 && h > 0 && mx >= x && mx < x + w && my >= y && my < y + h;
    }
}

