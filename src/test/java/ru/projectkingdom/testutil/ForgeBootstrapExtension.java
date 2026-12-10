package ru.projectkingdom.testutil;

import java.util.ArrayList;

import net.minecraftforge.network.NetworkEvent;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/** Prepares Forge's event listener metadata and the vanilla registries for tests running without ModLauncher. */
public final class ForgeBootstrapExtension implements BeforeAllCallback {
    private static boolean minecraftReady;

    @Override
    public void beforeAll(ExtensionContext context) {
        // Forge normally transforms events to supply no-argument constructors.
        // Plain JUnit does not run that transformer. Asking actual event instances
        // for their listener lists uses Event's supported parent-linked fallback
        // and caches the same metadata NetworkHooks needs during Bootstrap.
        new NetworkEvent(() -> null).getListenerList();
        new NetworkEvent.GatherLoginPayloadsEvent(new ArrayList<>(), false).getListenerList();
        bootstrapMinecraft();
    }

    /**
     * The vanilla registries live in the whole JVM. A test class that reaches them
     * first must not depend on another class having prepared them earlier,
     * because the order of the classes is not a promise.
     */
    private static synchronized void bootstrapMinecraft() {
        if (minecraftReady) {
            return;
        }
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        minecraftReady = true;
    }
}
