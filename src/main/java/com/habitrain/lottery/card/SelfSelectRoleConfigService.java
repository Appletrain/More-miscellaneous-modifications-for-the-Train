package com.habitrain.lottery.card;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.storage.AtomicJsonFiles;
import com.habitrain.lottery.storage.WorldLotteryPaths;
import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import net.minecraft.resources.ResourceLocation;

import java.nio.file.Path;
import java.util.List;

/** Validates and persists before publishing a new server-authoritative policy. */
public final class SelfSelectRoleConfigService {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    public static final String FILE = "self_select_roles.json";
    private static Path boundFile;
    private static SelfSelectRoleConfig config = new SelfSelectRoleConfig();
    private static List<ResourceLocation> parsedDisabledRoles = List.of();
    private static boolean readable;
    private static boolean writable;
    private static boolean usedBackup;
    private static String loadError = "not_ready";

    private SelfSelectRoleConfigService() { }

    public record Snapshot(SelfSelectRoleConfig config, List<CardUseService.RoleCandidate> roles, boolean writable) { }

    private static List<ResourceLocation> parseDisabledIds(SelfSelectRoleConfig cfg) {
        if (cfg == null || cfg.disabledRoles == null || cfg.disabledRoles.isEmpty()) {
            return List.of();
        }
        java.util.ArrayList<ResourceLocation> list = new java.util.ArrayList<>(cfg.disabledRoles.size());
        for (String id : cfg.disabledRoles) {
            ResourceLocation parsed = ResourceLocation.tryParse(id);
            if (parsed != null) {
                list.add(parsed);
            }
        }
        return List.copyOf(list);
    }

    public static synchronized void reset() {
        boundFile = null;
        config = new SelfSelectRoleConfig();
        parsedDisabledRoles = List.of();
        readable = writable = usedBackup = false;
        loadError = "not_ready";
    }

    public static synchronized void load() {
        Path file = WorldLotteryPaths.configFile(FILE);
        if (file == null || file.equals(boundFile)) return;
        reset();
        boundFile = file;
        var loaded = AtomicJsonFiles.readJson(file, SelfSelectRoleConfig.class, GSON);
        if (loaded.corrupt()) {
            loadError = "corrupt";
            HabiLotteryMod.LOGGER.error("Role card config is corrupt. New card uses are blocked until repaired");
            return;
        }
        try {
            SelfSelectRoleConfig next = loaded.ok() ? loaded.value() : new SelfSelectRoleConfig();
            next.validate();
            config = next;
            parsedDisabledRoles = parseDisabledIds(next);
            readable = true;
            usedBackup = loaded.usedBackup();
            writable = loaded.ok() || AtomicJsonFiles.writeJson(file, config, GSON, true, true);
            loadError = writable ? "" : "write_failed";
        } catch (RuntimeException invalid) {
            loadError = "corrupt";
            HabiLotteryMod.LOGGER.error("Invalid self-select role config; original file retained", invalid);
        }
    }

    public static synchronized boolean cardUseEnabled() {
        load();
        return WorldLotteryPaths.ready() && readable && config.cardUseEnabled;
    }

    /** Keep role eligibility independent so existing reservations can still be resolved. */
    public static synchronized boolean isAllowed(ResourceLocation role) {
        load();
        if (!WorldLotteryPaths.ready() || !readable || role == null) return false;
        if (!config.restrictionsEnabled || parsedDisabledRoles.isEmpty()) return true;
        ResourceLocation canonical = SelfSelectForces.canonicalize(role);
        for (ResourceLocation id : parsedDisabledRoles) {
            if (id.equals(role) || SelfSelectForces.canonicalize(id).equals(canonical)) {
                return false;
            }
        }
        return true;
    }

    public static synchronized String snapshotJson() {
        load();
        List<CardUseService.RoleCandidate> roles = CardUseService.listUnrestrictedCandidates(FactionCardType.NONE)
                .stream().map(CardUseService.RoleCandidate::new).toList();
        // Display restrictions written against an old alias on the current canonical row too.
        SelfSelectRoleConfig view = config.copy();
        view.disabledRoles.clear();
        for (String id : config.disabledRoles) {
            view.disabledRoles.add(SelfSelectForces.canonicalize(ResourceLocation.parse(id)).toString());
        }
        return GSON.toJson(new Snapshot(view, roles, writable));
    }

    public static synchronized String loadError() {
        load();
        return loadError;
    }

    /** Empty result means saved; all failures leave both the draft and live policy intact. */
    public static synchronized String apply(String json) {
        load();
        if (!writable) return loadError.isEmpty() ? "not_ready" : loadError;
        SelfSelectRoleConfig next;
        try {
            JsonObject input = GSON.fromJson(json, JsonObject.class);
            if (input == null) return "malformed";
            // An older admin client editing only the role list must not reopen card use.
            if (!input.has("cardUseEnabled")) input.addProperty("cardUseEnabled", config.cardUseEnabled);
            if (!input.get("cardUseEnabled").isJsonPrimitive()
                    || !input.getAsJsonPrimitive("cardUseEnabled").isBoolean()) return "malformed";
            next = GSON.fromJson(input, SelfSelectRoleConfig.class);
            next.validate();
        } catch (RuntimeException invalid) {
            return "malformed";
        }
        if (next.revision != config.revision) return "conflict";
        next.revision++;
        if (!AtomicJsonFiles.writeJson(boundFile, next, GSON, true, !usedBackup)) return "write_failed";
        usedBackup = false;
        config = next;
        parsedDisabledRoles = parseDisabledIds(next);
        return "";
    }
}
