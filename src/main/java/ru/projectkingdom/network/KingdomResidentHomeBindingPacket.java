package ru.projectkingdom.network;

import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.*;
import ru.projectkingdom.npc.KingdomResidentHomeBinding;

/** Arms one server-validated bed/chest click; no client-supplied inventory. */
public record KingdomResidentHomeBindingPacket(UUID residentId) {
    public static void encode(KingdomResidentHomeBindingPacket p,FriendlyByteBuf b){b.writeUUID(p.residentId());}
    public static KingdomResidentHomeBindingPacket decode(FriendlyByteBuf b){return new KingdomResidentHomeBindingPacket(b.readUUID());}
    public static void handle(KingdomResidentHomeBindingPacket p,Supplier<NetworkEvent.Context> supplier){
        var ctx=supplier.get();
        if(ctx.getDirection()==NetworkDirection.PLAY_TO_SERVER)ctx.enqueueWork(()->{
            if(ctx.getSender()!=null)KingdomResidentHomeBinding.arm(ctx.getSender(),p.residentId());
        });
        ctx.setPacketHandled(true);
    }
}
