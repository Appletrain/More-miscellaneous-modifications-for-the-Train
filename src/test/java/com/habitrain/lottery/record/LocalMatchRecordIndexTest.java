package com.habitrain.lottery.record;

import com.google.gson.Gson;
import net.exmo.sre.record.MatchRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure unit test for newest-first + dedupe logic used by LocalMatchRecordStore index.
 */
class LocalMatchRecordIndexTest {
    private static final Gson GSON = new Gson();

    @TempDir
    Path temp;

    @Test
    void repeatedRepairKeepsTheOriginalIndexAndBackupButRereadsEveryEntity() throws Exception {
        Path matches = Files.createDirectories(temp.resolve("records/matches"));
        Path index = matches.resolveSibling("index.jsonl");
        Path backup = matches.resolveSibling("index.jsonl.bak");
        Path match = matches.resolve("one.json");
        Files.writeString(match, GSON.toJson(summary("one", 100)));
        assertTrue(LocalMatchRecordStore.repairIndex(temp));
        String original = Files.readString(index);
        FileTime mark = FileTime.fromMillis(1_600_000_000_000L);
        Files.setLastModifiedTime(index, mark);
        assertTrue(LocalMatchRecordStore.repairIndex(temp));
        assertEquals(mark, Files.getLastModifiedTime(index));
        assertFalse(Files.exists(backup));

        Files.writeString(match, GSON.toJson(summary("one", 200)));
        assertTrue(LocalMatchRecordStore.repairIndex(temp));
        assertEquals(200, LocalMatchRecordStore.readAllSummariesNewestFirst(temp).getFirst().createdAt);
        assertEquals(original, Files.readString(backup));
    }

    @Test
    void interruptedRepairAndTrailingGarbageAlwaysRebuildFromEntities() throws Exception {
        Path matches = Files.createDirectories(temp.resolve("records/matches"));
        Path index = matches.resolveSibling("index.jsonl");
        Files.writeString(matches.resolve("one.json"), GSON.toJson(summary("one", 100)));
        assertTrue(LocalMatchRecordStore.repairIndex(temp));
        String original = Files.readString(index);
        for (String bad : List.of("", original.substring(0, original.length() - 2), original + "x", original.replace("100", "200"))) {
            Files.writeString(index, bad);
            assertTrue(LocalMatchRecordStore.repairIndex(temp));
            assertEquals(original, Files.readString(index));
        }
        Files.delete(matches.resolve("one.json"));
        assertTrue(LocalMatchRecordStore.repairIndex(temp));
        assertEquals("", Files.readString(index));
        Files.delete(index);
        assertTrue(LocalMatchRecordStore.repairIndex(temp));
        assertEquals("", Files.readString(index));
    }

    @Test
    void newestFirstAndDedupe() throws Exception {
        Path index = temp.resolve("index.jsonl");
        List<MatchRecord.Summary> rows = new ArrayList<>();
        rows.add(summary("a", 100));
        rows.add(summary("b", 200));
        rows.add(summary("c", 300));
        rows.add(summary("b", 250)); // newer duplicate of b
        StringBuilder sb = new StringBuilder();
        for (MatchRecord.Summary s : rows) {
            sb.append(GSON.toJson(s)).append('\n');
        }
        Files.writeString(index, sb.toString(), StandardCharsets.UTF_8);

        List<MatchRecord.Summary> parsed = new ArrayList<>();
        for (String line : Files.readAllLines(index, StandardCharsets.UTF_8)) {
            if (line.isBlank()) continue;
            parsed.add(GSON.fromJson(line, MatchRecord.Summary.class));
        }
        parsed.sort(Comparator.comparingLong((MatchRecord.Summary s) -> s.createdAt).reversed());
        List<MatchRecord.Summary> deduped = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        for (MatchRecord.Summary s : parsed) {
            if (seen.add(s.matchId)) {
                deduped.add(s);
            }
        }
        assertEquals(3, deduped.size());
        assertEquals("c", deduped.get(0).matchId);
        assertEquals("b", deduped.get(1).matchId);
        assertEquals(250, deduped.get(1).createdAt);
        assertEquals("a", deduped.get(2).matchId);

        // window 0,2
        List<MatchRecord.Summary> page = deduped.subList(0, 2);
        assertEquals(2, page.size());
        assertEquals("c", page.get(0).matchId);
        assertEquals("b", page.get(1).matchId);
    }

    private static MatchRecord.Summary summary(String id, long createdAt) {
        MatchRecord.Summary s = new MatchRecord.Summary();
        s.matchId = id;
        s.createdAt = createdAt;
        s.playerCount = 1;
        return s;
    }
}
