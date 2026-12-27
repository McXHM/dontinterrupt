package dev.dontinterrupt.gate;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GateMessagesTest {
    @Test
    void exactRequestedMutePromptUsesTheLongestSpeakerAndANonLongestInterrupter() {
        assertEquals(
                "因B打断了A讲话，语音聊天暂时变为滚木",
                GateMessages.muted(GateConfig.defaults(), "B", "A")
        );
    }

    @Test
    void warningUsesTheSamePairAndShowsReactionTimeInSeconds() {
        assertEquals(
                "因B打断了A讲话，请在1秒内停止，否则语音聊天将暂时变为滚木",
                GateMessages.warning(GateConfig.defaults(), "B", "A")
        );
        GateConfig custom = new GateConfig(true, 4, 500, 1_500, 1_000, 1_000);
        assertEquals("1.5", GateMessages.reactionSeconds(1_500));
        assertEquals("0.25", GateMessages.reactionSeconds(250));
        assertEquals("0", GateMessages.reactionSeconds(0));
        assertEquals("因C打断了B讲话，请在1.5秒内停止，否则语音聊天将暂时变为滚木",
                GateMessages.warning(custom, "C", "B"));
    }

    @Test
    void allFourTemplatesComeFromConfigAndSupportTheirPlaceholders() {
        GateConfig config = new GateConfig(true, 4, 500, 1_000, 1_000, 1_000,
                "警告 {interrupter}->{interrupted}，阈值 {threshold}，{reactionTime}s",
                "已取消",
                "{interrupter} 打断了 {interrupted}，阈值 {threshold}，{reactionTime}s",
                "已恢复");

        assertEquals("警告 B->A，阈值 4，1s", GateMessages.warning(config, "B", "A"));
        assertEquals("B 打断了 A，阈值 4，1s", GateMessages.muted(config, "B", "A"));
        assertEquals("已取消", GateMessages.warningCancelled(config));
        assertEquals("已恢复", GateMessages.recovered(config));
    }

    @Test
    void emptyTemplatesIntentionallySuppressEachPrompt() {
        GateConfig config = new GateConfig(true, 3, 500, 1_000, 1_000, 1_000, "", "", "", "");
        assertEquals("", GateMessages.warning(config, "B", "A"));
        assertEquals("", GateMessages.muted(config, "B", "A"));
        assertEquals("", GateMessages.warningCancelled(config));
        assertEquals("", GateMessages.recovered(config));
    }
}
