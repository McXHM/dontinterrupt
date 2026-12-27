package dev.dontinterrupt.voice;

import de.maxhenkel.voicechat.api.events.SoundPacketEvent;

import java.util.UUID;
import java.util.function.Predicate;

public final class VoiceAudioPolicy {
    private VoiceAudioPolicy() {
    }

    /**
     * Only original SVC group audio shared by a sender and receiver in the
     * same muted group is a candidate for cancellation. Proximity, spectator
     * and plugin-sourced packets are deliberately outside this gate.
     */
    public static boolean shouldCancelGroupDelivery(
            String source,
            UUID senderGroupId,
            UUID receiverGroupId,
            Predicate<UUID> isGroupMuted
    ) {
        if (!SoundPacketEvent.SOURCE_GROUP.equals(source)
                || senderGroupId == null
                || receiverGroupId == null
                || !senderGroupId.equals(receiverGroupId)) {
            return false;
        }
        return isGroupMuted.test(senderGroupId);
    }
}
