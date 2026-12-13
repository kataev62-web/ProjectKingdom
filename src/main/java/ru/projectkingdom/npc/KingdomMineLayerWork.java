package ru.projectkingdom.npc;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The excavation of the mine, layer by layer.
 *
 * <p>The miner clears the whole horizontal layer of the surveyed footprint
 * before it touches the next one. Every block is dug with the real tool of
 * the resident: the ground with the real shovel, the rock and the ore with the
 * real pickaxe. The drops are the real drops of the block and they go into the
 * real bag of the resident.
 *
 * <p>The descent is a cell of the southern edge with a ladder: the ladder
 * comes from the depot of the enterprise and the deck of planks comes from the
 * same place. Nothing is created and nothing is mined where the rules of TFC
 * forbid it.
 *
 * <p>The progress of the excavation is the world itself: a block that is gone
 * stays gone after a rest, an unloaded chunk and a restart of the server.
 */
public final class KingdomMineLayerWork {
    private KingdomMineLayerWork(){}
    private static final double REACH_SQR = KingdomActionEngine.REACH_SQR;

    /** The name of a block for the diagnosis of the operator. */
    private static String name(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }

    /**
     * Digs the mine of the enterprise, one block per work tick.
     *
     * @return true when a block was really dug.
     */
    public static boolean tick(ServerLevel level, Villager npc, KingdomNpcData.Worker worker,
                               KingdomMineSettings.Shaft area, int levels,
                               KingdomMineSettings.Heading heading) {
        if (level == null || npc == null || worker == null || area == null) return false;
        int maxDepth = levels * KingdomMineSettings.LEVEL_INTERVAL;
        java.util.UUID mine;
        try{mine=java.util.UUID.fromString(worker.workplaceId);}catch(RuntimeException invalid){return false;}
        var settings=KingdomMineSettings.get(level.getServer());
        // Completed layers are durable infrastructure. Revalidate only the
        // current frontier and real approach; restart never repeats old scans.
        int first=settings.shaftLayer(mine);
        for (int layer = first; layer <= maxDepth&&layer==first; layer++) {
            List<KingdomMineGalleryPlan.Cell> cells = new java.util.ArrayList<>(
                    KingdomMineCentralShaftPlan.layer(area, layer));
            BlockPos ladderCell = KingdomMineCentralShaftPlan.descent(area, layer);
            // Open and equip the escape route before the rest of this layer.
            // Keep the remaining MiniMax serpentine coordinates/order intact.
            cells.sort(java.util.Comparator.comparingInt(cell ->
                    cell.target().equals(ladderCell) ? 0 : 1));
            // Audit every coordinate, including pre-existing air/caves, before
            // work or a transition. A loaded first row never proves a loaded layer.
            for (var cell : cells) {
                BlockPos at = cell.target();
                if (!level.hasChunkAt(at) || !level.hasChunkAt(at.above())
                        || !level.hasChunkAt(at.below())) {
                    status(level, worker, "Нужен загруженный участок шахты");
                    return false;
                }
                if (!level.getFluidState(at).isEmpty()) {
                    status(level, worker, "Вода или лава в слое шахты: проходка остановлена");
                    return false;
                }
            }
            if (layer > 0 && level.getBlockState(ladderCell).isAir()) {
                var route = KingdomMineStructureWork.ladderAt(level, npc, worker, area, ladderCell);
                if (route != KingdomMineStructureWork.Result.READY) {
                    status(level, worker, route == KingdomMineStructureWork.Result.BUILT
                            ? "Продлевает лестницу спуска"
                            : route == KingdomMineStructureWork.Result.NEED_MATERIAL
                                ? "Нужны лестницы на складе сырья"
                                : route == KingdomMineStructureWork.Result.WALKING
                                    ? "Несёт лестницы к спуску"
                                    : route == KingdomMineStructureWork.Result.NEED_TOOL
                                        ? "Нужен инструмент для стены лестницы"
                                        : "Спуск: " + KingdomMineStructureWork.lastReason());
                    if (route == KingdomMineStructureWork.Result.BUILT) return true;
                    // A refused wall must not stop the excavation: the miner
                    // digs the layer and tries the ladder again.
                    if (pauses(route)) return false;
                }
            }
            for (KingdomMineGalleryPlan.Cell cell : cells) {
                BlockPos target = cell.target();
                if (!level.hasChunkAt(target)) {
                    status(level, worker, "Нужен загруженный участок шахты");
                    return false;
                }
                BlockState state = level.getBlockState(target);
                if (cleared(area, layer, target, state)) continue;
                BlockPos approach = approach(level, npc, target, cell.approach());
                if (approach == null) {
                    status(level, worker, "Нет безопасного места для добычи: " + target.toShortString());
                    // Do not block the rest of the same layer on one inaccessible cell.
                    // The layer completion check below still prevents skipping it.
                    continue;
                }
                if(!KingdomMineTunnelWork.reservations(level).acquire(worker.dimension,mine,target,worker.entityId,level.getGameTime()))continue;
                // An open vertical cut is not a roofed gallery. Never call the
                // tunnel support builder here. Native TFC break/collapse events
                // still run in KingdomActionEngine; closed roofs fail closed.
                var safety = KingdomMineSupportSafety.inspect(level, target);
                if (safety == KingdomMineSupportSafety.Result.UNLOADED) {
                    status(level, worker, "Нужен загруженный участок шахты");
                    return false;
                }
                if (safety != KingdomMineSupportSafety.Result.SAFE
                        && !(safety == KingdomMineSupportSafety.Result.NEEDS_HORIZONTAL_BEAM
                            && openShaftColumn(area,target,level::getBlockState)
                            && level.canSeeSky(new BlockPos(target.getX(),area.surfaceY()+1,target.getZ())))) {
                    status(level, worker, "Ствол: над породой не расчищена вертикальная проходка");
                    return false;
                }
                // The tool of the resident: the ground wants a shovel, the
                // rock and the ore want a pickaxe.
                var needed = KingdomMineTools.required(state);
                if (needed == KingdomMineTools.Tool.BLOCKED) {
                    status(level, worker, "Неподходящий блок для проходки: " + name(state));
                    return false;
                }
                if (!KingdomMineTools.equip(level, npc, worker, needed)) {
                    status(level, worker, needed == KingdomMineTools.Tool.SHOVEL
                        ? "Нужна лопата для грунта на складе сырья"
                        : "Нужна кирка для камня на складе сырья");
                    return false;
                }
                if (!KingdomMineWork.safeToBreak(level, target, worker)) {
                    status(level, worker, "Проходка остановлена: опасная или защищённая порода");
                    return false;
                }
                // The miner must stand next to the block and on solid ground.
                if (!standing(level, approach)) {
                    status(level, worker, "Нет безопасного места для добычи: " + approach.toShortString());
                    return false;
                }
                if (npc.distanceToSqr(approach.getX() + 0.5, approach.getY(),
                        approach.getZ() + 0.5) > REACH_SQR) {
                    var movement = KingdomActionEngine.navigate(level, npc, approach, 0.75);
                    status(level, worker, movement.message());
                    return false;
                }
                // The pathfinder stops within a tolerance. The real eye can
                // still be blocked even though the centre of the stance is clear.
                if(KingdomActionEngine.visibleMiningFace(level,npc,npc.getEyePosition(),target)==null){
                    npc.getMoveControl().setWantedPosition(approach.getX()+.5,approach.getY(),approach.getZ()+.5,.55);
                    status(level,worker,"Уточняет рабочую позицию у блока "+target.toShortString());
                    return false;
                }
                ItemStack tool = KingdomActionEngine.toolOf(npc, worker, needed);
                if (tool.isEmpty()) {
                    status(level, worker, "Нет исправного инструмента в сумке жителя");
                    return false;
                }
                var outcome = KingdomActionEngine.breakBlock(level, npc, worker, target, tool);
                if (!outcome.done()) {
                    status(level, worker, outcome.message());
                    return false;
                }
                KingdomMineTunnelWork.reservations(level).release(worker.entityId);
                KingdomNpcData.get(level.getServer()).setDirty();
                KingdomResidentDevelopment.get(level.getServer())
                        .award(worker.entityId, "mining", 1);
                status(level, worker, "Добывает " + name(state) + " на глубине Y=" + target.getY());
                return true;
            }
            // Native callbacks may change an earlier cell (e.g. falling debris).
            // Re-read all positions before committing the downward transition.
            if (!complete(area, layer, level::getBlockState)) {
                status(level, worker, "Слой не закончен: нет доступной позиции для оставшихся блоков");
                return false;
            }
            // The surface cap needs no ladder: its supporting side wall may
            // not exist above ground. Descending layers extend the real ladder.
            if (layer == 0) {settings.advanceShaftLayer(mine,1);return false;}
            // The layer is clear: the descent gets its ladder and its deck.
            BlockPos descent = KingdomMineCentralShaftPlan.descent(area, layer);
            if (descent == null || !level.hasChunkAt(descent)) {
                status(level, worker, "Нужен загруженный участок спуска");
                return false;
            }
            if (descent != null) {
                var ladder = KingdomMineStructureWork.ladderAt(level, npc, worker, area, descent);
                if (ladder == KingdomMineStructureWork.Result.BUILT) {
                    KingdomNpcData.get(level.getServer()).setDirty();
                    status(level, worker, "Устанавливает лестницу на глубине " + layer);
                    return true;
                }
                if (ladder != KingdomMineStructureWork.Result.READY) {
                    status(level, worker, ladder == KingdomMineStructureWork.Result.NEED_MATERIAL
                        ? "Нужны лестницы на складе сырья"
                        : ladder == KingdomMineStructureWork.Result.WALKING
                            ? "Идёт за лестницами"
                            : ladder == KingdomMineStructureWork.Result.NEED_TOOL
                                ? "Нужен инструмент для стены лестницы"
                                : "Спуск без лестницы: "
                                    + KingdomMineStructureWork.lastReason());
                    // A finished layer cannot advance until the physical
                    // descent is installed. Never strand the miner below it.
                    return false;
                }
                // A full wooden floor with the ladder opening, as in the
                // accepted player-built reference. If another horizon follows,
                // cut two further layers first so the floor cannot seal the
                // miner out of the lower work area or remove its headroom.
                int deckDepth=KingdomMineStructurePlan.deckDueAt(layer,maxDepth);
                for (BlockPos deck : KingdomMineStructurePlan.shaftDeck(area,deckDepth)) {
                    if(!level.hasChunkAt(deck)){
                        status(level,worker,"Нужен загруженный участок настила");
                        return false;
                    }
                    var plank = KingdomMineStructureWork.plankAt(level, npc, worker, area, deck);
                    if (plank == KingdomMineStructureWork.Result.BUILT) {
                        KingdomNpcData.get(level.getServer()).setDirty();
                        status(level, worker, "Укладывает настил этажа на глубине " + deckDepth);
                        return true;
                    }
                    if (plank != KingdomMineStructureWork.Result.READY) {
                        status(level, worker, switch (plank) {
                            case NEED_MATERIAL -> "Нужны доски для настила на складе сырья";
                            case WALKING -> "Идёт за досками для настила";
                            case NEED_TOOL -> "Нужен инструмент, чтобы расчистить клетку настила";
                            default -> "Невозможно уложить настил спуска: "
                                + KingdomMineStructureWork.lastReason();
                        });
                        return false;
                    }
                }
            }
            if(KingdomMineStructurePlan.deckDueAt(layer,maxDepth)==KingdomMineSettings.LEVEL_INTERVAL){
                // A rim cell that hangs over a slope has no face for a board:
                // the edge of the entrance is built where the ground holds it
                // and the hole in the rim never stops the excavation.
                var hanging=new java.util.HashSet<BlockPos>();
                for(BlockPos rim:KingdomMineStructurePlan.surfaceRim(area)){
                    var result=KingdomMineStructureWork.plankAt(level,npc,worker,area,rim);
                    if(result==KingdomMineStructureWork.Result.UNSUPPORTED){
                        hanging.add(rim);continue;
                    }
                    if(result!=KingdomMineStructureWork.Result.READY){
                        status(level,worker,result==KingdomMineStructureWork.Result.BUILT
                            ?"Обустраивает деревянный край входа"
                            :result==KingdomMineStructureWork.Result.NEED_MATERIAL
                                ?"Нужны доски для входа"
                                :result==KingdomMineStructureWork.Result.WALKING
                                    ?"Идёт строить вход"
                                    :"Вход: "+KingdomMineStructureWork.lastReason());
                        return result==KingdomMineStructureWork.Result.BUILT;
                    }
                }
                for(BlockPos rim:KingdomMineStructurePlan.surfaceRim(area)){
                    if(hanging.contains(rim))continue;
                    var result=KingdomMineStructureWork.fenceAt(level,npc,worker,rim.above());
                    if(result!=KingdomMineStructureWork.Result.READY){
                        status(level,worker,result==KingdomMineStructureWork.Result.BUILT
                            ?"Устанавливает ограждение входа"
                            :result==KingdomMineStructureWork.Result.NEED_MATERIAL
                                ?"Нужен деревянный забор на складе сырья"
                                :result==KingdomMineStructureWork.Result.WALKING
                                    ?"Идёт устанавливать ограждение"
                                    :"Ограждение: "+KingdomMineStructureWork.lastReason());
                        return result==KingdomMineStructureWork.Result.BUILT;
                    }
                }
            }
            settings.advanceShaftLayer(mine,layer+1);
            if(layer<maxDepth)return false;
        }
        status(level, worker, "Все слои шахты пройдены");
        return false;
    }

    /**
     * Whether the work pauses after a refused structure.
     *
     * <p>Only the shortage of the material, the walk to the depot and the
     * missing tool pause the excavation. A refused wall must not stop the
     * miner: it digs the layer and tries the ladder again.
     */
    static boolean pauses(KingdomMineStructureWork.Result route) {
        return route == KingdomMineStructureWork.Result.NEED_MATERIAL
            || route == KingdomMineStructureWork.Result.WALKING
            || route == KingdomMineStructureWork.Result.NEED_TOOL;
    }

    static boolean complete(KingdomMineSettings.Shaft area, int layer,
                            java.util.function.Function<BlockPos, BlockState> world) {
        boolean result = true;
        for (var cell : KingdomMineCentralShaftPlan.layer(area, layer)) {
            BlockState state = world.apply(cell.target());
            result &= state.getFluidState().isEmpty() && cleared(area, layer, cell.target(), state);
        }
        return result;
    }

    static boolean cleared(KingdomMineSettings.Shaft area, int layer,
                           BlockPos at, BlockState state) {
        if (state.isAir()) return true;
        BlockPos descent = KingdomMineCentralShaftPlan.descent(area, layer);
        if (at.equals(descent) && state.is(Blocks.LADDER)
                && (state.getValue(LadderBlock.FACING) == Direction.NORTH
                    || state.getValue(LadderBlock.FACING) == Direction.EAST)) return true;
        // Retain already installed landings from old saves. Only the planned
        // floor at a completed horizon counts as the new deck.
        if (KingdomMineStructureWork.isDeckBlock(state)
                && (KingdomMineStructurePlan.shaftDeckCell(area,layer,at)
                    ||at.equals(descent.east())||at.equals(descent.north())))return true;
        // Legacy beams are not ore. Do not silently destroy player buildings.
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        return id.startsWith("tfc:wood/vertical_support/")
                || KingdomMineSupportSafety.isTfcHorizontalSupport(state);
    }

    private static boolean standing(ServerLevel level, BlockPos at) {
        if (!level.hasChunkAt(at) || !level.hasChunkAt(at.above())
                || !level.hasChunkAt(at.below())) return false;
        return KingdomMineMaintenance.passable(level.getBlockState(at))
                && KingdomMineMaintenance.passable(level.getBlockState(at.above()))
                && level.getFluidState(at).isEmpty() && level.getFluidState(at.above()).isEmpty()
                && level.getBlockState(at.below()).isFaceSturdy(level, at.below(), Direction.UP);
    }

    private static BlockPos approach(ServerLevel level, Villager npc, BlockPos target,
                                     BlockPos planned) {
        List<BlockPos> candidates=stanceCandidates(npc.blockPosition(),planned,target);
        // Never dig away the floor under the miner's feet. The first cut can
        // use an adjacent surface square, and resumed/cave layers can route
        // around their missing serpentine predecessor.
        return candidates.stream().filter(at -> !at.below().equals(target))
                .filter(at -> standing(level, at))
                .filter(at -> {
                    Vec3 eye = new Vec3(at.getX()+.5, at.getY()+npc.getEyeHeight(), at.getZ()+.5);
                    if(at.equals(npc.blockPosition())
                            &&KingdomActionEngine.visibleMiningFace(level,npc,npc.getEyePosition(),target)!=null)
                        return true;
                    return KingdomActionEngine.visibleMiningFace(level,npc,eye,target)!=null;
                })
                .sorted(java.util.Comparator.comparingDouble(at -> npc.distanceToSqr(at.getX()+.5,at.getY(),at.getZ()+.5)))
                .filter(at -> npc.distanceToSqr(at.getX()+.5, at.getY(), at.getZ()+.5) <= REACH_SQR
                        || KingdomActionEngine.reaches(npc.getNavigation().createPath(at, 0),at))
                .findFirst().orElse(null);
    }

    static List<BlockPos> stanceCandidates(BlockPos current,BlockPos planned,BlockPos target){
        java.util.LinkedHashSet<BlockPos> candidates=new java.util.LinkedHashSet<>();
        candidates.add(current);
        candidates.add(planned);
        // A cell left isolated by an already-cleared serpentine row may not
        // have a cardinal ray. Try every real nearby floor stance; the live
        // collision, face visibility, reach and path checks below still gate it.
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            if(dx==0&&dz==0)continue;
            BlockPos at=target.offset(dx,0,dz);
            candidates.add(at);candidates.add(at.above());
        }
        return List.copyOf(candidates);
    }

    /** A vertical cut has no natural roof above the target. Existing
     * ladder/deck infrastructure is allowed, but never a natural overhang.
     * This only selects the native excavation path; it does not cancel
     * TFC collapse events or bypass the owner/tool/liquid checks. */
    static boolean openShaftColumn(KingdomMineSettings.Shaft area,BlockPos target,
                                    java.util.function.Function<BlockPos,BlockState> world) {
        if(area==null||target==null||!area.contains(target)||target.getY()>area.surfaceY())return false;
        for(int y=target.getY()+1;y<=area.surfaceY()+1;y++){
            BlockPos pos=new BlockPos(target.getX(),y,target.getZ());
            BlockState state=world.apply(pos);
            if(state.isAir())continue;
            int depth=area.surfaceY()-y;
            if(depth>0){
                BlockPos descent=KingdomMineCentralShaftPlan.descent(area,depth);
                if(pos.equals(descent)&&state.is(Blocks.LADDER))continue;
                if(KingdomMineStructurePlan.shaftDeckCell(area,depth,pos)
                        &&KingdomMineStructureWork.isDeckBlock(state))continue;
            }
            return false;
        }
        return true;
    }

    /** Whether a planned shaft cell already contains constructed access. */
    static boolean completedStructure(KingdomMineSettings.Shaft area, int layer,
                                      BlockPos target, BlockState state) {
        if (area == null || target == null || state == null) return false;
        BlockPos descent = KingdomMineCentralShaftPlan.descent(area, layer);
        // The supports of TFC are the finished structures of the mine: the
        // plan never digs them out again.
        String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(state.getBlock()).toString();
        if (id.startsWith("tfc:wood/vertical_support/")
                || id.startsWith("tfc:wood/horizontal_support/")) return true;
        return (target.equals(descent)
                && state.is(net.minecraft.world.level.block.Blocks.LADDER))
            || ((target.equals(descent.east())
                    ||KingdomMineStructurePlan.shaftDeckCell(area,layer,target))
                && KingdomMineStructureWork.isDeckBlock(state));
    }

    /** The diagnosis of the work, written only when it changes. */
    private static void status(ServerLevel level, KingdomNpcData.Worker worker, String next) {
        if (next.equals(worker.mineStatus)) return;
        worker.mineStatus = next;
        KingdomNpcData.get(level.getServer()).setDirty();
    }
}
