package dev.dontinterrupt.gate;

import java.util.List;
import java.util.UUID;

/**
 * The current visible phase of a group, used for refreshes and config reloads.
 */
public record GateNotice(UUID groupId, GatePhase phase, int threshold, List<UUID> speakers,
                         Interruption interruption) {
    public GateNotice {
        speakers = List.copyOf(speakers);
    }
}
