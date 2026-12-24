package com.habitrain.lottery.client.gui;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.api.bridge.LotteryPublicQueryAndSkinApi;
import com.habitrain.lottery.api.skin.HabiSkinApi;
import com.habitrain.lottery.api.skin.SkinCardText;
import com.habitrain.lottery.api.skin.SkinItems;
import com.habitrain.lottery.api.skin.SkinQuality;
import com.habitrain.lottery.api.skin.SkinSounds;
import com.habitrain.lottery.api.skin.client.SkinPreviewContext;
import com.habitrain.lottery.api.skin.client.SkinSoundPreferences;
import com.habitrain.lottery.client.SkinClient;
import com.habitrain.lottery.client.WardrobeExtras;
import com.habitrain.lottery.client.gui.WardrobeChrome.ButtonRole;
import com.habitrain.lottery.skin.SkinNetwork;
import com.mojang.blaze3d.systems.RenderSystem;
import io.wifi.starrailexpress.client.util.ClientKeyEdgeGuard;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * First-Class Dressing Trunk &amp; 3D Showcase ({@code 贵宾试衣箱 / 行装陈列柜}).
 *
 * <p>Browsing is local; equipped state and weapon sound preferences are strictly server-authoritative.</p>
 */
public final class SkinWardrobeScreen extends Screen {
    private static final String[] TYPES = {"knife", "revolver", "bat", "grenade", "hat", "back", "title"};
    private static final ItemStack NAME_TAG_ICON = new ItemStack(Items.NAME_TAG);
    private static final ItemStack BARRIER_ICON = new ItemStack(Items.BARRIER);
    public static void clearArtCache() {
        com.habitrain.lottery.client.asset.SkinIconResolver.clearCache();
    }

    /** Drag sensitivities per pixel; pitch is clamped so the model never flips over. */
    private static final float YAW_SENSITIVITY = 0.03F, PITCH_SENSITIVITY = 0.02F, PITCH_LIMIT = 1.4F;

    private final Screen parent;
    private final SkinPreviewContext.Session previewSession = new SkinPreviewContext.Session();
    private com.habitrain.lottery.api.skin.client.asset.ScopeToken uiIconScope;
    private com.habitrain.lottery.api.skin.client.asset.ScopeToken ui3dScope;
    private String active3dEntry;
    private final List<TileButton> cards = new ArrayList<>();
    private final List<ActionButton> tabs = new ArrayList<>();
    private List<Entry> catalog = List.of(), visible = List.of();
    private WardrobeLayout layout;
    private EditBox search;
    private int searchWellX, searchWellY, searchWellW, searchWellH;
    private int badgeX, badgeY, badgeW, badgeH;
    private ActionButton equip, previous, next, filterButton, sortButton, hats, reload, view, sound, closeButton, backButton;
    private AbstractWidget extensionAction;
    private ResourceLocation extensionSelection;
    private int typeIndex, page, filter;
    private boolean sortByName, received, initialized;
    /** The third-person model is the default preview; 2D keeps the flat skin icon. */
    private boolean view3d = true, dragging;
    private float previewYaw, previewPitch;
    private String query = "", selected = "default", pendingType, pendingId;
    private String pendingSoundType, pendingSoundId;
    private boolean pendingSoundEnabled;
    private long pendingSoundAt;
    private String titleEquipped = "";
    private List<String> knownTitles = List.of();
    private long openedAt = -1L, requestAt, pendingAt;
    private int attempts;
    private long ownedCount, totalCount;
    private Entry cachedSelectedEntry;
    private String noticeKey = "loading";
    private Component notice = text("loading");

    private record Entry(String id, Component name, boolean owned, boolean equipped,
                         boolean available, int color, ItemStack icon, SkinQuality quality,
                         ResourceLocation flatIcon) {}

    public SkinWardrobeScreen(Screen parent) {
        super(text("title"));
        this.parent = parent;
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("screen.habitrain_lottery.wardrobe." + key, args);
    }

    private void setNotice(String key) {
        this.noticeKey = key;
        this.notice = text(key);
    }

    private String type() { return TYPES[typeIndex]; }
    private boolean titles() { return "title".equals(type()); }
    private Component category(String type) {
        return "title".equals(type) ? text("titles") : Component.translatable("skin.habitrain_lottery.type." + type);
    }

    /**
     * Display name for one skin id.
     *
     * <p>The current key is {@code skin.habitrain_lottery.<type>.<id>}; extensions
     * written for API v1 used the upstream {@code screen.sre.skins.<type>.<id>.name}
     * key instead, which left every v1 skin showing its raw id in this wardrobe.
     * The legacy key is probed second so old translations keep working (audit F-06).</p>
     */
    static Component skinName(String type, String id) {
        String key = "skin.habitrain_lottery." + type + "." + id;
        return Language.getInstance().has(key)
                ? Component.translatable(key)
                : legacySkinName(type, id);
    }

    /** {@code screen.sre.skins.<type>.<id>.name} when translated, otherwise the raw id. */
    private static Component legacySkinName(String type, String id) {
        String key = "screen.sre.skins." + type + "." + id + ".name";
        return Language.getInstance().has(key)
                ? Component.translatable(key)
                : Component.literal(id);
    }

    /** The legacy v1 description key, when the installed language file still defines it. */
    private static Component legacySkinDescription(String type, String id) {
        String key = "screen.sre.skins." + type + "." + id + ".desc";
        return Language.getInstance().has(key)
                ? Component.translatable(key)
                : Component.empty();
    }

    @Override
    protected void init() {
        if (openedAt < 0L) openedAt = Util.getMillis();
        layout = WardrobeLayout.of(width, height);
        cards.clear();
        tabs.clear();
        extensionAction = null;
        extensionSelection = null;

        int x = layout.gridX();
        int totalW = layout.innerWidth();

        // 1) Header controls: fixed chamfered brass close button [×] + optional side-by-side hats mode button
        int headerBtnY = layout.y() + (layout.headerHeight() - 16) / 2;
        closeButton = action(layout.right() - layout.padX() - 18, headerBtnY, 18, 16,
                Component.literal("\u00D7"), ButtonRole.HEADER_CLOSE, b -> onClose());
        closeButton.setTooltip(Tooltip.create(text("close")));

        int hatsW = Math.min(104, Math.max(82, totalW / 4));
        hats = action(closeButton.getX() - 5 - hatsW, headerBtnY, hatsW, 16,
                text("hats.0"), ButtonRole.HEADER_HATS, b -> {
                    WardrobeExtras.cycleHatMode();
                    updateControls();
                });
        hats.setTooltip(Tooltip.create(text("hats.hint")));

        // 2) Seven continuous brass-trimmed trunk-tag category tabs (pixel-exact span without right-edge gap)
        int tabGap = 3;
        for (int i = 0; i < TYPES.length; i++) {
            final int index = i;
            int tx0 = x + i * (totalW + tabGap) / TYPES.length;
            int tx1 = x + (i + 1) * (totalW + tabGap) / TYPES.length - tabGap;
            tabs.add(action(tx0, layout.tabsY(), Math.max(24, tx1 - tx0), layout.tabHeight(),
                    category(TYPES[i]), ButtonRole.CATEGORY_TAB, b -> {
                        typeIndex = index;
                        page = 0;
                        selected = "default";
                        refreshCatalog();
                        // Start at the rear when entering back cosmetics; dragging still rotates freely.
                        previewYaw = "back".equals(type()) ? 9.0F : 0.0F;
                        previewPitch = 0.0F;
                    }));
        }

        // 3) Recessed deep-midnight search well + chamfered capsule filter/sort controls
        int controlWidth = Math.min(86, Math.max(58, totalW / 5));
        searchWellX = x;
        searchWellY = layout.toolbarY();
        searchWellW = Math.max(72, totalW - 2 * controlWidth - 8);
        searchWellH = layout.toolbarHeight();

        // Keep EditBox instance alive while typing; borderless so vanilla never draws a pure-black box.
        boolean wasFocused = search != null && search.isFocused();
        search = new EditBox(font, searchWellX + 18, searchWellY + (searchWellH - 8) / 2,
                Math.max(36, searchWellW - 34), 10, text("search"));
        search.setBordered(false);
        search.setMaxLength(100);
        search.setHint(text("search").copy().withColor(0xFF6B758E));
        search.setTextColor(WardrobeChrome.TEXT_CHAMPAGNE);
        search.setValue(query);
        search.setResponder(value -> {
            query = value;
            page = 0;
            refreshCatalog();
        });
        addRenderableWidget(search);
        if (wasFocused) setFocused(search);

        filterButton = action(searchWellX + searchWellW + 4, searchWellY, controlWidth, searchWellH,
                text("filter.0"), ButtonRole.TOOLBAR_FILTER, b -> {
                    filter = (filter + 1) % 3;
                    page = 0;
                    refreshCatalog();
                });
        sortButton = action(searchWellX + searchWellW + controlWidth + 8, searchWellY,
                totalW - searchWellW - controlWidth - 8, searchWellH,
                text("sort.quality"), ButtonRole.TOOLBAR_SORT, b -> {
                    sortByName = !sortByName;
                    page = 0;
                    refreshCatalog();
                });

        // 4) Right 3D Showcase Cabinet controls: primary Equip button, secondary Sound toggle, floating 3D/2D badge
        int actionY = layout.gridY() + layout.contentHeight() - 24;
        equip = action(layout.detailX() + 8, actionY, layout.detailWidth() - 16, 18,
                text("equip"), ButtonRole.EQUIP_PRIMARY, b -> equipSelected());

        sound = action(layout.detailX() + 8, actionY, layout.detailWidth() - 16, 18,
                text("sound.on"), ButtonRole.SOUND_TOGGLE, b -> {
                    Entry entry = selectedEntry();
                    if (!sound.active || entry == null) return;
                    boolean enabled = !SkinSoundPreferences.isEnabled(type(), entry.id());
                    if (SkinSoundPreferences.requestEnabled(type(), entry.id(), enabled)) {
                        pendingSoundType = type();
                        pendingSoundId = entry.id();
                        pendingSoundEnabled = enabled;
                        pendingSoundAt = Util.getMillis();
                        setNotice("saving");
                    } else {
                        setNotice("sound.save_failed");
                    }
                    updateControls();
                });
        sound.setTooltip(Tooltip.create(text("sound.hint")));

        view = action(layout.detailX() + layout.detailWidth() - 44, layout.gridY() + 35, 34, 14,
                text("view.3d"), ButtonRole.VIEW_BADGE, b -> {
                    view3d = !view3d;
                    updateControls();
                });
        view.setTooltip(Tooltip.create(text("view.hint")));

        // 5) Integrated Footer Dock controls
        int footerBtnY = layout.footerY() + (layout.footerHeight() - 18) / 2;
        previous = action(x, footerBtnY, 22, 18, Component.literal("<"), ButtonRole.FOOTER_NAV, b -> changePage(-1));
        previous.setTooltip(Tooltip.create(text("previous")));
        next = action(x + 78, footerBtnY, 22, 18, Component.literal(">"), ButtonRole.FOOTER_NAV, b -> changePage(1));
        next.setTooltip(Tooltip.create(text("next")));
        reload = action(x + 106, footerBtnY, 50, 18, text("refresh"), ButtonRole.FOOTER_NAV, b -> requestCatalog());
        int backW = Math.min(58, Math.max(46, totalW / 7));
        backButton = action(layout.right() - layout.padX() - backW, footerBtnY, backW, 18,
                text("back"), ButtonRole.FOOTER_NAV, b -> onClose());

        if (!initialized) {
            initialized = true;
            knownTitles = WardrobeExtras.titles();
            titleEquipped = WardrobeExtras.equippedTitle();
            requestCatalog();
        }
        refreshCatalog();
    }

    private ActionButton action(int x, int y, int w, int h, Component label, ButtonRole role, Button.OnPress press) {
        return addRenderableWidget(new ActionButton(x, y, w, h, label, role, press));
    }

    private void requestCatalog() {
        if (pendingId != null || pendingSoundId != null) return;
        received = false;
        attempts = 0;
        setNotice("loading");
        sendRefresh();
        if (layout != null && equip != null) refreshCatalog();
    }

    private void sendRefresh() {
        requestAt = Util.getMillis();
        attempts++;
        if (ClientPlayNetworking.canSend(SkinNetwork.Request.TYPE)) {
            ClientPlayNetworking.send(new SkinNetwork.Request("", "refresh"));
        } else {
            attempts = 3;
            setNotice("unavailable");
        }
    }

    /** Called on the client thread after the authoritative catalog has been replaced. */
    public void refresh() {
        received = true;
        if (pendingId != null && !"title".equals(pendingType)) {
            boolean applied = "default".equals(pendingId)
                    ? SkinClient.entries().stream().noneMatch(e -> e.type().equals(pendingType) && e.equipped())
                    : SkinClient.entries().stream().anyMatch(e -> e.type().equals(pendingType)
                            && e.id().equals(pendingId) && e.equipped());
            setNotice(applied ? "saved" : "unchanged");
            pendingId = null;
        } else if (pendingId == null && pendingSoundId == null) {
            setNotice("hint");
        }
        if (layout != null) refreshCatalog();
    }

    /** Sound controls change only after a server-confirmed preference snapshot. */
    public void refreshSounds() {
        if (pendingSoundId != null) {
            boolean applied = SkinSoundPreferences.isEnabled(pendingSoundType, pendingSoundId) == pendingSoundEnabled;
            setNotice(applied ? "saved" : "unchanged");
            pendingSoundId = null;
        }
        if (layout != null) updateControls();
    }

    private void refreshCatalog() {
        List<Entry> list = new ArrayList<>();
        if (titles()) {
            // Upstream only accepts owned title IDs; do not offer an unsupported clear request.
            if (titleEquipped.isBlank()) {
                list.add(new Entry("default", text("no_title"), true, true, true,
                        WardrobeChrome.BRASS, NAME_TAG_ICON, null, null));
            }
            for (String id : knownTitles.stream().filter(s -> s != null && !s.isBlank()).distinct().toList()) {
                list.add(new Entry(id, Component.translatableWithFallback(id, id), true,
                        id.equals(titleEquipped), true, WardrobeChrome.BRASS, NAME_TAG_ICON, null, null));
            }
        } else if (received) {
            boolean hasEquipped = SkinClient.entries().stream().anyMatch(e -> e.type().equals(type()) && e.equipped());
            list.add(new Entry("default", text("default"), true, !hasEquipped, true,
                    WardrobeChrome.TEXT_SECONDARY, defaultIcon(), null, null));
            for (var entry : SkinClient.entries()) {
                if (!type().equals(entry.type())) continue;
                var definition = HabiSkinApi.find(entry.type(), entry.id());
                // Availability is resolved by SkinClient's sprite-based check (audit F-01).
                boolean available = definition.isPresent() && SkinClient.hasModel(entry.type(), entry.id());
                ResourceLocation flatIcon = com.habitrain.lottery.client.asset.SkinIconResolver.resolve(
                        entry.type(), entry.id());
                list.add(new Entry(entry.id(), skinName(entry.type(), entry.id()),
                        entry.owned(), entry.equipped(), available,
                        entry.quality().color(),
                        SkinItems.preview(entry.type() + "/" + entry.id()), entry.quality(), flatIcon));
            }
        }
        catalog = List.copyOf(list);
        long owned = 0, total = 0;
        for (Entry e : catalog) {
            if (!"default".equals(e.id())) {
                total++;
                if (e.owned()) owned++;
            }
        }
        ownedCount = owned;
        totalCount = total;

        String term = query.strip().toLowerCase(Locale.ROOT);
        Comparator<Entry> comparator = Comparator.comparing(e -> e.name().getString().toLowerCase(Locale.ROOT));
        if (!sortByName) {
            comparator = Comparator.comparing((Entry e) -> !e.equipped())
                    .thenComparing(e -> !e.owned())
                    .thenComparing(comparator);
        }
        if (!titles()) {
            // Keep the default appearance first and quality groups intact in both sort modes.
            comparator = Comparator.comparing((Entry e) -> !"default".equals(e.id()))
                    .thenComparing(Entry::quality, Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(comparator);
        }
        visible = catalog.stream()
                .filter(e -> filter == 0 || (filter == 1 ? e.owned() : !e.owned()))
                .filter(e -> e.id().toLowerCase(Locale.ROOT).contains(term)
                        || e.name().getString().toLowerCase(Locale.ROOT).contains(term))
                .sorted(comparator.thenComparing(Entry::id))
                .toList();
        page = Math.max(0, Math.min(page, pages() - 1));
        if (visible.stream().noneMatch(e -> e.id().equals(selected))) {
            selected = visible.isEmpty() ? "" : visible.getFirst().id();
        }
        refreshSelectedEntry();
        buildCards();
        updateControls();
    }

    private ItemStack defaultIcon() {
        return switch (type()) {
            case "title" -> NAME_TAG_ICON;
            case "back" -> BARRIER_ICON;
            default -> SkinItems.defaultStack(type());
        };
    }

    /** Stack shown on the model: the type's real item, carrying the selected skin component. */
    private ItemStack previewStack(Entry entry) {
        if (entry == null || "default".equals(entry.id())) return SkinItems.defaultStack(type());
        return SkinItems.styled(type(), entry.id());
    }

    private ItemStack handStack(Entry entry) {
        return "hat".equals(type()) || "back".equals(type()) ? ItemStack.EMPTY : previewStack(entry);
    }

    private ItemStack headStack(Entry entry) {
        return "hat".equals(type()) ? previewStack(entry) : ItemStack.EMPTY;
    }

    private boolean model3d() { return view3d && !titles() && PlayerPreview.available(); }
    private int pages() { return Math.max(1, (visible.size() + layout.pageSize() - 1) / layout.pageSize()); }

    private void refreshSelectedEntry() {
        cachedSelectedEntry = null;
        for (Entry e : catalog) {
            if (e.id().equals(selected)) {
                cachedSelectedEntry = e;
                return;
            }
        }
    }

    private Entry selectedEntry() {
        if (cachedSelectedEntry != null && cachedSelectedEntry.id().equals(selected)) {
            return cachedSelectedEntry;
        }
        refreshSelectedEntry();
        return cachedSelectedEntry;
    }

    /** Resolves external card text (author / event badge) or legacy v1 description for showcase display. */
    private Component resolveAttribution(Entry entry) {
        if (entry == null || titles()) return null;
        Optional<Component> cardText = SkinCardText.find(type(), entry.id());
        if (cardText.isPresent() && !cardText.get().getString().isBlank()) {
            return cardText.get();
        }
        Component legacy = legacySkinDescription(type(), entry.id());
        return legacy.getString().isBlank() ? null : legacy;
    }

    private int stageTop(Entry entry) {
        Component attribution = resolveAttribution(entry);
        boolean twoRows = attribution != null && layout.contentHeight() >= 136;
        return layout.gridY() + (twoRows ? 43 : 31);
    }

    private int stageBottom() {
        return layout.gridY() + layout.contentHeight() - 30;
    }

    private int stageLeft() {
        return layout.detailX() + 6;
    }

    private int stageWidth() {
        return layout.detailWidth() - 12;
    }

    private void buildCards() {
        String focusedId = getFocused() instanceof TileButton tile ? tile.entry.id() : null;
        if (focusedId != null) setFocused(null);
        for (var card : cards) removeWidget(card);
        cards.clear();
        int start = page * layout.pageSize(), end = Math.min(visible.size(), start + layout.pageSize());
        for (int i = start; i < end; i++) {
            int index = i - start;
            cards.add(addRenderableWidget(new TileButton(
                    layout.gridX() + index % layout.columns() * (layout.cardWidth() + WardrobeLayout.CARD_GAP),
                    layout.gridY() + index / layout.columns() * (layout.cardHeight() + WardrobeLayout.CARD_GAP),
                    visible.get(i))));
        }
        if (focusedId != null) {
            TileButton replacement = cards.stream().filter(card -> card.entry.id().equals(focusedId)).findFirst().orElse(null);
            setFocused(replacement == null ? search : replacement);
        }
        updateUiIconScope(start);
    }

    private void updateUiIconScope(int start) {
        List<String> iconEntries = new ArrayList<>();
        if (!titles() && layout != null) {
            int limit = Math.min(visible.size(), start + layout.pageSize() * 2);
            for (int i = start; i < limit; i++) {
                String id = visible.get(i).id();
                if (!"default".equals(id)) {
                    iconEntries.add(type() + "/" + id);
                }
            }
        }
        var next = iconEntries.isEmpty() ? null
                : com.habitrain.lottery.client.asset.SkinAssetRuntime.acquireScope(
                        com.habitrain.lottery.api.skin.client.asset.AssetScopeKind.UI_ICON, iconEntries);
        var prev = uiIconScope;
        uiIconScope = next;
        com.habitrain.lottery.client.asset.SkinAssetRuntime.releaseScope(prev);
    }

    private void update3dPreviewScope() {
        Entry entry = selectedEntry();
        String target = (!titles() && model3d() && entry != null && !"default".equals(entry.id()))
                ? (type() + "/" + entry.id())
                : null;
        if (Objects.equals(target, active3dEntry)) {
            return;
        }
        var next = target == null ? null
                : com.habitrain.lottery.client.asset.SkinAssetRuntime.acquireScope(
                        com.habitrain.lottery.api.skin.client.asset.AssetScopeKind.UI_3D, List.of(target));
        var prev = ui3dScope;
        ui3dScope = next;
        active3dEntry = target;
        com.habitrain.lottery.client.asset.SkinAssetRuntime.releaseScope(prev);
    }

    private void updateControls() {
        Entry entry = selectedEntry();
        update3dPreviewScope();
        boolean connected = titles()
                ? WardrobeExtras.canEquipTitle()
                : received && ClientPlayNetworking.canSend(SkinNetwork.Request.TYPE);
        equip.active = pendingId == null && pendingSoundId == null && connected
                && entry != null && entry.owned() && entry.available() && !entry.equipped();

        if (pendingId != null) {
            equip.role = ButtonRole.EQUIP_PRIMARY;
            equip.setMessage(text("saving"));
        } else if (entry == null) {
            equip.role = ButtonRole.EQUIP_LOCKED;
            equip.setMessage(text("select"));
        } else if (entry.equipped()) {
            equip.role = ButtonRole.EQUIP_EQUIPPED;
            equip.setMessage(text("equipped_active"));
        } else if (!entry.owned()) {
            equip.role = ButtonRole.EQUIP_LOCKED;
            equip.setMessage(text("locked_action"));
        } else if (!entry.available()) {
            equip.role = ButtonRole.EQUIP_MISSING;
            equip.setMessage(text("missing"));
        } else if ("default".equals(entry.id())) {
            equip.role = ButtonRole.EQUIP_PRIMARY;
            equip.setMessage(text("restore"));
        } else {
            equip.role = ButtonRole.EQUIP_PRIMARY;
            equip.setMessage(text("equip"));
        }

        sound.visible = entry != null && !titles() && SkinSounds.supports(type(), entry.id());
        sound.active = sound.visible && pendingId == null && pendingSoundId == null
                && SkinClient.soundPreferencesReady() && ClientPlayNetworking.canSend(SkinNetwork.SoundRequest.TYPE);
        int actionWidth = layout.detailWidth() - 16;
        updateExtensionAction(sound.visible || titles() || entry == null ? null
                : ResourceLocation.tryBuild(HabiLotteryMod.MOD_ID, type() + "/" + entry.id()));
        if (sound.visible) {
            int equipW = Math.max(48, (actionWidth - 4) * 54 / 100);
            equip.setWidth(equipW);
            sound.setX(equip.getX() + equipW + 4);
            sound.setWidth(actionWidth - equipW - 4);
            sound.chosen = SkinSoundPreferences.isEnabled(type(), entry.id());
            sound.setMessage(text(pendingSoundId != null ? "saving" : sound.chosen ? "sound.on" : "sound.off"));
        } else if (extensionAction != null) {
            int equipW = Math.max(40, (actionWidth - 4) / 2);
            equip.setWidth(equipW);
            extensionAction.setX(equip.getX() + equipW + 4);
            extensionAction.setY(equip.getY());
            extensionAction.setWidth(Math.max(40, actionWidth - equipW - 4));
        } else {
            equip.setWidth(actionWidth);
        }

        previous.active = page > 0;
        next.active = page < pages() - 1;
        reload.active = pendingId == null && pendingSoundId == null && (received || Util.getMillis() - requestAt > 1200);

        filterButton.subState = filter;
        filterButton.chosen = filter != 0;
        filterButton.setMessage(text("filter." + filter));

        sortButton.chosen = sortByName;
        sortButton.setMessage(text(titles()
                ? (sortByName ? "sort.name" : "sort.owned")
                : (sortByName ? "sort.quality_name" : "sort.quality")));

        hats.visible = "hat".equals(type());
        int hatMode = WardrobeExtras.hatMode();
        hats.subState = hatMode;
        hats.chosen = hatMode != 0;
        hats.setMessage(text("hats." + hatMode));

        view.visible = !titles();
        view.active = !titles();
        view.chosen = view3d;
        view.setMessage(text(view3d ? "view.3d" : "view.2d"));
        view.setX(stageLeft() + stageWidth() - view.getWidth() - 4);
        view.setY(stageTop(entry) + 4);

        if (search != null) {
            boolean noMatch = !query.isBlank() && visible.isEmpty() && (received || titles());
            search.setTextColor(noMatch ? WardrobeChrome.TEXT_CORAL : WardrobeChrome.TEXT_CHAMPAGNE);
        }

        for (int i = 0; i < tabs.size(); i++) tabs.get(i).chosen = i == typeIndex;
    }

    /** Selection changes and screen rebuilds share this path. Sound has priority over extension actions. */
    private void updateExtensionAction(ResourceLocation selection) {
        if (Objects.equals(selection, extensionSelection)) return;
        if (extensionAction != null) {
            if (getFocused() == extensionAction) setFocused(null);
            removeWidget(extensionAction);
            extensionAction = null;
        }
        extensionSelection = selection;
        if (selection == null) return;
        var context = new LotteryPublicQueryAndSkinApi.WardrobePreviewContext(
                selection, layout.right(), layout.bottom());
        for (var factory : LotteryPublicQueryAndSkinApi.wardrobeWidgetFactories()) {
            try {
                var action = factory.apply(context);
                if (action.isPresent()) {
                    extensionAction = addRenderableWidget(action.get());
                    return;
                }
            } catch (RuntimeException | LinkageError failure) {
                HabiLotteryMod.LOGGER.warn("Wardrobe action unavailable for {}", selection, failure);
            }
        }
    }

    private void equipSelected() {
        Entry entry = selectedEntry();
        if (!equip.active || entry == null) return;
        pendingId = entry.id();
        pendingType = type();
        pendingAt = Util.getMillis();
        setNotice("saving");
        if (titles()) WardrobeExtras.equipTitle("default".equals(entry.id()) ? "" : entry.id());
        else ClientPlayNetworking.send(new SkinNetwork.Request(type(), entry.id()));
        updateControls();
    }

    @Override
    public void tick() {
        long now = Util.getMillis();
        if (!received && attempts < 3 && now - requestAt > 1200) sendRefresh();
        if (!received && attempts >= 3 && now - requestAt > 4000) {
            setNotice(ClientPlayNetworking.canSend(SkinNetwork.Request.TYPE) ? "timeout" : "unavailable");
        }
        var latestTitles = WardrobeExtras.titles();
        String latestEquipped = WardrobeExtras.equippedTitle();
        if (!knownTitles.equals(latestTitles) || !titleEquipped.equals(latestEquipped)) {
            knownTitles = latestTitles;
            titleEquipped = latestEquipped;
            if ("title".equals(pendingType) && pendingId != null
                    && ("default".equals(pendingId) ? latestEquipped.isBlank() : latestEquipped.equals(pendingId))) {
                pendingId = null;
                setNotice("saved");
            }
            if (titles()) refreshCatalog();
        }
        if (pendingId != null && now - pendingAt > 5000) {
            pendingId = null;
            setNotice("save_timeout");
            // Fetch actual state, never repeat a mutation after an ambiguous timeout.
            if (ClientPlayNetworking.canSend(SkinNetwork.Request.TYPE)) {
                ClientPlayNetworking.send(new SkinNetwork.Request("", "refresh"));
            }
        }
        if (pendingSoundId != null && now - pendingSoundAt > 5000) {
            pendingSoundId = null;
            setNotice("save_timeout");
            if (ClientPlayNetworking.canSend(SkinNetwork.Request.TYPE)) {
                ClientPlayNetworking.send(new SkinNetwork.Request("", "refresh"));
            }
        }
        updateControls();
    }

    private void changePage(int offset) {
        int target = Math.max(0, Math.min(pages() - 1, page + offset));
        if (target == page) return;
        page = target;
        buildCards();
        updateControls();
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (x >= layout.gridX() && x < layout.detailX() && y >= layout.gridY()
                && y < layout.gridY() + layout.contentHeight() && vertical != 0) {
            changePage(vertical > 0 ? -1 : 1);
            return true;
        }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }

    private boolean overSearchClear(double mx, double my) {
        return !query.isEmpty()
                && mx >= searchWellX + searchWellW - 17 && mx < searchWellX + searchWellW
                && my >= searchWellY && my < searchWellY + searchWellH;
    }

    private boolean overSearchWell(double mx, double my) {
        return mx >= searchWellX && mx < searchWellX + searchWellW
                && my >= searchWellY && my < searchWellY + searchWellH;
    }

    private boolean overViewBadge(double mx, double my) {
        return view != null && view.visible
                && mx >= view.getX() && mx < view.getX() + view.getWidth()
                && my >= view.getY() && my < view.getY() + view.getHeight();
    }

    /** The rendered player mirror stage is the draggable surface; floating 3D/2D badge and cards keep clicks. */
    private boolean overPreview(double x, double y) {
        Entry entry = selectedEntry();
        return model3d() && !overViewBadge(x, y)
                && x >= stageLeft() && x < stageLeft() + stageWidth()
                && y >= stageTop(entry) && y < stageBottom();
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (overSearchClear(x, y)) {
                search.setValue("");
                setFocused(search);
                search.setFocused(true);
                return true;
            }
            if (overPreview(x, y)) {
                dragging = true;
                return true;
            }
        }
        boolean handled = super.mouseClicked(x, y, button);
        if (!handled && button == GLFW.GLFW_MOUSE_BUTTON_LEFT && overSearchWell(x, y) && search != null) {
            setFocused(search);
            search.setFocused(true);
            return true;
        }
        return handled;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dragX, double dragY) {
        if (dragging && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            // Unbounded on yaw so the whole model (including back cosmetics) can be inspected 360 degrees.
            previewYaw -= (float) dragX * YAW_SENSITIVITY;
            previewPitch = Mth.clamp(previewPitch - (float) dragY * PITCH_SENSITIVITY, -PITCH_LIMIT, PITCH_LIMIT);
            return true;
        }
        return super.mouseDragged(x, y, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (dragging && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            dragging = false;
            return true;
        }
        return super.mouseReleased(x, y, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_F && (hasControlDown() || (modifiers & GLFW.GLFW_MOD_CONTROL) != 0)) {
            setFocused(search);
            if (search != null) search.setFocused(true);
            return true;
        }
        if ((search == null || !search.isFocused()) && WardrobeExtras.matchesOpenKey(key, scan)) {
            if (!ClientKeyEdgeGuard.isRepeatEvent()) {
                WardrobeExtras.suppressOpenKeyUntilRelease();
                onClose();
            }
            return true;
        }
        if (!search.isFocused() && (key == GLFW.GLFW_KEY_PAGE_DOWN || key == GLFW.GLFW_KEY_PAGE_UP)) {
            changePage(key == GLFW.GLFW_KEY_PAGE_DOWN ? 1 : -1);
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
        // Screen.render invokes this before widgets; custom 35% neutral dim & trunk shell are drawn in render().
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline.inWardrobe(
                () -> renderWardrobe(g, mouseX, mouseY, delta));
    }

    private void renderWardrobe(GuiGraphics g, int mouseX, int mouseY, float delta) {
        // 1) 35% pure-black neutral dim backdrop (no native fullscreen blur)
        WardrobeChrome.drawBackdrop(g, width, height, openedAt);

        // 2) Compute header right-hand collection badge geometry (coexists smoothly with hats toggle!)
        int rightAnchor = (hats != null && hats.visible ? hats.getX() : closeButton.getX()) - 6;
        int minTitleRight = layout.x() + layout.padX() + 14 + font.width(title) + 10;
        String fullBadgeText = !received && !titles()
                ? text("loading").getString()
                : titles()
                        ? text("titles_count", totalCount).getString()
                        : text("collection_ex", ownedCount, totalCount).getString();
        String compactBadgeText = titles()
                ? String.valueOf(totalCount)
                : (ownedCount + " / " + totalCount);
        String chosenBadgeText = fullBadgeText;
        int desiredBadgeW = font.width(chosenBadgeText) + 16;
        if (rightAnchor - desiredBadgeW < minTitleRight && (!received && !titles() ? false : true)) {
            chosenBadgeText = compactBadgeText;
            desiredBadgeW = font.width(chosenBadgeText) + 16;
        }
        boolean showBadge = rightAnchor - desiredBadgeW >= layout.x() + layout.padX() + 36;
        badgeH = 16;
        badgeY = layout.y() + (layout.headerHeight() - badgeH) / 2;
        badgeW = showBadge ? desiredBadgeW : 0;
        badgeX = showBadge ? rightAnchor - badgeW : rightAnchor;

        // Estimate title right edge so the trunk shell's Art-Deco rail filigree fills only the open span
        int estimatedTitleRight = estimateHeaderTitleRight(badgeX - 8);

        // 3) Outer First-Class Dressing Trunk shell, brass bevels, corner rivets & Art-Deco rails
        WardrobeChrome.drawTrunkShell(g, layout, estimatedTitleRight + 10, badgeX - 10);

        // 4) Header title & collection progress micro-badge
        WardrobeChrome.drawHeaderTitle(g, font, layout, title, text("subtitle"), badgeX - 8);
        boolean badgeHovered = showBadge && mouseX >= badgeX && mouseX < badgeX + badgeW
                && mouseY >= badgeY && mouseY < badgeY + badgeH;
        if (showBadge) {
            float ratio = totalCount > 0 ? (float) ownedCount / (float) totalCount : 1.0f;
            WardrobeChrome.drawCollectionBadge(g, font, badgeX, badgeY, badgeW, badgeH,
                    chosenBadgeText, ratio, received && !titles(), badgeHovered);
        }

        // 5) Sunken midnight search well (drawn before EditBox text)
        boolean noMatch = !query.isBlank() && visible.isEmpty() && (received || titles());
        WardrobeChrome.drawSearchWell(g, font, searchWellX, searchWellY, searchWellW, searchWellH,
                search != null && search.isFocused(), !query.isEmpty(), noMatch, overSearchClear(mouseX, mouseY));

        // 6) Left recessed velvet vitrine tray & right 3D arched dressing-mirror showcase
        WardrobeChrome.drawVitrineTray(g, layout.gridX(), layout.gridY(), layout.gridWidth(), layout.contentHeight());
        List<Component> detailNameplateTooltip = renderDetail(g, mouseX, mouseY);

        // 7) Render interactive widgets (tabs, EditBox text, filter/sort, vitrine cards, 3D/2D badge, equip/sound, footer nav)
        super.render(g, mouseX, mouseY, delta);

        // 8) Empty vitrine state message (1.0x crisp typography)
        if (visible.isEmpty()) {
            Component empty = !received && !titles() ? text("loading") : text("no_results");
            int ty = layout.gridY() + Math.max(12, layout.contentHeight() / 2 - 10);
            for (var line : font.split(empty, layout.gridWidth() - 20)) {
                int lx = layout.gridX() + (layout.gridWidth() - font.width(line)) / 2;
                g.drawString(font, line, lx, ty, WardrobeChrome.TEXT_SECONDARY, false);
                ty += 12;
            }
        }

        // 9) Integrated Footer Dock: page pill & live status notice with indicator jewel
        int footerBtnY = layout.footerY() + (layout.footerHeight() - 18) / 2;
        WardrobeChrome.drawPagePill(g, font, layout.gridX() + 25, footerBtnY, 50, 18,
                (page + 1) + " / " + pages());

        Component status = received && catalog.size() == 1 && query.isBlank() && !titles() && pendingId == null
                ? text("empty_catalog") : notice;
        int statusLeft = reload.getX() + reload.getWidth() + 10;
        int statusRight = backButton.getX() - 8;
        if (statusRight - statusLeft >= 36) {
            int jewelColor = switch (noticeKey) {
                case "saved" -> WardrobeChrome.EMERALD_HI;
                case "loading", "saving" -> WardrobeChrome.BRASS_HI;
                case "timeout", "save_timeout", "unavailable", "unchanged", "sound.save_failed" -> WardrobeChrome.TEXT_CORAL;
                default -> WardrobeChrome.BRASS;
            };
            WardrobeChrome.drawStatusJewel(g, statusLeft + 3.5f, layout.footerY() + layout.footerHeight() * 0.5f, jewelColor);
            clippedText(g, status, statusLeft + 10, layout.footerY() + (layout.footerHeight() - 8) / 2,
                    statusRight - statusLeft - 10,
                    jewelColor == WardrobeChrome.TEXT_CORAL ? WardrobeChrome.TEXT_CORAL : WardrobeChrome.TEXT_SECONDARY);
        }

        // 10) Auxiliary hover tooltips for non-widget chrome plaques
        if (badgeHovered && !titles() && received) {
            g.renderTooltip(font, text("collection_hint"), mouseX, mouseY);
        } else if (detailNameplateTooltip != null && !detailNameplateTooltip.isEmpty()) {
            g.renderComponentTooltip(font, detailNameplateTooltip, mouseX, mouseY);
        }
    }

    private int estimateHeaderTitleRight(int maxRightX) {
        int cursor = layout.x() + layout.padX() + 11 + font.width(title.getString());
        String sub = text("subtitle").getString();
        if (!sub.isEmpty()) {
            int extra = font.width("  ·  ") + font.width(sub);
            if (cursor + extra + 10 <= maxRightX) cursor += extra;
        }
        return cursor;
    }

    /** Renders the Right-Hand First-Class Dressing Mirror Showcase; returns a tooltip if the nameplate is hovered. */
    private List<Component> renderDetail(GuiGraphics g, int mouseX, int mouseY) {
        int x = layout.detailX(), y = layout.gridY(), w = layout.detailWidth(), h = layout.contentHeight();
        Entry entry = selectedEntry();
        int sLeft = stageLeft(), sTop = stageTop(entry), sWidth = stageWidth(), sBot = stageBottom();

        WardrobeChrome.drawShowcaseCabinet(g, x, y, w, h, sLeft, sTop, sWidth, sBot,
                entry == null ? null : entry.quality(), entry != null && model3d());

        if (entry == null) {
            clippedText(g, text("select"), x + 10, y + 10, w - 20, WardrobeChrome.TEXT_SECONDARY);
            return null;
        }

        // 1) Showcase Nameplate Header (1.0x crisp Skin Name + Quality Jewel Badge + Author/Source SkinCardText)
        clippedText(g, entry.name(), x + 9, y + 7, w - 18, WardrobeChrome.TEXT_IVORY);

        Component attribution = resolveAttribution(entry);
        boolean twoRowMeta = attribution != null && h >= 136;
        int metaY = y + 19;
        int diamondCol = entry.quality() != null
                ? SkinQualityStyle.crestHighlight(entry.quality())
                : WardrobeChrome.BRASS;

        WardrobeChrome.QuadBatch geo = WardrobeChrome.QuadBatch.begin(g);
        geo.diamond(x + 11.5f, metaY + 4.0f, 2.0f, 2.0f, diamondCol);
        geo.end();

        if (twoRowMeta) {
            Component tierLine = entry.quality() != null
                    ? SkinQualityStyle.label(entry.quality())
                    : (titles() ? text("titles") : text("default_issue"));
            clippedComponent(g, tierLine, x + 16, metaY, w - 24,
                    entry.quality() != null ? diamondCol : WardrobeChrome.TEXT_SECONDARY);
            clippedComponent(g, attribution, x + 9, y + 31, w - 18, WardrobeChrome.TEXT_CHAMPAGNE);
        } else {
            Component combined;
            if (entry.quality() != null && attribution != null) {
                combined = SkinQualityStyle.tierName(entry.quality()).copy()
                        .append(Component.literal(" · ").withColor(WardrobeChrome.BRASS_DIM & 0xFFFFFF))
                        .append(attribution);
            } else if (entry.quality() != null) {
                combined = SkinQualityStyle.label(entry.quality());
            } else if (attribution != null) {
                combined = attribution;
            } else {
                combined = titles() ? text("titles") : text("default_issue");
            }
            clippedComponent(g, combined, x + 16, metaY, w - 24,
                    entry.quality() != null ? diamondCol : WardrobeChrome.TEXT_SECONDARY);
        }

        // 2) Arched Dressing Mirror Stage Content (3D Player on Brass Pedestal / Title Plaque / 2D Icon)
        if (model3d()) {
            final int previewTop = sTop + 2, previewBottom = sBot - 2;
            previewSession.render(minecraft.player, type() + "/" + entry.id(), () ->
                    PlayerPreview.render(g, sLeft + 2, previewTop, sLeft + sWidth - 2, previewBottom,
                            previewYaw, previewPitch, handStack(entry), headStack(entry), "hat".equals(type())));
            if (!dragging && sBot - sTop >= 68) {
                clippedText(g, text("drag_hint"), sLeft + 6, sBot - 11, sWidth - 12, 0x969C8D71);
            }
        } else if (titles()) {
            int stageH = sBot - sTop;
            int iconSize = Math.max(16, Math.min(28, stageH / 3));
            int iconCy = sTop + Math.max(14, stageH / 3);
            g.enableScissor(sLeft + 2, sTop + 2, sLeft + sWidth - 2, sBot - 2);
            try {
                drawIcon(g, entry, sLeft + sWidth / 2, iconCy, iconSize);
            } finally {
                g.disableScissor();
            }
            String playerName = minecraft != null && minecraft.player != null
                    ? minecraft.player.getGameProfile().getName() : "Player";
            WardrobeChrome.drawTitleStagePlaque(g, font, sLeft, sTop, sWidth, sBot,
                    entry.name(), "default".equals(entry.id()), playerName);
        } else {
            int size = Math.max(16, Math.min(sWidth - 28, sBot - sTop - 10));
            g.enableScissor(sLeft + 2, sTop + 2, sLeft + sWidth - 2, sBot - 2);
            try {
                drawIcon(g, entry, sLeft + sWidth / 2, (sTop + sBot) / 2, size);
            } finally {
                g.disableScissor();
            }
        }

        // Hovering the top nameplate reveals full unclipped title, quality, attribution & technical ID
        if (mouseX >= x + 4 && mouseX < x + w - 4 && mouseY >= y + 4 && mouseY < sTop) {
            List<Component> tip = new ArrayList<>();
            tip.add(entry.name().copy().withColor(WardrobeChrome.TEXT_IVORY & 0xFFFFFF));
            if (entry.quality() != null) tip.add(SkinQualityStyle.label(entry.quality()));
            if (attribution != null) tip.add(attribution);
            tip.add(Component.literal("ID: " + entry.id()).withColor(0xFF7D8599));
            return tip;
        }
        return null;
    }

    private Component state(Entry entry) {
        return text(entry.equipped() ? "equipped" : !entry.available() ? "missing" : entry.owned() ? "owned" : "locked");
    }

    private void drawIcon(GuiGraphics g, Entry entry, int cx, int cy, int size) {
        if (entry.flatIcon() != null) {
            g.flush();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            try {
                g.blit(entry.flatIcon(), cx - size / 2, cy - size / 2, size, size, 0.0F, 0.0F, 64, 64, 64, 64);
            } finally {
                RenderSystem.disableBlend();
            }
            return;
        }
        if (entry.icon().isEmpty()) {
            g.drawCenteredString(font, "?", cx, cy - 4, WardrobeChrome.TEXT_SECONDARY);
            return;
        }
        g.pose().pushPose();
        try {
            g.pose().translate(cx - size / 2f, cy - size / 2f, 0);
            g.pose().scale(size / 16f, size / 16f, 1);
            g.renderFakeItem(entry.icon(), 0, 0);
        } finally {
            g.pose().popPose();
        }
    }

    private void clippedText(GuiGraphics g, Component component, int x, int y, int maxWidth, int color) {
        if (maxWidth <= 0) return;
        String shown = WardrobeChrome.clipPlain(font, component.getString(), maxWidth);
        g.drawString(font, shown, x, y, color, false);
    }

    /** Preserves rich {@link Component} text colors while clipping cleanly at 1.0x integer pixel scale. */
    private void clippedComponent(GuiGraphics g, Component component, int x, int y, int maxWidth, int fallbackColor) {
        if (maxWidth <= 0 || component == null) return;
        if (font.width(component) <= maxWidth) {
            g.drawString(font, component, x, y, fallbackColor, false);
            return;
        }
        Component ellipsis = Component.literal("…").setStyle(component.getStyle());
        int budget = Math.max(0, maxWidth - font.width(ellipsis));
        FormattedText clipped = FormattedText.composite(font.substrByWidth(component, budget), ellipsis);
        g.drawString(font, Language.getInstance().getVisualOrder(clipped), x, y, fallbackColor, false);
    }

    private class ActionButton extends Button {
        ButtonRole role;
        boolean chosen;
        int subState;

        ActionButton(int x, int y, int w, int h, Component label, ButtonRole role, OnPress press) {
            super(x, y, w, h, label, press, DEFAULT_NARRATION);
            this.role = role;
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float delta) {
            WardrobeChrome.drawButton(g, font, getX(), getY(), getWidth(), getHeight(),
                    getMessage(), role, active, chosen, isHovered(), isFocused(), subState);
        }
    }

    private final class TileButton extends ActionButton {
        private final Entry entry;
        private final Component baseTooltip, baseNarration;
        private Component cardText;

        TileButton(int x, int y, Entry entry) {
            super(x, y, layout.cardWidth(), layout.cardHeight(),
                    entry.name().copy().append(" · ").append(state(entry))
                            .append(entry.quality() == null ? Component.empty()
                                    : Component.literal(" · ").append(SkinQualityStyle.label(entry.quality()))),
                    ButtonRole.FOOTER_NAV,
                    b -> {
                        selected = entry.id();
                        cachedSelectedEntry = entry;
                        updateControls();
                    });
            this.entry = entry;

            Component tooltip = entry.name().copy().withColor(WardrobeChrome.TEXT_IVORY & 0xFFFFFF)
                    .append("\n").append(state(entry));
            if (entry.quality() != null) {
                tooltip = tooltip.copy().append("\n").append(SkinQualityStyle.label(entry.quality()));
            }
            if (!"title".equals(type())) {
                Component description = legacySkinDescription(type(), entry.id());
                if (!description.getString().isEmpty()) {
                    tooltip = tooltip.copy().append("\n").append(description);
                }
            }
            if (!entry.available()) {
                tooltip = tooltip.copy().append(text("missing_hint"));
            }
            tooltip = tooltip.copy().append(Component.literal("\nID: " + entry.id()).withColor(0xFF7D8599));
            baseTooltip = tooltip;
            baseNarration = getMessage().copy();
            setTooltip(Tooltip.create(baseTooltip));
            refreshCardText();
        }

        private void refreshCardText() {
            Component latest = SkinCardText.find(type(), entry.id()).orElse(null);
            if (Objects.equals(cardText, latest)) return;
            cardText = latest;
            setTooltip(Tooltip.create(latest == null ? baseTooltip
                    : baseTooltip.copy().append("\n").append(latest)));
            setMessage(latest == null ? baseNarration
                    : baseNarration.copy().append(" · ").append(latest));
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float delta) {
            refreshCardText();
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            boolean picked = selected.equals(entry.id());
            int lift = (!WardrobeChrome.isLowMotion() && (isHovered() || picked)) ? 1 : 0;
            int fy = y - lift;

            WardrobeChrome.drawVitrineCard(g, x, y, w, h, entry.quality(),
                    picked, isHovered(), isFocused(), entry.equipped(), entry.owned());

            int iconTop = fy + 5;
            int iconBot = fy + h - 28;
            int size = Math.max(16, Math.min(44, iconBot - iconTop - 2));
            g.enableScissor(x + 4, iconTop, x + w - 4, iconBot);
            try {
                drawIcon(g, entry, x + w / 2, (iconTop + iconBot) / 2, size);
            } finally {
                g.disableScissor();
            }

            // Strictly 1.0x crisp integer-pixel two-line label plate (Name + Status; author moved to Showcase & Tooltip)
            int maxTextW = Math.max(16, w - 12);
            String nameStr = WardrobeChrome.clipPlain(font, entry.name().getString(), maxTextW);
            int nameCol = picked ? WardrobeChrome.TEXT_IVORY
                    : (entry.owned() ? WardrobeChrome.TEXT_CHAMPAGNE : WardrobeChrome.TEXT_SECONDARY);
            g.drawString(font, nameStr, x + (w - font.width(nameStr)) / 2, fy + h - 23, nameCol, false);

            String statusStr = WardrobeChrome.clipPlain(font, state(entry).getString(), maxTextW);
            int statusCol = entry.equipped() ? WardrobeChrome.EMERALD_HI
                    : !entry.available() ? WardrobeChrome.TEXT_CORAL
                    : entry.owned() ? WardrobeChrome.BRASS
                    : WardrobeChrome.TEXT_SLATE;
            g.drawString(font, statusStr, x + (w - font.width(statusStr)) / 2, fy + h - 11, statusCol, false);
        }
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void removed() {
        com.habitrain.lottery.client.asset.SkinAssetRuntime.releaseScope(uiIconScope);
        uiIconScope = null;
        com.habitrain.lottery.client.asset.SkinAssetRuntime.releaseScope(ui3dScope);
        ui3dScope = null;
        active3dEntry = null;
        super.removed();
    }

    @Override
    public void onClose() {
        if (minecraft == null) return;
        Screen target = parent instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>
                && CardGuiGameState.gameActiveOrStarting() ? null : parent;
        minecraft.setScreen(target);
    }
}

