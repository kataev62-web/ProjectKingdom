package ru.projectkingdom.npc;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import com.mojang.authlib.GameProfile;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.sounds.SoundSource;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;

/**
 * The executor of the physical actions of a resident.
 *
 * <p>Every operation of the world goes through this class: the navigation, the
 * breaking of a block, the placing of a block and the collection of the items.
 * The executor never invents an item and never moves a container without the
 * right of the owner.
 *
 * <p>The breaking of a block follows the vanilla path of a player: the Forge
 * break event is fired first, so that the protection of TFC, the collapse
 * rules and every other mod can refuse the block, and only then the block is
 * destroyed. A direct replacement of the block with air would skip all of
 * that.
 */
public final class KingdomActionEngine {
    private KingdomActionEngine() {}

    /** The result of one physical action. */
    public enum Status { DONE, MOVING, BLOCKED, FAILED }

    /** The result of one physical action with the reason for the operator. */
    public record Outcome(Status status, String message) {
        public boolean done() { return status == Status.DONE; }
        public boolean failed() { return status == Status.FAILED || status == Status.BLOCKED; }
    }

    /** The distance in which the resident counts as arrived. */
    public static final double REACH = 0.75;
    /** The squared distance of the reach of a resident. */
    public static final double REACH_SQR = REACH * REACH;

    /**
     * Whether the resident stands at the target.
     *
     * <p>The pathfinder of a villager consumes the last node of a path as
     * soon as the resident stands within its own width plus one step, and
     * such a consumed path cannot be installed again: the resident would look
     * as if it could not move at all. The tolerance of the pathfinder is the
     * real arrival of the resident and not a failure of the work.
     */
    public static boolean arrived(Villager resident, BlockPos target) {
        if (resident == null || target == null) return false;
        double tolerance = Math.max(1.0, resident.getBbWidth() + 0.75);
        return resident.distanceToSqr(Vec3.atCenterOf(target)) <= tolerance * tolerance;
    }

    /** The progress of the navigation of one resident. */
    private static final class Nav {
        BlockPos target;
        double bestDistance = Double.MAX_VALUE;
        int stuckTicks;
        int ticks;
    }

    private static final Map<UUID, Nav> NAVIGATIONS = new HashMap<>();

    /**
     * The tool of the resident.
     *
     * <p>The tool comes from the working view of the belongings, because the
     * view holds the very stack that the container holds: the wear of the tool
     * must change the physical item and not a copy of it. The container is
     * only the fallback for a resident that has no working view yet.
     */
    public static ItemStack toolOf(Villager resident, KingdomNpcData.Worker worker,
                                   KingdomMineTools.Tool needed) {
        if (worker != null) {
            if (KingdomMineTools.matches(worker.fieldTool, needed)) return worker.fieldTool;
            for (ItemStack stack : worker.fieldInventory)
                if (KingdomMineTools.matches(stack, needed)
                    && KingdomResidentInventory.isEnterpriseTool(stack)) return stack;
        }
        Container personal = KingdomResidentInventory.personal(resident);
        // The private tool of the resident never digs for the enterprise.
        ItemStack real = KingdomResidentInventory.find(personal, stack ->
            KingdomMineTools.matches(stack, needed)
                && KingdomResidentInventory.isEnterpriseTool(stack));
        return real;
    }

    /**
     * Walks the resident to a position.
     *
     * <p>The navigation of MCA is not touched: the resident walks because the
     * Kingdom ordered it, and the arbitration of the shift keeps MCA from
     * ordering something else at the same time.
     */
    public static Outcome navigate(ServerLevel level, Villager resident, BlockPos target, double speed) {
        if (resident == null || target == null) return new Outcome(Status.FAILED, "нет жителя или цели");
        if (!level.hasChunkAt(target)) return new Outcome(Status.BLOCKED, "цель в незагруженном чанке");
        // The closed door of the hut is a physical obstacle: the resident
        // opens it on the way, exactly like it takes its tool.
        openDoorsOnRoute(level, resident, target);
        Nav nav = NAVIGATIONS.computeIfAbsent(resident.getUUID(), id -> new Nav());
        if (!target.equals(nav.target)) {
            nav = new Nav();
            nav.target = target.immutable();
            NAVIGATIONS.put(resident.getUUID(), nav);
        }
        double distance = resident.distanceToSqr(target.getX() + 0.5, target.getY(), target.getZ() + 0.5);
        if (distance <= REACH_SQR) {
            NAVIGATIONS.remove(resident.getUUID());
            return new Outcome(Status.DONE, "на месте");
        }
        nav.ticks++;
        if (distance < nav.bestDistance - 0.01) {
            nav.bestDistance = distance;
            nav.stuckTicks = 0;
        } else {
            nav.stuckTicks++;
        }
        if (nav.stuckTicks > 60) {
            NAVIGATIONS.remove(resident.getUUID());
            return new Outcome(Status.FAILED, "путь не найден");
        }
        if (nav.ticks > 1200) {
            NAVIGATIONS.remove(resident.getUUID());
            return new Outcome(Status.FAILED, "слишком долго идёт");
        }
        // The coordinate moveTo overload uses path accuracy=1. That can
        // report an adjacent starting square as the completed path even when
        // the safe work stance must be reached to within 0.75 blocks.
        var path = resident.getNavigation().createPath(target, 0);
        if (!reaches(path, target))
            return new Outcome(Status.BLOCKED, "нет пути к безопасному месту добычи");
        if (resident.getNavigation().moveTo(path, speed))
            return new Outcome(Status.MOVING, "идёт к " + target.toShortString());
        // The path of the resident was consumed already: the pathfinder stops
        // within its own tolerance, which is wider than the reach of the work.
        // The resident that stands at the target has arrived.
        if (arrived(resident, target))
            return new Outcome(Status.DONE, "на месте");
        // The consumed path blocks the new one: drop it and walk again.
        resident.getNavigation().stop();
        if (resident.getNavigation().moveTo(path, speed))
            return new Outcome(Status.MOVING, "идёт к " + target.toShortString());
        return new Outcome(Status.FAILED, "не удалось начать движение");
    }

    /**
     * Opens the closed doors that stand on the route of the resident.
     *
     * <p>The navigator of a villager treats a closed wooden door as a walkable
     * cell, but the villager never opens it: the resident would stand in front
     * of the door of its own warehouse forever and the work would stop with a
     * false reason. The door of the workplace is a physical action of the
     * resident, exactly like the taking of a tool.
     *
     * <p>The doors of the planned route are opened first: the hut of the
     * enterprise has one entrance, and the straight line to the chest does not
     * pass through it. The doors around the resident are opened as well, when
     * the closed door denies the whole route.
     *
     * @return how many doors were opened
     */
    public static int openDoorsOnRoute(ServerLevel level, Villager resident, BlockPos target) {
        if (level == null || resident == null || target == null) return 0;
        int opened = 0;
        var path = resident.getNavigation().createPath(target, 0);
        if (path == null) {
            opened += openDoorsAround(level, resident);
            if (opened > 0) path = resident.getNavigation().createPath(target, 0);
        }
        opened += openDoorsOnPath(level, path);
        opened += openDoorsOnLine(level, resident, target);
        // The storage itself is not a walkable cell, and a closed wooden door
        // is impassable for the pathfinder: the route of the resident does not
        // exist while the door of its own hut is closed. The doors around the
        // storage are the doors of the workplace and they are opened here.
        opened += openDoorsAround(level, target, 3);
        return opened;
    }

    /**
     * The closed doors around a position.
     *
     * <p>The hut of an enterprise stands around its storage, and a closed
     * wooden door is impassable for the pathfinder: the worker opens the
     * doors of its own workplace before it tries the way.
     *
     * @return the number of the doors that were opened.
     */
    public static int openDoorsAround(ServerLevel level, BlockPos pos, int radius) {
        if (level == null || pos == null || radius <= 0) return 0;
        int opened = 0;
        for (int dx = -radius; dx <= radius; dx++)
            for (int dz = -radius; dz <= radius; dz++)
                for (int dy = -1; dy <= 1; dy++) {
                    if (openDoor(level, pos.offset(dx, dy, dz))) opened++;
                }
        return opened;
    }

    /** The closed doors on the planned route of the resident. */
    public static int openDoorsOnPath(ServerLevel level,
                                       net.minecraft.world.level.pathfinder.Path path) {
        if (level == null || path == null) return 0;
        int opened = 0;
        for (int i = 0; i < path.getNodeCount(); i++) {
            BlockPos pos = path.getNodePos(i);
            if (openDoor(level, pos)) opened++;
            if (openDoor(level, pos.above())) opened++;
        }
        return opened;
    }

    /** The closed doors around the resident: the door it walks into. */
    public static int openDoorsAround(ServerLevel level, Villager resident) {
        if (level == null || resident == null) return 0;
        BlockPos feet = resident.blockPosition();
        int opened = 0;
        for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            if (openDoor(level, feet.relative(side))) opened++;
            if (openDoor(level, feet.relative(side).above())) opened++;
        }
        return opened;
    }

    /** The closed doors on the straight line to the target. */
    public static int openDoorsOnLine(ServerLevel level, Villager resident, BlockPos target) {
        if (level == null || resident == null || target == null) return 0;
        BlockPos feet = resident.blockPosition();
        int x0 = feet.getX(), z0 = feet.getZ();
        int x1 = target.getX(), z1 = target.getZ();
        int steps = Math.min(48, Math.max(Math.abs(x1 - x0), Math.abs(z1 - z0)));
        int opened = 0;
        for (int i = 0; i <= steps; i++) {
            double f = steps == 0 ? 0.0 : (double) i / steps;
            int x = x0 + (int) Math.round((x1 - x0) * f);
            int z = z0 + (int) Math.round((z1 - z0) * f);
            for (int dy = -1; dy <= 1; dy++)
                if (openDoor(level, new BlockPos(x, feet.getY() + dy, z))) opened++;
        }
        return opened;
    }

    /**
     * Opens one closed door that a hand can open. An iron door needs a key and
     * is never forced: the worker reports the lack of a path instead.
     */
    public static boolean openDoor(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !level.hasChunkAt(pos)) return false;
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof DoorBlock door)) return false;
        if (state.getValue(DoorBlock.OPEN) || !door.type().canOpenByHand()) return false;
        BlockPos lower = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
        BlockState lowerState = level.getBlockState(lower);
        if (!lowerState.is(door) || lowerState.getValue(DoorBlock.OPEN)) return false;
        // Both halves must stand open: a half-open door still blocks the way.
        level.setBlock(lower, lowerState.setValue(DoorBlock.OPEN, true), 10);
        BlockPos upper = lower.above();
        BlockState upperState = level.getBlockState(upper);
        if (upperState.is(door) && upperState.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER)
            level.setBlock(upper, upperState.setValue(DoorBlock.OPEN, true), 10);
        level.playSound(null, lower, door.type().doorOpen(), SoundSource.BLOCKS, 1.0F, 1.0F);
        return true;
    }

    /**
     * Walks the resident to a position and clears the doors of the route.
     *
     * <p>The storage of a chest is not a walkable cell: the resident stands
     * next to it. The door between the resident and the storage is opened
     * first, otherwise the walk would stop at the closed door of the hut.
     */
    public static Outcome walkTo(ServerLevel level, Villager resident, BlockPos target, double speed) {
        if (level == null || resident == null || target == null)
            return new Outcome(Status.FAILED, "нет жителя или цели");
        openDoorsOnRoute(level, resident, target);
        if (resident.getNavigation().moveTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5, speed))
            return new Outcome(Status.MOVING, "идёт к " + target.toShortString());
        if (arrived(resident, target))
            return new Outcome(Status.DONE, "на месте");
        resident.getNavigation().stop();
        if (resident.getNavigation().moveTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5, speed))
            return new Outcome(Status.MOVING, "идёт к " + target.toShortString());
        return new Outcome(Status.FAILED, "путь не найден");
    }

    /** A surface depot is reached through the mine's existing descent, not
     * through a ground path that jumps forever against a gallery frame. */
    public static Outcome navigateMine(ServerLevel level,Villager resident,
            KingdomNpcData.Worker worker,BlockPos target,double speed) {
        if(worker==null||!"miner".equals(worker.job))return navigate(level,resident,target,speed);
        KingdomMineSettings.Shaft shaft;
        try {shaft=KingdomMineSettings.get(level.getServer()).shaft(UUID.fromString(worker.workplaceId));}
        catch(IllegalArgumentException invalid){return navigate(level,resident,target,speed);}
        if(shaft==null)return navigate(level,resident,target,speed);
        // A chest is not a walkable endpoint. Approach within the existing
        // physical transfer radius instead of demanding a path into its block.
        if(!KingdomMineSupportBuilder.clearStance(level,resident,target)){
            var approaches=new java.util.ArrayList<BlockPos>();
            for(int dy=-1;dy<=1;dy++)for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
                BlockPos candidate=target.offset(dx,dy,dz);
                if(candidate.distSqr(target)<=4&&KingdomMineSupportBuilder.clearStance(level,resident,candidate))
                    approaches.add(candidate);
            }
            approaches.sort(java.util.Comparator.comparingDouble(p->resident.distanceToSqr(p.getX()+.5,p.getY(),p.getZ()+.5)));
            for(BlockPos candidate:approaches){
                if(resident.getY()<shaft.surfaceY()-.5||reaches(resident.getNavigation().createPath(candidate,0),candidate)){
                    target=candidate;break;
                }
            }
        }
        if(target.getY()<resident.getY()-1){
            // Preserve the underground destination for climb arbitration;
            // walking to the surface gate must not turn into an ascent lease.
            var direct=navigate(level,resident,target,speed);
            BlockPos feet=resident.blockPosition();
            if(feet.getX()==shaft.minX()&&feet.getZ()==shaft.maxZ()
                    &&level.getBlockState(feet).is(net.minecraft.tags.BlockTags.CLIMBABLE)){
                resident.getNavigation().stop();
                resident.setDeltaMovement((shaft.minX()+.5-resident.getX())*.15,-.12,
                    (shaft.maxZ()+.5-resident.getZ())*.15);
                resident.hurtMarked=true;
                return new Outcome(Status.MOVING,"спускается по существующей лестнице");
            }
            if(resident.getY()>=shaft.surfaceY()-.5){
                BlockPos gate=KingdomMineCentralShaftPlan.entrance(shaft);
                if(resident.distanceToSqr(gate.getX()+.5,gate.getY(),gate.getZ()+.5)<1){
                    resident.getNavigation().stop();
                    resident.getMoveControl().setWantedPosition(shaft.minX()+.5,shaft.surfaceY(),shaft.maxZ()+.5,speed);
                    return new Outcome(Status.MOVING,"вступает в лестничный проём со входа");
                }
                var path=resident.getNavigation().createPath(gate,0);
                if(reaches(path,gate)&&resident.getNavigation().moveTo(path,speed))
                    return new Outcome(Status.MOVING,"возвращается ко входу шахты");
            }
            return direct;
        }
        // Leave through the actual unfenced western gate, rather than try
        // to climb sideways into the completed entrance fence.
        BlockPos at=resident.blockPosition();
        boolean inShaft=at.getX()>=shaft.minX()&&at.getX()<=shaft.maxX()
            &&at.getZ()>=shaft.minZ()&&at.getZ()<=shaft.maxZ();
        // A miner that already stands on the surface has left the shaft: it
        // walks to the depot itself, and not back to the gate of the shaft.
        BlockPos routeTarget=inShaft&&resident.getY()<shaft.surfaceY()&&target.getY()>=shaft.surfaceY()
            ?KingdomMineCentralShaftPlan.entrance(shaft):target;
        var result=navigate(level,resident,routeTarget,speed);
        if(routeTarget.getY()<=resident.getY()+1||resident.getY()>=shaft.surfaceY()+.5)return result;
        int x=shaft.minX(),z=shaft.maxZ();
        double horizontal=Math.pow(resident.getX()-(x+.5),2)+Math.pow(resident.getZ()-(z+.5),2);
        if(horizontal<.49){maintainClimb(resident);return new Outcome(Status.MOVING,"поднимается по лестнице к складу");}
        // The ladder may hang one or two blocks above the feet: the miner
        // steps up onto the real ladder cell and climbs it from there.
        for(int dy=2;dy>=-2;dy--){
            BlockPos ladder=new BlockPos(x,resident.blockPosition().getY()+dy,z);
            if(!level.hasChunkAt(ladder)||!level.getBlockState(ladder).is(net.minecraft.tags.BlockTags.CLIMBABLE))continue;
            var path=resident.getNavigation().createPath(ladder,0);
            if(reaches(path,ladder)&&!crossesSupport(level,path)
                    &&resident.getNavigation().moveTo(path,speed))
                return new Outcome(Status.MOVING,"идёт к лестнице шахты");
            if(walkClearFloor(level,resident,ladder,speed))
                return new Outcome(Status.MOVING,"обходит крепление по настилу к лестнице");
            // A ground navigator can reject the ladder's floor opening. Walk
            // to a real adjacent deck cell, then physically step onto the
            // existing ladder; never teleport or remove the floor/support.
            for(var side:net.minecraft.core.Direction.Plane.HORIZONTAL){
                BlockPos edge=ladder.relative(side);
                if(!KingdomMineSupportBuilder.clearStance(level,resident,edge))continue;
                if(resident.distanceToSqr(edge.getX()+.5,edge.getY(),edge.getZ()+.5)<.64){
                    resident.getNavigation().stop();
                    resident.getMoveControl().setWantedPosition(x+.5,ladder.getY(),z+.5,speed);
                    return new Outcome(Status.MOVING,"вступает на существующую лестницу");
                }
                var edgePath=resident.getNavigation().createPath(edge,0);
                if(reaches(edgePath,edge)&&resident.getNavigation().moveTo(edgePath,speed))
                    return new Outcome(Status.MOVING,"идёт к краю лестничного проёма");
            }
        }
        return new Outcome(Status.BLOCKED,"нет пути к существующей лестнице шахты");
    }

    /** TFC reports support cells as walkable to vanilla despite their real
     * collision posts. Do not follow a path through their occupied centres. */
    static boolean crossesSupport(ServerLevel level,net.minecraft.world.level.pathfinder.Path path){
        if(path==null)return false;
        for(int i=0;i<path.getNodeCount();i++){
            BlockPos pos=path.getNodePos(i);
            String id=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString();
            if(id.startsWith("tfc:wood/vertical_support/"))return true;
        }
        return false;
    }

    /** Bounded local floor routing around real partial-block collisions. This
     * moves the actor normally, without teleportation or changes to blocks. */
    static boolean walkClearFloor(ServerLevel level,Villager npc,BlockPos target,double speed){
        int y=npc.blockPosition().getY();
        if(target.getY()!=y)return false;
        var starts=new java.util.ArrayList<BlockPos>();
        BlockPos at=npc.blockPosition();starts.add(at);
        for(var side:net.minecraft.core.Direction.Plane.HORIZONTAL)starts.add(at.relative(side));
        starts.sort(java.util.Comparator.comparingDouble(p->npc.distanceToSqr(p.getX()+.5,p.getY(),p.getZ()+.5)));
        for(BlockPos start:starts){
            if(!floorCell(level,npc,start)||!clearStep(level,npc,start))continue;
            var previous=new java.util.HashMap<BlockPos,BlockPos>();
            var queue=new java.util.ArrayDeque<BlockPos>();queue.add(start);previous.put(start,start);
            while(!queue.isEmpty()&&previous.size()<2048){
                BlockPos cell=queue.removeFirst();
                if(cell.equals(target)){
                    BlockPos next=cell;
                    while(!previous.get(next).equals(start)&&!next.equals(start))next=previous.get(next);
                    // Keep moving toward the next cell after leaving this
                    // cell's centre. Recentering each tick prevents any exit.
                    if(!start.equals(at))next=start;
                    if(!clearStep(level,npc,next))next=start;
                    if(!clearStep(level,npc,next))return false;
                    npc.getNavigation().stop();
                    npc.getMoveControl().setWantedPosition(next.getX()+.5,next.getY(),next.getZ()+.5,speed);
                    if(level.getBlockState(npc.blockPosition()).is(net.minecraft.tags.BlockTags.CLIMBABLE)
                            &&!level.getBlockState(next).is(net.minecraft.tags.BlockTags.CLIMBABLE)){
                        // Ground MoveControl keeps requesting a jump while on
                        // a ladder. Step off physically onto the verified floor.
                        double dx=next.getX()+.5-npc.getX(),dz=next.getZ()+.5-npc.getZ();
                        double length=Math.hypot(dx,dz);
                        if(length>.01){
                            npc.setJumping(false);
                            npc.setDeltaMovement(dx/length*.12,Math.min(0,npc.getDeltaMovement().y),dz/length*.12);
                            npc.hurtMarked=true;
                        }
                    }
                    return true;
                }
                for(var side:net.minecraft.core.Direction.Plane.HORIZONTAL){
                    BlockPos next=cell.relative(side);
                    if(previous.containsKey(next)||!floorCell(level,npc,next))continue;
                    previous.put(next,cell);queue.addLast(next);
                }
            }
        }
        return false;
    }
    private static boolean floorCell(ServerLevel level,Villager npc,BlockPos pos){
        if(KingdomMineSupportBuilder.clearStance(level,npc,pos))return true;
        return level.hasChunkAt(pos)&&level.getBlockState(pos).is(net.minecraft.tags.BlockTags.CLIMBABLE)
            &&level.getFluidState(pos).isEmpty()&&level.noCollision(npc,npc.getBoundingBox().move(
                pos.getX()+.5-npc.getX(),pos.getY()-npc.getY(),pos.getZ()+.5-npc.getZ()));
    }
    private static boolean clearStep(ServerLevel level,Villager npc,BlockPos pos){
        double dx=pos.getX()+.5-npc.getX(),dy=pos.getY()-npc.getY(),dz=pos.getZ()+.5-npc.getZ();
        for(int step=1;step<=8;step++)
            if(!level.noCollision(npc,npc.getBoundingBox().move(dx*step/8,dy*step/8,dz*step/8)))return false;
        return true;
    }

    /** Ground navigation cannot plan a vertical ladder. Keep physical climbing only
     * on an existing climbable block, while the caller owns this resident's movement. */
    public static void maintainClimb(Villager resident) {
        Nav nav=NAVIGATIONS.get(resident.getUUID());
        if(nav==null || nav.target==null || nav.target.getY()<=resident.getY()+0.05
                || !KingdomMcaShiftArbiter.onShift(resident.getUUID()) || resident.isSleeping())return;
        var at=resident.blockPosition();var state=resident.level().getBlockState(at);
        if(!state.is(net.minecraft.tags.BlockTags.CLIMBABLE))return;
        var above=resident.level().getBlockState(at.above());
        if(!above.is(net.minecraft.tags.BlockTags.CLIMBABLE)
                && !above.getCollisionShape(resident.level(),at.above()).isEmpty())return;
        resident.getNavigation().stop();
        double dx=(at.getX()+0.5-resident.getX())*0.15;
        double dz=(at.getZ()+0.5-resident.getZ())*0.15;
        if(!above.is(net.minecraft.tags.BlockTags.CLIMBABLE)
                && state.hasProperty(net.minecraft.world.level.block.LadderBlock.FACING)
                && resident.getY()>at.getY()+0.6) {
            // An underground landing is inside the shaft, not inside the
            // untouched wall behind the ladder. Move toward the real stance.
            double tx=nav.target.getX()+.5-resident.getX();
            double tz=nav.target.getZ()+.5-resident.getZ();
            double length=Math.hypot(tx,tz);
            if(length>.01){dx=tx/length*.16;dz=tz/length*.16;}
        }
        resident.setDeltaMovement(dx,0.2,dz);
        resident.hurtMarked=true;
    }

    static boolean reaches(net.minecraft.world.level.pathfinder.Path path, BlockPos target) {
        return path != null && path.canReach() && path.getEndNode() != null
                && path.getEndNode().asBlockPos().equals(target);
    }

    /** Whether the resident stands close enough to work at a position. */
    public static boolean inReach(Villager resident, BlockPos target) {
        if (resident == null || target == null) return false;
        return resident.getEyePosition().distanceToSqr(Vec3.atCenterOf(target)) <= 20.25;
    }

    /** Find an exposed face of the target instead of requiring its hidden centre.
     * Both the prospective stance and the actual eye use the same collision ray.
     */
    static net.minecraft.world.phys.BlockHitResult visibleMiningFace(ServerLevel level,
            Villager resident, Vec3 eye, BlockPos target) {
        for(Vec3 point:miningAimPoints(target)){
            if(eye.distanceToSqr(point)>20.25)continue;
            var hit=level.clip(new net.minecraft.world.level.ClipContext(eye,point,
                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE,resident));
            if(hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK
                    &&hit.getBlockPos().equals(target))return hit;
        }
        return null;
    }

    static List<Vec3> miningAimPoints(BlockPos target) {
        var points=new java.util.ArrayList<Vec3>();
        points.add(Vec3.atCenterOf(target));
        // Slightly inside each face: the ray ends in the actual collision shape.
        for(var face:net.minecraft.core.Direction.values())
            for(double u:new double[]{.5,.15,.85})
                for(double v:new double[]{.5,.15,.85}){
                    double x=u,y=v,z=.5;
                    switch(face.getAxis()){
                        case X -> {x=face.getStepX()>0?.98:.02;y=u;z=v;}
                        case Y -> {x=u;y=face.getStepY()>0?.98:.02;z=v;}
                        case Z -> {x=u;y=v;z=face.getStepZ()>0?.98:.02;}
                    }
                    points.add(new Vec3(target.getX()+x,target.getY()+y,target.getZ()+z));
                }
        return points;
    }

    /**
     * Breaks one real block with the real tool of the resident.
     *
     * <p>Native hardness and Forge break-speed hooks govern progress. The
     * server player game mode performs destruction, tool wear and native loot.
     */
    public static Outcome breakBlock(ServerLevel level, Villager resident, KingdomNpcData.Worker worker,
                                      BlockPos target, ItemStack tool) {
        if (level == null || resident == null || target == null) return new Outcome(Status.FAILED, "нет данных");
        if (!level.hasChunkAt(target)) return new Outcome(Status.BLOCKED, "чанк не загружен");
        BlockState state = level.getBlockState(target);
        if (state.isAir()) return new Outcome(Status.DONE, "блока уже нет");
        if (tool == null || tool.isEmpty())
            return new Outcome(Status.BLOCKED, "нет инструмента");
        if (state.requiresCorrectToolForDrops() && !tool.isCorrectToolForDrops(state))
            return new Outcome(Status.BLOCKED, "инструмент не подходит к блоку");
        // A visible face can be in reach although the centre is farther away.
        // The miner's real collision ray below enforces 4.5 blocks itself.
        boolean miner=worker!=null&&"miner".equals(worker.job);
        if (!miner&&!inReach(resident, target)) return new Outcome(Status.MOVING, "не дотягивается до блока");
        // The protection of the world: the right of the owner, the liquid, the
        // block entity and the falling block are checked before anything moves.
        if (worker != null && !KingdomMineWork.safeToBreak(level, target, worker))
            return new Outcome(Status.BLOCKED, "блок защищён или опасен");
        if (worker == null || worker.employer == null)
            return new Outcome(Status.BLOCKED, "нет контекста владельца");
        // FakePlayerFactory's Minecraft identity must never inherit another
        // worker's authority. Protection mods see the employer's real UUID.
        FakePlayer actor = FakePlayerFactory.get(level,
                new GameProfile(worker.employer, "KingdomWorker"));
        Context context = Context.of(actor); // capture BEFORE any mutation
        boolean installedTool = false;
        try {
            actor.getInventory().clearContent();
            actor.getInventory().selected = 0;
            actor.setPos(resident.getX(), resident.getY(), resident.getZ());
            actor.setOnGround(resident.onGround());
            actor.setGameMode(GameType.SURVIVAL);
            actor.setItemInHand(InteractionHand.MAIN_HAND, tool);
            installedTool = true;
            var sight = visibleMiningFace(level,resident,resident.getEyePosition(),target);
            if (sight==null)
                return new Outcome(Status.BLOCKED, "нет видимой грани блока в пределах досягаемости: "+target.toShortString());
            // The work is visible: the resident turns to the block and swings
            // the tool that breaks it.
            resident.getNavigation().stop();
            resident.getLookControl().setLookAt(sight.getLocation().x,sight.getLocation().y,sight.getLocation().z);
            if("miner".equals(worker.job))KingdomMinerVisuals.show(level,resident,tool);
            resident.swing(InteractionHand.MAIN_HAND);
            float speed = state.getDestroyProgress(actor, level, target);
            if (!Float.isFinite(speed) || speed <= 0)
                return new Outcome(Status.BLOCKED, "блок нельзя добыть этим инструментом");
            Dig dig = DIGS.get(resident.getUUID());
            long now = level.getGameTime();
            boolean fresh = dig == null || !dig.target.equals(target) || !dig.state.equals(state)
                    || !ItemStack.isSameItemSameTags(dig.tool, tool) || now - dig.lastTick > 80;
            if (fresh) {
                var click = net.minecraftforge.common.ForgeHooks.onLeftClickBlock(actor, target,
                        sight.getDirection());
                if (click.isCanceled() || click.getUseItem() == net.minecraftforge.eventbus.api.Event.Result.DENY) {
                    DIGS.remove(resident.getUUID());
                    return new Outcome(Status.BLOCKED, "добыча отменена защитой");
                }
                if (click.getUseBlock() != net.minecraftforge.eventbus.api.Event.Result.DENY)
                    state.attack(level, target, actor);
                dig = new Dig(target.immutable(), state, tool, now);
                DIGS.put(resident.getUUID(), dig);
            }
            long elapsed = "miner".equals(worker.job)
                ? miningTicks(fresh,now,dig.lastTick)
                : Math.max(0, Math.min(40, now - dig.lastTick));
            dig.progress += speed * elapsed;
            dig.lastTick = now;
            if (dig.progress < 1)
                return new Outcome(Status.MOVING, "Добывает блок");
            DIGS.remove(resident.getUUID());
            // This native player path owns BreakEvent, canHarvestBlock,
            // onDestroyedByPlayer, mineBlock/durability and playerDestroy/TFC loot.
            // Never calculate drops or apply a second point of tool wear here.
            var bounds = new net.minecraft.world.phys.AABB(target).inflate(2);
            var before = level.getEntitiesOfClass(ItemEntity.class, bounds).stream()
                    .map(ItemEntity::getUUID).collect(java.util.stream.Collectors.toSet());
            if (!actor.gameMode.destroyBlock(target))
                return new Outcome(Status.BLOCKED, "разрушение отменено защитой");
            int gathered = 0;
            for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, bounds,
                    e -> e.isAlive() && !before.contains(e.getUUID()))) {
                ItemStack drop = item.getItem();
                if (!NpcFieldWork.canFit(worker, List.of(drop))) continue;
                gathered += drop.getCount();
                NpcFieldWork.put(worker, drop.copy());
                item.discard();
            }
            worker.fieldHarvested += gathered;
            worker.skillXp++;
            // A whole stamina point per mined block halted a miner after 85 blocks,
            // even during an otherwise valid shift. Keep fatigue, but at batch scale.
            if(!"miner".equals(worker.job)||worker.skillXp%16==0)
                worker.energy = Math.max(0, worker.energy - 1);
            KingdomNpcData.get(level.getServer()).setDirty();
            return new Outcome(Status.DONE, "добыл " + gathered);
        } finally {
            // Native mineBlock can replace a broken stack rather than mutate it.
            ItemStack remaining = actor.getItemInHand(InteractionHand.MAIN_HAND);
            if (installedTool && remaining != tool && worker.fieldTool == tool)
                worker.fieldTool = remaining.copy();
            context.restore(actor);
        }
    }

    /** Only actual work ticks contribute; no instant catch-up after walking or resting. */
    static long miningTicks(boolean fresh,long now,long previous) {
        return fresh||now>previous?1:0;
    }

    private static final class Dig {
        final BlockPos target;
        final BlockState state;
        final ItemStack tool;
        long lastTick;
        float progress;
        Dig(BlockPos target, BlockState state, ItemStack tool, long tick) {
            this.target = target; this.state = state; this.tool = tool.copy(); this.lastTick = tick;
        }
    }
    private static final Map<UUID, Dig> DIGS = new HashMap<>();

    /** Full snapshot of the reusable Forge actor, including hotbar and offhand. */
    private record Context(List<ItemStack> inventory, int selected, Vec3 position,
                           Vec3 movement, float yaw, float pitch, boolean onGround,
                           GameType gameMode, net.minecraft.nbt.CompoundTag abilities,
                           boolean sneaking) {
        static Context of(FakePlayer actor) {
            List<ItemStack> items = new java.util.ArrayList<>();
            for (int slot = 0; slot < actor.getInventory().getContainerSize(); slot++)
                items.add(actor.getInventory().getItem(slot).copy());
            var abilities = new net.minecraft.nbt.CompoundTag();
            actor.getAbilities().addSaveData(abilities);
            return new Context(items, actor.getInventory().selected, actor.position(),
                    actor.getDeltaMovement(), actor.getYRot(), actor.getXRot(), actor.onGround(),
                    actor.gameMode.getGameModeForPlayer(), abilities, actor.isShiftKeyDown());
        }
        void restore(FakePlayer actor) {
            actor.getInventory().clearContent();
            for (int slot = 0; slot < inventory.size(); slot++)
                actor.getInventory().setItem(slot, inventory.get(slot).copy());
            actor.getInventory().selected = selected;
            actor.setPos(position);
            actor.setDeltaMovement(movement);
            actor.setYRot(yaw);
            actor.setXRot(pitch);
            actor.setOnGround(onGround);
            actor.setGameMode(gameMode);
            actor.getAbilities().loadSaveData(abilities);
            actor.setShiftKeyDown(sneaking);
        }
    }

    /** The yaw of the look at the given horizontal direction. */
    private static float yawOf(net.minecraft.core.Direction direction) {
        return switch(direction){
            case SOUTH -> 0f;
            case WEST -> 90f;
            case NORTH -> 180f;
            case EAST -> 270f;
            default -> 0f;
        };
    }

    /** Native placement with the same owner/protection context as excavation. */
    public static Outcome placeBlock(ServerLevel level, Villager resident,
                                     KingdomNpcData.Worker worker, BlockPos target,
                                     ItemStack material, net.minecraft.core.Direction supportDirection) {
        if (level == null || resident == null || worker == null || worker.employer == null
                || target == null || material == null || material.isEmpty())
            return new Outcome(Status.BLOCKED, "нет материала или владельца");
        BlockPos support = target.relative(supportDirection);
        if (!level.hasChunkAt(target) || !level.hasChunkAt(support)
                || !level.getFluidState(target).isEmpty()
                || !level.getBlockState(target).canBeReplaced()
                || !worker.employer.equals(KingdomTerritories.get(level.getServer()).owner(level, target)))
            return new Outcome(Status.BLOCKED, "нет безопасного места установки");
        if (!inReach(resident, target)) return new Outcome(Status.MOVING, "не дотягивается до установки");
        FakePlayer actor = FakePlayerFactory.get(level,
                new GameProfile(worker.employer, "KingdomWorker"));
        Context context = Context.of(actor);
        try {
            actor.getInventory().clearContent();
            actor.getInventory().selected = 0;
            actor.setPos(resident.position());
            actor.setShiftKeyDown(false); // TFC native placement builds complete support columns.
            actor.setGameMode(GameType.SURVIVAL);
            actor.setItemInHand(InteractionHand.MAIN_HAND, material);
            BlockState before = level.getBlockState(target);
            var face = supportDirection.getOpposite();
            // The vanilla ladder takes its FACING from the look of the player:
            // the resident looks at the wall that has to hold the ladder, so
            // the ladder leans on the chosen wall and not on a chamber that is
            // dug away later.
            if(supportDirection.getAxis()!=net.minecraft.core.Direction.Axis.Y)
                actor.setYRot(yawOf(supportDirection));
            var hit = new net.minecraft.world.phys.BlockHitResult(
                    Vec3.atCenterOf(support).add(face.getStepX()*.5, face.getStepY()*.5, face.getStepZ()*.5),
                    face, support, false);
            actor.gameMode.useItemOn(actor, level, material, InteractionHand.MAIN_HAND, hit);
            return !level.getBlockState(target).equals(before)
                    ? new Outcome(Status.DONE, "установил блок")
                    : new Outcome(Status.BLOCKED, "установка отклонена");
        } finally {
            context.restore(actor);
        }
    }

    /** Collects delayed native/merged drops into the bound work view. */
    static int pickup(ServerLevel level, Villager resident, KingdomNpcData.Worker worker, double radius) {
        if (worker.employer == null) return 0;
        int gathered = 0;
        for (ItemEntity entity : level.getEntitiesOfClass(ItemEntity.class,
                resident.getBoundingBox().inflate(radius), e -> e.isAlive() && !e.hasPickUpDelay())) {
            if (!worker.employer.equals(KingdomTerritories.get(level.getServer())
                    .owner(level, entity.blockPosition()))) continue;
            ItemStack stack = entity.getItem();
            if (!NpcFieldWork.canFit(worker, List.of(stack))) continue;
            NpcFieldWork.put(worker, stack.copy());
            gathered += stack.getCount();
            entity.discard();
        }
        if (gathered > 0) {
            worker.fieldHarvested += gathered;
            KingdomNpcData.get(level.getServer()).setDirty();
        }
        return gathered;
    }

    /**
     * Collects the items that lie near the resident into the real inventory.
     *
     * @return the number of collected items.
     */
    public static int pickup(ServerLevel level, Villager resident, double radius) {
        if (level == null || resident == null) return 0;
        Container personal = KingdomResidentInventory.personal(resident);
        int taken = 0;
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class,
                resident.getBoundingBox().inflate(radius), e -> e.isAlive() && !e.hasPickUpDelay())) {
            if (personal == null) break;
            ItemStack stack = item.getItem().copy();
            if (stack.isEmpty()) continue;
            int moved = KingdomResidentInventory.insertCount(personal, stack);
            if (moved <= 0) continue;
            // Only what really entered the bag is counted and only what was
            // taken away disappears from the world.
            taken += moved;
            if (stack.isEmpty()) item.discard();
            else item.setItem(stack);
        }
        return taken;
    }

    /** Forgets the navigation progress of a resident. */
    public static void forget(UUID resident) {
        if (resident != null) { NAVIGATIONS.remove(resident); DIGS.remove(resident); }
    }

    /** Forgets every navigation, for example when the server stops. */
    public static void forgetAll() { NAVIGATIONS.clear(); DIGS.clear(); }
}
