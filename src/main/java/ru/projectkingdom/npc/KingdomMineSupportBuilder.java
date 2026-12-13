package ru.projectkingdom.npc;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

/**
 * First native TFC support placement adapter. It never writes fake support
 * blockstates. TFC's real StandingAndWallBlockItem controls column creation
 * and the horizontal link. Every placement must be checked in the world.
 *
 * The two side alcoves must already be safely excavated. Excavating unstable
 * TFC rock to make those alcoves is NOT yet automated.
 */
public final class KingdomMineSupportBuilder {
    private KingdomMineSupportBuilder() {}

    public enum Result {
        COMPLETE, PLACED, SUPPLIED, WALKING, NO_STOCK, INACCESSIBLE,
        NEED_CLEAR_POCKETS, FAILED_NATIVE_PLACEMENT,
        NO_ASSIGNED, NO_ACCESS, NO_PATH, UNSUPPORTED
    }

    private static String id(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }

    private static boolean vertical(BlockState state) {
        return id(state).startsWith("tfc:wood/vertical_support/");
    }

    private static boolean horizontal(BlockState state) {
        return KingdomMineSupportSafety.isTfcHorizontalSupport(state);
    }

    /** A stray crossbeam without both standing supports is never complete. */
    static boolean frameComplete(ServerLevel level,KingdomMineSupportPlan.Frame frame) {
        if(!horizontal(level.getBlockState(frame.crossbeam())))return false;
        for(BlockPos post:new BlockPos[]{frame.leftPost(),frame.rightPost()})
            for(int y=0;y<3;y++)
                if(!vertical(level.getBlockState(post.above(y))))return false;
        // Presence of the visual beam is insufficient; the authoritative TFC
        // support registry must recognize the protection. The frame protects
        // the rock of the walkway when the miner digs straight down and the
        // roof above the walkway when the corridor goes forward.
        return KingdomMineSupportSafety.hasHorizontalSupport(
            level,frame.protectedCell());
    }

    private static String type(ItemStack stack) {
        if(stack==null||stack.isEmpty())return "";
        String id=BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        return KingdomMineSupportPlan.supports(id)
            ?id.substring("tfc:wood/support/".length()):"";
    }

    private static boolean accessible(ServerLevel level,KingdomMineSupportPlan.Frame frame,
                                      KingdomNpcData.Worker worker) {
        if(frame==null||!KingdomMineSupportPlan.valid(frame)||worker.employer==null)
            return false;
        var land=KingdomTerritories.get(level.getServer());
        for(BlockPos column : new BlockPos[]{frame.leftPost(),frame.rightPost()}) {
            for(int dy=-1;dy<=2;dy++) {
                BlockPos position=column.above(dy);
                if(!level.hasChunkAt(position) || !land.canUse(level,position,worker.employer))
                    return false;
            }
        }
        return level.hasChunkAt(frame.crossbeam())
            && land.canUse(level,frame.crossbeam(),worker.employer);
    }

    private static boolean clearForPost(ServerLevel level,BlockPos base) {
        if(!level.getBlockState(base.below()).isFaceSturdy(
                level,base.below(),Direction.UP))
            return false;
        for(int y=0;y<=2;y++){
            BlockState s=level.getBlockState(base.above(y));
            if(!s.isAir()&&!vertical(s))return false;
            if(!level.getFluidState(base.above(y)).isEmpty())return false;
        }
        return true;
    }

    private static ItemStack carried(KingdomNpcData.Worker worker,int minimum) {
        for(ItemStack stack:worker.fieldInventory)
            if(!type(stack).isEmpty() && stack.getCount()>=minimum)return stack;
        return ItemStack.EMPTY;
    }

    /** Exact remaining amount for the next native placement, not a full new frame. */
    static int missingForPlacement(int minimum,int carried){
        return Math.max(0,minimum-carried);
    }

    private static boolean same(ItemStack a,ItemStack b){
        return !a.isEmpty()&&!b.isEmpty()&&ItemStack.isSameItemSameTags(a,b);
    }

    private static int carriedCount(KingdomNpcData.Worker worker,ItemStack sample){
        int count=0;
        for(ItemStack item:worker.fieldInventory)
            if(same(item,sample))count+=item.getCount();
        return count;
    }

    private static Result supply(ServerLevel level,Villager npc,KingdomNpcData.Worker worker,int minimum) {
        var slot=KingdomWorkerWarehouse.raw(level,worker);
        if(!slot.ok())return switch(slot.problem()){
            case NOT_ASSIGNED->Result.NO_ASSIGNED;
            case NO_ACCESS->Result.NO_ACCESS;
            case UNSUPPORTED->Result.UNSUPPORTED;
            default->Result.NO_STOCK;
        };
        BlockPos pos=slot.pos();
        Container source=slot.container();

        // Group identical native support items across slots. Preserve NBT
        // and never require eight pieces when the next action needs two/three.
        ItemStack sample=ItemStack.EMPTY;
        int missing=Integer.MAX_VALUE;
        for(int i=0;i<source.getContainerSize();i++){
            ItemStack candidate=source.getItem(i);
            if(type(candidate).isEmpty()||!source.canTakeItem(source,i,candidate))continue;
            int need=missingForPlacement(minimum,carriedCount(worker,candidate));
            int stock=0;
            for(int j=0;j<source.getContainerSize();j++){
                ItemStack stack=source.getItem(j);
                if(same(stack,candidate)&&source.canTakeItem(source,j,stack))stock+=stack.getCount();
            }
            if(stock>=need&&need<missing){sample=candidate.copy();missing=need;}
        }
        if(sample.isEmpty())return Result.NO_STOCK;
        if(!KingdomWorkerWarehouse.inReach(npc,pos)){
            // The miner climbs his own shaft: the ground pathfinder cannot
            // plan a vertical ladder, so the route of the mine decides.
            var outcome=KingdomActionEngine.navigateMine(level,npc,worker,pos,.75);
            if(outcome.status()==KingdomActionEngine.Status.MOVING)return Result.WALKING;
            if(!KingdomWorkerWarehouse.inReach(npc,pos))return Result.NO_PATH;
        }
        ItemStack request=sample.copy();request.setCount(missing);
        if(missing>0&&!NpcFieldWork.canFit(worker,java.util.List.of(request)))return Result.NEED_CLEAR_POCKETS;
        int taken=KingdomContainerAccess.extract(source,sample,missing);
        if(taken>0){
            missing-=taken;
            NpcFieldWork.put(worker,sample.copyWithCount(taken));
        }
        // Consolidate identical pieces in the transient physical bag view;
        // the normal inventory flush persists it. No change to total stock.
        ItemStack combined=ItemStack.EMPTY;
        var iterator=worker.fieldInventory.iterator();
        while(iterator.hasNext()){
            ItemStack stack=iterator.next();
            if(!same(stack,sample))continue;
            if(combined.isEmpty()){combined=stack;continue;}
            int move=Math.min(combined.getMaxStackSize()-combined.getCount(),stack.getCount());
            combined.grow(move);stack.shrink(move);
            if(stack.isEmpty())iterator.remove();
        }
        source.setChanged();
        KingdomNpcData.get(level.getServer()).setDirty();
        if(carried(worker,minimum).isEmpty())return Result.NO_STOCK;
        return Result.SUPPLIED;
    }

    private static Result nativePlace(ServerLevel level,Villager npc,KingdomNpcData.Worker worker,
                                      BlockPos expected,Direction face,
                                      boolean bridge,KingdomMineSupportPlan.Frame frame) {
        ItemStack support=carried(worker,bridge?2:3);
        if(support.isEmpty())return Result.NO_STOCK;
        var obstruction=new net.minecraft.world.phys.AABB(expected).expandTowards(0,bridge?0:2,0);
        if(!KingdomActionEngine.inReach(npc,expected)
                ||npc.getBoundingBox().intersects(obstruction)) {
            return approachPlacement(level,npc,frame,expected,obstruction);
        }
        int before=support.getCount();
        var outcome=KingdomActionEngine.placeBlock(level,npc,worker,expected,support,
            face.getOpposite());
        if(!outcome.done())return outcome.status()==KingdomActionEngine.Status.MOVING
            ?Result.WALKING:Result.FAILED_NATIVE_PLACEMENT;
        boolean placed=bridge?horizontal(level.getBlockState(expected))
            :vertical(level.getBlockState(expected))
                &&vertical(level.getBlockState(expected.above()))
                &&vertical(level.getBlockState(expected.above(2)));
        int consumed=before-support.getCount();
        if(support.isEmpty())worker.fieldInventory.remove(support);
        KingdomNpcData.get(level.getServer()).setDirty();
        // TFC can reject a placement; never invent missing beam or silently retry
        // with fictional materials.
        return placed && consumed>0 ? Result.PLACED : Result.FAILED_NATIVE_PLACEMENT;
    }

    /** Candidate feet positions: centreline first, then clear neighbouring cells. */
    static java.util.List<BlockPos> placementStances(KingdomMineSupportPlan.Frame frame) {
        var cells=new java.util.LinkedHashSet<BlockPos>();
        cells.add(frame.access());cells.add(frame.walkway());
        for(int d=1;d<=2;d++)
            for(Direction dir:Direction.Plane.HORIZONTAL)cells.add(frame.walkway().relative(dir,d));
        cells.remove(frame.leftPost());cells.remove(frame.rightPost());
        return java.util.List.copyOf(cells);
    }

    static boolean clearStance(ServerLevel level,Villager npc,BlockPos pos){
        if(!level.hasChunkAt(pos)||!level.hasChunkAt(pos.above())||!level.hasChunkAt(pos.below())
            ||!level.getFluidState(pos).isEmpty()||!level.getFluidState(pos.above()).isEmpty()
            ||!level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),Direction.UP))return false;
        var box=npc.getBoundingBox().move(pos.getX()+.5-npc.getX(),pos.getY()-npc.getY(),
                                        pos.getZ()+.5-npc.getZ());
        return level.noCollision(npc,box);
    }

    private static final java.util.Map<Villager,StanceProgress> STANCE_PROGRESS=new java.util.WeakHashMap<>();
    private static final class StanceProgress {
        BlockPos target; double best; long lastProgress;
        final java.util.Map<BlockPos,Long> blocked=new java.util.HashMap<>();
    }
    /** A stance that the resident cannot reach is not tried again at once. */
    static void blockStance(Villager npc,BlockPos at){
        var progress=STANCE_PROGRESS.computeIfAbsent(npc,key->new StanceProgress());
        progress.blocked.put(at.immutable(),npc.level().getGameTime()+100);
    }
    static boolean canAttemptStance(Villager npc,BlockPos at){
        var progress=STANCE_PROGRESS.get(npc);
        if(progress==null)return true;
        long now=npc.level().getGameTime();
        progress.blocked.entrySet().removeIf(entry->entry.getValue()<=now);
        return !progress.blocked.containsKey(at);
    }

    /** A resident that makes no horizontal/vertical progress must try another
     * stance, rather than keep jumping against the same support indefinitely. */
    static boolean moveToStance(Villager npc,BlockPos at){
        if(!canAttemptStance(npc,at))return false;
        long now=npc.level().getGameTime();
        double distance=npc.distanceToSqr(at.getX()+.5,at.getY(),at.getZ()+.5);
        var progress=STANCE_PROGRESS.computeIfAbsent(npc,key->new StanceProgress());
        if(!at.equals(progress.target)){
            progress.target=at.immutable();progress.best=distance;progress.lastProgress=now;
        }else if(distance<progress.best-.02){
            progress.best=distance;progress.lastProgress=now;
        }else if(now-progress.lastProgress>=60){
            progress.blocked.put(at.immutable(),now+100);
            progress.target=null;
            npc.getNavigation().stop();
            return false;
        }
        if(at.equals(npc.blockPosition())){
            npc.getNavigation().stop();
            npc.getMoveControl().setWantedPosition(at.getX()+.5,at.getY(),at.getZ()+.5,.55);
            return true;
        }
        // Register the exact work stance with the shared physical movement
        // controller, including ladders that ground pathfinding cannot plan.
        var currentPath=npc.getNavigation().createPath(at,0);
        if(KingdomActionEngine.crossesSupport((ServerLevel)npc.level(),currentPath)
                &&KingdomActionEngine.walkClearFloor((ServerLevel)npc.level(),npc,at,.75))return true;
        var worker=KingdomNpcData.get(npc.getServer()).all().stream()
            .filter(w->npc.getUUID().equals(w.entityId)).findFirst().orElse(null);
        var outcome=KingdomActionEngine.navigateMine((ServerLevel)npc.level(),npc,worker,at,.75);
        return outcome.status()==KingdomActionEngine.Status.MOVING
            ||outcome.status()==KingdomActionEngine.Status.DONE;
    }

    private static Result approachPlacement(ServerLevel level,Villager npc,
            KingdomMineSupportPlan.Frame frame,BlockPos target,net.minecraft.world.phys.AABB obstruction){
        var candidates=placementStances(frame).stream()
            .filter(at->clearStance(level,npc,at))
            .filter(at->!npc.getBoundingBox().move(at.getX()+.5-npc.getX(),at.getY()-npc.getY(),
                       at.getZ()+.5-npc.getZ()).intersects(obstruction))
            .filter(at->new net.minecraft.world.phys.Vec3(at.getX()+.5,at.getY()+npc.getEyeHeight(),at.getZ()+.5)
                .distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(target))<=20.25)
            .sorted(java.util.Comparator.comparingDouble(at->npc.distanceToSqr(at.getX()+.5,at.getY(),at.getZ()+.5)))
            .toList();
        for(BlockPos at:candidates)
            if(moveToStance(npc,at))return Result.WALKING;
        npc.getNavigation().stop();
        return Result.INACCESSIBLE;
    }

    /** Use the same orientation for preparation, placement and completion checks. */
    static KingdomMineSupportPlan.Frame resolveFrame(ServerLevel level,
            KingdomMineSupportPlan.Frame frame,KingdomNpcData.Worker worker) {
        if(frame==null||!KingdomMineSupportPlan.valid(frame))return frame;
        if(frame.depth()==0) {
            // Preparing the default side alcoves can require breaking the very
            // unsupported rock this beam is meant to protect. Use an already
            // open pose behind the frontier instead; excavation stays fail-closed.
            for(var candidate:KingdomMineSupportPlan.nearbyFrames(frame)) {
                if(!accessible(level,candidate,worker)
                    ||!clearForPost(level,candidate.leftPost())
                    ||!clearForPost(level,candidate.rightPost())
                    ||!KingdomMineSupportSafety.plannedBeamCanSupport(
                        candidate.crossbeam(),candidate.protectedCell()))continue;
                BlockState beam=level.getBlockState(candidate.crossbeam());
                if(!beam.isAir()&&!frameComplete(level,candidate))continue;
                BlockPos access=safeAccess(level,candidate,worker);
                if(access!=null)return new KingdomMineSupportPlan.Frame(
                    candidate.leftPost(),candidate.rightPost(),candidate.crossbeam(),
                    candidate.walkway(),access,candidate.protectedCell(),candidate.depth());
            }
        }
        if(!obstructedByStructure(level,frame))return frame;
        boolean eastWest=frame.leftPost().getX()!=frame.rightPost().getX();
        BlockPos center=frame.walkway();
        var rotated=new KingdomMineSupportPlan.Frame(
            eastWest?center.north():center.west(),
            eastWest?center.south():center.east(),frame.crossbeam(),center,
            frame.access(),frame.protectedCell(),frame.depth());
        return obstructedByStructure(level,rotated)?frame:rotated;
    }

    private static BlockPos safeAccess(ServerLevel level,KingdomMineSupportPlan.Frame frame,
            KingdomNpcData.Worker worker) {
        var land=KingdomTerritories.get(level.getServer());
        java.util.List<BlockPos> candidates=new java.util.ArrayList<>();
        candidates.add(frame.access());
        candidates.add(frame.walkway());
        for(Direction direction:Direction.Plane.HORIZONTAL)
            candidates.add(frame.walkway().relative(direction));
        for(BlockPos pos:candidates) {
            if(pos.equals(frame.leftPost())||pos.equals(frame.rightPost())
                ||pos.equals(frame.crossbeam())||pos.above().equals(frame.crossbeam())
                ||pos.distSqr(frame.walkway())>4)continue;
            boolean safe=true;
            for(int dy=-1;dy<=1;dy++) {
                BlockPos cell=pos.above(dy);
                if(!level.hasChunkAt(cell)||!land.canUse(level,cell,worker.employer)) {
                    safe=false;
                    break;
                }
            }
            if(safe && level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),Direction.UP)
                &&KingdomMineMaintenance.passable(level.getBlockState(pos))
                &&KingdomMineMaintenance.passable(level.getBlockState(pos.above()))
                &&level.getFluidState(pos).isEmpty()&&level.getFluidState(pos.above()).isEmpty())return pos;
        }
        return null;
    }

    private static boolean obstructedByStructure(ServerLevel level,
            KingdomMineSupportPlan.Frame frame) {
        for(BlockPos post:new BlockPos[]{frame.leftPost(),frame.rightPost()})
            for(int y=0;y<3;y++) {
                BlockState state=level.getBlockState(post.above(y));
                if(state.is(net.minecraft.world.level.block.Blocks.LADDER)
                    ||KingdomMineStructureWork.isDeckBlock(state))return true;
            }
        return false;
    }

    public static Result tick(ServerLevel level,Villager npc,KingdomNpcData.Worker worker,
                              KingdomMineSupportPlan.Frame frame) {
        return tickFixed(level,npc,worker,resolveFrame(level,frame,worker));
    }

    /** Configured tunnel frames never use the emergency relocation/rotation. */
    static Result tickFixed(ServerLevel level,Villager npc,KingdomNpcData.Worker worker,
                            KingdomMineSupportPlan.Frame frame) {
        if(!accessible(level,frame,worker))return Result.INACCESSIBLE;
        BlockPos left=frame.leftPost(),right=frame.rightPost(),middle=frame.crossbeam();
        if(frameComplete(level,frame))return Result.COMPLETE;
        if(horizontal(level.getBlockState(middle)))
            return Result.FAILED_NATIVE_PLACEMENT; // orphaned or damaged structure
        if(!clearForPost(level,left)||!clearForPost(level,right)
                ||!level.getBlockState(middle).isAir())
            return Result.NEED_CLEAR_POCKETS;
        // A broken/partial column is not a finished support. Don't add a
        // horizontal member to a structurally incomplete TFC installation.
        for(BlockPos post:new BlockPos[]{left,right}) {
            if(vertical(level.getBlockState(post))
                && (!vertical(level.getBlockState(post.above()))
                    || !vertical(level.getBlockState(post.above(2)))))
                return Result.FAILED_NATIVE_PLACEMENT;
        }
        boolean needPole=!vertical(level.getBlockState(left))
            ||!vertical(level.getBlockState(right));
        if(carried(worker,needPole?3:2).isEmpty())return supply(level,npc,worker,needPole?3:2);
        // Each native placement gets its own collision-free stance. Never
        // ask the resident to walk to a post or repeatedly jump into a beam.
        if(!vertical(level.getBlockState(left)))
            return nativePlace(level,npc,worker,left,Direction.UP,false,frame);
        if(!vertical(level.getBlockState(right)))
            return nativePlace(level,npc,worker,right,Direction.UP,false,frame);
        // Side-click a real post at the planned height. TFC owns the link.
        Direction span=left.getX()!=right.getX()?Direction.EAST:Direction.SOUTH;
        return nativePlace(level,npc,worker,middle,span,true,frame);
    }
}
