package com.habitrain.lottery.bridge;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Regression tests for {@code jeb_} identity resolution in {@link DisguiseIdentityBridge}.
 */
class DisguiseIdentityBridgeJebTest {

    @Test
    void nonJebReturnsNullToAllowOtherDisguiseResolvers() {
        UUID subject = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        assertNull(DisguiseIdentityBridge.resolveJebTarget(false, subject, other));
        assertNull(DisguiseIdentityBridge.resolveJebTarget(false, subject, null));
    }

    @Test
    void jebWithoutCachedTargetHidesCosmeticsInsteadOfLeakingSelf() {
        UUID subject = UUID.randomUUID();
        var resolution = DisguiseIdentityBridge.resolveJebTarget(true, subject, null);
        assertEquals(DisguiseIdentityBridge.Kind.HIDDEN_ANONYMOUS, resolution.kind());
        assertNull(resolution.targetUuid());
    }

    @Test
    void jebShuffledToOtherPlayerDisguisesAsThatTarget() {
        UUID subject = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        var resolution = DisguiseIdentityBridge.resolveJebTarget(true, subject, target);
        assertEquals(DisguiseIdentityBridge.Kind.DISGUISED_AS, resolution.kind());
        assertEquals(target, resolution.targetUuid());
    }

    @Test
    void jebShuffledToSelfMatchesRolledSelfSkin() {
        UUID subject = UUID.randomUUID();
        var resolution = DisguiseIdentityBridge.resolveJebTarget(true, subject, subject);
        assertEquals(DisguiseIdentityBridge.Kind.SELF, resolution.kind());
        assertNull(resolution.targetUuid());
    }

    @Test
    void resolveServerChecksJebModifierToStripPersonalWeaponAndGrenadeSkins() throws java.io.IOException {
        boolean[] sawJebField = {false};
        boolean[] sawIsModifier = {false};
        try (var in = DisguiseIdentityBridgeJebTest.class.getClassLoader()
                .getResourceAsStream("com/habitrain/lottery/bridge/DisguiseIdentityBridge.class")) {
            org.junit.jupiter.api.Assertions.assertNotNull(in);
            new org.objectweb.asm.ClassReader(in).accept(new org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9) {
                @Override
                public org.objectweb.asm.MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                    if (!"resolveServer".equals(name)) {
                        return null;
                    }
                    return new org.objectweb.asm.MethodVisitor(org.objectweb.asm.Opcodes.ASM9) {
                        @Override
                        public void visitFieldInsn(int opcode, String owner, String fieldName, String fieldDesc) {
                            if ("JEB_".equals(fieldName)) {
                                sawJebField[0] = true;
                            }
                        }

                        @Override
                        public void visitMethodInsn(int opcode, String owner, String mName, String mDesc, boolean itf) {
                            if ("isModifier".equals(mName)) {
                                sawIsModifier[0] = true;
                            }
                        }
                    };
                }
            }, org.objectweb.asm.ClassReader.SKIP_DEBUG | org.objectweb.asm.ClassReader.SKIP_FRAMES);
        }
        org.junit.jupiter.api.Assertions.assertTrue(sawJebField[0], "resolveServer must check SEModifiers.JEB_");
        org.junit.jupiter.api.Assertions.assertTrue(sawIsModifier[0], "resolveServer must query WorldModifierComponent#isModifier");
    }

    @Test
    void clientFixedSkinConcealmentChecksPublicFixedSkinApi() throws java.io.IOException {
        boolean[] sawHasPublicFixedSkin = {false};
        boolean[] sawIsPublicLooseEndVisual = {false};
        try (var in = DisguiseIdentityBridgeJebTest.class.getClassLoader()
                .getResourceAsStream("com/habitrain/lottery/bridge/DisguiseIdentityBridge$Client.class")) {
            org.junit.jupiter.api.Assertions.assertNotNull(in);
            new org.objectweb.asm.ClassReader(in).accept(new org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9) {
                @Override
                public org.objectweb.asm.MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                    if (!"isConcealedByFixedSkin".equals(name)) {
                        return null;
                    }
                    return new org.objectweb.asm.MethodVisitor(org.objectweb.asm.Opcodes.ASM9) {
                        @Override
                        public void visitMethodInsn(int opcode, String owner, String mName, String mDesc, boolean itf) {
                            if ("io/wifi/starrailexpress/api/role/RoleClient".equals(owner)) {
                                if ("hasPublicFixedSkin".equals(mName)) sawHasPublicFixedSkin[0] = true;
                                if ("isPublicLooseEndVisual".equals(mName)) sawIsPublicLooseEndVisual[0] = true;
                            }
                        }
                    };
                }
            }, org.objectweb.asm.ClassReader.SKIP_DEBUG | org.objectweb.asm.ClassReader.SKIP_FRAMES);
        }
        org.junit.jupiter.api.Assertions.assertTrue(sawHasPublicFixedSkin[0],
                "Client#isConcealedByFixedSkin must check RoleClient#hasPublicFixedSkin");
        org.junit.jupiter.api.Assertions.assertTrue(sawIsPublicLooseEndVisual[0],
                "Client#isConcealedByFixedSkin must check RoleClient#isPublicLooseEndVisual");
    }
}
