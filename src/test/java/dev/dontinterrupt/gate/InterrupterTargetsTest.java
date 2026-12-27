package dev.dontinterrupt.gate;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InterrupterTargetsTest {
    private static final UUID GROUP = id(100);
    private static final UUID A = id(1);
    private static final UUID B = id(2);
    private static final UUID C = id(3);
    private static final UUID D = id(4);

    @Test
    void everyContinuingNonLongestSpeakerGetsTheTitleButTheLongestDoesNot() {
        GateNotice notice = new GateNotice(GROUP, GatePhase.MUTED, 3,
                List.of(A, B, C, D), new Interruption(D, A));

        assertEquals(List.of(B, C, D), InterrupterTargets.forTitle(notice));
    }

    @Test
    void theNamedInterrupterIsIncludedEvenIfSpeakerOrderWasUnusual() {
        GateNotice notice = new GateNotice(GROUP, GatePhase.MUTED, 1,
                List.of(B), new Interruption(B, A));

        assertEquals(List.of(B), InterrupterTargets.forTitle(notice));
    }

    @Test
    void warningAndNormalPhasesNeverReceiveThePunishmentTitle() {
        GateNotice warning = new GateNotice(GROUP, GatePhase.WARNING, 1,
                List.of(A, B), new Interruption(B, A));
        GateNotice normal = new GateNotice(GROUP, GatePhase.NORMAL, 1,
                List.of(), null);

        assertTrue(InterrupterTargets.forTitle(warning).isEmpty());
        assertTrue(InterrupterTargets.forTitle(normal).isEmpty());
    }

    private static UUID id(int value) {
        return new UUID(0L, value);
    }
}
