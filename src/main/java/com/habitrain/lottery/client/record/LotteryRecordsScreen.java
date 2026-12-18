package com.habitrain.lottery.client.record;

import net.minecraft.network.chat.Component;

import net.exmo.sre.record.MatchRecord;
import net.exmo.sre.record.client.ClientMatchRecordCache;
import net.exmo.sre.record.client.MatchRecordsScreen;
import net.exmo.sre.record.client.VoyageLedgerArt;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import org.lwjgl.glfw.GLFW;

/**
 * Integrates {@code habitrain_lottery}'s detail-mode toggle capsule, structured economy/task
 * settlement band, docked collapsible nearby-replay-table bar, and procedural chamfered brass
 * 3D-replay / video-export dock buttons into {@link MatchRecordsScreen} (zero vanilla MC stone widgets).
 */
public final class LotteryRecordsScreen extends MatchRecordsScreen implements MatchRecordClient.Status {
    private LotteryRecordsScreen(Screen parent) { super(parent); }
    private LotteryRecordsScreen(MatchRecord record) { super(record); }

    public static void register() {
        MatchRecordsScreen.installFactory(new MatchRecordsScreen.Factory() {
            public MatchRecordsScreen open(Screen parent) { return new LotteryRecordsScreen(parent); }
            public MatchRecordsScreen openRecord(MatchRecord record) { return new LotteryRecordsScreen(record); }
        });
    }

    private boolean showAllDetails = false;

    private boolean recordUnavailable = false;

    private final MatchRecordsNearbyTableBar nearbyTableBar = new MatchRecordsNearbyTableBar();

    private int viewBtnX, viewBtnY, viewBtnW, viewBtnH;

    private int exportBtnX, exportBtnY, exportBtnW, exportBtnH;

    @Override protected void init() {
        if (selectedMatchId == null && selectedIndex < 0) ClientMatchRecordCache.resetWindows();
        setDetailToggleHintInstalled(true);
        super.init();
        syncSlotGeometry();
    }

    private void syncSlotGeometry() {
        MatchRecordsScreen screen = this;
        screen.setDetailToggleHintInstalled(true);
        screen.setTopBannerSlotHeight(this.nearbyTableBar.desiredSlotHeight());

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

        viewBtnW = Math.max(compact ? 68 : 82, this.font.width(viewLabel) + viewPad);
        exportBtnW = Math.max(compact ? 54 : 64, this.font.width(exportLabel) + exportPad);
        viewBtnH = exportBtnH = btnH;

        int dockRight = screen.getActionDockX() + screen.getActionDockW();
        int btnY = screen.getActionDockY() + (screen.getActionDockH() - btnH) / 2;

        exportBtnX = dockRight - exportBtnW;
        exportBtnY = btnY;
        viewBtnX = exportBtnX - gap - viewBtnW;
        viewBtnY = btnY;

        screen.setActionDockReservedWidth(viewBtnW + gap + exportBtnW);
    }

    private void openReplay(boolean export) {
        if (this.minecraft != null && this.selectedMatchId != null) {
            this.minecraft.setScreen(MatchReplayTableBridge.openReplay(this, this.selectedMatchId, export));
        }
    }

    @Override protected void rebuildDetailLines() {
        MatchRecordsScreen screen = this;
        screen.setRecordUnavailableState(this.recordUnavailable);
        MatchRecordsDetailView.applyExtensionToScreen(screen, this.selectedRecord, this.showAllDetails);
        super.rebuildDetailLines();
    }

    @Override
    public void habitrain$acceptRecord(MatchRecord record) {
        if (record != null && record.matchId != null && record.matchId.equals(this.selectedMatchId)) {
            this.recordUnavailable = false;
            this.setRecordUnavailableState(false);
            this.showRecord(record);
        }
    }

    @Override
    public void habitrain$recordUnavailable(String matchId) {
        if (matchId != null && matchId.equals(this.selectedMatchId) && this.selectedRecord == null) {
            this.recordUnavailable = true;
            this.setRecordUnavailableState(true);
            this.rebuildDetailLines();
        }
    }

    @Override protected void selectIndex(int index) {
        this.recordUnavailable = false;
        this.setRecordUnavailableState(false);
        super.selectIndex(index);
    }

    @Override public void triggerRefresh() {
        this.recordUnavailable = false;
        super.triggerRefresh();
    }

    @Override public void retrySelectedRecord() {
        this.recordUnavailable = false;
        super.retrySelectedRecord();
    }

    @Override public void onWindowUpdated() {
        super.onWindowUpdated();
        var summary = ClientMatchRecordCache.getAt(this.selectedIndex);
        if (summary != null && summary.matchId != null && !summary.matchId.equals(this.selectedMatchId)) {
            this.selectIndex(this.selectedIndex);
        }
    }

    @Override public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        syncSlotGeometry();
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        MatchRecordsScreen screen = this;

        // 1) Verdict Plaque right-side detail mode toggle capsule
        MatchRecordsDetailView.renderToggleButton(
                guiGraphics,
                this.font,
                this.selectedMatchId,
                this.selectedRecord,
                screen,
                mouseX,
                mouseY,
                this.showAllDetails
        );

        // 2) Integrated Bottom Action Dock right-side custom chamfered brass buttons
        boolean hasSelection = this.selectedMatchId != null;
        boolean viewHov = isInButton(mouseX, mouseY, viewBtnX, viewBtnY, viewBtnW, viewBtnH);
        boolean exportHov = isInButton(mouseX, mouseY, exportBtnX, exportBtnY, exportBtnW, exportBtnH);

        String viewLabel = Component.translatableWithFallback(
                "screen.habitrain_core.replay_history.view_button", "查看 3D 回放").getString();
        String exportLabel = Component.translatableWithFallback(
                "screen.habitrain_core.replay_history.export", "导出视频").getString();

        VoyageLedgerArt.drawChamferedButton(
                guiGraphics, this.font,
                viewBtnX, viewBtnY, viewBtnW, viewBtnH,
                viewLabel, VoyageLedgerArt.ButtonStyle.PRIMARY, hasSelection, viewHov
        );
        VoyageLedgerArt.drawChamferedButton(
                guiGraphics, this.font,
                exportBtnX, exportBtnY, exportBtnW, exportBtnH,
                exportLabel, VoyageLedgerArt.ButtonStyle.SECONDARY, hasSelection, exportHov
        );

        // 3) Collapsible nearby 3D replay table live-sync strip docked beneath top nameplate
        this.nearbyTableBar.render(guiGraphics, this.font, screen, mouseX, mouseY);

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

    @Override public boolean mouseClicked(double mouseX, double mouseY, int button) {
        MatchRecordsScreen screen = this;
        if (this.nearbyTableBar.mouseClicked(
                this,
                this.minecraft,
                this.font,
                screen,
                mouseX,
                mouseY,
                button
        )) {
            return true;
        }
        if (button != 0) {
            return super.mouseClicked(mouseX, mouseY, button);
        }
        if (MatchRecordsDetailView.isClickOnToggleButton(
                this.font,
                this.selectedMatchId,
                this.selectedRecord,
                screen,
                mouseX,
                mouseY
        )) {
            this.toggleDetailMode();
            return true;
        }
        if (isInButton(mouseX, mouseY, viewBtnX, viewBtnY, viewBtnW, viewBtnH)) {
            if (this.selectedMatchId != null) {
                playClick();
                openReplay(false);
            }
            return true;
        }
        if (isInButton(mouseX, mouseY, exportBtnX, exportBtnY, exportBtnW, exportBtnH)) {
            if (this.selectedMatchId != null) {
                playClick();
                openReplay(true);
            }
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (this.nearbyTableBar.mouseDragged(this.font, this, mouseX, mouseY, button)) {
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (this.nearbyTableBar.mouseReleased(this.font, this, mouseX, mouseY, button)) {
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_R) {
            this.recordUnavailable = false;
        } else if (this.selectedRecord != null && MatchRecordsDetailView.isToggleHotkey(keyCode)) {
            this.toggleDetailMode();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void toggleDetailMode() {
        this.showAllDetails = !this.showAllDetails;
        this.detailScrollOffset = 0;
        this.resetDetailScroll();
        playClick();
        this.rebuildDetailLines();
    }

    private void playClick() {
        if (this.minecraft != null) {
            this.minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
        }
    }

    private static boolean isInButton(double mx, double my, int x, int y, int w, int h) {
        return w > 0 && h > 0 && mx >= x && mx < x + w && my >= y && my < y + h;
    }
}

