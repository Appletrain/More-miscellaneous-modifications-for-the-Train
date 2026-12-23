package com.habitrain.lottery.storage;

import com.habitrain.core.api.PlayerSyncProvider;
import com.habitrain.lottery.record.LocalMatchRecordStore;
import net.exmo.sre.record.MatchRecord;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class LotteryMatchSync implements PlayerSyncProvider {
    public String id() { return "matches"; }
    public boolean history() { return true; }
    public boolean ready(UUID id) { return WorldLotteryPaths.ready(); }
    public Map<UUID, Long> discover(Path world) throws IOException {
        return LotteryPlayerSync.scan(world.resolve(WorldLotteryPaths.ROOT_DIR).resolve("records/matches"));
    }
    public Snapshot read(Path world, UUID id) throws IOException {
        synchronized (LocalMatchRecordStore.writeLock()) {
            Path path = MetaFeaturePaths.matchFile(id.toString());
            if (Files.notExists(path)) return null;
            if (Files.isSymbolicLink(path) || Files.size(path) > 4194304) throw new IOException("Invalid match");
            String json = Files.readString(path);
            if (!id.toString().equals(MatchRecord.fromJson(json).matchId)) throw new IOException("Invalid match ID");
            return new Snapshot(Files.getLastModifiedTime(path).toMillis(), json);
        }
    }
    public void write(Path world, UUID id, String json) throws IOException {
        MatchRecord record = MatchRecord.fromJson(json);
        if (!id.toString().equals(record.matchId) || !LocalMatchRecordStore.save(record))
            throw new IOException("Cannot import match");
    }
}
