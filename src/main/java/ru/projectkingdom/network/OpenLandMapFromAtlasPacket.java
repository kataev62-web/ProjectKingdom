package ru.projectkingdom.network;

import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

/** The single graphical atlas shows the real terrain and the land registry. */
public final class OpenLandMapFromAtlasPacket {
    public static void encode(OpenLandMapFromAtlasPacket p,FriendlyByteBuf buf) {}
    public static OpenLandMapFromAtlasPacket decode(FriendlyByteBuf buf) {
        return new OpenLandMapFromAtlasPacket();
    }
    public static void handle(OpenLandMapFromAtlasPacket p,Supplier<NetworkEvent.Context> supplier) {
        var ctx=supplier.get();
        ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ru.projectkingdom.map.KingdomGraphicAtlasClient.open(
                        ru.projectkingdom.map.KingdomGraphicAtlasData.Layer.LAND.ordinal())));
        ctx.setPacketHandled(true);
    }
}
