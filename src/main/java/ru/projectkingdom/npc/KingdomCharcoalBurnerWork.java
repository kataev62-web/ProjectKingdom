package ru.projectkingdom.npc;

import java.lang.reflect.Method;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.fml.ModList;

/**
 * Physical charcoal burning of TFC.
 *
 * <p>The burner really fills a real {@code tfc:log_pile} with real logs and
 * lights it with the native TFC routine. TFC itself turns the burning pile
 * into a real {@code tfc:charcoal_pile}, and every layer of that pile gives
 * exactly one real charcoal when the resident breaks it with a real tool.
 * No charcoal is ever created by the mod.
 */
public final class KingdomCharcoalBurnerWork {
    private KingdomCharcoalBurnerWork() {}
    private static final String LOG_PILE = "tfc:log_pile";
    private static final String BURNING_PILE = "tfc:burning_log_pile";
    private static final String CHARCOAL_PILE = "tfc:charcoal_pile";
    private static final String HELPERS = "net.dries007.tfc.util.Helpers";
    private static final String BURNING_BLOCK = "net.dries007.tfc.common.blocks.devices.BurningLogPileBlock";
    private static final TagKey<net.minecraft.world.item.Item> LOGS = TagKey.create(Registries.ITEM,
            new ResourceLocation("tfc", "log_pile_logs"));
    /** A pile of this many logs burns into a useful amount of charcoal. */
    private static final int FILL = 8;

    /** The real log pile of the charcoal burner. */
    public static boolean isLogPile(ServerLevel level, KingdomNpcData.Worker w) {
        if (level == null || w == null || !"charcoal_burner".equals(w.job) || !w.hasWorkstation) return false;
        if (!level.dimension().location().toString().equals(w.dimension)) return false;
        BlockPos pos = new BlockPos(w.workX, w.workY, w.workZ);
        if (!level.hasChunkAt(pos)) return false;
        String id = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString();
        return LOG_PILE.equals(id) || BURNING_PILE.equals(id) || CHARCOAL_PILE.equals(id);
    }

    public static boolean tick(ServerLevel level, Villager npc, KingdomNpcData.Worker w) {
        if (!KingdomProfessionWork.engaged(level, w, null)) return false;
        if (!ModList.get().isLoaded("tfc")) return false;
        Container raw = KingdomProfessionWork.source(level, w);
        Container finished = KingdomProfessionWork.destination(level, w);
        if (raw == null || finished == null) return false;
        BlockPos station = new BlockPos(w.workX, w.workY, w.workZ);
        if (!level.hasChunkAt(station)) return false;
        String id = BuiltInRegistries.BLOCK.getKey(level.getBlockState(station).getBlock()).toString();
        // 1: the real charcoal reaches the real finished warehouse.
        if (KingdomProfessionWork.deliver(level, npc, w, finished, KingdomProfessionWork::tool)) return true;
        // 2: a real charcoal pile is broken with a real tool. Every layer of the
        // pile gives exactly one real charcoal through the native block rule.
        if (CHARCOAL_PILE.equals(id)) {
            if (!KingdomProfessionWork.borrowTool(level, npc, w, raw, KingdomCharcoalBurnerWork::tool)) return false;
            var outcome = KingdomActionEngine.breakBlock(level, npc, w, station, w.fieldTool);
            if (outcome.done()) { w.skillXp++; KingdomNpcData.get(level.getServer()).setDirty(); return true; }
            return false;
        }
        // 3: a burning pile is left to the native TFC burning time.
        if (BURNING_PILE.equals(id)) return false;
        if (!LOG_PILE.equals(id)) return false;
        BlockEntity pile = level.getBlockEntity(station);
        if (pile == null) return false;
        // 4: real logs are carried into the real log pile.
        ItemStack carried = log(w.fieldInventory);
        if (carried == null) {
            ItemStack taken = takeLog(raw);
            if (taken.isEmpty()) return false;
            // The real charcoal is the cargo of the enterprise.
            KingdomProfessionWork.markCargo(w, taken);
            NpcFieldWork.put(w, taken);
            return true;
        }
        if (npc.distanceToSqr(station.getX() + 0.5, station.getY() + 0.5, station.getZ() + 0.5) > 6.25) {
            npc.getNavigation().moveTo(station.getX() + 0.5, station.getY(), station.getZ() + 0.5, 0.8);
            return false;
        }
        int placed = logCount(pile);
        if (placed < FILL) {
            ItemStack one = carried.copyWithCount(1);
            if (!insertOne(pile, one)) return false;
            carried.shrink(1);
            if (carried.isEmpty()) w.fieldInventory.remove(w.fieldInventory.indexOf(carried));
            KingdomNpcData.get(level.getServer()).setDirty();
            return true;
        }
        // 5: the filled pile is lit by the native TFC routine.
        return light(level, station);
    }

    /** A real log of the resident's bag. */
    private static ItemStack log(java.util.List<ItemStack> carried) {
        for (ItemStack stack : carried) if (!stack.isEmpty() && stack.is(LOGS)) return stack;
        return null;
    }

    /** One real log leaves the real raw warehouse. */
    private static ItemStack takeLog(Container raw) {
        for (int slot = 0; slot < raw.getContainerSize(); slot++) {
            ItemStack stock = raw.getItem(slot);
            if (stock.isEmpty() || !stock.is(LOGS) || !raw.canTakeItem(raw, slot, stock)) continue;
            return raw.removeItem(slot, 1);
        }
        return ItemStack.EMPTY;
    }

    /** The native TFC insertion of one item into a block entity inventory. */
    private static boolean insertOne(BlockEntity be, ItemStack stack) {
        if (be == null || stack == null || stack.isEmpty()) return false;
        try {
            Class<?> helpers = Class.forName(HELPERS);
            Method insert = helpers.getMethod("insertOne", Optional.class, ItemStack.class);
            return Boolean.TRUE.equals(insert.invoke(null, Optional.of(be), stack));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            return false;
        }
    }

    /** The number of real logs inside the real pile. */
    private static int logCount(BlockEntity be) {
        try {
            Object value = be.getClass().getMethod("logCount").invoke(be);
            return value instanceof Number number ? number.intValue() : 0;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            return 0;
        }
    }

    /** The native TFC ignition of the real pile. */
    private static boolean light(ServerLevel level, BlockPos pos) {
        try {
            Class<?> block = Class.forName(BURNING_BLOCK);
            block.getMethod("lightLogPile", Level.class, BlockPos.class).invoke(null, level, pos);
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            return false;
        }
    }

    /** The tools that really break a charcoal pile. */
    private static boolean tool(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return stack.getItem() instanceof net.minecraft.world.item.ShovelItem
                || stack.getItem() instanceof net.minecraft.world.item.AxeItem
                || stack.getItem() instanceof net.minecraft.world.item.PickaxeItem;
    }
}
