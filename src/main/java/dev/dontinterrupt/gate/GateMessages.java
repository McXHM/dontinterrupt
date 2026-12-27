package dev.dontinterrupt.gate;

import java.math.BigDecimal;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class GateMessages {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^{}]+)}");

    private GateMessages() {
    }

    public static String warning(GateConfig config, String interrupterName, String interruptedName) {
        return render(config.warningMessage(), relationValues(config, interrupterName, interruptedName));
    }

    public static String muted(GateConfig config, String interrupterName, String interruptedName) {
        return render(config.muteMessage(), relationValues(config, interrupterName, interruptedName));
    }

    public static String warningCancelled(GateConfig config) {
        return render(config.warningCancelledMessage(), Map.of());
    }

    public static String recovered(GateConfig config) {
        return render(config.recoveryMessage(), Map.of());
    }

    public static String reactionSeconds(int reactionTimeMs) {
        return BigDecimal.valueOf(reactionTimeMs)
                .divide(BigDecimal.valueOf(1_000L))
                .stripTrailingZeros()
                .toPlainString();
    }

    private static Map<String, String> relationValues(GateConfig config, String interrupterName,
                                                      String interruptedName) {
        return Map.of(
                "threshold", Integer.toString(config.maxSpeakers()),
                "interrupter", interrupterName,
                "interrupted", interruptedName,
                "reactionTime", reactionSeconds(config.reactionTimeMs())
        );
    }

    private static String render(String template, Map<String, String> values) {
        if (template.isEmpty()) {
            return "";
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuffer rendered = new StringBuffer();
        while (matcher.find()) {
            String replacement = values.get(matcher.group(1));
            if (replacement == null) {
                replacement = matcher.group();
            }
            matcher.appendReplacement(rendered, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(rendered);
        return rendered.toString();
    }
}
