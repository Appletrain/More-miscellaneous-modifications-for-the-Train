package com.habitrain.lottery.storage;

import com.google.gson.*;
import com.habitrain.core.api.PlayerSyncProvider;
import com.habitrain.lottery.backpack.ActiveCardForces;
import com.habitrain.lottery.backpack.LocalBackpackStore;
import com.habitrain.lottery.card.SelfSelectForces;
import com.habitrain.lottery.crate.CrateService;
import com.habitrain.lottery.mail.LocalMailboxStore;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** One revision covers all three sides of a purchase or mail claim. */
public final class LotteryPlayerSync implements PlayerSyncProvider {
    private static final Gson GSON = new Gson();
    private static final Map<String, String> PARTS = new TreeMap<>(Map.of("account", "players", "mail", "mail/players",
            "cards", "backpack/players"));
    private static final String JOURNAL = "sync-import";
    private static final Set<UUID> blocked = java.util.concurrent.ConcurrentHashMap.newKeySet();
    public static boolean blocked(UUID id) { return id != null && blocked.contains(id); }
    static void clear() { blocked.clear(); }
    public String id() { return "lottery"; }
    public boolean partial() { return true; }
    static Map<UUID, Long> scan(Path dir) throws IOException {
        Map<UUID, Long> found = new HashMap<>();
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return found;
        try (var files = Files.newDirectoryStream(dir, "*.json")) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                if (name.length() != 41 || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
                try {
                    UUID id = UUID.fromString(name.substring(0, 36));
                    if (name.equals(id + ".json")) found.put(id, Files.getLastModifiedTime(file).toMillis());
                } catch (IllegalArgumentException ignored) { }
            }
        }
        return found;
    }
    public Map<UUID, Long> discover(Path world) throws IOException {
        Map<UUID, Long> found = new HashMap<>();
        for (String folder : PARTS.values()) scan(world.resolve(WorldLotteryPaths.ROOT_DIR).resolve(folder))
                .forEach((id, time) -> found.merge(id, time, Math::max));
        return found;
    }
    public boolean ready(UUID id) {
        return PlayerLotteryStore.get().canSyncOffline(id) && CrateService.canSyncAccount(id)
                && !ActiveCardForces.reservationsSnapshot().containsKey(id)
                && !SelfSelectForces.reservationsSnapshot().containsKey(id);
    }
    private static Path part(Path root, UUID id, String part) throws IOException {
        Path dir = root.resolve(PARTS.get(part));
        Path file = dir.resolve(id + ".json");
        if (Files.isSymbolicLink(dir) || Files.isSymbolicLink(file)) throw new IOException("Linked account");
        return file;
    }
    static JsonObject checked(String json) throws IOException {
        var bundle = JsonParser.parseString(json).getAsJsonObject();
        if (bundle.size() == 0 || !PARTS.keySet().containsAll(bundle.keySet())) throw new IOException("Invalid account");
        if (bundle.has("account")) {
            var obj = bundle.getAsJsonObject("account");
            var a = GSON.fromJson(obj, PlayerLotteryData.class);
            if (a.version != 2 || !obj.has("greenApples") || a.greenApples < 0 || obj.has("coinNum") || obj.has("lootChance")
                    || a.pendingLimitBreak != null || !a.pendingCardUses.isEmpty() || !a.pendingCrateDebits.isEmpty()
                    || !a.pendingRewardReceipts.isEmpty() || !a.dailyTaskPending.isEmpty())
                throw new IOException("Invalid or unsettled account");
        }
        if (bundle.has("mail")) {
            var obj = bundle.getAsJsonObject("mail");
            var mail = GSON.fromJson(obj, LocalMailboxStore.FileRoot.class);
            if (mail.version != 1 || !obj.has("mails") || mail.mails == null) throw new IOException("Invalid mailbox");
        }
        if (bundle.has("cards")) {
            var obj = bundle.getAsJsonObject("cards");
            var cards = GSON.fromJson(obj, LocalBackpackStore.FileRoot.class);
            if (cards.version != 1 || !obj.has("cards") || cards.cards == null || cards.selfSelectCards < 0
                    || cards.limitBreakCards < 0 || cards.cards.values().stream().anyMatch(v -> v == null || v < 0))
                throw new IOException("Invalid backpack");
        }
        return bundle;
    }
    public Snapshot read(Path world, UUID id) throws IOException {
        Path root = WorldLotteryPaths.root();
        if (!world.equals(root.getParent()) || !ready(id)) throw new IOException("Account busy");
        for (String dir : List.of("reward-deliveries", "faction-refunds")) {
            Path path = root.resolve(dir).resolve(id.toString());
            if (Files.isDirectory(path)) try (var files = Files.list(path)) {
                if (files.findAny().isPresent()) throw new IOException("Pending settlement");
            }
        }
        if (Files.exists(root.resolve("faction-refunds").resolve(id + ".json"))
                || Files.exists(root.resolve(JOURNAL).resolve(id + ".json"))) throw new IOException("Pending recovery");
        long modified = 0;
        JsonObject parts = new JsonObject();
        for (String name : PARTS.keySet()) {
            Path path = part(root, id, name);
            if (Files.notExists(path)) {
                if (Files.exists(AtomicJsonFiles.bakPath(path))) throw new IOException("Pending backup recovery");
                continue;
            }
            if (Files.size(path) > 4194304) throw new IOException("Oversize account");
            parts.add(name, JsonParser.parseString(Files.readString(path)));
            modified = Math.max(modified, Files.getLastModifiedTime(path).toMillis());
        }
        if (parts.size() == 0) return null;
        String json = parts.toString();
        checked(json);
        return new Snapshot(modified, json);
    }
    public String reconcile(String winner, String older) throws IOException {
        var newer = checked(winner);
        var previous = checked(older);
        var merged = new JsonObject();
        for (String name : PARTS.keySet()) {
            if (newer.has(name)) merged.add(name, newer.get(name));
            else if (previous.has(name)) merged.add(name, previous.get(name));
        }
        return merged.toString();
    }
    public void write(Path world, UUID id, String json) throws IOException {
        if (!ready(id)) throw new IOException("Account busy");
        Path root = WorldLotteryPaths.root();
        var bundle = checked(json);
        for (String name : PARTS.keySet()) {
            if (!bundle.has(name) && Files.exists(part(root, id, name)))
                throw new IOException("Incoming snapshot lacks local " + name);
        }
        Path journal = root.resolve(JOURNAL).resolve(id + ".json");
        if (Files.exists(journal) || !AtomicJsonFiles.writeString(journal, json, StandardCharsets.UTF_8, true, false))
            throw new IOException("Cannot prepare account import");
        PlayerLotteryStore.get().invalidateOffline(id);
        try { commit(root, journal, id, bundle); }
        catch (IOException | RuntimeException failure) {
            blocked.add(id);
            throw failure;
        }
    }
    private static void commit(Path root, Path journal, UUID id, JsonObject bundle) throws IOException {
        for (String name : bundle.keySet()) {
            Path path = part(root, id, name);
            String data = bundle.get(name).toString();
            if (Files.isRegularFile(path) && data.equals(Files.readString(path))) continue;
            if (!AtomicJsonFiles.writeString(path, data, StandardCharsets.UTF_8, true, true))
                throw new IOException("Failed account import " + name);
        }
        Files.delete(journal);
        blocked.remove(id);
    }
    /** Complete interrupted imports before any reward recovery or login. */
    public static void recover(Path root) throws IOException {
        Path dir = root.resolve(JOURNAL);
        if (Files.notExists(dir)) return;
        try (var files = Files.newDirectoryStream(dir, "*.json")) {
            for (Path journal : files) {
                String name = journal.getFileName().toString();
                UUID id = UUID.fromString(name.substring(0, name.length() - 5));
                if (!name.equals(id + ".json")) throw new IOException("Invalid journal");
                commit(root, journal, id, checked(Files.readString(journal)));
            }
        }
    }
}
