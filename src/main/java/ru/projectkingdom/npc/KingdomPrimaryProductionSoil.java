package ru.projectkingdom.npc;

import com.mojang.authlib.GameProfile;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ToolActions;
import net.minecraftforge.common.util.FakePlayerFactory;

/** Prepare only the owner's planned native TFC soil, using a physical hoe's own interaction. */
final class KingdomPrimaryProductionSoil {
    private KingdomPrimaryProductionSoil(){}

    static boolean tillable(String id){
        return id!=null && (id.startsWith("tfc:dirt/") || id.startsWith("tfc:grass/"));
    }
    /** TFC getHydration scans a 9x9 neighbourhood; never let that query load chunks. */
    static boolean climateAreaLoaded(ServerLevel level,BlockPos crop){
        for(int cx=(crop.getX()-4)>>4;cx<=(crop.getX()+4)>>4;cx++)
            for(int cz=(crop.getZ()-4)>>4;cz<=(crop.getZ()+4)>>4;cz++)
                if(!level.hasChunk(cx,cz))return false;
        return true;
    }
    private static boolean hoe(ItemStack stack){
        return !stack.isEmpty() && stack.canPerformAction(ToolActions.HOE_TILL);
    }
    private static boolean near(Villager npc,BlockPos pos){
        return npc.distanceToSqr(pos.getX()+.5,pos.getY()+.5,pos.getZ()+.5)<=6.25;
    }
    private static boolean allowed(ServerLevel level,BlockPos soil,UUID owner){
        if(!level.hasChunkAt(soil)||!level.hasChunkAt(soil.above())
                ||!level.getBlockState(soil.above()).isAir()
                ||!tillable(BuiltInRegistries.BLOCK.getKey(level.getBlockState(soil).getBlock()).toString())
                ||!KingdomTerritories.get(level.getServer()).canUse(level,soil,owner))return false;
        var civic=KingdomCivicsData.get(level.getServer());
        return civic.plot(level,soil)==null
            ||civic.allowed(owner,level.dimension().location().toString(),soil.getX(),soil.getZ(),
                KingdomCivicsData.Action.BUILD);
    }
    static boolean tick(ServerLevel level,Villager npc,KingdomNpcData.Worker w,
                        List<KingdomFarmFieldData.Field> fields){
        UUID owner=KingdomNpcFarmOwner.workOwner(level,w);
        if(owner==null)return false;
        BlockPos target=null;
        double closest=Double.MAX_VALUE;
        // Same maximum eight 16x16 configured plots as the crop executor, never terrain scans.
        for(var field:fields){
            if(!field.enabled()||!field.dimension().equals(w.dimension)
                    ||KingdomFarmAutonomy.leaveForRotation(level,w,field))continue;
            var key=net.minecraft.resources.ResourceLocation.tryParse(KingdomFarmFieldData.cropId(field.seedId()));
            if(key==null||!BuiltInRegistries.BLOCK.containsKey(key))continue;
            var crop=BuiltInRegistries.BLOCK.get(key);
            if(!KingdomTfcFieldRules.simpleCrop(key.toString(),crop.getClass().getName()))continue;
            for(int x=field.minX();x<=field.maxX();x++)for(int z=field.minZ();z<=field.maxZ();z++){
                BlockPos soil=new BlockPos(x,field.y(),z);
                if(!allowed(level,soil,owner))continue;
                double distance=soil.distSqr(npc.blockPosition());
                if(distance<closest){closest=distance;target=soil;}
            }
        }
        if(target==null)return false;
        if(!hoe(w.fieldTool)){
            if(!w.fieldTool.isEmpty())return false;
            BlockPos source=new BlockPos(w.sourceX,w.sourceY,w.sourceZ);
            if(!level.hasChunkAt(source)||!KingdomTerritories.get(level.getServer())
                    .usable(level,source,owner,"raw")
                    ||!(level.getBlockEntity(source) instanceof Container raw))return false;
            if(!near(npc,source)){
                npc.getNavigation().moveTo(source.getX()+.5,source.getY(),source.getZ()+.5,.75);
                return false;
            }
            for(int slot=0;slot<raw.getContainerSize();slot++){
                ItemStack stock=raw.getItem(slot);
                if(!hoe(stock)||!raw.canTakeItem(raw,slot,stock))continue;
                w.fieldTool=raw.removeItem(slot,1);
                if(w.fieldTool.isEmpty())return false;
                raw.setChanged();KingdomNpcData.get(level.getServer()).setDirty();return true;
            }
            return false;
        }
        if(!near(npc,target)){
            npc.getNavigation().moveTo(target.getX()+.5,target.getY()+1,target.getZ()+.5,.75);
            return false;
        }
        if(!allowed(level,target,owner))return false;
        var fake=FakePlayerFactory.get(level,new GameProfile(UUID.nameUUIDFromBytes(
            ("kingdom-soil:"+w.entityId).getBytes(StandardCharsets.UTF_8)),"[KingdomFarmer]"));
        fake.moveTo(npc.getX(),npc.getY(),npc.getZ(),npc.getYRot(),npc.getXRot());
        fake.setItemInHand(InteractionHand.MAIN_HAND,w.fieldTool);
        var before=level.getBlockState(target);
        try{
            // Forge HoeItem invokes TFC getToolModifiedState(HOE_TILL), native config,
            // interaction events, farmland block entity creation and actual durability.
            w.fieldTool.useOn(new UseOnContext(fake,InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(target),Direction.UP,target,false)));
        }finally{
            fake.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            if(w.fieldTool.isEmpty())w.fieldTool=ItemStack.EMPTY;
            KingdomNpcData.get(level.getServer()).setDirty();
        }
        var after=level.getBlockState(target);
        if(before.equals(after))return false;
        w.workUnits++;w.skillXp++;w.energy=Math.max(0,w.energy-1);
        KingdomNpcData.get(level.getServer()).setDirty();return true;
    }
}
