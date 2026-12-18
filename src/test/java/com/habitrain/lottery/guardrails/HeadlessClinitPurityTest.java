package com.habitrain.lottery.guardrails;

import com.habitrain.lottery.api.bridge.LotteryPublicQueryAndSkinApi;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Inspect only the main compilation output. No client bootstrap or GL context is installed in tests. */
class HeadlessClinitPurityTest {
    @Test
    void publicApiClassesInitializeWithoutMinecraftBootstrap() throws Exception {
        var api = LotteryPublicQueryAndSkinApi.class;
        var root = Path.of(api.getProtectionDomain().getCodeSource().getLocation().toURI());
        var failures = new ArrayList<String>();
        try (var files = Files.walk(root.resolve("com/habitrain/lottery/api"))) {
            var classes = files.filter(file -> file.toString().endsWith(".class")).toList();
            assertFalse(classes.isEmpty(), "No compiled Lottery API classes found");
            for (var file : classes) {
                String relative = root.relativize(file).toString().replace(File.separatorChar, '.');
                String name = relative.substring(0, relative.length() - ".class".length());
                try {
                    Class.forName(name, true, api.getClassLoader());
                } catch (Throwable failure) {
                    failures.add(name + " -> " + failure + " / " + failure.getCause());
                }
            }
        }
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
    }
}
