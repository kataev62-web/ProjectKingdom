package ru.projectkingdom.npc;

import java.util.*;
import com.mojang.datafixers.util.Pair;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;

/** Client presentation of the tool actually owned and used by the worker.
 * Never writes a second item into the server's hand, inventory, saves or drops.
 */
final class KingdomMinerVisuals {
    private KingdomMinerVisuals() {}
    private record Display(ItemStack tool,long lastWork,long lastSent) {}
    private static final Map<ServerLevel,Map<UUID,Display>> ACTIVE=new WeakHashMap<>();

    private static void send(ServerLevel level,Villager npc,ItemStack stack) {
        level.getChunkSource().broadcast(npc,new ClientboundSetEquipmentPacket(
            npc.getId(),List.of(Pair.of(EquipmentSlot.MAINHAND,stack.copy()))));
    }

    static void show(ServerLevel level,Villager npc,ItemStack actual) {
        if(actual.isEmpty())return;
        var entries=ACTIVE.computeIfAbsent(level,l->new HashMap<>());
        var old=entries.get(npc.getUUID());
        long now=level.getGameTime();
        boolean transmit=old==null||!ItemStack.isSameItemSameTags(old.tool(),actual)
            ||now-old.lastSent()>=4;
        if(transmit)send(level,npc,actual);
        entries.put(npc.getUUID(),new Display(actual.copy(),now,transmit?now:old.lastSent()));
    }

    static void expire(MinecraftServer server) {
        for(ServerLevel level:server.getAllLevels()) {
            var entries=ACTIVE.get(level);
            if(entries==null)continue;
            var iterator=entries.entrySet().iterator();
            while(iterator.hasNext()) {
                var entry=iterator.next();
                var entity=level.getEntity(entry.getKey());
                if(!(entity instanceof Villager npc)||!npc.isAlive()){
                    iterator.remove();continue;
                }
                if(level.getGameTime()-entry.getValue().lastWork()>6) {
                    send(level,npc,npc.getMainHandItem());
                    iterator.remove();
                }
            }
        }
    }
}
