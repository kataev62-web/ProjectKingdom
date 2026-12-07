package ru.projectkingdom.npc;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.DirectionalPlaceContext;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Server-authoritative, shared survival construction step for players and NPCs.
 * One step = one existing plan cell; real storage provides one actual ItemStack.
 * Never force-load chunks or create materials, currency, or unregistered blocks.
 */
public final class KingdomConstructionWork {
    private KingdomConstructionWork() {}

    public enum Result {
        PLACED("Блок поставлен"),
        ALREADY_PRESENT("Блок уже построен; прогресс учтён"),
        COMPLETED("Здание завершено"),
        NO_PROJECT("Чертёж не найден"),
        NO_MARKER("Нет чертёжного стола или строительной кафедры"),
        NO_DEPOT("Поставь сундук или бочку рядом с чертёжным столом"),
        UNLOADED("Чанк стройки не загружен"),
        NO_RIGHTS("Нет права строительства на этом участке"),
        OBSTACLE("Мешает существующий блок"),
        NO_MATERIALS("На складе нет нужного материала"),
        INVALID_BLOCK("Материал из чертежа недоступен"),
        CANCELLED("Стройка отменена");

        private final String message;
        Result(String message) { this.message = message; }
        public String message() { return message; }
    }

    public record Step(Result result, BlockPos target, String material) {
        public boolean advanced() {
            return result == Result.PLACED || result == Result.ALREADY_PRESENT;
        }
    }

    public static Step next(MinecraftServer server, KingdomConstructionData.Project project) {
        if (project == null) return new Step(Result.NO_PROJECT, null, "");
        var design = KingdomConstructionPlans.resolve(server, project.design());
        if (design == null) return new Step(Result.INVALID_BLOCK, null, "");
        var blocks = design.blocks();
        int index = KingdomConstructionData.get(server).progress(project.id());
        if (index >= blocks.size()) return new Step(Result.COMPLETED, null, "");
        var cell = blocks.get(index);
        return new Step(Result.PLACED,
            new BlockPos(project.x() + cell.x(), project.y() + cell.y(), project.z() + cell.z()),
            cell.material());
    }

    public static Step placeNext(MinecraftServer server, ServerLevel level,
                                 KingdomConstructionData.Project project) {
        return placeNext(server,level,project,null);
    }

    /** Supplied material is the NPC's persisted, physically extracted one-item cargo. */
    static Step placeNext(MinecraftServer server, ServerLevel level,
                          KingdomConstructionData.Project project, Container suppliedMaterial) {
        Step next = next(server, project);
        if (next.result() != Result.PLACED) return next;
        if (project.status() == KingdomConstructionData.Status.CANCELLED)
            return new Step(Result.CANCELLED, next.target(), next.material());
        if (!project.dimension().equals(level.dimension().location().toString()))
            return new Step(Result.UNLOADED, next.target(), next.material());

        BlockPos marker = KingdomConstructionData.get(server).marker(project);
        if (!KingdomConstructionMarkers.isMarker(level, marker))
            return new Step(Result.NO_MARKER, next.target(), next.material());
        BlockPos target = next.target();
        if (target.getY() < level.getMinBuildHeight() || target.getY() >= level.getMaxBuildHeight()
                || !level.hasChunkAt(target))
            return new Step(Result.UNLOADED, target, next.material());
        if (!KingdomConstructionAccess.canBuild(server, level, target, project.owner()))
            return new Step(Result.NO_RIGHTS, target, next.material());

        net.minecraft.world.level.block.state.BlockState desired;
        try {
            desired = KingdomBlockStateCodec.parse(next.material());
        } catch (IllegalArgumentException error) {
            return new Step(Result.INVALID_BLOCK, target, next.material());
        }
        if (!KingdomBlockStateCodec.buildable(desired))
            return new Step(Result.INVALID_BLOCK, target, next.material());
        var block = desired.getBlock();
        if (level.getBlockState(target).equals(desired)) {
            advance(server, project);
            return new Step(Result.ALREADY_PRESENT, target, next.material());
        }
        BlockState occupying = level.getBlockState(target);
        // A schematic may specify a different facing for a block already in place.
        // Updating the state in situ preserves the actual item and avoids free drops.
        if (occupying.is(desired.getBlock())) {
            if (occupying.hasBlockEntity() || !desired.canSurvive(level, target)
                    || !level.setBlock(target, desired, 3)
                    || !level.getBlockState(target).equals(desired))
                return new Step(Result.OBSTACLE, target, next.material());
            advance(server, project);
            return new Step(Result.ALREADY_PRESENT, target, next.material());
        }
        if (!occupying.isAir() && !canClearObstacle(level, target, occupying))
            return new Step(Result.OBSTACLE, target, next.material());

        Container depot = suppliedMaterial!=null?suppliedMaterial:depot(level, marker, project.owner());
        if (depot == null) return new Step(Result.NO_DEPOT, target, next.material());
        Item item = block.asItem();
        int slot = -1;
        for (int i = 0; i < depot.getContainerSize(); i++) {
            var stack = depot.getItem(i);
            if (!stack.isEmpty() && stack.is(item) && depot.canTakeItem(depot, i, stack)) {
                slot = i;
                break;
            }
        }
        if (slot < 0) return new Step(Result.NO_MATERIALS, target, next.material());

        // The world and the inventory are mutated together on the single server thread.
        // Only clear the *next planned cell*, inside the verified construction claim.
        // Never clear protected blocks, inventories, tile entities or unbreakable blocks.
        // Check stock BEFORE demolition so missing supplies cannot strip a site.
        if (!occupying.isAir()) {
            if (!level.destroyBlock(target, true) || !level.getBlockState(target).isAir())
                return new Step(Result.OBSTACLE, target, next.material());
        }
        if (!desired.canSurvive(level, target))
            return new Step(Result.OBSTACLE, target, next.material());
        // Invoke the item's native placement path: mod blocks retain their placement,
        // support and collision rules and onPlace/setPlacedBy hooks. A copied stack is
        // consumed by BlockItem; the real depot/cargo is charged only on verified success.
        ItemStack material = depot.getItem(slot).copyWithCount(1);
        var properties=new net.minecraft.nbt.CompoundTag();
        for(var property:desired.getProperties())
            properties.putString(property.getName(),propertyValue(desired,property));
        material.addTagElement("BlockStateTag",properties);
        boolean changed = block.asItem() instanceof BlockItem nativeItem
            && nativeItem.place(new DirectionalPlaceContext(level,target,Direction.DOWN,
                material,Direction.UP)).consumesAction();
        if (!changed || !level.getBlockState(target).equals(desired)) {
            // Refused placement never consumes the actual material. Remove only this
            // attempted block, without drops, so a rewritten state cannot mint goods.
            if (!level.getBlockState(target).isAir()) {
                net.minecraft.world.Clearable.tryClear(level.getBlockEntity(target));
                level.setBlock(target, Blocks.AIR.defaultBlockState(), 3);
            }
            return new Step(Result.OBSTACLE, target, next.material());
        }
        ItemStack charged = depot.removeItem(slot, 1);
        if(charged.isEmpty()) {
            level.setBlock(target, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
            return new Step(Result.NO_MATERIALS,target,next.material());
        }
        depot.setChanged();
        advance(server, project);
        return new Step(Result.PLACED, target, next.material());
    }

    /** Safe site clearance shared by an NPC and the hand-held builder's hammer. */
    public static boolean canClearObstacle(ServerLevel level, BlockPos pos, BlockState state) {
        if (state.isAir() || state.hasBlockEntity() || state.getDestroySpeed(level, pos) < 0)
            return false;
        if (state.is(Blocks.LECTERN) || state.is(KingdomConstructionRegistry.DRAFTING_TABLE.get()))
            return false;
        // Block entities are excluded above; all other clearance is restricted to
        // cells of an authorised, loaded construction project by placeNext().
        return state.getFluidState().isEmpty();
    }

    private static <T extends Comparable<T>> String propertyValue(BlockState state,
            net.minecraft.world.level.block.state.properties.Property<T> property) {
        return property.getName(state.getValue(property));
    }

    /** Only a loaded and authorised adjacent depot can supply this order. */
    static Container depot(ServerLevel level,BlockPos marker,java.util.UUID owner) {
        BlockPos pos=depotPosition(level,marker,owner);
        return pos==null?null:(Container)level.getBlockEntity(pos);
    }
    /** The depot that stands next to the marker of the site; the engine needs it to deliver. */
    public static BlockPos depotPosition(ServerLevel level,BlockPos marker,java.util.UUID owner) {
        var rights=KingdomTerritories.get(level.getServer());
        for(Direction direction:Direction.Plane.HORIZONTAL) {
            BlockPos adjacent=marker.relative(direction);
            if(level.hasChunkAt(adjacent)&&rights.usable(level,adjacent,owner,"raw")
                    &&level.getBlockEntity(adjacent) instanceof Container)return adjacent;
        }
        return null;
    }

    private static void advance(MinecraftServer server, KingdomConstructionData.Project project) {
        var design = KingdomConstructionPlans.resolve(server, project.design());
        if (design == null) return;
        KingdomConstructionData.get(server).advance(project.id(), 1, design.blocks().size());
    }

}
