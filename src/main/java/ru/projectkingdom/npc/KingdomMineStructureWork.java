package ru.projectkingdom.npc;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.state.BlockState;

/** One real, owner-authorized construction operation per work tick. */
public final class KingdomMineStructureWork {
    private KingdomMineStructureWork(){}
    public enum Result { READY, BUILT, WALKING, NEED_MATERIAL, NEED_TOOL, UNSAFE, UNSUPPORTED }

    /** The reason of the last refusal of a structure, for the operator. */
    private static String lastReason = "";

    /** The reason of the last refusal of a structure. */
    public static String lastReason() { return lastReason; }
    /**
     * The exact materials of the mine.
     *
     * <p>The materials are recognized by the tags of Minecraft and of
     * TerraFirmaCraft, never by a part of a name: the fence of TFC lives in
     * the namespace of the planks ({@code tfc:wood/planks/oak_fence}) and a
     * fence is not a deck.
     */
    private static boolean plank(ItemStack s){
        return !s.isEmpty()&&s.is(net.minecraft.tags.ItemTags.PLANKS);
    }
    /** A laid deck cell is infrastructure, not untouched mineable ore. */
    public static boolean isDeckBlock(BlockState state) {
        return state != null && !state.isAir() && state.is(net.minecraft.tags.BlockTags.PLANKS);
    }
    private static boolean available(ItemStack s,boolean ladder){
        return ladder?s.is(Items.LADDER):plank(s);
    }
    private static ItemStack carried(KingdomNpcData.Worker w,boolean ladder){
        for(ItemStack s:w.fieldInventory)
            if(available(s,ladder))return s;
        return ItemStack.EMPTY;
    }
    private static Result acquire(ServerLevel level,Villager npc,KingdomNpcData.Worker w,
                                  boolean ladder){
        return acquire(level,npc,w,stack->available(stack,ladder));
    }
    private static Result acquire(ServerLevel level,Villager npc,KingdomNpcData.Worker w,
                                  java.util.function.Predicate<ItemStack> accepts){
        // The raw storage of the enterprise is the only source of the
        // materials: the bound chest is the place of the worker, even
        // when the enterprise was set up before the storage roles.
        var rawSlot=KingdomWorkerWarehouse.raw(level,w);
        if(!rawSlot.ok())return Result.NEED_MATERIAL;
        BlockPos depot=rawSlot.pos();
        Container c=rawSlot.container();
        if(c==null)return Result.NEED_MATERIAL;
        int slot=-1;
        for(int i=0;i<c.getContainerSize();i++)
            if(accepts.test(c.getItem(i))
                &&c.canTakeItem(c,i,c.getItem(i))){slot=i;break;}
        if(slot<0)return Result.NEED_MATERIAL;
        if(npc.distanceToSqr(depot.getX()+.5,depot.getY(),depot.getZ()+.5)>6.25){
            KingdomActionEngine.navigateMine(level,npc,w,depot,.75);
            return Result.WALKING;
        }
        ItemStack picked=c.removeItem(slot,Math.min(32,c.getItem(slot).getCount()));
        if(!picked.isEmpty())NpcFieldWork.put(w,picked);
        c.setChanged();KingdomNpcData.get(level.getServer()).setDirty();
        return picked.isEmpty()?Result.NEED_MATERIAL:Result.WALKING;
    }
    private static boolean authorized(ServerLevel level,BlockPos at,KingdomNpcData.Worker w){
        return w.employer!=null&&level.hasChunkAt(at)
            &&w.employer.equals(KingdomTerritories.get(level.getServer()).owner(level,at));
    }
    /**
     * The permanent walls of a descent cell: the rock outside the footprint.
     *
     * <p>The inner walls of the shaft become galleries and are dug away, so
     * only the outer ones may hold the ladder of the descent.
     */
    public static java.util.List<Direction> permanentWalls(
            KingdomMineSettings.Shaft area,BlockPos at) {
        if(at==null)return List.of();
        java.util.ArrayList<Direction> walls=new java.util.ArrayList<>();
        for(Direction wall:Direction.Plane.HORIZONTAL)
            if(area==null||!area.contains(at.relative(wall)))walls.add(wall);
        return List.copyOf(walls);
    }
    /**
     * The direction of the ladder that leans on the given wall.
     *
     * <p>The vanilla ladder survives on the side opposite to its FACING: the
     * support is the block behind it and the resident climbs it from the
     * front.
     */
    public static Direction ladderFacing(Direction wall){return wall.getOpposite();}
    /** The wall of the descent that really holds a ladder. */
    private static Direction wallOf(ServerLevel level,KingdomMineSettings.Shaft area,BlockPos at){
        for(Direction wall:permanentWalls(area,at)){
            BlockPos support=at.relative(wall);
            if(!level.hasChunkAt(support))continue;
            // The face of the wall must be sturdy: the rock of the terrain, not
            // a plant, not water and not another ladder.
            if(!level.getBlockState(support).isFaceSturdy(level,support,ladderFacing(wall)))
                continue;
            BlockState proposed=Blocks.LADDER.defaultBlockState()
                .setValue(LadderBlock.FACING,ladderFacing(wall));
            if(proposed.canSurvive(level,at))return wall;
        }
        return null;
    }
    /**
     * Builds the wall of the ladder out of the planks of the miner.
     *
     * <p>The wall stands outside of the footprint, so that the resident
     * climbs the ladder from inside of the shaft and the wall is never dug
     * away by the plan of the layer.
     */
    private static Result buildWall(ServerLevel level,Villager npc,KingdomNpcData.Worker w,
                                    KingdomMineSettings.Shaft area,BlockPos at){
        for(Direction wall:new Direction[]{Direction.SOUTH,Direction.WEST}){
            BlockPos support=at.relative(wall);
            if(area!=null&&area.contains(support))continue;
            if(!level.hasChunkAt(support))continue;
            if(isDeckBlock(level.getBlockState(support)))return Result.READY;
            Result result=plank(level,npc,w,support);
            if(result!=Result.READY)return result;
        }
        lastReason="нет места для стены лестницы";
        return Result.UNSAFE;
    }
    private static Result ladder(ServerLevel level,Villager npc,KingdomNpcData.Worker w,
                                 KingdomMineSettings.Shaft area,BlockPos at){
        if(!authorized(level,at,w)){lastReason="нет прав на место установки";return Result.UNSAFE;}
        if(!level.hasChunkAt(at.above())){lastReason="чанк не загружен";return Result.UNSAFE;}
        if(level.getBlockState(at).is(Blocks.LADDER))return Result.READY;
        if(!level.getBlockState(at).isAir()){lastReason="клетка спуска ещё не выкопана";return Result.UNSAFE;}
        Direction chosenWall=wallOf(level,area,at);
        if(chosenWall==null){
            // The terrain gives no permanent wall: the miner builds one out of
            // its own planks and leans the ladder on it.
            Result support=buildWall(level,npc,w,area,at);
            if(support!=Result.READY&&support!=Result.BUILT)return support;
            chosenWall=wallOf(level,area,at);
            if(chosenWall==null){lastReason="стена лестницы строится";return Result.BUILT;}
        }
        ItemStack stock=carried(w,true);
        if(stock.isEmpty())return acquire(level,npc,w,true);
        if(npc.distanceToSqr(at.getX()+.5,at.getY(),at.getZ()+.5)>6.25){
            npc.getNavigation().moveTo(at.getX()+.5,at.getY(),at.getZ()+.5,.75);
            return Result.WALKING;
        }
        var placed=KingdomActionEngine.placeBlock(level,npc,w,at,stock,chosenWall);
        if(!placed.done()){lastReason="лестница не установлена: "+placed.message();return Result.UNSAFE;}
        if(stock.isEmpty())w.fieldInventory.remove(stock);
        KingdomNpcData.get(level.getServer()).setDirty();
        return Result.BUILT;
    }
    /** Prefer the real floor below, then a sturdy side of the excavation. */
    static Direction deckSupportDirection(java.util.function.Predicate<Direction> sturdy) {
        if(sturdy.test(Direction.DOWN))return Direction.DOWN;
        for(Direction side:Direction.Plane.HORIZONTAL)
            if(sturdy.test(side))return side;
        return null;
    }

    /** Stand beside the placement, never inside its block or on the future deck. */
    static List<BlockPos> deckStances(BlockPos at) {
        java.util.ArrayList<BlockPos> result=new java.util.ArrayList<>();
        for(Direction side:Direction.Plane.HORIZONTAL) {
            result.add(at.relative(side));
            result.add(at.relative(side).above());
            result.add(at.relative(side).below());
            result.add(at.relative(side).below(2));
        }
        return List.copyOf(result);
    }

    private static boolean deckStance(ServerLevel level,BlockPos p) {
        if(!level.hasChunkAt(p)||!level.hasChunkAt(p.above())||!level.hasChunkAt(p.below()))return false;
        return level.getFluidState(p).isEmpty()&&level.getFluidState(p.above()).isEmpty()
            &&level.getBlockState(p).getCollisionShape(level,p).isEmpty()
            &&level.getBlockState(p.above()).getCollisionShape(level,p.above()).isEmpty()
            &&level.getBlockState(p.below()).isFaceSturdy(level,p.below(),Direction.UP);
    }

    private static Result approachDeck(ServerLevel level,Villager npc,BlockPos at) {
        boolean obstructs=npc.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(at));
        if(!obstructs&&KingdomActionEngine.inReach(npc,at))return Result.READY;
        for(BlockPos stand:deckStances(at)) {
            if(!deckStance(level,stand))continue;
            var path=npc.getNavigation().createPath(stand,0);
            if(!KingdomActionEngine.reaches(path,stand))continue;
            if(npc.getNavigation().moveTo(path,.75)) {
                lastReason="идёт на свободную клетку рядом с настилом";
                return Result.WALKING;
            }
            // The path was consumed already: the resident stands at the stance.
            if(KingdomActionEngine.arrived(npc,stand)) {
                lastReason="на свободной клетке рядом с настилом";
                return Result.READY;
            }
        }
        lastReason="нет доступной свободной клетки рядом с настилом "+at.toShortString();
        return Result.UNSAFE;
    }

    private static Result plank(ServerLevel level,Villager npc,KingdomNpcData.Worker w,
                                BlockPos at) {
        lastReason="";
        if(!authorized(level,at,w)){lastReason="нет прав на клетку настила "+at.toShortString();return Result.UNSAFE;}
        if(!level.hasChunkAt(at.below())){lastReason="чанк под настилом не загружен";return Result.UNSAFE;}
        if(!authorized(level,at.above(),w)){lastReason="нет прав над клеткой настила "+at.above().toShortString();return Result.UNSAFE;}
        BlockState state=level.getBlockState(at);
        if(isDeckBlock(state)) return Result.READY;
        // A cell that hangs over a slope has no sturdy face: the edge of the
        // entrance is built where the ground holds it, and the hole in the rim
        // never stops the excavation.
        Direction support=deckSupportDirection(side->{
            BlockPos neighbor=at.relative(side);
            return level.hasChunkAt(neighbor)
                &&level.getBlockState(neighbor).isFaceSturdy(level,neighbor,side.getOpposite());
        });
        if(state.isAir()&&support==null){
            lastReason="нет твёрдой грани для установки настила "+at.toShortString();
            return Result.UNSUPPORTED;
        }
        ItemStack supply=carried(w,false);
        if(supply.isEmpty())return acquire(level,npc,w,false);
        if(!level.getFluidState(at).isEmpty()){
            lastReason="жидкость в клетке настила "+at.toShortString();return Result.UNSAFE;
        }
        Result access=approachDeck(level,npc,at);
        if(access!=Result.READY)return access;
        if(!state.isAir()) {
            if(!KingdomMineTools.equip(level,npc,w,KingdomMineTools.required(state))) {
                lastReason=KingdomMineTools.lastReason();return Result.NEED_TOOL;
            }
            if(!KingdomMineWork.safeToBreak(level,at,w)
                ||KingdomMineSupportSafety.inspect(level,at)
                    !=KingdomMineSupportSafety.Result.SAFE) {
                lastReason="нельзя безопасно расчистить клетку настила "+at.toShortString();
                return Result.UNSAFE;
            }
            var mined=KingdomActionEngine.breakBlock(level,npc,w,at,
                KingdomActionEngine.toolOf(npc,w,KingdomMineTools.required(state)));
            if(!mined.done()){
                lastReason=mined.message();
                return mined.status()==KingdomActionEngine.Status.MOVING
                    ?Result.WALKING:Result.UNSAFE;
            }
            return Result.BUILT;
        }
        BlockState result=((BlockItem)supply.getItem()).getBlock().defaultBlockState();
        if(!result.canSurvive(level,at)){
            lastReason="доска не может быть установлена в "+at.toShortString();return Result.UNSAFE;
        }
        if(support==null){
            lastReason="нет твёрдой грани для установки настила "+at.toShortString();
            return Result.UNSUPPORTED;
        }
        var placed=KingdomActionEngine.placeBlock(level,npc,w,at,supply,support);
        if(!placed.done()){
            lastReason=placed.message()+" ("+at.toShortString()+", "+support+")";
            return placed.status()==KingdomActionEngine.Status.MOVING?Result.WALKING:Result.UNSAFE;
        }
        if(!isDeckBlock(level.getBlockState(at))){
            lastReason="после установки нет блока настила "+at.toShortString();return Result.UNSAFE;
        }
        if(supply.isEmpty())w.fieldInventory.remove(supply);
        KingdomNpcData.get(level.getServer()).setDirty();
        return Result.BUILT;
    }
    public static boolean isFence(BlockState state){
        return state!=null&&state.is(net.minecraft.tags.BlockTags.WOODEN_FENCES);
    }
    private static boolean fenceItem(ItemStack stack){
        return !stack.isEmpty()&&stack.is(net.minecraft.tags.ItemTags.WOODEN_FENCES);
    }
    public static Result fenceAt(ServerLevel level,Villager npc,KingdomNpcData.Worker w,BlockPos at){
        lastReason="";
        if(!authorized(level,at,w)||!level.hasChunkAt(at.below())){
            lastReason="нет прав или загруженного участка для ограждения";return Result.UNSAFE;
        }
        if(isFence(level.getBlockState(at)))return Result.READY;
        if(!level.getBlockState(at).isAir()||!level.getFluidState(at).isEmpty()
            ||!isDeckBlock(level.getBlockState(at.below()))){
            lastReason="нет свободного деревянного основания ограждения "+at.toShortString();
            return Result.UNSAFE;
        }
        ItemStack stock=ItemStack.EMPTY;
        for(ItemStack stack:w.fieldInventory)if(fenceItem(stack)){stock=stack;break;}
        if(stock.isEmpty())return acquire(level,npc,w,KingdomMineStructureWork::fenceItem);
        Result access=approachDeck(level,npc,at);
        if(access!=Result.READY)return access;
        var placed=KingdomActionEngine.placeBlock(level,npc,w,at,stock,Direction.DOWN);
        if(!placed.done()||!isFence(level.getBlockState(at))){
            lastReason=placed.message()+" ("+at.toShortString()+")";
            return placed.status()==KingdomActionEngine.Status.MOVING?Result.WALKING:Result.UNSAFE;
        }
        if(stock.isEmpty())w.fieldInventory.remove(stock);
        KingdomNpcData.get(level.getServer()).setDirty();
        return Result.BUILT;
    }

    public static Result ladderAt(ServerLevel level,Villager npc,
            KingdomNpcData.Worker worker,KingdomMineSettings.Shaft area,
            BlockPos landing) {
        return ladder(level,npc,worker,area,landing);
    }

    public static Result floorAt(ServerLevel level,Villager npc,
            KingdomNpcData.Worker worker,KingdomMineSettings.Shaft area,
            int depth,BlockPos core,int levels,
            KingdomMineSettings.Heading heading) {
        if(!KingdomMineStructurePlan.isLevel(depth))return Result.READY;
        for(BlockPos pos:KingdomMineStructurePlan.flooring(
                area,depth,core,levels,heading)) {
            Result result=plank(level,npc,worker,pos);
            if(result!=Result.READY)return result;
        }
        return Result.READY;
    }

    /** Places one real plank of the deck of the descent. */
    public static Result plankAt(ServerLevel level,Villager npc,
            KingdomNpcData.Worker worker,KingdomMineSettings.Shaft area,
            BlockPos at) {
        return plank(level,npc,worker,at);
    }

    public static Result tick(ServerLevel level,Villager npc,KingdomNpcData.Worker w,
            KingdomMineSettings.Shaft area,int depth,BlockPos landing){
        if(KingdomMineStructurePlan.requiresLadder(depth)) {
            Result installed=ladder(level,npc,w,area,landing);
            if(installed!=Result.READY)return installed;
        }
        if(KingdomMineStructurePlan.isLevel(depth))
            for(BlockPos at:KingdomMineStructurePlan.flooring(area,depth)){
                Result result=plank(level,npc,w,at);
                if(result!=Result.READY)return result;
            }
        return Result.READY;
    }
}