package ru.projectkingdom.npc;

import java.util.UUID;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.Level;

/** Local, physical TFC prospecting. Native scan only, never ore coordinates or remote chunks. */
public final class KingdomGeologistWork {
    private KingdomGeologistWork() {}
    private static final TagKey<Block> PROSPECTABLE=TagKey.create(Registries.BLOCK,new ResourceLocation("tfc","prospectable"));
    public static boolean propick(ItemStack stack) {
        return stack!=null&&!stack.isEmpty()&&BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().startsWith("tfc:metal/propick/");
    }
    public static boolean tick(ServerLevel level,Villager npc,KingdomNpcData.Worker worker) {
        if(!"geologist".equals(worker.job)||worker.employer==null||worker.contractPaused
            ||!worker.dimension.equals(level.dimension().location().toString())
            ||!KingdomNpcWorkday.employed(level.getServer(),worker)
            ||!"work".equals(worker.order)&&!"wander".equals(worker.order))return false;
        UUID mine;
        try{mine=UUID.fromString(worker.workplaceId);}catch(RuntimeException invalid){return false;}
        var enterprises=KingdomEnterpriseData.get(level.getServer());
        var firm=enterprises.find(mine);var core=enterprises.core(mine);
        if(firm==null||core==null||!core.active()||!worker.employer.equals(firm.owner())
            ||enterprises.kind(mine)!=ru.projectkingdom.enterprise.EnterpriseKind.MINE
            ||!core.dimension().equals(worker.dimension))return false;
        var data=KingdomGeologistSurveys.get(level.getServer());
        var request=data.request(mine);
        if(request==null)return status(level,worker,"Выбери доступную породу для георазведки");
        if(!request.dimension().equals(worker.dimension))return false;
        if(!data.due(mine,level.getGameTime()))return false;
        BlockPos rock=request.rock(), approach=request.approach();
        if(!level.hasChunkAt(rock)||!level.hasChunkAt(approach)||!level.hasChunkAt(approach.below())
            ||!level.getBlockState(approach).isAir()||!level.getBlockState(approach.above()).isAir()
            ||!level.getBlockState(approach.below()).isFaceSturdy(level,approach.below(),Direction.UP)
            ||!worker.employer.equals(KingdomTerritories.get(level.getServer()).owner(level,rock)))return false;
        if(!propick(worker.fieldTool)) {
            int selected=-1;
            for(int i=0;i<worker.fieldInventory.size();i++)if(propick(worker.fieldInventory.get(i))){selected=i;break;}
            ItemStack tool;
            if(selected<0){
                if(!worker.hasSource)return status(level,worker,"Нужна геологическая кирка TFC на складе сырья");
                BlockPos depot=new BlockPos(worker.sourceX,worker.sourceY,worker.sourceZ);
                if(!level.hasChunkAt(depot)||!KingdomTerritories.get(level.getServer()).usable(level,depot,worker.employer,"raw"))return false;
                var storage=KingdomContainerAccess.resolve(level,depot);if(storage==null)return false;
                int slot=-1;
                for(int i=0;i<storage.getContainerSize();i++)if(propick(storage.getItem(i))&&storage.canTakeItem(storage,i,storage.getItem(i))){slot=i;break;}
                if(slot<0)return status(level,worker,"Нужна геологическая кирка TFC на складе сырья");
                if(npc.distanceToSqr(depot.getX()+.5,depot.getY(),depot.getZ()+.5)>KingdomActionEngine.REACH_SQR){
                    KingdomActionEngine.navigate(level,npc,depot,.75);return false;
                }
                var personal=KingdomMcaAdapter.isResident(npc)?KingdomResidentInventory.personal(npc):null;
                if(personal!=null&&!KingdomResidentInventory.hasRoom(personal,storage.getItem(slot)))return false;
                tool=storage.removeItem(slot,1);storage.setChanged();
                if(!propick(tool)){if(!tool.isEmpty())NpcFieldWork.put(worker,tool);return false;}
            }else tool=worker.fieldInventory.remove(selected);
            if(!worker.fieldTool.isEmpty())worker.fieldInventory.add(worker.fieldTool);
            worker.fieldTool=tool;
            KingdomNpcData.get(level.getServer()).setDirty();
        }
        if(npc.distanceToSqr(approach.getX()+.5,approach.getY(),approach.getZ()+.5)>KingdomActionEngine.REACH_SQR){
            KingdomActionEngine.navigate(level,npc,approach,.75);return false;
        }
        if(npc.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(rock))>20.25
            ||level.getBlockState(rock).isAir()
            ||!level.clip(new net.minecraft.world.level.ClipContext(npc.getEyePosition(),
                net.minecraft.world.phys.Vec3.atCenterOf(rock),net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE,npc)).getBlockPos().equals(rock))return false;
        // TFC 3.2.26 PropickItem.useOn uses radius 12. Check the entire chunk
        // footprint first: its native scan does not protect against chunk loads.
        for(int x=(rock.getX()-12)>>4;x<=(rock.getX()+12)>>4;x++)
            for(int z=(rock.getZ()-12)>>4;z<=(rock.getZ()+12)>>4;z++)
                if(!level.hasChunk(x,z))return status(level,worker,"Георазведка: загрузи соседние участки");
        try {
            Class<?> type=Class.forName("net.dries007.tfc.common.items.PropickItem");
            Object raw=type.getMethod("scanAreaFor",Level.class,BlockPos.class,int.class,TagKey.class)
                .invoke(null,level,rock,12,PROSPECTABLE);
            if(!(raw instanceof Map<?,?> result))return false;
            // Store qualitative abundance, not native exact counts or locations.
            var found=new java.util.TreeMap<String,String>();
            for(var entry:result.entrySet())if(entry.getKey() instanceof Block block&&entry.getValue() instanceof Number count)
                found.put(BuiltInRegistries.BLOCK.getKey(block).toString(),abundance(count.intValue()));
            data.record(mine,level.getGameTime(),found);
            worker.fieldTool.hurtAndBreak(1,npc,e->e.broadcastBreakEvent(InteractionHand.MAIN_HAND));
            npc.swing(InteractionHand.MAIN_HAND);
            KingdomResidentDevelopment.get(level.getServer()).award(worker.entityId,"geology",1);
            status(level,worker,found.isEmpty()?"Георазведка: руда поблизости не обнаружена":"Георазведка: исследована местная порода");
            KingdomNpcData.get(level.getServer()).setDirty();return true;
        }catch(ReflectiveOperationException|LinkageError unavailable){return status(level,worker,"API георазведки TFC недоступен");}
    }
    static String abundance(int count){return count<10?"TRACES":count<20?"SMALL":count<40?"MEDIUM":count<80?"LARGE":"VERY_LARGE";}
    private static boolean status(ServerLevel level,KingdomNpcData.Worker worker,String message){
        if(!message.equals(worker.mineStatus)){worker.mineStatus=message;KingdomNpcData.get(level.getServer()).setDirty();}return false;
    }
}
