package dev.dontinterrupt.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.dontinterrupt.gate.GateConfig;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * Small JSON config store with last-known-good replacement. All methods are
 * called from the server thread; the voice thread reads only immutable
 * snapshots already copied into SpeechGateEngine.
 */
public final class ConfigStore {
    public enum Status {
        UNCHANGED,
        RELOADED,
        INVALID,
        READ_ERROR
    }

    public record ReloadResult(Status status, boolean changed, String message) {
        public boolean success() {
            return status == Status.UNCHANGED || status == Status.RELOADED;
        }
    }

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();
    private static final String LEGACY_WARNING_MESSAGE =
            "因{interrupter}打断了{interrupted}讲话，请在{reactionTime}秒内停止，否则语音聊天将暂时变为滚木";
    private static final String LEGACY_WARNING_CANCELLED_MESSAGE = "已恢复正常说话，语音聊天不会静音";
    private static final String LEGACY_MUTE_MESSAGE = "因{interrupter}打断了{interrupted}讲话，语音聊天暂时变为滚木";
    private static final String LEGACY_RECOVERY_MESSAGE = "语音聊天已恢复";

    private final Path path;
    private final GateConfig defaults;
    private volatile GateConfig current;
    private byte[] lastSeenBytes;
    private boolean readErrorReported;

    public ConfigStore(Path path, GateConfig defaults) {
        this.path = path;
        this.defaults = defaults;
        this.current = defaults;
    }

    public GateConfig current() {
        return current;
    }

    /**
     * Creates a config if absent, otherwise loads it. Invalid config never
     * overwrites the user's file.
     */
    public synchronized ReloadResult initialize() {
        if (!Files.exists(path)) {
            try {
                Files.createDirectories(path.getParent());
                Files.writeString(path, defaultJson(defaults), StandardCharsets.UTF_8);
                lastSeenBytes = defaultJson(defaults).getBytes(StandardCharsets.UTF_8);
                current = defaults;
                return new ReloadResult(Status.RELOADED, false, "已生成默认配置：" + path);
            } catch (IOException exception) {
                lastSeenBytes = null;
                return new ReloadResult(Status.READ_ERROR, false,
                        "无法创建配置文件 " + path + "：" + exception.getMessage());
            }
        }

        try {
            byte[] bytes = Files.readAllBytes(path);
            ReloadResult result = parseAndApply(bytes);
            lastSeenBytes = bytes;
            readErrorReported = false;
            return result;
        } catch (IOException exception) {
            readErrorReported = true;
            return new ReloadResult(Status.READ_ERROR, false,
                    "无法读取配置文件 " + path + "：" + exception.getMessage());
        }
    }

    /**
     * Polled once per second. Unchanged content is not parsed again, and a
     * missing file is reported only once until it appears again.
     */
    public synchronized ReloadResult reloadIfChanged() {
        try {
            byte[] bytes = Files.readAllBytes(path);
            if (Arrays.equals(bytes, lastSeenBytes)) {
                readErrorReported = false;
                return new ReloadResult(Status.UNCHANGED, false, "");
            }
            ReloadResult result = parseAndApply(bytes);
            lastSeenBytes = bytes;
            readErrorReported = false;
            return result;
        } catch (IOException exception) {
            if (readErrorReported) {
                return new ReloadResult(Status.UNCHANGED, false, "");
            }
            readErrorReported = true;
            return new ReloadResult(Status.READ_ERROR, false,
                    "无法读取配置文件 " + path + "，继续使用上一次有效配置：" + exception.getMessage());
        }
    }

    /**
     * Explicit admin reload, even if the bytes are identical to the last read.
     */
    public synchronized ReloadResult reloadNow() {
        try {
            byte[] bytes = Files.readAllBytes(path);
            ReloadResult result = parseAndApply(bytes);
            lastSeenBytes = bytes;
            readErrorReported = false;
            return result;
        } catch (IOException exception) {
            readErrorReported = true;
            return new ReloadResult(Status.READ_ERROR, false,
                    "无法读取配置文件 " + path + "，继续使用上一次有效配置：" + exception.getMessage());
        }
    }

    private ReloadResult parseAndApply(byte[] bytes) {
        GateConfig parsed;
        try {
            parsed = parse(new String(bytes, StandardCharsets.UTF_8));
        } catch (RuntimeException exception) {
            return new ReloadResult(Status.INVALID, false,
                    "配置文件无效，继续使用上一次有效配置：" + exception.getMessage());
        }

        boolean changed = !parsed.equals(current);
        current = parsed;
        String suffix = changed ? "配置已重新加载。" : "配置内容未变化。";
        return new ReloadResult(Status.RELOADED, changed, suffix);
    }

    public static GateConfig parse(String json) {
        JsonElement root = JsonParser.parseString(json);
        if (!root.isJsonObject()) {
            throw new IllegalArgumentException("根节点必须是 JSON 对象");
        }
        JsonObject object = root.getAsJsonObject();
        GateConfig defaults = GateConfig.defaults();
        return new GateConfig(
                readBoolean(object, "enabled", defaults.enabled()),
                readInteger(object, "maxSpeakers", defaults.maxSpeakers()),
                readInteger(object, "speakerWindowMs", defaults.speakerWindowMs()),
                readInteger(object, "reactionTimeMs", defaults.reactionTimeMs()),
                readInteger(object, "silenceGraceMs", defaults.silenceGraceMs()),
                readInteger(object, "statusRefreshMs", defaults.statusRefreshMs()),
                readMigratedMessage(object, "warningMessage", defaults.warningMessage(),
                        LEGACY_WARNING_MESSAGE),
                readMigratedMessage(object, "warningCancelledMessage", defaults.warningCancelledMessage(),
                        LEGACY_WARNING_CANCELLED_MESSAGE),
                readMigratedMessage(object, "muteMessage", defaults.muteMessage(),
                        LEGACY_MUTE_MESSAGE),
                readMigratedMessage(object, "recoveryMessage", defaults.recoveryMessage(),
                        LEGACY_RECOVERY_MESSAGE),
                readString(object, "interrupterTitleMessage", defaults.interrupterTitleMessage()),
                readString(object, "interrupterSubtitleMessage", defaults.interrupterSubtitleMessage())
        );
    }

    private static boolean readBoolean(JsonObject object, String name, boolean fallback) {
        if (!object.has(name)) {
            return fallback;
        }
        JsonElement element = object.get(name);
        if (!element.isJsonPrimitive()) {
            throw new IllegalArgumentException(name + " 必须是布尔值");
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (!primitive.isBoolean()) {
            throw new IllegalArgumentException(name + " 必须是布尔值");
        }
        return primitive.getAsBoolean();
    }

    private static int readInteger(JsonObject object, String name, int fallback) {
        if (!object.has(name)) {
            return fallback;
        }
        JsonElement element = object.get(name);
        if (!element.isJsonPrimitive()) {
            throw new IllegalArgumentException(name + " 必须是整数");
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (!primitive.isNumber()) {
            throw new IllegalArgumentException(name + " 必须是整数");
        }
        try {
            BigDecimal number = primitive.getAsBigDecimal();
            return number.stripTrailingZeros().intValueExact();
        } catch (ArithmeticException | NumberFormatException exception) {
            throw new IllegalArgumentException(name + " 必须是整数");
        }
    }

    private static String readString(JsonObject object, String name, String fallback) {
        if (!object.has(name)) {
            return fallback;
        }
        JsonElement element = object.get(name);
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(name + " 必须是字符串");
        }
        return element.getAsString();
    }

    /**
     * Version 2.0 defaults had no colors. Upgrade only the untouched built-in
     * defaults in memory; custom text is always preserved verbatim.
     */
    private static String readMigratedMessage(JsonObject object, String name, String fallback,
                                              String legacyDefault) {
        String value = readString(object, name, fallback);
        return value.equals(legacyDefault) ? fallback : value;
    }

    private static String defaultJson(GateConfig config) {
        JsonObject root = new JsonObject();
        root.addProperty("enabled", config.enabled());
        root.addProperty("maxSpeakers", config.maxSpeakers());
        root.addProperty("speakerWindowMs", config.speakerWindowMs());
        root.addProperty("reactionTimeMs", config.reactionTimeMs());
        root.addProperty("silenceGraceMs", config.silenceGraceMs());
        root.addProperty("statusRefreshMs", config.statusRefreshMs());
        root.addProperty("warningMessage", config.warningMessage());
        root.addProperty("warningCancelledMessage", config.warningCancelledMessage());
        root.addProperty("muteMessage", config.muteMessage());
        root.addProperty("recoveryMessage", config.recoveryMessage());
        root.addProperty("interrupterTitleMessage", config.interrupterTitleMessage());
        root.addProperty("interrupterSubtitleMessage", config.interrupterSubtitleMessage());
        return GSON.toJson(root) + System.lineSeparator();
    }
}
