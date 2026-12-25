package com.habitrain.lottery.block;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.habitrain.lottery.api.player.HabiAssetResult;
import com.habitrain.lottery.api.player.HabiFailure;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ChristmasGiftBillboardRewardTest {

    @Test
    void rewardTargetsChickenOnHeadHat() {
        assertEquals("hat", ChristmasGiftBillboardReward.SKIN_TYPE);
        assertEquals("chickenonhead", ChristmasGiftBillboardReward.SKIN_ID);
    }

    @Test
    void evaluateAndClaimCoversAllOutcomesWithoutSideEffectsWhenSkipped() {
        AtomicInteger calls = new AtomicInteger();

        assertEquals(ChristmasGiftBillboardReward.Outcome.UNAVAILABLE,
                ChristmasGiftBillboardReward.evaluateAndClaim(false, false, () -> {
                    calls.incrementAndGet();
                    return HabiAssetResult.success();
                }));
        assertEquals(0, calls.get());

        assertEquals(ChristmasGiftBillboardReward.Outcome.ALREADY_CLAIMED,
                ChristmasGiftBillboardReward.evaluateAndClaim(true, true, () -> {
                    calls.incrementAndGet();
                    return HabiAssetResult.success();
                }));
        assertEquals(0, calls.get());

        assertEquals(ChristmasGiftBillboardReward.Outcome.CLAIMED,
                ChristmasGiftBillboardReward.evaluateAndClaim(true, false, () -> {
                    calls.incrementAndGet();
                    return HabiAssetResult.success();
                }));
        assertEquals(1, calls.get());

        assertEquals(ChristmasGiftBillboardReward.Outcome.FAILED,
                ChristmasGiftBillboardReward.evaluateAndClaim(true, false, () -> {
                    calls.incrementAndGet();
                    return HabiAssetResult.fail(HabiFailure.WRITE_FAILED);
                }));
        assertEquals(2, calls.get());
    }

    @Test
    void billboardAssetsModelsTexturesAndLangAreCompleteAndValid() {
        JsonObject blockstate = readJson("assets/habitrain_lottery/blockstates/christmas_gift_billboard.json");
        JsonObject variants = blockstate.getAsJsonObject("variants");
        assertNotNull(variants);
        for (String facing : List.of("north", "east", "south", "west")) {
            for (String half : List.of("lower", "upper")) {
                String key = "facing=" + facing + ",half=" + half;
                assertTrue(variants.has(key), "Missing blockstate variant: " + key);
            }
        }

        for (String modelPath : List.of(
                "assets/habitrain_lottery/models/block/christmas_gift_billboard_lower.json",
                "assets/habitrain_lottery/models/block/christmas_gift_billboard_upper.json",
                "assets/habitrain_lottery/models/item/christmas_gift_billboard.json")) {
            JsonObject model = readJson(modelPath);
            JsonObject textures = model.getAsJsonObject("textures");
            assertNotNull(textures, "Missing textures in " + modelPath);
            for (Map.Entry<String, JsonElement> entry : textures.entrySet()) {
                String texId = entry.getValue().getAsString();
                assertTrue(texId.startsWith("habitrain_lottery:block/"), "Unexpected texture id: " + texId);
                String png = "assets/habitrain_lottery/textures/" + texId.substring("habitrain_lottery:".length()) + ".png";
                assertNotNull(getClass().getClassLoader().getResource(png), "Missing texture PNG: " + png);
            }
            JsonArray elements = model.getAsJsonArray("elements");
            assertNotNull(elements, "Missing elements in " + modelPath);
            assertFalse(elements.isEmpty(), "Empty elements in " + modelPath);
            for (JsonElement elem : elements) {
                JsonObject obj = elem.getAsJsonObject();
                assertBoundsInMinecraftRange(obj.getAsJsonArray("from"), modelPath);
                assertBoundsInMinecraftRange(obj.getAsJsonArray("to"), modelPath);
            }
        }

        for (String lang : List.of(
                "assets/habitrain_lottery/lang/zh_cn.json",
                "assets/habitrain_lottery/lang/en_us.json")) {
            JsonObject table = readJson(lang);
            for (String key : List.of(
                    "block.habitrain_lottery.christmas_gift_billboard",
                    "item.habitrain_lottery.christmas_gift_billboard",
                    ChristmasGiftBillboardReward.MSG_CLAIMED,
                    ChristmasGiftBillboardReward.MSG_ALREADY_CLAIMED,
                    ChristmasGiftBillboardReward.MSG_UNAVAILABLE,
                    ChristmasGiftBillboardReward.MSG_FAILED)) {
                assertTrue(table.has(key) && !table.get(key).getAsString().isBlank(),
                        "Missing translation key " + key + " in " + lang);
            }
        }

        JsonObject loot = readJson("data/habitrain_lottery/loot_table/blocks/christmas_gift_billboard.json");
        assertNotNull(loot.getAsJsonArray("pools"));
    }

    private void assertBoundsInMinecraftRange(JsonArray vec, String modelPath) {
        assertEquals(3, vec.size(), "Coordinate must have 3 components in " + modelPath);
        for (int i = 0; i < 3; i++) {
            double v = vec.get(i).getAsDouble();
            assertTrue(v >= -16.0 && v <= 32.0,
                    "Out-of-bounds MC model coordinate " + v + " in " + modelPath);
        }
    }

    private JsonObject readJson(String resourcePath) {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(resourcePath)) {
            assertNotNull(in, "Missing resource: " + resourcePath);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            throw new AssertionError("Failed reading " + resourcePath, e);
        }
    }
}
