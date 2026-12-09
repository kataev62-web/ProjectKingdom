package ru.projectkingdom.network;

import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;
import ru.projectkingdom.core.KingdomBookMenu;
import ru.projectkingdom.quest.AvalonStartMenu;

/** Navigation only, never accepts a client-reported quest fact. */
public record OpenAvalonStartPacket(int menu) {
    public static void encode(OpenAvalonStartPacket p,FriendlyByteBuf b){b.writeInt(p.menu);}
    public static OpenAvalonStartPacket decode(FriendlyByteBuf b){return new OpenAvalonStartPacket(b.readInt());}
    public static void handle(OpenAvalonStartPacket p,Supplier<NetworkEvent.Context> supplier){
        var ctx=supplier.get();ctx.enqueueWork(()->{var player=ctx.getSender();if(player!=null&&player.containerMenu instanceof KingdomBookMenu&&player.containerMenu.containerId==p.menu)AvalonStartMenu.open(player);});ctx.setPacketHandled(true);
    }
}
