package dev.dontinterrupt;

import de.maxhenkel.voicechat.api.ForgeVoicechatPlugin;
import de.maxhenkel.voicechat.api.Group;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.events.StaticSoundPacketEvent;
import dev.dontinterrupt.voice.VoiceAudioPolicy;

import java.util.UUID;

/**
 * Thin SVC adapter. Group audio is filtered at delivery time so microphone
 * events keep arriving while a group is muted and can tell us when it is quiet.
 */
@ForgeVoicechatPlugin
public final class DontInterruptVoicechatPlugin implements VoicechatPlugin {
    @Override
    public String getPluginId() {
        return DontInterruptRuntime.MODID;
    }

    @Override
    public void initialize(VoicechatApi api) {
        if (api instanceof VoicechatServerApi serverApi) {
            DontInterruptRuntime.INSTANCE.setVoicechat(serverApi);
        }
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(MicrophonePacketEvent.class, this::onMicrophonePacket);
        registration.registerEvent(StaticSoundPacketEvent.class, this::onStaticSoundPacket);
    }

    private void onMicrophonePacket(MicrophonePacketEvent event) {
        VoicechatConnection sender = event.getSenderConnection();
        if (sender == null || sender.getPlayer() == null) {
            return;
        }
        Group group = sender.getGroup();
        if (group == null) {
            return;
        }
        DontInterruptRuntime.INSTANCE.recordSpeech(group.getId(), sender.getPlayer().getUuid());
    }

    private void onStaticSoundPacket(StaticSoundPacketEvent event) {
        VoicechatConnection sender = event.getSenderConnection();
        VoicechatConnection receiver = event.getReceiverConnection();
        if (sender == null || receiver == null) {
            return;
        }
        Group senderGroup = sender.getGroup();
        Group receiverGroup = receiver.getGroup();
        UUID senderGroupId = senderGroup == null ? null : senderGroup.getId();
        UUID receiverGroupId = receiverGroup == null ? null : receiverGroup.getId();
        if (VoiceAudioPolicy.shouldCancelGroupDelivery(
                event.getSource(), senderGroupId, receiverGroupId,
                DontInterruptRuntime.INSTANCE::shouldSuppress
        )) {
            event.cancel();
        }
    }
}
