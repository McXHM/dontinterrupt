package dev.dontinterrupt;

import net.minecraftforge.fml.IExtensionPoint;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;

@Mod(Dontinterrupt.MODID)
public class Dontinterrupt {
    public static final String MODID = DontInterruptRuntime.MODID;

    public Dontinterrupt() {
        // This addon has no registry objects or custom packets. Marking it as
        // server-only lets ordinary Forge clients join without this jar.
        ModLoadingContext.get().registerExtensionPoint(
                IExtensionPoint.DisplayTest.class,
                () -> new IExtensionPoint.DisplayTest(
                        () -> IExtensionPoint.DisplayTest.IGNORESERVERONLY,
                        (remoteVersion, isFromServer) -> true
                )
        );
        // Initialize the shared runtime (config, gate and SVC bridge) at mod
        // construction time. State transitions are processed on the server tick.
        DontInterruptRuntime.INSTANCE.ensureInitialized();
    }
}
