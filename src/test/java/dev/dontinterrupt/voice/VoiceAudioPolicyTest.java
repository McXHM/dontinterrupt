package dev.dontinterrupt.voice;

import de.maxhenkel.voicechat.api.events.SoundPacketEvent;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VoiceAudioPolicyTest {
    private static final UUID GROUP = new UUID(0L, 50L);
    private static final UUID OTHER_GROUP = new UUID(0L, 51L);

    @Test
    void onlyTheSameMutedGroupIsCancelled() {
        assertTrue(VoiceAudioPolicy.shouldCancelGroupDelivery(
                SoundPacketEvent.SOURCE_GROUP, GROUP, GROUP, id -> id.equals(GROUP)
        ));
        assertFalse(VoiceAudioPolicy.shouldCancelGroupDelivery(
                SoundPacketEvent.SOURCE_GROUP, GROUP, GROUP, id -> false
        ));
        assertFalse(VoiceAudioPolicy.shouldCancelGroupDelivery(
                SoundPacketEvent.SOURCE_PROXIMITY, GROUP, GROUP, id -> true
        ));
        assertFalse(VoiceAudioPolicy.shouldCancelGroupDelivery(
                SoundPacketEvent.SOURCE_GROUP, GROUP, OTHER_GROUP, id -> true
        ));
    }

    @Test
    void missingGroupOrForeignSourceNeverConsultsTheMutePredicate() {
        AtomicInteger calls = new AtomicInteger();
        assertFalse(VoiceAudioPolicy.shouldCancelGroupDelivery(
                SoundPacketEvent.SOURCE_GROUP, null, GROUP, id -> {
                    calls.incrementAndGet();
                    return true;
                }
        ));
        assertFalse(VoiceAudioPolicy.shouldCancelGroupDelivery(
                SoundPacketEvent.SOURCE_GROUP, GROUP, null, id -> {
                    calls.incrementAndGet();
                    return true;
                }
        ));
        assertFalse(VoiceAudioPolicy.shouldCancelGroupDelivery(
                "plugin", GROUP, GROUP, id -> {
                    calls.incrementAndGet();
                    return true;
                }
        ));
        assertEqualsZero(calls.get());
    }

    private static void assertEqualsZero(int value) {
        assertTrue(value == 0, "predicate must not be called");
    }
}
