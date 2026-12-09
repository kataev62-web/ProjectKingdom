package ru.projectkingdom.network;

import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import ru.projectkingdom.core.KingdomBookMenu;

/** Opens the single graphical atlas of the real terrain from the player book.
 * No user-supplied coordinates, town identifiers, or privilege claims.
 */
public final class OpenLandMapFromBookPacket {
    public static void encode(OpenLandMapFromBookPacket packet, FriendlyByteBuf buffer) {}
    public static OpenLandMapFromBookPacket decode(FriendlyByteBuf buffer) {
        return new OpenLandMapFromBookPacket();
    }
    public static void handle(OpenLandMapFromBookPacket packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            var player = context.getSender();
            if (player == null || !(player.containerMenu instanceof KingdomBookMenu)) return;
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> ru.projectkingdom.map.KingdomGraphicAtlasClient.open(
                            ru.projectkingdom.map.KingdomGraphicAtlasData.Layer.LAND.ordinal()));
        });
        context.setPacketHandled(true);
    }
}
