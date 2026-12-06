package ru.projectkingdom.npc.client;

/** Loaded only inside the client-side executor; common packets must not reference Screen types. */
public final class KingdomMcaClientScreens {
    private KingdomMcaClientScreens() {}
    public static void employment(ru.projectkingdom.network.KingdomMcaEmploymentChoicesPacket packet) {
        net.minecraft.client.Minecraft.getInstance().setScreen(new KingdomMcaEmploymentScreen(packet));
    }
}
