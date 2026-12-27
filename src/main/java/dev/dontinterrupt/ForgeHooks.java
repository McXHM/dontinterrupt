package dev.dontinterrupt;

import com.mojang.brigadier.Command;
import dev.dontinterrupt.config.ConfigStore;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = DontInterruptRuntime.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ForgeHooks {
    private ForgeHooks() {
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("dontinterrupt")
                .then(Commands.literal("reload")
                        .requires(source -> source.hasPermission(2))
                        .executes(context -> reload(context.getSource()))));
    }

    private static int reload(CommandSourceStack source) {
        ConfigStore.ReloadResult result = DontInterruptRuntime.INSTANCE.reloadNow(source.getServer());
        source.sendSystemMessage(Component.literal("不要插话！！！：" + result.message()));
        return result.success() ? Command.SINGLE_SUCCESS : 0;
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            DontInterruptRuntime.INSTANCE.tick(event.getServer());
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        DontInterruptRuntime.INSTANCE.onServerStopping();
    }
}
