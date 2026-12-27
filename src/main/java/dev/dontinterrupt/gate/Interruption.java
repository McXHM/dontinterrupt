package dev.dontinterrupt.gate;

import java.util.UUID;

/**
 * A later speaker interrupted a speaker whose current turn had already lasted
 * for the configured threshold.
 */
public record Interruption(UUID interrupter, UUID interrupted) {
    public Interruption {
        if (interrupter == null || interrupted == null || interrupter.equals(interrupted)) {
            throw new IllegalArgumentException("打断关系需要两个不同的玩家");
        }
    }
}
