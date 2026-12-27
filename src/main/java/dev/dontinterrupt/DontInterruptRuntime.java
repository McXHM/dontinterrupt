package dev.dontinterrupt;

import com.mojang.logging.LogUtils;
import de.maxhenkel.voicechat.api.Group;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import dev.dontinterrupt.config.ConfigStore;
import dev.dontinterrupt.gate.GateConfig;
import dev.dontinterrupt.gate.GateEvent;
import dev.dontinterrupt.gate.GateMessages;
import dev.dontinterrupt.gate.GateNotice;
import dev.dontinterrupt.gate.GatePhase;
import dev.dontinterrupt.gate.Interruption;
import dev.dontinterrupt.gate.InterrupterTargets;
import dev.dontinterrupt.gate.SpeechGateEngine;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * The single bridge between SVC's voice thread, the Minecraft server thread
 * and the version-independent state machine.
 */
public final class DontInterruptRuntime {
    public static final String MODID = "dontinterrupt";
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final DontInterruptRuntime INSTANCE = new DontInterruptRuntime();

    private final ConfigStore configStore;
    private final SpeechGateEngine engine;
    private final ConcurrentLinkedQueue<GateEvent> urgentEvents = new ConcurrentLinkedQueue<>();
    private final Map<UUID, Long> lastNoticeNanos = new HashMap<>();
    private final Map<UUID, SpeakerNames> speakerNames = new HashMap<>();
    private volatile VoicechatServerApi voicechat;
    private long ticks;

    private DontInterruptRuntime() {
        configStore = new ConfigStore(
                FMLPaths.CONFIGDIR.get().resolve(MODID + ".json"),
                GateConfig.defaults()
        );
        ConfigStore.ReloadResult initial = configStore.initialize();
        if (!initial.success()) {
            LOGGER.warn("不要插话！！！：{}", initial.message());
        } else {
            LOGGER.info("不要插话！！！：{}", initial.message());
        }
        engine = new SpeechGateEngine(configStore.current());
    }

    public void setVoicechat(VoicechatServerApi api) {
        this.voicechat = api;
    }

    public void ensureInitialized() {
        // Calling any instance method is enough to initialize the shared runtime.
    }

    /**
     * Called only on SVC's voice thread. The engine is synchronized internally;
     * Minecraft-facing messages are queued for the server tick.
     */
    public void recordSpeech(UUID groupId, UUID speakerId) {
        GateEvent event = engine.onSpeech(groupId, speakerId);
        if (event != null) {
            urgentEvents.add(event);
        }
    }

    public boolean shouldSuppress(UUID groupId) {
        return engine.shouldSuppress(groupId);
    }

    public void tick(MinecraftServer server) {
        Map<UUID, Set<UUID>> members = collectMembers(server);
        ticks++;
        boolean forceNoticeRefresh = false;

        if (ticks % 20L == 0L) {
            GateConfig previous = configStore.current();
            ConfigStore.ReloadResult result = configStore.reloadIfChanged();
            if (!result.success()) {
                LOGGER.warn("不要插话！！！：{}", result.message());
            } else if (result.status() == ConfigStore.Status.RELOADED && result.changed()) {
                applyRuleConfigIfNeeded(server, previous, configStore.current());
                forceNoticeRefresh = true;
                LOGGER.info("不要插话！！！检测到配置变化。{}", result.message());
            }
        }

        handleEvents(server, engine.review(members));

        List<GateEvent> queued = new ArrayList<>();
        GateEvent pending;
        while ((pending = urgentEvents.poll()) != null) {
            queued.add(pending);
        }
        handleEvents(server, queued);

        refreshPeriodicNotices(server, forceNoticeRefresh);
    }

    public ConfigStore.ReloadResult reloadNow(MinecraftServer server) {
        GateConfig previous = configStore.current();
        ConfigStore.ReloadResult result = configStore.reloadNow();
        if (!result.success()) {
            LOGGER.warn("不要插话！！！：{}", result.message());
            return result;
        }
        if (result.changed()) {
            applyRuleConfigIfNeeded(server, previous, configStore.current());
            refreshPeriodicNotices(server, true);
        }
        LOGGER.info("不要插话！！！：{}", result.message());
        return result;
    }

    public void onServerStopping() {
        engine.clear();
        urgentEvents.clear();
        lastNoticeNanos.clear();
        speakerNames.clear();
        ticks = 0L;
    }

    private void applyRuleConfigIfNeeded(MinecraftServer server, GateConfig previous,
                                        GateConfig current) {
        if (!rulesChanged(previous, current)) {
            return;
        }
        handleEvents(server, engine.applyConfig(current));
    }

    private static boolean rulesChanged(GateConfig previous, GateConfig current) {
        return previous.enabled() != current.enabled()
                || previous.maxSpeakers() != current.maxSpeakers()
                || previous.speakerWindowMs() != current.speakerWindowMs()
                || previous.reactionTimeMs() != current.reactionTimeMs()
                || previous.silenceGraceMs() != current.silenceGraceMs();
    }

    private void handleEvents(MinecraftServer server, List<GateEvent> events) {
        for (GateEvent event : events) {
            switch (event.kind()) {
                case WARNING_STARTED, WARNING_CHANGED -> {
                    sendCurrentNotice(server, event.groupId());
                }
                case MUTED -> {
                    sendCurrentNotice(server, event.groupId());
                    sendInterrupterTitle(server, event.groupId());
                }
                case WARNING_CANCELLED -> {
                    if (engine.currentPhase(event.groupId()).orElse(GatePhase.NORMAL) == GatePhase.NORMAL) {
                        forgetGroup(event.groupId());
                        sendWarningCancelled(server, event.groupId());
                    }
                }
                case UNMUTED -> {
                    if (engine.currentPhase(event.groupId()).orElse(GatePhase.NORMAL) == GatePhase.NORMAL) {
                        forgetGroup(event.groupId());
                        sendRecovered(server, event.groupId());
                    }
                }
            }
        }
    }

    private void updateNames(MinecraftServer server, UUID groupId, Interruption interruption) {
        if (interruption == null) {
            return;
        }
        ServerPlayer interrupter = server.getPlayerList().getPlayer(interruption.interrupter());
        ServerPlayer interrupted = server.getPlayerList().getPlayer(interruption.interrupted());
        if (interrupter != null && interrupted != null) {
            speakerNames.put(groupId, new SpeakerNames(
                    interrupter.getGameProfile().getName(),
                    interrupted.getGameProfile().getName()
            ));
        }
    }

    private void forgetGroup(UUID groupId) {
        lastNoticeNanos.remove(groupId);
        speakerNames.remove(groupId);
    }

    private void sendCurrentNotice(MinecraftServer server, UUID groupId) {
        Optional<GateNotice> notice = engine.currentNotice(groupId);
        if (notice.isEmpty()) {
            return;
        }
        GateNotice value = notice.get();
        // Always reconcile with the engine's current pair. Voice-thread events
        // can be older than a review that already replaced the interrupter.
        updateNames(server, groupId, value.interruption());
        SpeakerNames names = speakerNames.get(groupId);
        if (names == null) {
            return;
        }
        GateConfig config = configStore.current();
        String message = value.phase() == GatePhase.WARNING
                ? GateMessages.warning(config, names.interrupter(), names.interrupted())
                : GateMessages.muted(config, names.interrupter(), names.interrupted());
        lastNoticeNanos.put(groupId, System.nanoTime());
        if (message.isEmpty()) {
            return;
        }
        for (ServerPlayer recipient : groupMembers(server, groupId)) {
            recipient.displayClientMessage(Component.literal(message), true);
        }
    }

    private void sendWarningCancelled(MinecraftServer server, UUID groupId) {
        sendPlainNotice(server, groupId, GateMessages.warningCancelled(configStore.current()));
    }

    /**
     * Title is a one-shot punishment-stage alert, never refreshed with the
     * action bar. All continuing non-longest speakers are reminded; the
     * longest speaker is the interrupted party.
     */
    private void sendInterrupterTitle(MinecraftServer server, UUID groupId) {
        Optional<GateNotice> current = engine.currentNotice(groupId);
        if (current.isEmpty() || current.get().phase() != GatePhase.MUTED) {
            return;
        }
        GateConfig config = configStore.current();
        String title = GateMessages.interrupterTitle(config);
        String subtitle = GateMessages.interrupterSubtitle(config);
        if (title.isEmpty() && subtitle.isEmpty()) {
            return;
        }
        for (UUID playerId : InterrupterTargets.forTitle(current.get())) {
            ServerPlayer player = server.getPlayerList().getPlayer(playerId);
            if (player == null) {
                continue;
            }
            if (!title.isEmpty()) {
                player.connection.send(new ClientboundSetTitleTextPacket(Component.literal(title)));
            }
            if (!subtitle.isEmpty()) {
                player.connection.send(new ClientboundSetSubtitleTextPacket(Component.literal(subtitle)));
            }
            player.connection.send(new ClientboundSetTitlesAnimationPacket(10, 80, 20));
        }
    }

    private void sendRecovered(MinecraftServer server, UUID groupId) {
        sendPlainNotice(server, groupId, GateMessages.recovered(configStore.current()));
    }

    private void sendPlainNotice(MinecraftServer server, UUID groupId, String message) {
        if (message.isEmpty()) {
            return;
        }
        for (ServerPlayer recipient : groupMembers(server, groupId)) {
            recipient.displayClientMessage(Component.literal(message), true);
        }
    }

    private void refreshPeriodicNotices(MinecraftServer server, boolean force) {
        long now = System.nanoTime();
        long periodNanos = configStore.current().statusRefreshMs() * 1_000_000L;
        for (UUID groupId : new ArrayList<>(lastNoticeNanos.keySet())) {
            if (engine.currentNotice(groupId).isEmpty()) {
                forgetGroup(groupId);
                continue;
            }
            long last = lastNoticeNanos.getOrDefault(groupId, Long.MIN_VALUE);
            if (force || last == Long.MIN_VALUE || now - last >= periodNanos) {
                sendCurrentNotice(server, groupId);
            }
        }
    }

    private List<ServerPlayer> groupMembers(MinecraftServer server, UUID groupId) {
        VoicechatServerApi api = voicechat;
        if (api == null) {
            return List.of();
        }
        List<ServerPlayer> recipients = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            VoicechatConnection connection = api.getConnectionOf(player.getUUID());
            if (connection == null) {
                continue;
            }
            Group group = connection.getGroup();
            if (group != null && groupId.equals(group.getId())) {
                recipients.add(player);
            }
        }
        return recipients;
    }

    private Map<UUID, Set<UUID>> collectMembers(MinecraftServer server) {
        Map<UUID, Set<UUID>> members = new HashMap<>();
        VoicechatServerApi api = voicechat;
        if (api == null) {
            return members;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            VoicechatConnection connection = api.getConnectionOf(player.getUUID());
            if (connection == null) {
                continue;
            }
            Group group = connection.getGroup();
            if (group == null) {
                continue;
            }
            members.computeIfAbsent(group.getId(), ignored -> new LinkedHashSet<>()).add(player.getUUID());
        }
        return members;
    }

    private record SpeakerNames(String interrupter, String interrupted) {
    }
}
