package dev.dontinterrupt.gate;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpeechGateEngineTest {
    private static final UUID GROUP_A = id(100);
    private static final UUID GROUP_B = id(101);
    private static final UUID A = id(1);
    private static final UUID B = id(2);
    private static final UUID C = id(3);
    private static final UUID D = id(4);
    private static final UUID E = id(5);

    @Test
    void exactlyThresholdSpeakersStayNormalAndTheNextStartsOnlyAWarning() {
        TestClock clock = new TestClock();
        SpeechGateEngine engine = engine(clock, 3, 1_000, 500, 1_000);

        assertNull(engine.onSpeech(GROUP_A, A));
        assertNull(engine.onSpeech(GROUP_A, B));
        assertNull(engine.onSpeech(GROUP_A, C));
        assertEquals(GatePhase.NORMAL, engine.currentPhase(GROUP_A).orElseThrow());
        assertFalse(engine.shouldSuppress(GROUP_A));

        GateEvent event = engine.onSpeech(GROUP_A, D);

        assertEquals(GateEvent.Kind.WARNING_STARTED, event.kind());
        assertEquals(List.of(A, B, C, D), event.speakers());
        assertEquals(GatePhase.WARNING, engine.currentPhase(GROUP_A).orElseThrow());
        assertFalse(engine.shouldSuppress(GROUP_A));
        assertEquals(GatePhase.WARNING, engine.currentNotice(GROUP_A).orElseThrow().phase());
    }

    @Test
    void longestSpeakerIsInterruptedByTheMostRecentlyStartedOtherSpeaker() {
        TestClock clock = new TestClock();
        SpeechGateEngine engine = engine(clock, 3, 1_000, 500, 1_000);
        engine.onSpeech(GROUP_A, A);
        clock.advanceMs(100);
        engine.onSpeech(GROUP_A, B);
        clock.advanceMs(100);
        engine.onSpeech(GROUP_A, C);
        clock.advanceMs(100);

        GateEvent event = engine.onSpeech(GROUP_A, D);

        assertEquals(new Interruption(D, A), event.interruption());
    }

    @Test
    void equalStartTimesAreResolvedByObservedSpeakingOrder() {
        TestClock clock = new TestClock();
        SpeechGateEngine engine = engine(clock, 3, 1_000, 500, 1_000);
        engine.onSpeech(GROUP_A, A);
        engine.onSpeech(GROUP_A, B);
        engine.onSpeech(GROUP_A, C);

        GateEvent event = engine.onSpeech(GROUP_A, D);

        assertEquals(new Interruption(D, A), event.interruption());
        assertEquals(List.of(A, B, C, D), event.speakers());
    }

    @Test
    void warningChangingSpeakersUpdatesPairButDoesNotResetTheDeadline() {
        TestClock clock = new TestClock();
        SpeechGateEngine engine = engine(clock, 1, 1_000, 500, 1_000);
        engine.onSpeech(GROUP_A, A);
        clock.advanceMs(300);
        engine.onSpeech(GROUP_A, A);
        clock.advanceMs(100);
        GateEvent warning = engine.onSpeech(GROUP_A, B);
        assertEquals(new Interruption(B, A), warning.interruption());

        keepSpeaking(clock, engine, 200, A, B);
        keepSpeaking(clock, engine, 200, A, B);
        keepSpeaking(clock, engine, 200, A, B);
        keepSpeaking(clock, engine, 200, A, B);
        clock.advanceMs(0); // t=1400 would be the old deadline; advance together below.
        keepSpeaking(clock, engine, 100, A, B); // t=1300
        // C joins during the warning; the original deadline must not move.
        clock.advanceMs(100); // t=1400
        GateEvent changed = engine.onSpeech(GROUP_A, C);
        assertEquals(GateEvent.Kind.WARNING_CHANGED, changed.kind());
        assertEquals(new Interruption(C, A), changed.interruption());
        assertFalse(engine.shouldSuppress(GROUP_A));

        // Sending current packets just after the original deadline proves that
        // the group did not stop; the warning becomes a mute now.
        clock.advanceMs(20);
        assertNull(engine.onSpeech(GROUP_A, C));
        GateEvent muted = engine.onSpeech(GROUP_A, A);
        assertEquals(GateEvent.Kind.MUTED, muted.kind());
        assertEquals(new Interruption(C, A), muted.interruption());
        assertTrue(engine.shouldSuppress(GROUP_A));
    }

    @Test
    void reachingTheDeadlineAloneIsNotEnoughWithoutPostDeadlinePackets() {
        TestClock clock = new TestClock();
        SpeechGateEngine engine = engine(clock, 1, 1_000, 500, 1_000);
        engine.onSpeech(GROUP_A, A);
        clock.advanceMs(400);
        engine.onSpeech(GROUP_A, A);
        engine.onSpeech(GROUP_A, B); // Warning starts at t=400, deadline t=1400.
        keepSpeaking(clock, engine, 200, A, B); // 600
        keepSpeaking(clock, engine, 200, A, B); // 800
        keepSpeaking(clock, engine, 200, A, B); // 1000
        keepSpeaking(clock, engine, 200, A, B); // 1200
        advanceBothWithoutPackets(clock, 200);  // t=1400

        assertTrue(engine.review(members(GROUP_A, A, B)).isEmpty());
        assertFalse(engine.shouldSuppress(GROUP_A));
        assertEquals(GatePhase.WARNING, engine.currentPhase(GROUP_A).orElseThrow());
        // Pre-deadline packets are still in the activity window but are not proof.
        clock.advanceMs(1); // A fresh packet arrives after the deadline.
        assertNull(engine.onSpeech(GROUP_A, A));
        assertFalse(engine.shouldSuppress(GROUP_A));
    }

    @Test
    void enoughFreshSpeakersAfterTheDeadlineCausesMute() {
        TestClock clock = new TestClock();
        SpeechGateEngine engine = engine(clock, 1, 1_000, 500, 1_000);
        engine.onSpeech(GROUP_A, A);
        clock.advanceMs(100);
        engine.onSpeech(GROUP_A, A);
        clock.advanceMs(300);
        engine.onSpeech(GROUP_A, B);
        keepSpeaking(clock, engine, 200, A, B); // 600
        keepSpeaking(clock, engine, 200, A, B); // 800
        keepSpeaking(clock, engine, 200, A, B); // 1000
        keepSpeaking(clock, engine, 200, A, B); // 1200
        clock.advanceMs(201); // 1401, past the deadline

        assertNull(engine.onSpeech(GROUP_A, A));
        assertFalse(engine.shouldSuppress(GROUP_A));
        GateEvent muted = engine.onSpeech(GROUP_A, B);
        assertEquals(GateEvent.Kind.MUTED, muted.kind());
        assertEquals(new Interruption(B, A), muted.interruption());
        assertTrue(engine.shouldSuppress(GROUP_A));
    }

    @Test
    void mutePairIsChosenFromSpeakersWhoActuallyContinuedAfterTheDeadline() {
        TestClock clock = new TestClock();
        SpeechGateEngine engine = engine(clock, 2, 1_000, 500, 1_000);
        engine.onSpeech(GROUP_A, A);
        clock.advanceMs(100);
        engine.onSpeech(GROUP_A, B);
        clock.advanceMs(100);
        GateEvent warning = engine.onSpeech(GROUP_A, C); // Warning at 200; A is the longest.
        assertEquals(new Interruption(C, A), warning.interruption());
        keepSpeaking(clock, engine, 200, A, B, C); // 400
        keepSpeaking(clock, engine, 200, A, B, C); // 600
        keepSpeaking(clock, engine, 200, A, B, C); // 800
        keepSpeaking(clock, engine, 200, A, B, C); // 1000
        clock.advanceMs(150);
        engine.onSpeech(GROUP_A, A); // 1150: A then stops, still in the activity window at 1220.
        clock.advanceMs(70); // 1220
        GateEvent changedWhileWaiting = engine.onSpeech(GROUP_A, D);
        assertEquals(GateEvent.Kind.WARNING_CHANGED, changedWhileWaiting.kind());
        assertNull(engine.onSpeech(GROUP_A, B));
        GateEvent muted = engine.onSpeech(GROUP_A, C);

        assertEquals(GateEvent.Kind.MUTED, muted.kind());
        assertEquals(List.of(B, C, D), muted.speakers());
        assertEquals(new Interruption(D, B), muted.interruption());
    }

    @Test
    void someoneStoppingBeforeTheDeadlinePreventsPunishmentDespiteStalePackets() {
        TestClock clock = new TestClock();
        SpeechGateEngine engine = engine(clock, 1, 1_000, 500, 1_000);
        engine.onSpeech(GROUP_A, A);
        clock.advanceMs(400);
        engine.onSpeech(GROUP_A, B);
        keepSpeaking(clock, engine, 200, A, B); // 600
        keepSpeaking(clock, engine, 200, A, B); // 800
        keepSpeaking(clock, engine, 200, A, B); // 1000
        keepSpeaking(clock, engine, 300, A, B); // 1300, both stop here
        clock.advanceMs(100); // 1400 deadline; old packets still make both active
        assertTrue(engine.review(members(GROUP_A, A, B)).isEmpty());
        assertFalse(engine.shouldSuppress(GROUP_A));
        assertEquals(GatePhase.WARNING, engine.currentPhase(GROUP_A).orElseThrow());

        clock.advanceMs(500); // 1900: both activity windows expired (>500 ms)
        List<GateEvent> events = engine.review(members(GROUP_A, A, B));
        assertEquals(List.of(GateEvent.Kind.WARNING_CANCELLED), kinds(events));
        assertEquals(GatePhase.NORMAL, engine.currentPhase(GROUP_A).orElseThrow());
        assertFalse(engine.shouldSuppress(GROUP_A));
    }

    @Test
    void stoppingBelowThresholdCancelsWarningAndLaterCrossingStartsAFreshOne() {
        TestClock clock = new TestClock();
        SpeechGateEngine engine = engine(clock, 2, 1_000, 500, 1_000);
        engine.onSpeech(GROUP_A, A);
        clock.advanceMs(100);
        engine.onSpeech(GROUP_A, B);
        clock.advanceMs(100);
        engine.onSpeech(GROUP_A, C); // Warning started at t=200.
        keepSpeaking(clock, engine, 200, A, B, C); // 400
        keepSpeaking(clock, engine, 200, A, B); // 600, C stopped at 400
        clock.advanceMs(401); // 1001, C expired; A and B are still active

        List<GateEvent> cancelled = engine.review(members(GROUP_A, A, B, C));
        assertEquals(List.of(GateEvent.Kind.WARNING_CANCELLED), kinds(cancelled));
        assertEquals(GatePhase.NORMAL, engine.currentPhase(GROUP_A).orElseThrow());

        clock.advanceMs(1); // t=1002, C starts a new turn while A and B still speak
        GateEvent again = engine.onSpeech(GROUP_A, C);
        assertEquals(GateEvent.Kind.WARNING_STARTED, again.kind());
        assertEquals(new Interruption(C, A), again.interruption());
        assertEquals(GatePhase.WARNING, engine.currentPhase(GROUP_A).orElseThrow());
    }

    @Test
    void warningPairIsReevaluatedWhenTheOldLongestSpeakerStopsAndNobodyResetsTheTimer() {
        TestClock clock = new TestClock();
        SpeechGateEngine engine = engine(clock, 2, 1_000, 500, 1_000);
        engine.onSpeech(GROUP_A, A);
        clock.advanceMs(100);
        engine.onSpeech(GROUP_A, B);
        clock.advanceMs(100);
        GateEvent first = engine.onSpeech(GROUP_A, C); // Warning at 200, C interrupts A.
        assertEquals(new Interruption(C, A), first.interruption());
        clock.advanceMs(100);
        GateEvent added = engine.onSpeech(GROUP_A, D); // D interrupts A now.
        assertEquals(GateEvent.Kind.WARNING_CHANGED, added.kind());
        assertEquals(new Interruption(D, A), added.interruption());

        keepSpeaking(clock, engine, 150, B, C, D); // 450: A is still barely active.
        clock.advanceMs(451); // 901: A is gone; B is now the longest.
        GateEvent refreshed = engine.onSpeech(GROUP_A, D);
        assertEquals(GateEvent.Kind.WARNING_CHANGED, refreshed.kind());
        assertEquals(new Interruption(D, B), refreshed.interruption());
        assertEquals(GatePhase.WARNING, engine.currentPhase(GROUP_A).orElseThrow());
    }

    @Test
    void warningDeadlineRecomputesAfterReactionTimeReloadWithoutRestartingIt() {
        TestClock clock = new TestClock();
        SpeechGateEngine engine = engine(clock, 1, 1_000, 500, 1_000);
        engine.onSpeech(GROUP_A, A);
        clock.advanceMs(400);
        engine.onSpeech(GROUP_A, B); // Warning at 400, original deadline 1400.
        keepSpeaking(clock, engine, 200, A, B); // 600
        GateConfig faster = new GateConfig(true, 1, 500, 200, 1_000, 1_000);

        List<GateEvent> events = engine.applyConfig(faster); // New deadline = 600.

        assertEquals(List.of(GateEvent.Kind.MUTED), kinds(events));
        assertTrue(engine.shouldSuppress(GROUP_A));
    }

    @Test
    void raisingThresholdCancelsWarningAndLoweringItStartsAFreshWarning() {
        TestClock clock = new TestClock();
        SpeechGateEngine engine = engine(clock, 1, 1_000, 500, 1_000);
        engine.onSpeech(GROUP_A, A);
        engine.onSpeech(GROUP_A, B); // Warning at 0.
        GateConfig raised = new GateConfig(true, 2, 500, 1_000, 1_000, 1_000);

        List<GateEvent> released = engine.applyConfig(raised);
        assertEquals(List.of(GateEvent.Kind.WARNING_CANCELLED), kinds(released));
        assertEquals(GatePhase.NORMAL, engine.currentPhase(GROUP_A).orElseThrow());
        assertFalse(engine.shouldSuppress(GROUP_A));

        clock.advanceMs(150);
        List<GateEvent> lowered = engine.applyConfig(GateConfig.defaults(1));
        assertEquals(List.of(GateEvent.Kind.WARNING_STARTED), kinds(lowered));
        assertEquals(GatePhase.WARNING, engine.currentPhase(GROUP_A).orElseThrow());
        assertFalse(engine.shouldSuppress(GROUP_A));
    }

    @Test
    void loweringThresholdWhileSomeSpeakersAreStoppedCancelsOnlyAfterTheyExpire() {
        TestClock clock = new TestClock();
        SpeechGateEngine engine = engine(clock, 1, 1_000, 500, 1_000);
        engine.onSpeech(GROUP_A, A);
        engine.onSpeech(GROUP_A, B);
        clock.advanceMs(600); // Both packets are outside the 500 ms window.
        GateConfig raised = new GateConfig(true, 2, 500, 1_000, 1_000, 1_000);
        engine.applyConfig(raised);
        clock.advanceMs(1);
        assertTrue(engine.applyConfig(GateConfig.defaults(1)).isEmpty());
        assertEquals(GatePhase.NORMAL, engine.currentPhase(GROUP_A).orElseThrow());
    }

    @Test
    void mutingFreezesThePairAndLastsUntilEveryoneHasBeenSilentForTheGrace() {
        TestClock clock = new TestClock();
        SpeechGateEngine engine = engine(clock, 1, 0, 500, 1_000);
        engine.onSpeech(GROUP_A, A);
        engine.onSpeech(GROUP_A, B); // Warning with a zero reaction time.
        GateEvent muted = engine.onSpeech(GROUP_A, B); // Fresh post-deadline packet.
        assertEquals(GateEvent.Kind.MUTED, muted.kind());
        Interruption original = muted.interruption();
        assertEquals(original, engine.currentNotice(GROUP_A).orElseThrow().interruption());

        clock.advanceMs(100);
        engine.onSpeech(GROUP_A, C); // A and B are still active; C does not rewrite the cause.
        engine.onSpeech(GROUP_A, A);
        engine.onSpeech(GROUP_A, B);
        assertEquals(original, engine.currentNotice(GROUP_A).orElseThrow().interruption());
        assertTrue(engine.shouldSuppress(GROUP_A));

        clock.advanceMs(501); // No packets for over one window: zero active.
        assertTrue(engine.review(members(GROUP_A, A, B, C)).isEmpty());
        clock.advanceMs(999);
        assertTrue(engine.review(members(GROUP_A, A, B, C)).isEmpty());
        assertTrue(engine.shouldSuppress(GROUP_A));
        clock.advanceMs(1);
        List<GateEvent> recovered = engine.review(members(GROUP_A, A, B, C));
        assertEquals(List.of(GateEvent.Kind.UNMUTED), kinds(recovered));
        assertFalse(engine.shouldSuppress(GROUP_A));
    }

    @Test
    void changingAnUnrelatedRuleDoesNotReleaseMuteJustBecauseActivityFellToTheThreshold() {
        TestClock clock = new TestClock();
        SpeechGateEngine engine = engine(clock, 1, 0, 500, 1_000);
        engine.onSpeech(GROUP_A, A);
        engine.onSpeech(GROUP_A, B);
        engine.onSpeech(GROUP_A, B);
        assertTrue(engine.shouldSuppress(GROUP_A));
        clock.advanceMs(300);
        engine.onSpeech(GROUP_A, A);
        clock.advanceMs(201); // B expired, only A is active, but the music is still muted.
        assertTrue(engine.review(members(GROUP_A, A, B)).isEmpty());
        assertTrue(engine.shouldSuppress(GROUP_A));

        GateConfig changedReactionTime = new GateConfig(
                true, 1, 500, 500, 1_000, 1_000
        );
        assertTrue(engine.applyConfig(changedReactionTime).isEmpty());

        assertTrue(engine.shouldSuppress(GROUP_A));
        assertEquals(GatePhase.MUTED, engine.currentPhase(GROUP_A).orElseThrow());
    }

    @Test
    void disabledConfigCancelsWarningAndReleasesMutedGroups() {
        TestClock clock = new TestClock();
        SpeechGateEngine warning = engine(clock, 1, 1_000, 500, 1_000);
        warning.onSpeech(GROUP_A, A);
        warning.onSpeech(GROUP_A, B);
        GateConfig disabled = new GateConfig(false, 1, 500, 1_000, 1_000, 1_000);
        assertEquals(List.of(GateEvent.Kind.WARNING_CANCELLED),
                kinds(warning.applyConfig(disabled)));
        assertFalse(warning.shouldSuppress(GROUP_A));
        assertTrue(warning.currentPhase(GROUP_A).isEmpty());

        SpeechGateEngine muted = engine(clock, 1, 0, 500, 1_000);
        muted.onSpeech(GROUP_A, A);
        muted.onSpeech(GROUP_A, B);
        muted.onSpeech(GROUP_A, B);
        assertTrue(muted.shouldSuppress(GROUP_A));
        assertEquals(List.of(GateEvent.Kind.UNMUTED), kinds(muted.applyConfig(disabled)));
        assertFalse(muted.shouldSuppress(GROUP_A));
        assertNull(muted.onSpeech(GROUP_A, C));
    }

    @Test
    void groupDeletionProducesCleanupEventsAndClearsTheState() {
        TestClock clock = new TestClock();
        SpeechGateEngine warning = engine(clock, 1, 1_000, 500, 1_000);
        warning.onSpeech(GROUP_A, A);
        warning.onSpeech(GROUP_A, B);
        assertEquals(List.of(GateEvent.Kind.WARNING_CANCELLED),
                kinds(warning.review(Map.of())));
        assertTrue(warning.currentNotice(GROUP_A).isEmpty());

        SpeechGateEngine muted = engine(clock, 1, 0, 500, 1_000);
        muted.onSpeech(GROUP_A, A);
        muted.onSpeech(GROUP_A, B);
        muted.onSpeech(GROUP_A, B);
        assertEquals(List.of(GateEvent.Kind.UNMUTED), kinds(muted.review(Map.of())));
        assertFalse(muted.shouldSuppress(GROUP_A));
    }

    @Test
    void unrelatedGroupsStayIsolated() {
        TestClock clock = new TestClock();
        SpeechGateEngine engine = engine(clock, 1, 1_000, 500, 1_000);
        engine.onSpeech(GROUP_A, A);
        engine.onSpeech(GROUP_A, B);
        engine.onSpeech(GROUP_B, C);

        assertEquals(GatePhase.WARNING, engine.currentPhase(GROUP_A).orElseThrow());
        assertEquals(GatePhase.NORMAL, engine.currentPhase(GROUP_B).orElseThrow());
        assertFalse(engine.shouldSuppress(GROUP_B));
    }

    private static SpeechGateEngine engine(TestClock clock, int maxSpeakers, int reactionTimeMs,
                                           int speakerWindowMs, int silenceGraceMs) {
        return new SpeechGateEngine(
                new GateConfig(true, maxSpeakers, speakerWindowMs, reactionTimeMs, silenceGraceMs, 1_000),
                clock
        );
    }

    private static void keepSpeaking(TestClock clock, SpeechGateEngine engine, long advanceMs,
                                     UUID... speakers) {
        clock.advanceMs(advanceMs);
        for (UUID speaker : speakers) {
            engine.onSpeech(GROUP_A, speaker);
        }
    }

    private static void advanceBothWithoutPackets(TestClock clock, long advanceMs) {
        clock.advanceMs(advanceMs);
    }

    private static Map<UUID, Set<UUID>> members(UUID group, UUID... players) {
        Map<UUID, Set<UUID>> map = new HashMap<>();
        map.put(group, new HashSet<>(List.of(players)));
        return map;
    }

    private static List<GateEvent.Kind> kinds(List<GateEvent> events) {
        return events.stream().map(GateEvent::kind).toList();
    }

    private static UUID id(int value) {
        return new UUID(0L, value);
    }

    private static final class TestClock implements LongSupplier {
        private long nanos;

        @Override
        public long getAsLong() {
            return nanos;
        }

        void advanceMs(long millis) {
            nanos += millis * 1_000_000L;
        }
    }
}
