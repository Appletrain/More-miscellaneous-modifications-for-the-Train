package com.habitrain.lottery.mixin;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that SRE 5.0.0 structurally eradicated the legacy upstream account-coin faucet,
 * item-skin coin conversion, and MySQL sync stores so zero in-game account coins or DB writes
 * can leak at runtime.
 */
class AccountCoinRewardMixinsTargetTest {
    private static final String SRE_JAR = System.getProperty("habitrain.test.sreJar", "libs/star_rail_express-5.0.0.jar");
    private static final String PROGRESSION = "io/wifi/starrailexpress/progression/ProgressionDataManager";
    private static final String PROGRESSION_STATE = "io/wifi/starrailexpress/progression/ProgressionState";

    private static final List<String> REMOVED_UPSTREAM_CLASSES = List.of(
            "io/wifi/starrailexpress/data/PlayerEconomyManager",
            "io/wifi/starrailexpress/data/PlayerEconomyManager$EconomyState",
            "io/wifi/starrailexpress/data/MysqlPlayerDataStore",
            "io/wifi/starrailexpress/util/ItemSkinManager",
            "io/wifi/starrailexpress/cca/SREPlayerSkinsComponent",
            "net/exmo/sre/sync/EquippedSkinsDatabaseSync",
            "net/exmo/sre/repair/network/RepairRoleShopPurchaseC2SPacket"
    );

    private static final List<String> SURVIVING_CALLERS = List.of(
            "org/agmas/noellesroles/game/roles/killer/warlock/WarlockPlayerComponent",
            "org/agmas/noellesroles/game/roles/killer/undead_lord/UndeadLordPlayerComponent",
            "org/agmas/noellesroles/game/roles/killer/manipulator/ManipulatorPlayerComponent",
            "org/agmas/noellesroles/init/events/NRDeathEvents",
            PROGRESSION
    );

    @Test
    void upstreamEconomySkinAndMysqlClassesAreStructurallyRemoved() throws IOException {
        Path jar = Path.of(SRE_JAR);
        assertTrue(Files.isRegularFile(jar), "Missing runtime dependency " + SRE_JAR);
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            for (String removed : REMOVED_UPSTREAM_CLASSES) {
                assertNull(zip.getEntry(removed + ".class"),
                        "Retired class must remain absent in SRE 5.0.0: " + removed);
            }
        }
    }

    @Test
    void survivingCallersNeverInvokeAddCoinNum() throws IOException {
        for (String className : SURVIVING_CALLERS) {
            ClassNode caller = readJarClass(className);
            for (MethodNode method : caller.methods) {
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn instanceof MethodInsnNode call) {
                        assertFalse("addCoinNum".equals(call.name),
                                className + "#" + method.name + " unexpectedly calls addCoinNum on " + call.owner);
                    }
                }
            }
        }
    }

    @Test
    void progressionManagerHasZeroClaimedCoinRewardWrites() throws IOException {
        ClassNode progression = readJarClass(PROGRESSION);
        int writes = 0;
        for (MethodNode method : progression.methods) {
            assertFalse("grantExperience".equals(method.name),
                    "Legacy grantExperience coin reward should remain removed in SRE 5.0.0");
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof FieldInsnNode field && field.getOpcode() == Opcodes.PUTFIELD
                        && PROGRESSION_STATE.equals(field.owner)
                        && "claimedCoinRewards".equals(field.name)) {
                    writes++;
                }
            }
        }
        assertEquals(0, writes, "ProgressionDataManager must not write claimedCoinRewards in SRE 5.0.0");
    }

    private static ClassNode readJarClass(String className) throws IOException {
        Path jar = Path.of(SRE_JAR);
        assertTrue(Files.isRegularFile(jar), "Missing runtime dependency " + SRE_JAR);
        ClassNode node = new ClassNode();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry entry = zip.getEntry(className + ".class");
            assertNotNull(entry, SRE_JAR + " missing expected class " + className);
            try (InputStream in = zip.getInputStream(entry)) {
                new ClassReader(in).accept(node, 0);
            }
        }
        return node;
    }
}
