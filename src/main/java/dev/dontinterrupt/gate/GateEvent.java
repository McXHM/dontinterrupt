package dev.dontinterrupt.gate;

import java.util.List;
import java.util.UUID;

/**
 * A state transition that the Minecraft-facing layer may need to announce.
 * The state machine itself never touches a server, player or chat component.
 */
public record GateEvent(Kind kind, UUID groupId, int threshold, List<UUID> speakers,
                        Interruption interruption) {
    public enum Kind {
        WARNING_STARTED,
        WARNING_CHANGED,
        WARNING_CANCELLED,
        MUTED,
        UNMUTED
    }

    public GateEvent {
        speakers = List.copyOf(speakers);
    }
}
