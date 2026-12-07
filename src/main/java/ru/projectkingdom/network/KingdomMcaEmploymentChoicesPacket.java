package ru.projectkingdom.network;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;

/** Server supplied active companies; hiring revalidates every value. Rates are copper per day. */
public record KingdomMcaEmploymentChoicesPacket(UUID residentId, String name, List<Choice> choices) {
    public record Choice(UUID enterpriseId, String name, String job) {}
    public static void encode(KingdomMcaEmploymentChoicesPacket p, FriendlyByteBuf b) {
        b.writeUUID(p.residentId()); b.writeUtf(p.name(), 128); b.writeVarInt(p.choices().size());
        for (var c : p.choices()) { b.writeUUID(c.enterpriseId()); b.writeUtf(c.name(),128); b.writeUtf(c.job(),32); }
    }
    public static KingdomMcaEmploymentChoicesPacket decode(FriendlyByteBuf b) {
        UUID id=b.readUUID(); String name=b.readUtf(128); int count=b.readVarInt();
        if(count<0 || count>128) throw new IllegalArgumentException("company count");
        List<Choice> choices=new ArrayList<>(count);
        for(int i=0;i<count;i++) choices.add(new Choice(b.readUUID(),b.readUtf(128),b.readUtf(32)));
        return new KingdomMcaEmploymentChoicesPacket(id,name,List.copyOf(choices));
    }
    public static void handle(KingdomMcaEmploymentChoicesPacket p, Supplier<NetworkEvent.Context> supplier) {
        var ctx=supplier.get();
        if(ctx.getDirection()==NetworkDirection.PLAY_TO_CLIENT) ctx.enqueueWork(() ->
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                ru.projectkingdom.npc.client.KingdomMcaClientScreens.employment(p)));
        ctx.setPacketHandled(true);
    }
}
