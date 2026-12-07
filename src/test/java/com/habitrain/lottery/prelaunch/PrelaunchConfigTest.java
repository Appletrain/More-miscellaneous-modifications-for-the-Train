package com.habitrain.lottery.prelaunch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PrelaunchConfigTest {
    @TempDir
    Path configDir;

    @Test
    void firstLoadDefaultsToEnabledWithTwentySecondAutoContinueAndPersistsFile() throws Exception {
        PrelaunchConfig config = PrelaunchConfig.load(configDir);
        assertTrue(config.enabled);
        assertEquals(PrelaunchConfig.DEFAULT_AUTO_CONTINUE_SECONDS, config.autoContinueSeconds);
        assertEquals(20, config.autoContinueSeconds);

        Path file = configDir.resolve("habitrain_prelaunch.json");
        assertTrue(Files.isRegularFile(file));

        PrelaunchConfig reloaded = PrelaunchConfig.load(configDir);
        assertTrue(reloaded.enabled);
        assertEquals(20, reloaded.autoContinueSeconds);
    }

    @Test
    void saveAndReloadRespectsExplicitSettingsAndClampsNegativeSeconds() throws Exception {
        PrelaunchConfig initial = PrelaunchConfig.load(configDir);
        initial.save(false);

        PrelaunchConfig disabled = PrelaunchConfig.load(configDir);
        assertFalse(disabled.enabled);
        assertEquals(20, disabled.autoContinueSeconds);

        Path file = configDir.resolve("habitrain_prelaunch.json");
        Files.writeString(file, "{\"enabled\":true,\"autoContinueSeconds\":-5}");
        PrelaunchConfig clamped = PrelaunchConfig.load(configDir);
        assertTrue(clamped.enabled);
        assertEquals(0, clamped.autoContinueSeconds);
    }
}
