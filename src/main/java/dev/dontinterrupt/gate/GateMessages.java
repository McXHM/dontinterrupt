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

    public static String interrupterTitle(GateConfig config) {
        return render(config.interrupterTitleMessage(), Map.of());
    }

    public static String interrupterSubtitle(GateConfig config) {
        return render(config.interrupterSubtitleMessage(), Map.of());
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
        // Translate formatting before substituting player names so an
        // ampersand inside a value can never become a formatting code.
        Matcher matcher = PLACEHOLDER.matcher(formatCodes(template));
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

    /**
     * Converts ampersand-before-code formatting (&a, &l, &r, ...) to the
     * section-sign codes used by Minecraft. "&&" produces a literal ampersand.
     */
    static String formatCodes(String input) {
        StringBuilder output = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char current = input.charAt(i);
            if (current != '&' || i + 1 >= input.length()) {
                output.append(current);
                continue;
            }
            char next = input.charAt(i + 1);
            if (next == '&') {
                output.append('&');
                i++;
                continue;
            }
            char code = Character.toLowerCase(next);
            if ((code >= '0' && code <= '9')
                    || (code >= 'a' && code <= 'f')
                    || (code >= 'k' && code <= 'o')
                    || code == 'r') {
                output.append('\u00a7').append(code);
                i++;
            } else {
                output.append(current);
            }
        }
        return output.toString();
    }
}
