package ru.projectkingdom.npc;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Resource-backed lighting of a cleared mine gallery.
 * A real torch is taken from the enterprise's authorised raw warehouse;
 * it is never conjured into existence. No chunk is force-loaded.
 */
public final class KingdomMineMaintenance {
    private KingdomMineMaintenance() {}

    public enum Result { READY, WALKING_TO_SUPPLIES, NO_SUPPLIES, WALKING_TO_SITE, PLACED, BLOCKED }

    public static boolean lightPoint(BlockPos core, BlockPos target) {
        if(core==null||target==null||core.getY()!=target.getY())return false;
        // Main gallery and side-gallery centres only, every six blocks.
        int north=core.getZ()-target.getZ();
        int westEast=Math.abs(core.getX()-target.getX());
        return north>=6 && north<=KingdomMineGalleryPlan.MAIN_LENGTH
                && north%6==0 && westEast==0;
    }

    /**
     * Whether the miner may stand on the cell.
     *
     * <p>The columns of the support of TFC are a part of the mine: the miner
     * walks over them and digs around them.
     */
    public static boolean torch(BlockState state){
        String id=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        return state.is(Blocks.TORCH)||state.is(Blocks.WALL_TORCH)
            ||"tfc:torch".equals(id)||"tfc:wall_torch".equals(id);
    }
    private static boolean torchItem(ItemStack stack){
        return !stack.isEmpty()&&(stack.is(Items.TORCH)||"tfc:torch".equals(
            net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString()));
    }
    public static boolean passable(BlockState state) {
        if (state.isAir() || torch(state) || state.is(Blocks.LADDER)) return true;
        String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(state.getBlock()).toString();
        return id.startsWith("tfc:wood/vertical_support/");
    }

    public static Result light(ServerLevel level,Villager npc,KingdomNpcData.Worker worker,
                               BlockPos core,BlockPos at) {
        if(!lightPoint(core,at))return Result.READY;
        return lightAtCheckpoint(level,npc,worker,at);
    }

    /** A pre-planned mine-shaft landing, irrespective of gallery orientation. */
    public static Result lightAtCheckpoint(ServerLevel level,Villager npc,
            KingdomNpcData.Worker worker,BlockPos at) {
        return placeTorch(level,npc,worker,at,net.minecraft.core.Direction.DOWN);
    }

    public static boolean galleryLightPoint(int distance){
        return distance>0 && distance%KingdomMineSupportPlan.FRAME_PITCH==3;
    }
    public static Result lightGallery(ServerLevel level,Villager npc,KingdomNpcData.Worker worker,
            KingdomMineSettings.Tunnel route,int distance){
        if(!galleryLightPoint(distance))return Result.READY;
        var heading=route.heading().direction();
        var across=heading.getClockWise();
        BlockPos center=route.origin().relative(heading,distance);
        for(var side:new net.minecraft.core.Direction[]{across,across.getOpposite()}){
            BlockPos at=center.relative(side,route.width()/2).above();
            Result result=placeTorch(level,npc,worker,at,side);
            if(result!=Result.BLOCKED)return result;
        }
        return Result.BLOCKED;
    }
    private static boolean torchCanSurvive(ServerLevel level,BlockPos at,
            net.minecraft.core.Direction wall){
        BlockState proposed=wall==net.minecraft.core.Direction.DOWN?Blocks.TORCH.defaultBlockState()
            :Blocks.WALL_TORCH.defaultBlockState().setValue(
                net.minecraft.world.level.block.WallTorchBlock.FACING,wall.getOpposite());
        return proposed.canSurvive(level,at);
    }

    private static Result placeTorch(ServerLevel level,Villager npc,KingdomNpcData.Worker worker,
            BlockPos at,net.minecraft.core.Direction wall){
        if(!level.hasChunkAt(at)||!level.hasChunkAt(at.relative(wall)))return Result.BLOCKED;
        BlockState current=level.getBlockState(at);
        if(torch(current))return Result.READY;
        if(!current.isAir() || !level.getFluidState(at).isEmpty()
                || !torchCanSurvive(level,at,wall)
                || worker.employer==null
                || !worker.employer.equals(KingdomTerritories.get(level.getServer()).owner(level,at)))
            return Result.BLOCKED;

        // Carry one real torch from the warehouse to the gallery, even when
        // the warehouse and placement point are far apart.
        ItemStack carried=null;
        for(ItemStack item:worker.fieldInventory)
            if(torchItem(item)){carried=item;break;}
        if(carried==null){
            if(!worker.hasSource)return Result.NO_SUPPLIES;
            BlockPos depot=new BlockPos(worker.sourceX,worker.sourceY,worker.sourceZ);
            if(!level.hasChunkAt(depot)
                    ||!KingdomTerritories.get(level.getServer()).usable(level,depot,worker.employer,"raw"))
                return Result.NO_SUPPLIES;
            BlockEntity blockEntity=level.getBlockEntity(depot);
            if(!(blockEntity instanceof Container warehouse))return Result.NO_SUPPLIES;
            int slot=-1;
            for(int i=0;i<warehouse.getContainerSize();i++){
                ItemStack stack=warehouse.getItem(i);
                if(torchItem(stack) && warehouse.canTakeItem(warehouse,i,stack)){
                    slot=i;break;
                }
            }
            if(slot<0)return Result.NO_SUPPLIES;
            if(npc.distanceToSqr(depot.getX()+0.5,depot.getY(),depot.getZ()+0.5)>6.25){
                npc.getNavigation().moveTo(depot.getX()+0.5,depot.getY(),depot.getZ()+0.5,0.75);
                return Result.WALKING_TO_SUPPLIES;
            }
            ItemStack taken=warehouse.removeItem(slot,1);
            if(!torchItem(taken) || taken.getCount()!=1){
                if(!taken.isEmpty())NpcFieldWork.put(worker,taken);
                warehouse.setChanged();
                KingdomNpcData.get(level.getServer()).setDirty();
                return Result.BLOCKED;
            }
            NpcFieldWork.put(worker,taken);
            warehouse.setChanged();
            KingdomNpcData.get(level.getServer()).setDirty();
            return Result.WALKING_TO_SITE;
        }
        if(!KingdomActionEngine.inReach(npc,at)){
            BlockPos stand=wall==net.minecraft.core.Direction.DOWN?at:at.relative(wall.getOpposite()).below();
            // The nominal centre can be behind a native support post or a
            // beam. Try real clear stances in reach rather than endlessly
            // accepting an adjacent, incomplete vanilla path.
            var stances=new java.util.ArrayList<BlockPos>();
            for(int dy=-1;dy<=1;dy++)for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
                BlockPos candidate=stand.offset(x,dy,z);
                var eye=new net.minecraft.world.phys.Vec3(candidate.getX()+.5,
                    candidate.getY()+npc.getEyeHeight(),candidate.getZ()+.5);
                if(eye.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(at))<=20.25
                    &&KingdomMineSupportBuilder.clearStance(level,npc,candidate))stances.add(candidate);
            }
            stances.sort(java.util.Comparator.comparingDouble(candidate->npc.distanceToSqr(
                candidate.getX()+.5,candidate.getY(),candidate.getZ()+.5)));
            for(var candidate:stances)if(KingdomMineSupportBuilder.moveToStance(npc,candidate))
                return Result.WALKING_TO_SITE;
            return Result.BLOCKED;
        }
        // Revalidate at placement time; the selected site may have changed.
        if(!level.getBlockState(at).isAir()
                || !torchCanSurvive(level,at,wall))
            return Result.BLOCKED;
        if(!KingdomActionEngine.placeBlock(level,npc,worker,at,carried,wall).done()
                ||!torch(level.getBlockState(at)))return Result.BLOCKED;
        if(carried.isEmpty())worker.fieldInventory.remove(carried);
        KingdomNpcData.get(level.getServer()).setDirty();
        return Result.PLACED;
    }
}
