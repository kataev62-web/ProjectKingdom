package ru.projectkingdom.npc;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import net.minecraftforge.network.PacketDistributor;
import ru.projectkingdom.network.KingdomNetwork;
import ru.projectkingdom.network.KingdomNpcNeedsPacket;

/** Bounded status snapshots for loaded, nearby Kingdom residents only. */
public final class KingdomNpcNeedsBroadcast {
    private KingdomNpcNeedsBroadcast(){}
    public static void tick(MinecraftServer server){
        var registry=KingdomNpcData.get(server);
        for(var w:registry.all()){
            for(ServerLevel level:server.getAllLevels()){
                if(!w.dimension.equals(level.dimension().location().toString()))continue;
                var entity=level.getEntity(w.entityId);
                if(!(entity instanceof Villager npc)||!npc.isAlive())continue;
                var status=KingdomNpcWorkDiagnostics.forWorker(level,npc,w);
                String message=status.message();
                // The sign of the requirement: what the resident waits for.
                String sign=KingdomNpcRequests.sign(KingdomNpcRequests.of(level,npc,w));
                // The state of the work cycle: the automaton of Kingdom tells
                // what the resident is doing now and why the work stops.
                var cycle=KingdomWorkCycle.step(level,npc,w);
                if(cycle!=null&&cycle.reason()!=null&&!cycle.reason().isBlank()
                        &&!message.toLowerCase(java.util.Locale.ROOT)
                            .contains(cycle.reason().toLowerCase(java.util.Locale.ROOT)))
                    message=message+" | цикл: "+cycle.reason();
                if(message.length()>112)message=message.substring(0,112);
                var packet=new KingdomNpcNeedsPacket(npc.getUUID(),
                        message,status.warning(),sign);
                for(var player:level.players()){
                    if(player.distanceToSqr(npc)>20*20)continue;
                    KingdomNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(()->player),packet);
                }
            }
        }
    }
}
