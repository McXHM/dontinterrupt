package dev.dontinterrupt.gate;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Immutable rule and message settings. Validation lives here so the JSON
 * loader and the state machine cannot disagree about what is valid.
 */
public record GateConfig(
        boolean enabled,
        int maxSpeakers,
        int speakerWindowMs,
        int reactionTimeMs,
        int silenceGraceMs,
        int statusRefreshMs,
        String warningMessage,
        String warningCancelledMessage,
        String muteMessage,
        String recoveryMessage,
        String interrupterTitleMessage,
        String interrupterSubtitleMessage
) {
    public static final int MAX_SPEAKERS_MIN = 1;
    public static final int MAX_SPEAKERS_MAX = 64;
    public static final int SPEAKER_WINDOW_MIN_MS = 100;
    public static final int SPEAKER_WINDOW_MAX_MS = 2_000;
    public static final int REACTION_TIME_MIN_MS = 0;
    public static final int REACTION_TIME_MAX_MS = 10_000;
    public static final int SILENCE_GRACE_MIN_MS = 100;
    public static final int SILENCE_GRACE_MAX_MS = 10_000;
    public static final int STATUS_REFRESH_MIN_MS = 250;
    public static final int STATUS_REFRESH_MAX_MS = 5_000;
    public static final int MESSAGE_MAX_LENGTH = 512;
    public static final String DEFAULT_WARNING_MESSAGE =
            "&e因&b{interrupter}&e打断了&b{interrupted}&e讲话，请在&c{reactionTime}&e秒内停止，否则语音聊天将暂时变为滚木";
    public static final String DEFAULT_WARNING_CANCELLED_MESSAGE = "&a已恢复正常说话，语音聊天不会静音";
    public static final String DEFAULT_MUTE_MESSAGE =
            "&c因&e{interrupter}&c打断了&e{interrupted}&c讲话，语音聊天暂时变为滚木";
    public static final String DEFAULT_RECOVERY_MESSAGE = "&a语音聊天已恢复";
    public static final String DEFAULT_INTERRUPTER_TITLE_MESSAGE = "&c&l你打断了别人说话";
    public static final String DEFAULT_INTERRUPTER_SUBTITLE_MESSAGE = "&e请立即停止";

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^{}]+)}");
    private static final Set<String> RELATION_PLACEHOLDERS =
            Set.of("threshold", "interrupter", "interrupted", "reactionTime");
    private static final Set<String> PLAIN_PLACEHOLDERS = Set.of();

    public GateConfig {
        if (maxSpeakers < MAX_SPEAKERS_MIN || maxSpeakers > MAX_SPEAKERS_MAX) {
            throw new IllegalArgumentException("maxSpeakers 必须在 1 到 64 之间");
        }
        if (speakerWindowMs < SPEAKER_WINDOW_MIN_MS || speakerWindowMs > SPEAKER_WINDOW_MAX_MS) {
            throw new IllegalArgumentException("speakerWindowMs 必须在 100 到 2000 之间");
        }
        if (reactionTimeMs < REACTION_TIME_MIN_MS || reactionTimeMs > REACTION_TIME_MAX_MS) {
            throw new IllegalArgumentException("reactionTimeMs 必须在 0 到 10000 之间");
        }
        if (silenceGraceMs < SILENCE_GRACE_MIN_MS || silenceGraceMs > SILENCE_GRACE_MAX_MS) {
            throw new IllegalArgumentException("silenceGraceMs 必须在 100 到 10000 之间");
        }
        if (statusRefreshMs < STATUS_REFRESH_MIN_MS || statusRefreshMs > STATUS_REFRESH_MAX_MS) {
            throw new IllegalArgumentException("statusRefreshMs 必须在 250 到 5000 之间");
        }
        validateTemplate("warningMessage", warningMessage, RELATION_PLACEHOLDERS);
        validateTemplate("warningCancelledMessage", warningCancelledMessage, PLAIN_PLACEHOLDERS);
        validateTemplate("muteMessage", muteMessage, RELATION_PLACEHOLDERS);
        validateTemplate("recoveryMessage", recoveryMessage, PLAIN_PLACEHOLDERS);
        validateTemplate("interrupterTitleMessage", interrupterTitleMessage, PLAIN_PLACEHOLDERS);
        validateTemplate("interrupterSubtitleMessage", interrupterSubtitleMessage, PLAIN_PLACEHOLDERS);
    }

    public GateConfig(boolean enabled, int maxSpeakers, int speakerWindowMs, int reactionTimeMs,
                      int silenceGraceMs, int statusRefreshMs) {
        this(enabled, maxSpeakers, speakerWindowMs, reactionTimeMs, silenceGraceMs, statusRefreshMs,
                DEFAULT_WARNING_MESSAGE, DEFAULT_WARNING_CANCELLED_MESSAGE, DEFAULT_MUTE_MESSAGE,
                DEFAULT_RECOVERY_MESSAGE, DEFAULT_INTERRUPTER_TITLE_MESSAGE,
                DEFAULT_INTERRUPTER_SUBTITLE_MESSAGE);
    }

    public static GateConfig defaults(int maxSpeakers) {
        return new GateConfig(true, maxSpeakers, 500, 1_000, 1_000, 1_000,
                DEFAULT_WARNING_MESSAGE, DEFAULT_WARNING_CANCELLED_MESSAGE, DEFAULT_MUTE_MESSAGE,
                DEFAULT_RECOVERY_MESSAGE, DEFAULT_INTERRUPTER_TITLE_MESSAGE,
                DEFAULT_INTERRUPTER_SUBTITLE_MESSAGE);
    }

    public static GateConfig defaults() {
        return defaults(3);
    }

    private static void validateTemplate(String name, String template, Set<String> allowedPlaceholders) {
        if (template == null) {
            throw new IllegalArgumentException(name + " 必须是字符串");
        }
        if (template.length() > MESSAGE_MAX_LENGTH) {
            throw new IllegalArgumentException(name + " 不能超过 512 个字符");
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        while (matcher.find()) {
            String placeholder = matcher.group(1);
            if (!allowedPlaceholders.contains(placeholder)) {
                throw new IllegalArgumentException(name + " 不支持占位符 {" + placeholder + "}");
            }
        }
    }
}
