package dev.dontinterrupt.gate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * One state machine per SVC group: NORMAL -> WARNING -> MUTED -> NORMAL.
 * There is deliberately no second trigger for choosing the interrupted pair;
 * it is derived from the same active speaking turns as the phase itself.
 */
public final class SpeechGateEngine {
    private static final long NO_TIME = -1L;

    private final LongSupplier nanoClock;
    private final Map<UUID, GroupState> states = new HashMap<>();
    private GateConfig config;

    public SpeechGateEngine(GateConfig initialConfig) {
        this(initialConfig, System::nanoTime);
    }

    public SpeechGateEngine(GateConfig initialConfig, LongSupplier nanoClock) {
        this.config = initialConfig;
        this.nanoClock = nanoClock;
    }

    /**
     * A microphone packet both updates the active turns and advances the phase.
     * Called on SVC's voice thread; no Minecraft objects are touched here.
     */
    public synchronized GateEvent onSpeech(UUID groupId, UUID speakerId) {
        if (!config.enabled()) {
            return null;
        }

        long now = nanoClock.getAsLong();
        GroupState state = states.computeIfAbsent(groupId, ignored -> new GroupState());
        pruneByWindow(state, now);
        if (!state.lastPacketNanos.containsKey(speakerId)) {
            state.turnStartNanos.put(speakerId, now);
        }
        state.lastPacketNanos.put(speakerId, now);
        List<UUID> active = activeSpeakers(state);

        switch (state.phase) {
            case NORMAL -> {
                if (active.size() > config.maxSpeakers()) {
                    return startWarning(groupId, state, active, now);
                }
                return null;
            }
            case WARNING -> {
                if (active.size() <= config.maxSpeakers()) {
                    return cancelWarning(groupId, state, active);
                }
                if (warningDeadlineReachedWithProof(state, now)) {
                    return enterMuted(groupId, state, freshSpeakers(state));
                }
                return updateWarning(groupId, state, active);
            }
            case MUTED -> {
                state.quietSinceNanos = NO_TIME;
                return null;
            }
            default -> throw new IllegalStateException("Unexpected phase: " + state.phase);
        }
    }

    /**
     * Called once per server tick. Removes inactive/departed speakers, cancels
     * warnings that no longer exceed the threshold, confirms deadlines with
     * post-deadline packets, and releases a mute only after the silent grace.
     */
    public synchronized List<GateEvent> review(Map<UUID, Set<UUID>> currentMembers) {
        List<GateEvent> events = new ArrayList<>();
        if (!config.enabled()) {
            return events;
        }

        long now = nanoClock.getAsLong();
        Iterator<Map.Entry<UUID, GroupState>> iterator = states.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, GroupState> entry = iterator.next();
            UUID groupId = entry.getKey();
            GroupState state = entry.getValue();
            Set<UUID> members = currentMembers.get(groupId);

            if (members == null) {
                if (state.phase == GatePhase.WARNING) {
                    events.add(new GateEvent(GateEvent.Kind.WARNING_CANCELLED, groupId,
                            config.maxSpeakers(), activeSpeakers(state), null));
                } else if (state.phase == GatePhase.MUTED) {
                    events.add(unmutedEvent(groupId, state));
                }
                iterator.remove();
                continue;
            }

            pruneByWindow(state, now);
            state.lastPacketNanos.keySet().removeIf(playerId -> !members.contains(playerId));
            state.turnStartNanos.keySet().removeIf(playerId -> !members.contains(playerId));
            List<UUID> active = activeSpeakers(state);

            switch (state.phase) {
                case NORMAL -> {
                    if (active.isEmpty()) {
                        iterator.remove();
                    } else if (active.size() > config.maxSpeakers()) {
                        events.add(startWarning(groupId, state, active, now));
                    }
                }
                case WARNING -> {
                    if (active.size() <= config.maxSpeakers()) {
                        events.add(cancelWarning(groupId, state, active));
                    } else if (warningDeadlineReachedWithProof(state, now)) {
                        events.add(enterMuted(groupId, state, freshSpeakers(state)));
                    } else {
                        GateEvent changed = updateWarning(groupId, state, active);
                        if (changed != null) {
                            events.add(changed);
                        }
                    }
                }
                case MUTED -> {
                    if (!active.isEmpty()) {
                        state.quietSinceNanos = NO_TIME;
                    } else {
                        if (state.quietSinceNanos == NO_TIME) {
                            state.quietSinceNanos = now;
                        }
                        if (now - state.quietSinceNanos >= millisToNanos(config.silenceGraceMs())) {
                            events.add(unmutedEvent(groupId, state));
                            iterator.remove();
                        }
                    }
                }
                default -> throw new IllegalStateException("Unexpected phase: " + state.phase);
            }
        }
        return events;
    }

    /**
     * Applies validated rule changes to existing phases without restarting an
     * active warning unless the group actually falls back to the normal phase.
     */
    public synchronized List<GateEvent> applyConfig(GateConfig next) {
        List<GateEvent> events = new ArrayList<>();
        boolean wasEnabled = config.enabled();
        int previousThreshold = config.maxSpeakers();
        int previousReactionTime = config.reactionTimeMs();
        long now = nanoClock.getAsLong();

        if (!next.enabled()) {
            for (Map.Entry<UUID, GroupState> entry : states.entrySet()) {
                GroupState state = entry.getValue();
                List<UUID> active = activeSpeakers(state);
                if (state.phase == GatePhase.WARNING) {
                    events.add(new GateEvent(GateEvent.Kind.WARNING_CANCELLED, entry.getKey(),
                            config.maxSpeakers(), active, null));
                } else if (state.phase == GatePhase.MUTED) {
                    events.add(unmutedEvent(entry.getKey(), state));
                }
            }
            states.clear();
            config = next;
            return events;
        }

        config = next;
        if (!wasEnabled) {
            states.clear();
            return events;
        }

        for (Map.Entry<UUID, GroupState> entry : states.entrySet()) {
            UUID groupId = entry.getKey();
            GroupState state = entry.getValue();
            pruneByWindow(state, now);
            List<UUID> active = activeSpeakers(state);

            switch (state.phase) {
                case NORMAL -> {
                    if (active.size() > config.maxSpeakers()) {
                        events.add(startWarning(groupId, state, active, now));
                    }
                }
                case WARNING -> {
                    state.deadlineNanos = state.warningStartedNanos + millisToNanos(config.reactionTimeMs());
                    if (active.size() <= config.maxSpeakers()) {
                        events.add(cancelWarning(groupId, state, active));
                    } else if (warningDeadlineReachedWithProof(state, now)) {
                        events.add(enterMuted(groupId, state, freshSpeakers(state)));
                    } else {
                        Interruption previous = state.interruption;
                        Interruption current = selectInterruption(state, active);
                        state.interruption = current;
                        state.speakers = new ArrayList<>(active);
                        boolean explanationChanged = !Objects.equals(previous, current)
                                || previousThreshold != config.maxSpeakers()
                                || previousReactionTime != config.reactionTimeMs();
                        if (explanationChanged) {
                            events.add(new GateEvent(GateEvent.Kind.WARNING_CHANGED, groupId,
                                    config.maxSpeakers(), active, current));
                        }
                    }
                }
                case MUTED -> {
                    if (previousThreshold < config.maxSpeakers()
                            && active.size() <= config.maxSpeakers()) {
                        events.add(unmutedEvent(groupId, state));
                        resetPhase(state);
                    } else if (!active.isEmpty()) {
                        state.quietSinceNanos = NO_TIME;
                    }
                }
                default -> throw new IllegalStateException("Unexpected phase: " + state.phase);
            }
        }
        return events;
    }

    public synchronized boolean shouldSuppress(UUID groupId) {
        GroupState state = states.get(groupId);
        return config.enabled() && state != null && state.phase == GatePhase.MUTED;
    }

    public synchronized Optional<GateNotice> currentNotice(UUID groupId) {
        GroupState state = states.get(groupId);
        if (!config.enabled() || state == null || state.phase == GatePhase.NORMAL) {
            return Optional.empty();
        }
        return Optional.of(new GateNotice(groupId, state.phase, config.maxSpeakers(),
                state.speakers, state.interruption));
    }

    public synchronized Optional<GatePhase> currentPhase(UUID groupId) {
        GroupState state = states.get(groupId);
        return state == null ? Optional.empty() : Optional.of(state.phase);
    }

    public synchronized void clear() {
        states.clear();
    }

    private GateEvent startWarning(UUID groupId, GroupState state, List<UUID> active, long now) {
        state.phase = GatePhase.WARNING;
        state.warningStartedNanos = now;
        state.deadlineNanos = now + millisToNanos(config.reactionTimeMs());
        state.quietSinceNanos = NO_TIME;
        state.interruption = selectInterruption(state, active);
        state.speakers = new ArrayList<>(active);
        return new GateEvent(GateEvent.Kind.WARNING_STARTED, groupId, config.maxSpeakers(),
                active, state.interruption);
    }

    private GateEvent updateWarning(UUID groupId, GroupState state, List<UUID> active) {
        Interruption previous = state.interruption;
        Interruption current = selectInterruption(state, active);
        state.interruption = current;
        state.speakers = new ArrayList<>(active);
        if (Objects.equals(previous, current)) {
            return null;
        }
        return new GateEvent(GateEvent.Kind.WARNING_CHANGED, groupId, config.maxSpeakers(),
                active, current);
    }

    private GateEvent cancelWarning(UUID groupId, GroupState state, List<UUID> active) {
        resetPhase(state);
        return new GateEvent(GateEvent.Kind.WARNING_CANCELLED, groupId, config.maxSpeakers(),
                active, null);
    }

    private GateEvent enterMuted(UUID groupId, GroupState state, List<UUID> active) {
        state.phase = GatePhase.MUTED;
        state.quietSinceNanos = NO_TIME;
        state.warningStartedNanos = NO_TIME;
        state.deadlineNanos = NO_TIME;
        state.interruption = selectInterruption(state, active);
        state.speakers = new ArrayList<>(active);
        return new GateEvent(GateEvent.Kind.MUTED, groupId, config.maxSpeakers(),
                active, state.interruption);
    }

    private void resetPhase(GroupState state) {
        state.phase = GatePhase.NORMAL;
        state.warningStartedNanos = NO_TIME;
        state.deadlineNanos = NO_TIME;
        state.quietSinceNanos = NO_TIME;
        state.interruption = null;
        state.speakers = new ArrayList<>();
    }

    private GateEvent unmutedEvent(UUID groupId, GroupState state) {
        return new GateEvent(GateEvent.Kind.UNMUTED, groupId, config.maxSpeakers(),
                state.speakers, state.interruption);
    }

    /**
     * The deadline only opens the gate to enforcement; old pre-deadline packets
     * are not evidence that the group kept talking after its warning.
     */
    private boolean warningDeadlineReachedWithProof(GroupState state, long now) {
        if (now < state.deadlineNanos) {
            return false;
        }
        return freshSpeakers(state).size() > config.maxSpeakers();
    }

    private List<UUID> freshSpeakers(GroupState state) {
        List<UUID> fresh = new ArrayList<>();
        for (Map.Entry<UUID, Long> entry : state.lastPacketNanos.entrySet()) {
            if (entry.getValue() >= state.deadlineNanos) {
                fresh.add(entry.getKey());
            }
        }
        return fresh;
    }

    /**
     * Longest current turn = earliest start. The interrupter is the most
     * recently started of every other active speaker. Ties follow active-map
     * insertion order, which is first-observed order for this speaking burst.
     */
    private Interruption selectInterruption(GroupState state, List<UUID> active) {
        if (active.size() < 2) {
            return null;
        }

        UUID longest = null;
        long earliestStart = Long.MAX_VALUE;
        for (UUID speakerId : active) {
            long start = state.turnStartNanos.getOrDefault(speakerId, Long.MAX_VALUE);
            if (longest == null || start < earliestStart) {
                longest = speakerId;
                earliestStart = start;
            }
        }

        UUID interrupter = null;
        long latestStart = Long.MIN_VALUE;
        for (UUID speakerId : active) {
            if (speakerId.equals(longest)) {
                continue;
            }
            long start = state.turnStartNanos.getOrDefault(speakerId, Long.MIN_VALUE);
            if (interrupter == null || start >= latestStart) {
                interrupter = speakerId;
                latestStart = start;
            }
        }
        return interrupter == null ? null : new Interruption(interrupter, longest);
    }

    private void pruneByWindow(GroupState state, long now) {
        long window = millisToNanos(config.speakerWindowMs());
        state.lastPacketNanos.entrySet().removeIf(entry -> {
            if (now - entry.getValue() > window) {
                state.turnStartNanos.remove(entry.getKey());
                return true;
            }
            return false;
        });
    }

    private static List<UUID> activeSpeakers(GroupState state) {
        return new ArrayList<>(state.lastPacketNanos.keySet());
    }

    private static long millisToNanos(int millis) {
        return millis * 1_000_000L;
    }

    private static final class GroupState {
        // Current speaking burst order: repeat packets update in place.
        private final LinkedHashMap<UUID, Long> lastPacketNanos = new LinkedHashMap<>();
        private final Map<UUID, Long> turnStartNanos = new HashMap<>();
        private GatePhase phase = GatePhase.NORMAL;
        private long warningStartedNanos = NO_TIME;
        private long deadlineNanos = NO_TIME;
        private long quietSinceNanos = NO_TIME;
        private List<UUID> speakers = new ArrayList<>();
        private Interruption interruption;
    }
}
