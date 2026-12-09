package ru.projectkingdom.npc;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=KingdomNpcMod.MOD_ID,bus=Mod.EventBusSubscriber.Bus.FORGE)
public final class KingdomResidentHomeBinding {
    private record Pending(UUID resident,long expires){}
    private static final Map<UUID,Pending> pending=new HashMap<>();
    private KingdomResidentHomeBinding(){}
    public static void arm(ServerPlayer player,UUID residentId){
        var worker=worker(player,residentId);
        var npc=player.serverLevel().getEntity(residentId);
        if(!(npc instanceof Villager resident)||!KingdomResidentHomeStorage.authorized(player,worker,resident))return;
        pending.put(player.getUUID(),new Pending(residentId,player.serverLevel().getGameTime()+1200));
        say(player,"Нажмите ПКМ по кровати для дома или по одиночному сундуку для личных вещей (60 секунд).");
    }
    private static KingdomNpcData.Worker worker(ServerPlayer p,UUID id){
        return KingdomNpcData.get(p.getServer()).all().stream().filter(w->w.entityId.equals(id)).findFirst().orElse(null);
    }
    private static void say(ServerPlayer player,String message){player.sendSystemMessage(Component.literal("[Королевство] "+message));}
    @SubscribeEvent public static void click(PlayerInteractEvent.RightClickBlock event){
        if(event.getHand()!=InteractionHand.MAIN_HAND||!(event.getEntity() instanceof ServerPlayer player))return;
        var intent=pending.get(player.getUUID());if(intent==null)return;
        if(intent.expires()<player.serverLevel().getGameTime()){pending.remove(player.getUUID());return;}
        var state=player.serverLevel().getBlockState(event.getPos());
        var block=state.getBlock();
        if(!(block instanceof BedBlock)&&!(block instanceof ChestBlock))return;
        pending.remove(player.getUUID());event.setCanceled(true);
        var worker=worker(player,intent.resident());var entity=player.serverLevel().getEntity(intent.resident());
        if(!(entity instanceof Villager resident)||!KingdomResidentHomeStorage.authorized(player,worker,resident)
                ||player.distanceToSqr(event.getPos().getX()+.5,event.getPos().getY()+.5,event.getPos().getZ()+.5)>64){
            say(player,"Нет прав или житель слишком далеко.");return;}
        if(block instanceof BedBlock){
            if(!player.hasPermissions(2)&&!KingdomTerritories.get(player.getServer()).canUse(
                    player.serverLevel(),event.getPos(),player.getUUID())){
                say(player,"Кровать находится на чужой территории.");return;
            }
            var old=KingdomResidentHomeStorage.get(player.getServer()).binding(worker.entityId);
            if(old!=null){say(player,"Дом с личным сундуком: сначала освободите сундук и перепривяжите его после переезда.");}
            var head=headOf(player.serverLevel(),event.getPos(),state);
            if(head==null){say(player,"Это не изголовье кровати.");return;}
            var result=KingdomResidentHome.assign(player,worker,head);
            if(result.assigned())KingdomNpcData.get(player.getServer()).setDirty();
            say(player,result.message());
        }else say(player,KingdomResidentHomeStorage.get(player.getServer()).assignChest(player,worker,resident,event.getPos()));
    }
    /** The head of a bed: the clicked block may be its foot. */
    private static BlockPos headOf(ServerLevel level,BlockPos pos,BlockState state){
        if(!state.hasProperty(BedBlock.PART))return pos.immutable();
        if(state.getValue(BedBlock.PART)==BedPart.HEAD)return pos.immutable();
        if(!state.hasProperty(BedBlock.FACING))return null;
        return pos.relative(state.getValue(BedBlock.FACING)).immutable();
    }
}
