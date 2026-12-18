package com.habitrain.lottery.api.skin.client;

import com.habitrain.lottery.api.skin.SkinDefinition;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Skin API 3.1. Register on client init. First successful renderer owns the draw call. */
@Environment(EnvType.CLIENT)
public final class CustomSkinRenderPipeline {
    private CustomSkinRenderPipeline() {}

    public enum Kind { SELF, DISGUISED_AS, HIDDEN_ANONYMOUS }
    public record Identity(Kind kind, UUID targetUuid, boolean psychoMode) {
        public boolean allowsOwnSkinFor(String type) {
            return kind == Kind.SELF || (psychoMode && "bat".equals(type));
        }
    }
    public record Entry(String type, String id, boolean owned, boolean equipped) {}
    public interface Client {
        Identity resolve(LivingEntity player);
        BakedModel model(ItemStack stack, boolean inHand, BakedModel fallback);
        boolean isMissing(BakedModel model);
        BakedModel bakedModel(ResourceLocation id);
        boolean hasModel(String type, String id);
        List<Entry> entries();
    }
    private static volatile Client client;
    public static synchronized void install(Client impl) {
        if (client != null) throw new IllegalStateException("Skin client already installed");
        client = Objects.requireNonNull(impl);
    }
    public static Client client() { return Objects.requireNonNull(client, "Skin client not initialized"); }

    public interface Item {
        boolean render(ItemRenderer renderer, ItemStack stack, ItemDisplayContext context, boolean left,
                       PoseStack poses, MultiBufferSource buffers, int light, int overlay, BakedModel model);
    }
    public interface Hand {
        boolean render(AbstractClientPlayer player, float partial, float pitch, InteractionHand hand, float swing,
                       ItemStack stack, float equip, PoseStack poses, MultiBufferSource buffers, int light);
    }
    public interface Mesh {
        boolean render(BakedModel model, PoseStack poses, MultiBufferSource buffers, int light, int overlay);
    }
    public interface Head {
        boolean render(ItemInHandRenderer renderer, LivingEntity entity, ItemStack stack, ItemDisplayContext display,
                       boolean left, PoseStack poses, MultiBufferSource buffers, int light);
    }
    public interface Back {
        boolean render(PlayerModel<AbstractClientPlayer> model, PoseStack pose, MultiBufferSource buffers, int light,
                       AbstractClientPlayer player, float stride, float amount, float partial, float age, float yaw, float pitch);
    }
    public interface Owner { void around(LivingEntity entity, ItemStack stack, Runnable draw); }
    public interface Test { boolean hide(LivingEntity entity); }
    public interface Lookup { BakedModel wrap(ResourceLocation id, BakedModel original); }
    public interface Ready { boolean ready(ItemStack stack); }

    private static final Map<String, Item> WEAPONS = new ConcurrentHashMap<>();
    private static final Map<String, Back> BACKS = new ConcurrentHashMap<>();
    private static final Map<String, SkinVisualAttributes> ATTRIBUTES = new ConcurrentHashMap<>();
    public static void registerWeaponRenderer(String entry, Item renderer) {
        register(WEAPONS, entry, renderer);
    }
    public static Item getWeaponRenderer(String entry) { return entry == null ? null : WEAPONS.get(entry); }
    public static void registerBackRenderer(String entry, Back renderer) { register(BACKS, entry, renderer); }
    public static Back backRenderer(SkinDefinition skin) { return BACKS.get(skin.type() + "/" + skin.id()); }
    public static void registerAttributes(String entry, SkinVisualAttributes attrs) { register(ATTRIBUTES, entry, attrs); }
    public static SkinVisualAttributes attributes(String entry) {
        return entry == null ? SkinVisualAttributes.DEFAULT : ATTRIBUTES.getOrDefault(entry, SkinVisualAttributes.DEFAULT);
    }
    private static <T> void register(Map<String, T> entries, String entry, T value) {
        if (entries.putIfAbsent(entry, value) != null) throw new IllegalStateException("Duplicate renderer for " + entry);
    }

    public static final Event<Item> ITEM = EventFactory.createArrayBacked(Item.class,
            listeners -> (renderer, stack, context, left, poses, buffers, light, overlay, model) -> {
                for (var listener : listeners) {
                    if (listener.render(renderer, stack, context, left, poses, buffers, light, overlay, model)) return true;
                }
                return false;
            });
    public static final Event<Hand> HAND = EventFactory.createArrayBacked(Hand.class,
            listeners -> (player, partial, pitch, hand, swing, stack, equip, poses, buffers, light) -> {
                for (var listener : listeners) {
                    if (listener.render(player, partial, pitch, hand, swing, stack, equip, poses, buffers, light)) return true;
                }
                return false;
            });
    public static final Event<Mesh> MESH = EventFactory.createArrayBacked(Mesh.class,
            listeners -> (model, poses, buffers, light, overlay) -> {
                for (var listener : listeners) if (listener.render(model, poses, buffers, light, overlay)) return true;
                return false;
            });
    public static final Event<Head> HEAD = EventFactory.createArrayBacked(Head.class,
            listeners -> (renderer, entity, stack, display, left, poses, buffers, light) -> {
                for (var listener : listeners) {
                    if (listener.render(renderer, entity, stack, display, left, poses, buffers, light)) return true;
                }
                return false;
            });
    public static final Event<Lookup> MODEL = EventFactory.createArrayBacked(Lookup.class,
            listeners -> (id, original) -> {
                for (var listener : listeners) {
                    var next = listener.wrap(id, original);
                    if (next != null) original = next;
                }
                return original;
            });
    public static final Event<Owner> HOLDER = EventFactory.createArrayBacked(Owner.class, listeners -> {
        Owner chain = (entity, stack, draw) -> draw.run();
        for (int i = listeners.length - 1; i >= 0; i--) {
            Owner current = listeners[i], next = chain;
            chain = (entity, stack, draw) -> current.around(entity, stack, () -> next.around(entity, stack, draw));
        }
        return chain;
    });
    public static final Event<Test> HIDE_VIRTUAL_HAT = test();
    public static final Event<Test> HIDE_HEAD_ITEM = test();
    public static final Event<Test> HIDE_BACK = test();
    public static final Event<Test> HIDE_ARM = test();
    public static final Event<Ready> FLASH_READY = EventFactory.createArrayBacked(Ready.class, listeners -> stack -> {
        for (var listener : listeners) if (listener.ready(stack)) return true;
        return false;
    });
    private static Event<Test> test() {
        return EventFactory.createArrayBacked(Test.class, listeners -> entity -> {
            for (var listener : listeners) if (listener.hide(entity)) return true;
            return false;
        });
    }

    private static final ThreadLocal<Boolean> WARDROBE = new ThreadLocal<>();
    public static boolean renderingWardrobe() { return WARDROBE.get() != null; }
    public static void inWardrobe(Runnable draw) {
        if (renderingWardrobe()) { draw.run(); return; }
        WARDROBE.set(true);
        try { draw.run(); } finally { WARDROBE.remove(); }
    }
}
