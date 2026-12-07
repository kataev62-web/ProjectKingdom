package ru.projectkingdom.network;

import java.util.*;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;
import ru.projectkingdom.enterprise.*;
import ru.projectkingdom.npc.*;

/** Only an active owner's core menu can read or alter a mine plan. */
public record MinePlanRequestPacket(UUID enterprise,boolean confirm,int floor,KingdomMineSettings.Heading heading,
        BlockPos selected,int width,int height,int length) {
    private static final Map<UUID,Long> LAST_REQUEST=new HashMap<>();
    public static void encode(MinePlanRequestPacket p,FriendlyByteBuf b){b.writeUUID(p.enterprise);b.writeBoolean(p.confirm);b.writeVarInt(p.floor);b.writeEnum(p.heading);b.writeBlockPos(p.selected);b.writeVarInt(p.width);b.writeVarInt(p.height);b.writeVarInt(p.length);}
    public static MinePlanRequestPacket decode(FriendlyByteBuf b){return new MinePlanRequestPacket(b.readUUID(),b.readBoolean(),b.readVarInt(),b.readEnum(KingdomMineSettings.Heading.class),b.readBlockPos(),b.readVarInt(),b.readVarInt(),b.readVarInt());}
    public static void handle(MinePlanRequestPacket p,Supplier<NetworkEvent.Context> supplier){
        var ctx=supplier.get();ctx.enqueueWork(()->{
            var actor=ctx.getSender();
            if(actor==null||!(actor.containerMenu instanceof EnterpriseCoreMenu menu)||!menu.stillValid(actor)
                ||!p.enterprise.equals(menu.enterpriseId())||menu.kind()!=EnterpriseKind.MINE)return;
            var firms=KingdomEnterpriseData.get(actor.getServer());var firm=firms.find(p.enterprise);var core=firms.core(p.enterprise);
            if(firm==null||core==null||!core.active()||!firm.owner().equals(actor.getUUID())
                ||!core.dimension().equals(actor.serverLevel().dimension().location().toString()))return;
            long tick=actor.serverLevel().getGameTime();
            Long previous=LAST_REQUEST.put(actor.getUUID(),tick);
            if(previous!=null && tick>=previous && tick-previous<10)return;
            if(LAST_REQUEST.size()>256)LAST_REQUEST.keySet().removeIf(id->actor.getServer().getPlayerList().getPlayer(id)==null);
            String message="";
            if(p.confirm)message=KingdomMineTunnelService.createPlanned(actor,p.enterprise,p.floor,p.heading,p.selected,p.width,p.height,p.length).message();
            var settings=KingdomMineSettings.get(actor.getServer());var shaft=settings.shaft(p.enterprise);
            List<MinePlanSnapshotPacket.Route> routes=new ArrayList<>();Set<BlockPos> supports=new LinkedHashSet<>();
            for(var tunnel:settings.tunnels(p.enterprise)){
                routes.add(new MinePlanSnapshotPacket.Route(tunnel,settings.tunnelDistance(p.enterprise,tunnel.id())));
                var across=tunnel.heading().direction().getClockWise();
                for(int d=0;d<=tunnel.length();d++)for(int w=-tunnel.width()/2;w<=(tunnel.width()-1)/2;w++)for(int y=2;y<tunnel.height();y++){
                    var pos=tunnel.origin().relative(tunnel.heading().direction(),d).relative(across,w).above(y);
                    if(supports.size()<1024&&actor.serverLevel().hasChunkAt(pos)
                        &&KingdomMineSupportSafety.isTfcHorizontalSupport(actor.serverLevel().getBlockState(pos)))supports.add(pos);
                }
            }
            var result=KingdomGeologistSurveys.get(actor.getServer()).result(p.enterprise);
            String geology=result==null?"Геолог ещё не проводил разведку.":result.ores().isEmpty()?"В пробе руда не обнаружена.":"Проба: видов руды — "+result.ores().size()+"; границы неизвестны.";
            if(geology.length()>500)geology=geology.substring(0,500);
            var snapshot=new MinePlanSnapshotPacket(p.enterprise,menu.containerId,shaft,settings.levels(p.enterprise),settings.shaftLayer(p.enterprise),List.copyOf(routes),List.copyOf(supports),result==null||result.request()==null?null:result.request().rock(),geology,message);
            KingdomNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(()->actor),snapshot);
        });ctx.setPacketHandled(true);
    }
}
