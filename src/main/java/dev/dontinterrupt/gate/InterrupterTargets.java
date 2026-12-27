package dev.dontinterrupt.gate;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/**
 * Selects who should receive the full-screen reminder at the moment a warning
 * turns into a mute. Every continuing speaker except the longest speaker is an
 * interrupter; the longest speaker is the interrupted party named in the bar.
 */
public final class InterrupterTargets {
    private InterrupterTargets() {
    }

    public static List<UUID> forTitle(GateNotice notice) {
        if (notice.phase() != GatePhase.MUTED || notice.interruption() == null) {
            return List.of();
        }
        UUID interrupted = notice.interruption().interrupted();
        LinkedHashSet<UUID> recipients = new LinkedHashSet<>();
        for (UUID speakerId : notice.speakers()) {
            if (!speakerId.equals(interrupted)) {
                recipients.add(speakerId);
            }
        }
        if (!recipients.contains(notice.interruption().interrupter())) {
            recipients.add(notice.interruption().interrupter());
        }
        return new ArrayList<>(recipients);
    }
}
