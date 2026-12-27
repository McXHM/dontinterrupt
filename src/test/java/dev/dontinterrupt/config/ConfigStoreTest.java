package dev.dontinterrupt.config;

import dev.dontinterrupt.gate.GateConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigStoreTest {
    @TempDir
    Path tempDirectory;

    @Test
    void firstStartWritesReactionAndPromptSettings() throws IOException {
        Path file = tempDirectory.resolve("dontinterrupt.json");
        ConfigStore store = new ConfigStore(file, GateConfig.defaults());

        ConfigStore.ReloadResult created = store.initialize();

        assertTrue(created.success());
        String json = Files.readString(file);
        assertTrue(json.contains("\"reactionTimeMs\": 1000"));
        assertTrue(json.contains("\"warningMessage\""));
        assertTrue(json.contains("\"warningCancelledMessage\""));
        assertTrue(json.contains("\"muteMessage\": \"&c因&e{interrupter}&c打断了&e{interrupted}&c讲话，语音聊天暂时变为滚木\""));
        assertTrue(json.contains("\"recoveryMessage\": \"&a语音聊天已恢复\""));
        assertTrue(json.contains("\"interrupterTitleMessage\": \"&c&l你打断了别人说话\""));
        assertTrue(json.contains("\"interrupterSubtitleMessage\": \"&e请立即停止\""));
        assertFalse(json.contains("interruptionThresholdMs"));
        assertEquals(GateConfig.defaults(), store.current());
        assertEquals(ConfigStore.Status.UNCHANGED, store.reloadIfChanged().status());
    }

    @Test
    void changedReactionValueIsReloadedWhileUnchangedBytesAreSkipped() throws IOException {
        Path file = tempDirectory.resolve("dontinterrupt.json");
        Files.writeString(file, validJson(true, 3, 500, 1_000, 1_000, 1_000));
        ConfigStore store = new ConfigStore(file, GateConfig.defaults());
        store.initialize();

        Files.writeString(file, validJson(true, 3, 500, 1_500, 1_000, 1_000));
        ConfigStore.ReloadResult changed = store.reloadIfChanged();

        assertEquals(ConfigStore.Status.RELOADED, changed.status());
        assertTrue(changed.changed());
        assertEquals(1_500, store.current().reactionTimeMs());
        assertEquals(ConfigStore.Status.UNCHANGED, store.reloadIfChanged().status());
        ConfigStore.ReloadResult forced = store.reloadNow();
        assertTrue(forced.success());
        assertFalse(forced.changed());
    }

    @Test
    void invalidEditKeepsLastGoodConfigAndIsOnlyReportedOncePerContent() throws IOException {
        Path file = tempDirectory.resolve("dontinterrupt.json");
        Files.writeString(file, validJson(true, 5, 500, 1_000, 1_000, 1_000));
        ConfigStore store = new ConfigStore(file, GateConfig.defaults());
        store.initialize();

        Files.writeString(file, "{\"enabled\":");
        ConfigStore.ReloadResult invalid = store.reloadIfChanged();
        assertEquals(ConfigStore.Status.INVALID, invalid.status());
        assertFalse(invalid.success());
        assertEquals(5, store.current().maxSpeakers());
        assertEquals(ConfigStore.Status.UNCHANGED, store.reloadIfChanged().status());

        Files.writeString(file, validJson(false, 2, 300, 900, 800, 500));
        ConfigStore.ReloadResult fixed = store.reloadIfChanged();
        assertEquals(ConfigStore.Status.RELOADED, fixed.status());
        assertTrue(fixed.changed());
        assertFalse(store.current().enabled());
        assertEquals(2, store.current().maxSpeakers());
        assertEquals(900, store.current().reactionTimeMs());
    }

    @Test
    void explicitReloadWithInvalidValuesLeavesTheLastGoodConfigInUse() throws IOException {
        Path file = tempDirectory.resolve("dontinterrupt.json");
        ConfigStore store = new ConfigStore(file, GateConfig.defaults());
        store.initialize();
        Files.writeString(file, validJson(true, 7, 500, 1_000, 1_000, 1_000));
        assertTrue(store.reloadNow().success());

        Files.writeString(file, validJson(true, 99, 500, 1_000, 1_000, 1_000));
        ConfigStore.ReloadResult rejected = store.reloadNow();

        assertFalse(rejected.success());
        assertEquals(ConfigStore.Status.INVALID, rejected.status());
        assertEquals(7, store.current().maxSpeakers());
    }

    @Test
    void deletionIsReportedOnceThenRestoringTheFileAppliesIt() throws IOException {
        Path file = tempDirectory.resolve("dontinterrupt.json");
        Files.writeString(file, validJson(true, 6, 500, 1_000, 1_000, 1_000));
        ConfigStore store = new ConfigStore(file, GateConfig.defaults());
        store.initialize();
        Files.delete(file);

        assertEquals(ConfigStore.Status.READ_ERROR, store.reloadIfChanged().status());
        assertEquals(6, store.current().maxSpeakers());
        assertEquals(ConfigStore.Status.UNCHANGED, store.reloadIfChanged().status());

        Files.writeString(file, validJson(true, 4, 500, 1_000, 1_000, 1_000));
        assertEquals(ConfigStore.Status.RELOADED, store.reloadIfChanged().status());
        assertEquals(4, store.current().maxSpeakers());
    }

    @Test
    void invalidInitialFileUsesDefaultsWithoutOverwritingIt() throws IOException {
        Path file = tempDirectory.resolve("dontinterrupt.json");
        String broken = "{ this is not json";
        Files.writeString(file, broken);
        ConfigStore store = new ConfigStore(file, GateConfig.defaults());

        ConfigStore.ReloadResult result = store.initialize();

        assertEquals(ConfigStore.Status.INVALID, result.status());
        assertEquals(GateConfig.defaults(), store.current());
        assertEquals(broken, Files.readString(file));
    }

    @Test
    void missingNewFieldsUseDefaultsAndRetiredVersionOneFieldsAreIgnored() {
        GateConfig defaults = GateConfig.defaults();
        assertEquals(defaults, ConfigStore.parse("{}"));
        GateConfig old = ConfigStore.parse("""
                {
                  "maxSpeakers": 4,
                  "interruptionThresholdMs": 500,
                  "interruptionMessage": "old text",
                  "fallbackMessage": "old fallback"
                }
                """);
        assertEquals(4, old.maxSpeakers());
        assertEquals(1_000, old.reactionTimeMs());
        assertEquals(GateConfig.DEFAULT_WARNING_MESSAGE, old.warningMessage());
        assertEquals(GateConfig.DEFAULT_MUTE_MESSAGE, old.muteMessage());
    }

    @Test
    void messageTemplatesLoadAndEmptyStringsAreAllowed() {
        GateConfig custom = ConfigStore.parse("""
                {
                  "warningMessage": "{interrupter}>{interrupted} {reactionTime}s",
                  "warningCancelledMessage": "ok",
                  "muteMessage": "",
                  "recoveryMessage": "back",
                  "interrupterTitleMessage": "&c&lTITLE",
                  "interrupterSubtitleMessage": "&eSUB"
                }
                """);
        assertEquals("{interrupter}>{interrupted} {reactionTime}s", custom.warningMessage());
        assertEquals("ok", custom.warningCancelledMessage());
        assertTrue(custom.muteMessage().isEmpty());
        assertEquals("back", custom.recoveryMessage());
        assertEquals("&c&lTITLE", custom.interrupterTitleMessage());
        assertEquals("&eSUB", custom.interrupterSubtitleMessage());
        assertEquals(GateConfig.DEFAULT_WARNING_MESSAGE, ConfigStore.parse("{}").warningMessage());
    }

    @Test
    void untouchedVersionTwoDefaultsPickUpTheNewColoredDefaultsButCustomTextIsPreserved() {
        GateConfig legacyDefaults = ConfigStore.parse("""
                {
                  "warningMessage": "因{interrupter}打断了{interrupted}讲话，请在{reactionTime}秒内停止，否则语音聊天将暂时变为滚木",
                  "warningCancelledMessage": "已恢复正常说话，语音聊天不会静音",
                  "muteMessage": "因{interrupter}打断了{interrupted}讲话，语音聊天暂时变为滚木",
                  "recoveryMessage": "语音聊天已恢复",
                  "interrupterTitleMessage": "&c&l你打断了别人说话",
                  "interrupterSubtitleMessage": "&e请立即停止"
                }
                """);
        assertEquals(GateConfig.DEFAULT_WARNING_MESSAGE, legacyDefaults.warningMessage());
        assertEquals(GateConfig.DEFAULT_WARNING_CANCELLED_MESSAGE, legacyDefaults.warningCancelledMessage());
        assertEquals(GateConfig.DEFAULT_MUTE_MESSAGE, legacyDefaults.muteMessage());
        assertEquals(GateConfig.DEFAULT_RECOVERY_MESSAGE, legacyDefaults.recoveryMessage());

        GateConfig custom = ConfigStore.parse("{\"muteMessage\":\"请安静\"}");
        assertEquals("请安静", custom.muteMessage());
    }

    @Test
    void retiredNamesAndUnsupportedPlaceholdersOrWrongTypesAreRejected() {
        String[] invalid = {
                "{\"warningMessage\":\"{speakers} {threshold}\"}",
                "{\"warningMessage\":\"{说话者} {interrupter}\"}",
                "{\"muteMessage\":\"{threshold} {interrupted} {interrupter} {other}\"}",
                "{\"warningCancelledMessage\":\"{threshold}\"}",
                "{\"recoveryMessage\":\"{interrupter}\"}",
                "{\"interrupterTitleMessage\":\"{interrupter}\"}",
                "{\"interrupterSubtitleMessage\":\"{threshold}\"}",
                "{\"reactionTimeMs\":-1}",
                "{\"reactionTimeMs\":10001}",
                "{\"reactionTimeMs\":500.5}",
                "{\"warningMessage\":123}",
                "{\"muteMessage\":false}",
                "{\"recoveryMessage\":null}",
                "{\"interrupterTitleMessage\":123}",
                "{\"interrupterSubtitleMessage\":false}",
                "{\"muteMessage\":\"" + "x".repeat(513) + "\"}"
        };
        for (String json : invalid) {
            assertThrows(RuntimeException.class, () -> ConfigStore.parse(json), json);
        }
    }

    @Test
    void changingOnlyAMessageTemplateHotReloadsAsAChangedConfig() throws IOException {
        Path file = tempDirectory.resolve("dontinterrupt.json");
        Files.writeString(file, validJson(true, 3, 500, 1_000, 1_000, 1_000));
        ConfigStore store = new ConfigStore(file, GateConfig.defaults());
        store.initialize();
        Files.writeString(file, validJson(true, 3, 500, 1_000, 1_000, 1_000)
                .replace("}", ",\n  \"muteMessage\": \"{interrupter} 打断了 {interrupted}\"\n}"));

        ConfigStore.ReloadResult result = store.reloadIfChanged();

        assertEquals(ConfigStore.Status.RELOADED, result.status());
        assertTrue(result.changed());
        assertEquals("{interrupter} 打断了 {interrupted}", store.current().muteMessage());
        assertEquals(GateConfig.DEFAULT_WARNING_MESSAGE, store.current().warningMessage());
    }

    private static String validJson(boolean enabled, int max, int window, int reaction,
                                    int grace, int refresh) {
        return """
                {
                  "enabled": %s,
                  "maxSpeakers": %d,
                  "speakerWindowMs": %d,
                  "reactionTimeMs": %d,
                  "silenceGraceMs": %d,
                  "statusRefreshMs": %d
                }
                """.formatted(enabled, max, window, reaction, grace, refresh);
    }
}
