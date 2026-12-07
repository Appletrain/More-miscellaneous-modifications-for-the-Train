package com.habitrain.lottery.client.gui;

import com.habitrain.lottery.api.skin.HabiSkinApi;
import com.habitrain.lottery.api.skin.SkinCardText;
import com.habitrain.lottery.api.skin.SkinItems;
import com.habitrain.lottery.api.skin.SkinQuality;
import com.habitrain.lottery.api.skin.SkinSounds;
import com.habitrain.lottery.api.skin.client.SkinPreviewContext;
import com.habitrain.lottery.api.skin.client.SkinSoundPreferences;
import com.habitrain.lottery.client.SkinClient;
import com.habitrain.lottery.client.WardrobeExtras;
import com.habitrain.lottery.skin.SkinNetwork;
import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.locale.Language;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.Util;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Independent wardrobe. Browsing is local; equipped state only comes from the server. */
public final class SkinWardrobeScreen extends Screen {
    private static final String[] TYPES = {"knife", "revolver", "bat", "grenade", "hat", "back", "title"};
    // Midnight carriage enamel, brass fittings, pale labels and mint status lights.
    private static final int BACK = 0xFF101D2A, PANEL = 0xFF1B2D3D, TILE = 0xFF223849;
    private static final int LINE = 0xFF415A6B, INK = 0xFFE8F1EE, MUTED = 0xFFA4B8C3;
    private static final int BRASS = 0xFFE9BD76, MINT = 0xFF8AD7BC;
    private static final ItemStack NAME_TAG_ICON = new ItemStack(Items.NAME_TAG);
    private static final ItemStack BARRIER_ICON = new ItemStack(Items.BARRIER);
    private static final java.util.concurrent.ConcurrentHashMap<ResourceLocation, Boolean> HAT_ICON_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    public static void clearArtCache() {
        HAT_ICON_CACHE.clear();
    }
    /** Drag sensitivities per pixel; pitch is clamped so the model never flips over. */
    private static final float YAW_SENSITIVITY = 0.03F, PITCH_SENSITIVITY = 0.02F, PITCH_LIMIT = 1.4F;
    private final Screen parent;
    private final SkinPreviewContext.Session previewSession = new SkinPreviewContext.Session();
    private final List<TileButton> cards = new ArrayList<>();
    private final List<ActionButton> tabs = new ArrayList<>();
    private List<Entry> catalog = List.of(), visible = List.of();
    private WardrobeLayout layout;
    private EditBox search;
    private ActionButton equip, previous, next, filterButton, sortButton, hats, reload, view, sound;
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
    private long requestAt, pendingAt;
    private int attempts;
    private long ownedCount, totalCount;
    private Entry cachedSelectedEntry;
    private Component notice = text("loading");

    private record Entry(String id, Component name, boolean owned, boolean equipped,
                         boolean available, int color, ItemStack icon, SkinQuality quality,
                         ResourceLocation flatIcon) {}

    public SkinWardrobeScreen(Screen parent) { super(text("title")); this.parent = parent; }
    private static Component text(String key, Object... args) {
        return Component.translatable("screen.habitrain_lottery.wardrobe." + key, args);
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

    @Override protected void init() {
        layout = WardrobeLayout.of(width, height);
        cards.clear(); tabs.clear();
        int x = layout.x() + 10, w = layout.width() - 20;
        int tabW = (w - (TYPES.length - 1) * 4) / TYPES.length;
        for (int i = 0; i < TYPES.length; i++) {
            final int index = i;
            tabs.add(action(x + i * (tabW + 4), layout.y() + 34, tabW, category(TYPES[i]), b -> {
                typeIndex = index; page = 0; selected = "default"; refreshCatalog();
                // Start at the rear when entering back cosmetics; dragging still rotates freely.
                previewYaw = "back".equals(type()) ? 9.0F : 0.0F;
                previewPitch = 0.0F;
            }));
        }
        // Keep this widget alive while typing: rebuilding the screen loses the cursor/focus.
        int controlWidth = Math.min(88, w / 4), searchWidth = w - 2 * controlWidth - 8;
        search = new EditBox(font, x, layout.y() + 60, searchWidth, 20, text("search"));
        search.setMaxLength(100); search.setHint(text("search")); search.setValue(query);
        search.setResponder(value -> { query = value; page = 0; refreshCatalog(); });
        addRenderableWidget(search);
        filterButton = action(x + searchWidth + 4, search.getY(), controlWidth, text("filter.0"), b -> {
            filter = (filter + 1) % 3; page = 0; refreshCatalog();
        });
        sortButton = action(x + searchWidth + controlWidth + 8, search.getY(), controlWidth, text("sort.quality"), b -> {
            sortByName = !sortByName; page = 0; refreshCatalog();
        });
        equip = action(layout.detailX() + 8, layout.gridY() + layout.contentHeight() - 28,
                layout.detailWidth() - 16, text("equip"), b -> equipSelected());
        sound = action(layout.detailX() + 8, equip.getY(), layout.detailWidth() - 16,
                text("sound.on"), b -> {
                    Entry entry = selectedEntry();
                    if (!sound.active || entry == null) return;
                    boolean enabled = !SkinSoundPreferences.isEnabled(type(), entry.id());
                    if (SkinSoundPreferences.requestEnabled(type(), entry.id(), enabled)) {
                        pendingSoundType = type(); pendingSoundId = entry.id(); pendingSoundEnabled = enabled;
                        pendingSoundAt = Util.getMillis(); notice = text("saving");
                    } else notice = text("sound.save_failed");
                    updateControls();
                });
        sound.setTooltip(Tooltip.create(text("sound.hint")));
        view = action(layout.detailX() + layout.detailWidth() - 52,
                layout.gridY() + layout.contentHeight() - 48, 44, text("view.3d"), b -> {
                    view3d = !view3d; updateControls();
                });
        view.setTooltip(Tooltip.create(text("view.hint")));
        previous = action(x, layout.bottom() - 26, 26, Component.literal("<"), b -> changePage(-1));
        previous.setTooltip(Tooltip.create(text("previous")));
        next = action(x + 92, layout.bottom() - 26, 26, Component.literal(">"), b -> changePage(1));
        next.setTooltip(Tooltip.create(text("next")));
        reload = action(x + 124, layout.bottom() - 26, 56, text("refresh"), b -> requestCatalog());
        action(layout.x() + layout.width() - 70, layout.bottom() - 26, 60, text("back"), b -> onClose());
        hats = action(layout.x() + layout.width() - 126, layout.y() + 8, 116, text("hats.0"), b -> {
            WardrobeExtras.cycleHatMode(); updateControls();
        });
        hats.setTooltip(Tooltip.create(text("hats.hint")));
        if (!initialized) {
            initialized = true;
            knownTitles = WardrobeExtras.titles(); titleEquipped = WardrobeExtras.equippedTitle();
            requestCatalog();
        }
        refreshCatalog();
    }

    private ActionButton action(int x, int y, int w, Component label, Button.OnPress press) {
        return addRenderableWidget(new ActionButton(x, y, w, 20, label, press));
    }
    private void requestCatalog() {
        if (pendingId != null || pendingSoundId != null) return;
        received = false; attempts = 0; notice = text("loading"); sendRefresh();
        if (layout != null && equip != null) refreshCatalog();
    }
    private void sendRefresh() {
        requestAt = Util.getMillis(); attempts++;
        if (ClientPlayNetworking.canSend(SkinNetwork.Request.TYPE)) {
            ClientPlayNetworking.send(new SkinNetwork.Request("", "refresh"));
        } else { attempts = 3; notice = text("unavailable"); }
    }

    /** Called on the client thread after the authoritative catalog has been replaced. */
    public void refresh() {
        received = true;
        if (pendingId != null && !"title".equals(pendingType)) {
            boolean applied = "default".equals(pendingId)
                    ? SkinClient.entries().stream().noneMatch(e -> e.type().equals(pendingType) && e.equipped())
                    : SkinClient.entries().stream().anyMatch(e -> e.type().equals(pendingType)
                            && e.id().equals(pendingId) && e.equipped());
            notice = text(applied ? "saved" : "unchanged"); pendingId = null;
        } else if (pendingId == null && pendingSoundId == null) notice = text("hint");
        if (layout != null) refreshCatalog();
    }

    /** Sound controls change only after a server-confirmed preference snapshot. */
    public void refreshSounds() {
        if (pendingSoundId != null) {
            boolean applied = SkinSoundPreferences.isEnabled(pendingSoundType, pendingSoundId) == pendingSoundEnabled;
            notice = text(applied ? "saved" : "unchanged"); pendingSoundId = null;
        }
        if (layout != null) updateControls();
    }

    private void refreshCatalog() {
        List<Entry> list = new ArrayList<>();
        if (titles()) {
            // Upstream only accepts owned title IDs; do not offer an unsupported clear request.
            if (titleEquipped.isBlank()) list.add(new Entry("default", text("no_title"), true, true, true,
                    BRASS, NAME_TAG_ICON, null, null));
            for (String id : knownTitles.stream().filter(s -> s != null && !s.isBlank()).distinct().toList()) {
                list.add(new Entry(id, Component.translatableWithFallback(id, id), true,
                        id.equals(titleEquipped), true, BRASS, NAME_TAG_ICON, null, null));
            }
        } else if (received) {
            boolean hasEquipped = SkinClient.entries().stream().anyMatch(e -> e.type().equals(type()) && e.equipped());
            list.add(new Entry("default", text("default"), true, !hasEquipped, true, MUTED, defaultIcon(), null, null));
            for (var entry : SkinClient.entries()) {
                if (!type().equals(entry.type())) continue;
                var definition = HabiSkinApi.find(entry.type(), entry.id());
                // Availability is resolved by SkinClient's sprite-based check; comparing
                // against ModelManager#getMissingModel never matched (audit F-01), which
                // made this branch unreachable and let model-less skins be equipped.
                boolean available = definition.isPresent() && SkinClient.hasModel(entry.type(), entry.id());
                ResourceLocation flatIcon = null;
                if ("hat".equals(entry.type()) && definition.isPresent() && minecraft != null) {
                    ResourceLocation candidate = ResourceLocation.fromNamespaceAndPath(
                            definition.get().model().getNamespace(),
                            "textures/gui/hat_icons/" + entry.id() + ".png");
                    if (HAT_ICON_CACHE.computeIfAbsent(candidate,
                            id -> minecraft.getResourceManager().getResource(id).isPresent())) {
                        flatIcon = candidate;
                    }
                }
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
        if (!sortByName) comparator = Comparator.comparing((Entry e) -> !e.equipped())
                .thenComparing(e -> !e.owned()).thenComparing(comparator);
        if (!titles()) {
            // Keep the default appearance first and quality groups intact in both sort modes.
            comparator = Comparator.comparing((Entry e) -> !"default".equals(e.id()))
                    .thenComparing(Entry::quality, Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(comparator);
        }
        visible = catalog.stream().filter(e -> filter == 0 || (filter == 1 ? e.owned() : !e.owned()))
                .filter(e -> e.id().toLowerCase(Locale.ROOT).contains(term)
                        || e.name().getString().toLowerCase(Locale.ROOT).contains(term))
                .sorted(comparator.thenComparing(Entry::id)).toList();
        page = Math.max(0, Math.min(page, pages() - 1));
        if (visible.stream().noneMatch(e -> e.id().equals(selected))) selected = visible.isEmpty() ? "" : visible.getFirst().id();
        refreshSelectedEntry();
        buildCards(); updateControls();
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
    private ItemStack headStack(Entry entry) { return "hat".equals(type()) ? previewStack(entry) : ItemStack.EMPTY; }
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
    private void buildCards() {
        String focusedId = getFocused() instanceof TileButton tile ? tile.entry.id() : null;
        if (focusedId != null) setFocused(null);
        for (var card : cards) removeWidget(card);
        cards.clear();
        int start = page * layout.pageSize(), end = Math.min(visible.size(), start + layout.pageSize());
        for (int i = start; i < end; i++) {
            int index = i - start;
            cards.add(addRenderableWidget(new TileButton(
                    layout.gridX() + index % layout.columns() * (layout.cardWidth() + 6),
                    layout.gridY() + index / layout.columns() * (layout.cardHeight() + 6), visible.get(i))));
        }
        if (focusedId != null) {
            TileButton replacement = cards.stream().filter(card -> card.entry.id().equals(focusedId)).findFirst().orElse(null);
            setFocused(replacement == null ? search : replacement);
        }
    }
    private void updateControls() {
        Entry entry = selectedEntry();
        boolean connected = titles() ? WardrobeExtras.canEquipTitle() : received && ClientPlayNetworking.canSend(SkinNetwork.Request.TYPE);
        equip.active = pendingId == null && pendingSoundId == null && connected
                && entry != null && entry.owned() && entry.available() && !entry.equipped();
        equip.setMessage(pendingId != null ? text("saving") : entry == null ? text("select")
                : entry.equipped() ? text("equipped") : !entry.owned() ? text("locked")
                : !entry.available() ? text("missing") : "default".equals(entry.id()) ? text("restore") : text("equip"));
        sound.visible = entry != null && !titles() && SkinSounds.supports(type(), entry.id());
        sound.active = sound.visible && pendingId == null && pendingSoundId == null
                && SkinClient.soundPreferencesReady() && ClientPlayNetworking.canSend(SkinNetwork.SoundRequest.TYPE);
        int actionWidth = layout.detailWidth() - 16;
        equip.setWidth(sound.visible ? (actionWidth - 4) / 2 : actionWidth);
        if (sound.visible) {
            sound.setX(equip.getX() + equip.getWidth() + 4);
            sound.setWidth(actionWidth - equip.getWidth() - 4);
            sound.chosen = SkinSoundPreferences.isEnabled(type(), entry.id());
            sound.setMessage(text(pendingSoundId != null ? "saving" : sound.chosen ? "sound.on" : "sound.off"));
        }
        previous.active = page > 0; next.active = page < pages() - 1;
        reload.active = pendingId == null && pendingSoundId == null && (received || Util.getMillis() - requestAt > 1200);
        filterButton.setMessage(text("filter." + filter));
        sortButton.setMessage(text(titles() ? (sortByName ? "sort.name" : "sort.owned")
                : (sortByName ? "sort.quality_name" : "sort.quality")));
        hats.visible = "hat".equals(type()); hats.setMessage(text("hats." + WardrobeExtras.hatMode()));
        view.visible = !titles();
        view.active = !titles();
        view.setMessage(text(view3d ? "view.3d" : "view.2d"));
        for (int i = 0; i < tabs.size(); i++) tabs.get(i).chosen = i == typeIndex;
    }
    private void equipSelected() {
        Entry entry = selectedEntry();
        if (!equip.active || entry == null) return;
        pendingId = entry.id(); pendingType = type(); pendingAt = Util.getMillis(); notice = text("saving");
        if (titles()) WardrobeExtras.equipTitle("default".equals(entry.id()) ? "" : entry.id());
        else ClientPlayNetworking.send(new SkinNetwork.Request(type(), entry.id()));
        updateControls();
    }

    @Override public void tick() {
        long now = Util.getMillis();
        if (!received && attempts < 3 && now - requestAt > 1200) sendRefresh();
        if (!received && attempts >= 3 && now - requestAt > 4000)
            notice = text(ClientPlayNetworking.canSend(SkinNetwork.Request.TYPE) ? "timeout" : "unavailable");
        var latestTitles = WardrobeExtras.titles();
        String latestEquipped = WardrobeExtras.equippedTitle();
        if (!knownTitles.equals(latestTitles) || !titleEquipped.equals(latestEquipped)) {
            knownTitles = latestTitles; titleEquipped = latestEquipped;
            if ("title".equals(pendingType) && pendingId != null
                    && ("default".equals(pendingId) ? latestEquipped.isBlank() : latestEquipped.equals(pendingId))) {
                pendingId = null; notice = text("saved");
            }
            if (titles()) refreshCatalog();
        }
        if (pendingId != null && now - pendingAt > 5000) {
            pendingId = null; notice = text("save_timeout");
            // Fetch actual state, never repeat a mutation after an ambiguous timeout.
            if (ClientPlayNetworking.canSend(SkinNetwork.Request.TYPE))
                ClientPlayNetworking.send(new SkinNetwork.Request("", "refresh"));
        }
        if (pendingSoundId != null && now - pendingSoundAt > 5000) {
            pendingSoundId = null; notice = text("save_timeout");
            if (ClientPlayNetworking.canSend(SkinNetwork.Request.TYPE))
                ClientPlayNetworking.send(new SkinNetwork.Request("", "refresh"));
        }
        updateControls();
    }
    private void changePage(int offset) {
        int target = Math.max(0, Math.min(pages() - 1, page + offset));
        if (target == page) return;
        page = target; buildCards(); updateControls();
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (x >= layout.gridX() && x < layout.detailX() && y >= layout.gridY()
                && y < layout.gridY() + layout.contentHeight() && vertical != 0) {
            changePage(vertical > 0 ? -1 : 1); return true;
        }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }
    /** The rendered player is the only draggable surface; cards and buttons keep normal clicks. */
    private boolean overPreview(double x, double y) {
        return model3d() && x >= layout.detailX() + 4 && x < layout.detailX() + layout.detailWidth() - 4
                && y >= layout.gridY() + 28 && y < layout.gridY() + layout.contentHeight() - 50;
    }
    @Override public boolean mouseClicked(double x, double y, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && overPreview(x, y)) { dragging = true; return true; }
        return super.mouseClicked(x, y, button);
    }
    @Override public boolean mouseDragged(double x, double y, int button, double dragX, double dragY) {
        if (dragging && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            // Same sign convention as the vanilla mouse-follow preview, but unbounded on yaw
            // so the whole model (including its back) can be inspected.
            previewYaw -= (float) dragX * YAW_SENSITIVITY;
            previewPitch = Mth.clamp(previewPitch - (float) dragY * PITCH_SENSITIVITY, -PITCH_LIMIT, PITCH_LIMIT);
            return true;
        }
        return super.mouseDragged(x, y, button, dragX, dragY);
    }
    @Override public boolean mouseReleased(double x, double y, int button) {
        if (dragging && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) { dragging = false; return true; }
        return super.mouseReleased(x, y, button);
    }
    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_F && hasControlDown()) { setFocused(search); return true; }
        if (!search.isFocused() && WardrobeExtras.matchesOpenKey(key, scan)) { WardrobeExtras.drainKeyClicks(); onClose(); return true; }
        if (!search.isFocused() && (key == GLFW.GLFW_KEY_PAGE_DOWN || key == GLFW.GLFW_KEY_PAGE_UP)) {
            changePage(key == GLFW.GLFW_KEY_PAGE_DOWN ? 1 : -1); return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
        // Screen.render invokes this before its widgets. The custom shell is drawn below.
    }
    @Override public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        g.fillGradient(0, 0, width, height, BACK, 0xFF0A131D);
        int x = layout.x(), y = layout.y(), w = layout.width();
        g.fill(x, y, x + w, layout.bottom(), PANEL);
        g.renderOutline(x, y, w, layout.height(), LINE);
        g.fill(x, y, x + 3, y + 28, BRASS);
        g.drawString(font, title, x + 12, y + 13, INK, false);
        if (!hats.visible) {
            Component count = !received && !titles() ? text("loading") : text("collection", ownedCount, totalCount);
            g.drawString(font, count, x + w - 12 - font.width(count), y + 13, MUTED, false);
        }
        renderDetail(g);
        super.render(g, mouseX, mouseY, delta);
        if (visible.isEmpty()) {
            Component empty = !received && !titles() ? text("loading") : text("no_results");
            int ty = layout.gridY() + 12;
            for (var line : font.split(empty, layout.gridWidth() - 16)) {
                g.drawString(font, line, layout.gridX() + 8, ty, MUTED, false); ty += 12;
            }
        }
        g.drawCenteredString(font, (page + 1) + " / " + pages(), layout.gridX() + 59, layout.bottom() - 20, MUTED);
        Component status = received && catalog.size() == 1 && query.isBlank() && !titles() && pendingId == null
                ? text("empty_catalog") : notice;
        clippedText(g, status, layout.gridX(), layout.bottom() - 40, w - 20, MUTED);
    }
    private void renderDetail(GuiGraphics g) {
        int x = layout.detailX(), y = layout.gridY(), w = layout.detailWidth(), h = layout.contentHeight();
        g.fill(x, y, x + w, y + h, BACK); g.renderOutline(x, y, w, h, LINE);
        Entry entry = selectedEntry();
        if (entry == null) { clippedText(g, text("select"), x + 10, y + 12, w - 20, MUTED); return; }
        if (entry.quality() != null) {
            g.fillGradient(x + 1, y + 1, x + w - 1, y + h - 1,
                    SkinQualityStyle.top(entry.quality(), 0), SkinQualityStyle.bottom(entry.quality()));
        }
        clippedText(g, entry.name(), x + 10, y + 10, w - 20, INK);
        int artTop = y + 28, artBottom = y + h - 50;
        if (entry.quality() != null) {
            clippedText(g, SkinQualityStyle.label(entry.quality()), x + 10, y + 22, w - 20, entry.color());
            artTop = y + 32;
            // Keep at least one 16px item visible at the minimum 320x240 GUI size.
            if (h < 130) artBottom = y + h - 46;
        }
        // Cabinet rails frame the actual model; no replacement illustration obscures it.
        g.fill(x + 12, artBottom + 1, x + w - 12, artBottom + 2, LINE);
        if (model3d()) {
            // Other players see the real stack in third person, so preview exactly that.
            final int previewTop = artTop, previewBottom = artBottom;
            previewSession.render(minecraft.player, type() + "/" + entry.id(), () ->
                    PlayerPreview.render(g, x + 4, previewTop, x + w - 4, previewBottom, previewYaw, previewPitch,
                            handStack(entry), headStack(entry), "hat".equals(type())));
        } else {
            int size = Math.max(16, Math.min(w - 32, artBottom - artTop - 4));
            g.enableScissor(x + 4, artTop, x + w - 4, artBottom);
            try {
                drawIcon(g, entry, x + w / 2, (artTop + artBottom) / 2, size);
            } finally {
                g.disableScissor();
            }
        }
        if (h > 180) clippedText(g, Component.literal(entry.id()), x + 10, artBottom - 12, w - 20, MUTED);
        clippedText(g, state(entry), x + 10, y + h - 42, w - 20 - (view.visible ? 48 : 0),
                entry.equipped() ? MINT : MUTED);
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
        if (entry.icon().isEmpty()) { g.drawCenteredString(font, "?", cx, cy - 4, MUTED); return; }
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
        String value = component.getString();
        if (font.width(value) > maxWidth) value = font.plainSubstrByWidth(value, Math.max(0, maxWidth - font.width("…"))) + "…";
        g.drawString(font, value, x, y, color, false);
    }
    private class ActionButton extends Button {
        boolean chosen;
        ActionButton(int x, int y, int w, int h, Component label, OnPress press) {
            super(x, y, w, h, label, press, DEFAULT_NARRATION);
        }
        @Override protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float delta) {
            int border = chosen || isFocused() ? BRASS : isHovered() && active ? MINT : LINE;
            g.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), chosen ? 0xFF3B4C52 : TILE);
            g.renderOutline(getX(), getY(), getWidth(), getHeight(), border);
            if (chosen) g.fill(getX() + 3, getY() + getHeight() - 2, getX() + getWidth() - 3, getY() + getHeight() - 1, BRASS);
            g.enableScissor(getX() + 3, getY(), getX() + getWidth() - 3, getY() + getHeight());
            try {
                g.drawCenteredString(font, getMessage(), getX() + getWidth() / 2, getY() + (getHeight() - 8) / 2, active ? INK : MUTED);
            } finally {
                g.disableScissor();
            }
        }
    }
    private final class TileButton extends ActionButton {
        private static final float CARD_TEXT_SCALE = 0.75F;
        private final Entry entry;
        private final Component baseTooltip, baseNarration;
        private Component cardText;
        TileButton(int x, int y, Entry entry) {
            super(x, y, layout.cardWidth(), layout.cardHeight(), entry.name().copy().append(" · ").append(state(entry))
                            .append(entry.quality() == null ? Component.empty() : Component.literal(" · ").append(SkinQualityStyle.label(entry.quality()))),
                    b -> { selected = entry.id(); cachedSelectedEntry = entry; updateControls(); });
            this.entry = entry;
            Component tooltip = entry.name().copy().append("\n").append(state(entry)).append("\n" + entry.id());
            if (entry.quality() != null) tooltip = tooltip.copy().append("\n").append(SkinQualityStyle.label(entry.quality()));
            if (!"title".equals(type())) {
                Component description = legacySkinDescription(type(), entry.id());
                if (!description.getString().isEmpty()) tooltip = tooltip.copy().append("\n").append(description);
            }
            baseTooltip = tooltip.copy().append(entry.available() ? Component.empty() : text("missing_hint"));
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
        @Override protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float delta) {
            refreshCardText();
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            boolean picked = selected.equals(entry.id());
            if (entry.quality() == null) g.fill(x, y, x + w, y + h, picked ? 0xFF304957 : TILE);
            else g.fillGradient(x, y, x + w, y + h,
                    SkinQualityStyle.top(entry.quality(), picked || isHovered() ? 1 : 0), SkinQualityStyle.bottom(entry.quality()));
            g.renderOutline(x, y, w, h, isFocused() ? INK : picked ? BRASS : isHovered() ? MINT : LINE);
            g.fill(x + 1, y + 1, x + 3, y + h - 1, entry.color());
            int size = Math.max(16, Math.min(44, h - 40));
            g.enableScissor(x + 4, y + 2, x + w - 4, y + h - 29);
            try {
                drawIcon(g, entry, x + w / 2, y + (h - 28) / 2, size);
            } finally {
                g.disableScissor();
            }
            clippedText(g, entry.name(), x + 7, y + h - 26, w - 14, entry.owned() ? INK : MUTED);
            Component status = state(entry);
            int statusWidth = w - 14;
            if (cardText != null) {
                // Preserve room for the ownership/equipment status even on the smallest cards.
                statusWidth = Math.min(font.width(status), Math.max(1, (w - 18) / 2));
                int textWidth = w - 18 - statusWidth;
                renderCardText(g, x + w - 7, y + h - 13, textWidth);
            }
            clippedText(g, status, x + 7, y + h - 13, statusWidth, entry.equipped() ? MINT : MUTED);
        }
        private void renderCardText(GuiGraphics g, int right, int top, int maxWidth) {
            if (maxWidth <= 0) return;
            int unscaledWidth = (int) Math.floor(maxWidth / CARD_TEXT_SCALE);
            FormattedText display = cardText;
            if (font.width(display) > unscaledWidth) {
                Component ellipsis = Component.literal("…").setStyle(cardText.getStyle());
                if (font.width(ellipsis) > unscaledWidth) return;
                display = FormattedText.composite(font.substrByWidth(cardText,
                        Math.max(0, unscaledWidth - font.width(ellipsis))), ellipsis);
            }
            g.pose().pushPose();
            try {
                g.pose().translate(right - font.width(display) * CARD_TEXT_SCALE,
                        top + font.lineHeight * (1 - CARD_TEXT_SCALE), 0);
                g.pose().scale(CARD_TEXT_SCALE, CARD_TEXT_SCALE, 1);
                g.drawString(font, Language.getInstance().getVisualOrder(display), 0, 0, INK, false);
            } finally { g.pose().popPose(); }
        }
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() {
        if (minecraft == null) return;
        Screen target = parent instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>
                && CardGuiGameState.gameActiveOrStarting() ? null : parent;
        minecraft.setScreen(target);
    }
}
