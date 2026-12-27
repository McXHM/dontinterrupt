package dev.dontinterrupt.gate;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GateMessagesTest {
    @Test
    void exactRequestedMutePromptUsesTheLongestSpeakerAndANonLongestInterrupter() {
        assertEquals(
                "§c因§eB§c打断了§eA§c讲话，语音聊天暂时变为滚木",
                GateMessages.muted(GateConfig.defaults(), "B", "A")
        );
    }

    @Test
    void warningUsesTheSamePairAndShowsReactionTimeInSeconds() {
        assertEquals(
                "§e因§bB§e打断了§bA§e讲话，请在§c1§e秒内停止，否则语音聊天将暂时变为滚木",
                GateMessages.warning(GateConfig.defaults(), "B", "A")
        );
        GateConfig custom = new GateConfig(true, 4, 500, 1_500, 1_000, 1_000);
        assertEquals("1.5", GateMessages.reactionSeconds(1_500));
        assertEquals("0.25", GateMessages.reactionSeconds(250));
        assertEquals("0", GateMessages.reactionSeconds(0));
        assertEquals("§e因§bC§e打断了§bB§e讲话，请在§c1.5§e秒内停止，否则语音聊天将暂时变为滚木",
                GateMessages.warning(custom, "C", "B"));
    }

    @Test
    void allTemplatesComeFromConfigAndSupportTheirPlaceholders() {
        GateConfig config = new GateConfig(true, 4, 500, 1_000, 1_000, 1_000,
                "警告 {interrupter}->{interrupted}，阈值 {threshold}，{reactionTime}s",
                "已取消",
                "{interrupter} 打断了 {interrupted}，阈值 {threshold}，{reactionTime}s",
                "已恢复",
                "你打断了别人",
                "停下");

        assertEquals("警告 B->A，阈值 4，1s", GateMessages.warning(config, "B", "A"));
        assertEquals("B 打断了 A，阈值 4，1s", GateMessages.muted(config, "B", "A"));
        assertEquals("已取消", GateMessages.warningCancelled(config));
        assertEquals("已恢复", GateMessages.recovered(config));
        assertEquals("你打断了别人", GateMessages.interrupterTitle(config));
        assertEquals("停下", GateMessages.interrupterSubtitle(config));
    }

    @Test
    void emptyTemplatesIntentionallySuppressEachPrompt() {
        GateConfig config = new GateConfig(true, 3, 500, 1_000, 1_000, 1_000,
                "", "", "", "", "", "");
        assertEquals("", GateMessages.warning(config, "B", "A"));
        assertEquals("", GateMessages.muted(config, "B", "A"));
        assertEquals("", GateMessages.warningCancelled(config));
        assertEquals("", GateMessages.recovered(config));
        assertEquals("", GateMessages.interrupterTitle(config));
        assertEquals("", GateMessages.interrupterSubtitle(config));
    }

    @Test
    void titleAndSubtitleHaveTheRequestedTextAndDefaultColors() {
        GateConfig config = GateConfig.defaults();
        assertEquals("§c§l你打断了别人说话", GateMessages.interrupterTitle(config));
        assertEquals("§e请立即停止", GateMessages.interrupterSubtitle(config));
        assertEquals("§a已恢复正常说话，语音聊天不会静音", GateMessages.warningCancelled(config));
        assertEquals("§a语音聊天已恢复", GateMessages.recovered(config));
    }

    @Test
    void ampersandFormattingSupportsColorsStylesResetAndLiteralAmpersands() {
        assertEquals("§a绿色 §l粗体 §r重置 & 字面 &z", GateMessages.formatCodes(
                "&a绿色 &L粗体 &r重置 && 字面 &z"
        ));
        assertEquals("§0§1§2§3§4§5§6§7§8§9§a§b§c§d§e§f§k§l§m§n§o§r",
                GateMessages.formatCodes("&0&1&2&3&4&5&6&7&8&9&a&b&c&d&e&f&k&l&m&n&o&r"));
    }

    @Test
    void ampersandsInsideSubstitutedPlayerNamesAreNotTreatedAsFormatting() {
        GateConfig config = new GateConfig(true, 1, 500, 1_000, 1_000, 1_000,
                "&a{interrupter} 打断 {interrupted}", "&aok", "&c{interrupter}",
                "&a恢复", "&c标题", "&e副标题");
        assertEquals("§aB&cName 打断 A", GateMessages.warning(config, "B&cName", "A"));
        assertEquals("§cB&cName", GateMessages.muted(config, "B&cName", "A"));
    }
}
