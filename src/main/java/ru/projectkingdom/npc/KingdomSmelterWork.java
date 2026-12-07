package ru.projectkingdom.npc;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler.FluidAction;
import net.minecraftforge.fluids.capability.IFluidHandlerItem;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.items.IItemHandlerModifiable;

/**
 * Physical smelting of TFC.
 *
 * <p>The smelter works with the real {@code tfc:blast_furnace} of TFC: it
 * places a real tuyere in the tuyere slot, hands the real ore, the real
 * flux and the real fuel to the native lists of the real furnace, lights
 * the furnace with the native TFC routine and finally pours the real
 * molten metal of the furnace into a real mold. No metal is ever created by
 * the mod: the blast furnace of TFC alone performs the smelting.
 */
public final class KingdomSmelterWork {
    private KingdomSmelterWork() {}
    private static final String FURNACE = "tfc:blast_furnace";
    private static final String MOLD = "net.dries007.tfc.common.capabilities.MoldLike";
    private static final TagKey<net.minecraft.world.item.Item> TUYERES = TagKey.create(Registries.ITEM,
            new ResourceLocation("tfc", "tuyeres"));
    private static final TagKey<net.minecraft.world.item.Item> FLUX = TagKey.create(Registries.ITEM,
            new ResourceLocation("tfc", "flux"));
    private static final TagKey<net.minecraft.world.item.Item> FUEL = TagKey.create(Registries.ITEM,
            new ResourceLocation("tfc", "blast_furnace_fuel"));

    /** The real blast furnace of the smelter. */
    public static boolean isFurnace(ServerLevel level, KingdomNpcData.Worker w) {
        if (level == null || w == null || !"smelter".equals(w.job) || !w.hasWorkstation) return false;
        if (!level.dimension().location().toString().equals(w.dimension)) return false;
        BlockPos pos = new BlockPos(w.workX, w.workY, w.workZ);
        if (!level.hasChunkAt(pos)) return false;
        return FURNACE.equals(BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString());
    }

    public static boolean tick(ServerLevel level, Villager npc, KingdomNpcData.Worker w) {
        if (!KingdomProfessionWork.engaged(level, w, null)) return false;
        if (!ModList.get().isLoaded("tfc")) return false;
        Container raw = KingdomProfessionWork.source(level, w);
        Container finished = KingdomProfessionWork.destination(level, w);
        if (raw == null || finished == null) return false;
        BlockPos station = new BlockPos(w.workX, w.workY, w.workZ);
        if (!level.hasChunkAt(station)) return false;
        if (!FURNACE.equals(BuiltInRegistries.BLOCK.getKey(level.getBlockState(station).getBlock()).toString()))
            return false;
        BlockEntity furnace = level.getBlockEntity(station);
        if (furnace == null) return false;
        // 1: the real cast of the smelter reaches the real finished warehouse.
        if (KingdomProfessionWork.deliver(level, npc, w, finished, KingdomProfessionWork::tool)) return true;
        // 2: the real tuyere is placed in the real tuyere slot of the furnace.
        if (!hasTuyere(furnace)) {
            ItemStack tuyere = take(raw, stack -> stack.is(TUYERES));
            if (tuyere.isEmpty()) return false;
            if (!insertTuyere(furnace, tuyere)) { NpcFieldWork.put(w, tuyere); return false; }
            return true;
        }
        // 3: the real ore, the real flux and the real fuel are handed to the
        // native lists of the real furnace of TFC.
        if (needsLoad(furnace)) {
            ItemStack peek = peek(raw, KingdomSmelterWork::loadable);
            if (peek.isEmpty()) return false;
            // The real furnace of TFC keeps its stock only when it has its own
            // chimney: without it the capacity of the furnace is zero and TFC
            // throws the stock out of the furnace. The smelter does not empty
            // the warehouse of his employer into such a furnace.
            if (!accepts(furnace, listOf(peek))) return false;
            ItemStack item = take(raw, KingdomSmelterWork::loadable);
            if (item.isEmpty()) return false;
            if (!insertNative(furnace, item)) {
                // The native loader refused the item: it stays in the bag of
                // the smelter and no goods are ever lost.
                NpcFieldWork.put(w, item);
                return false;
            }
            return true;
        }
        // 4: the furnace is lit by the native TFC routine.
        if (!light(furnace, station, level)) return false;
        // 5: the real molten metal is poured into a real mold.
        return pour(level, w, raw, finished, station, furnace);
    }

    /** Only the real stock of the furnace is loaded: tuyere, flux, fuel and ore. */
    private static boolean loadable(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (stack.is(TUYERES) || stack.is(FLUX) || stack.is(FUEL)) return true;
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        return id.startsWith("tfc:ore/");
    }

    /** One real item leaves the real raw warehouse. */
    private static ItemStack take(Container raw, java.util.function.Predicate<ItemStack> accept) {
        if (raw == null) return ItemStack.EMPTY;
        for (int slot = 0; slot < raw.getContainerSize(); slot++) {
            ItemStack stock = raw.getItem(slot);
            if (stock.isEmpty() || !accept.test(stock) || !raw.canTakeItem(raw, slot, stock)) continue;
            return raw.removeItem(slot, 1);
        }
        return ItemStack.EMPTY;
    }

    /** The real item that the smelter would take from the real raw warehouse. */
    private static ItemStack peek(Container raw, java.util.function.Predicate<ItemStack> accept) {
        if (raw == null) return ItemStack.EMPTY;
        for (int slot = 0; slot < raw.getContainerSize(); slot++) {
            ItemStack stock = raw.getItem(slot);
            if (stock.isEmpty() || !accept.test(stock) || !raw.canTakeItem(raw, slot, stock)) continue;
            return stock.copyWithCount(1);
        }
        return ItemStack.EMPTY;
    }

    /**
     * Whether the real furnace can really keep one more item of this list.
     *
     * <p>The capacity of the blast furnace of TFC is the height of its real
     * chimney times the capacity of one layer. A furnace without a chimney
     * holds nothing: TFC throws every item out of it.
     */
    private static boolean accepts(BlockEntity furnace, String list) {
        if (list == null) return false;
        int capacity = count(furnace, "getCapacity");
        if (capacity <= 0) return false;
        int used = switch (list) {
            case "inputStacks" -> count(furnace, "getInputCount");
            case "fuelStacks" -> count(furnace, "getFuelCount");
            default -> count(furnace, "getCatalystCount");
        };
        return used < capacity;
    }

    /**
     * The real list of the real furnace of TFC that takes this item.
     *
     * <p>TFC keeps the ore, the flux and the fuel of the blast furnace in its
     * own lists; the tuyere has its own slot. The smelter never invents a
     * stack: it puts the real item into the real list of the real furnace.
     */
    private static String listOf(ItemStack stack) {
        if (stack.is(FLUX)) return "catalystStacks";
        if (stack.is(FUEL)) return "fuelStacks";
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        return id.startsWith("tfc:ore/") ? "inputStacks" : null;
    }

    /**
     * The real item enters the real list of the real furnace of TFC.
     *
     * <p>TFC of this build does not pick up an item that lies on the ground:
     * the loader of the blast furnace is the list of the block entity itself.
     * The item is never lost: when the list refuses it, the item stays in the
     * bag of the smelter.
     */
    private static boolean insertNative(BlockEntity furnace, ItemStack item) {
        String list = listOf(item);
        if (list == null) return false;
        for (Class<?> type = furnace.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(list);
                field.setAccessible(true);
                Object value = field.get(furnace);
                if (!(value instanceof java.util.List<?> stacks)) continue;
                @SuppressWarnings("unchecked")
                java.util.List<ItemStack> target = (java.util.List<ItemStack>) stacks;
                target.add(item.copyWithCount(1));
                markForSync(furnace);
                return true;
            } catch (NoSuchFieldException ignored) {
            } catch (ReflectiveOperationException | RuntimeException ex) {
                return false;
            }
        }
        return false;
    }

    /** TFC must see the change of its own furnace. */
    private static void markForSync(BlockEntity furnace) {
        for (String name : new String[] { "markForSync", "markDirty" }) {
            try {
                furnace.getClass().getMethod(name).invoke(furnace);
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // The furnace of another build simply has no such routine.
            }
        }
        furnace.setChanged();
    }

    /** The inventory of a TFC device, reached through its own field. */
    private static IItemHandlerModifiable inventory(BlockEntity entity) {
        if (entity == null || !ModList.get().isLoaded("tfc")) return null;
        for (Class<?> type = entity.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField("inventory");
                field.setAccessible(true);
                Object value = field.get(entity);
                return value instanceof IItemHandlerModifiable handler ? handler : null;
            } catch (NoSuchFieldException ignored) {
            } catch (ReflectiveOperationException | RuntimeException ex) {
                return null;
            }
        }
        return null;
    }

    /** A real tuyere stands in the tuyere slot of the real furnace. */
    private static boolean hasTuyere(BlockEntity furnace) {
        IItemHandlerModifiable slots = inventory(furnace);
        if (slots == null || slots.getSlots() < 1) return false;
        return !slots.getStackInSlot(0).isEmpty();
    }

    /** The real tuyere is put into the real tuyere slot. */
    private static boolean insertTuyere(BlockEntity furnace, ItemStack tuyere) {
        IItemHandlerModifiable slots = inventory(furnace);
        if (slots == null || slots.getSlots() < 1) return false;
        if (!slots.getStackInSlot(0).isEmpty()) return false;
        try {
            Method valid = furnace.getClass().getMethod("isItemValid", int.class, ItemStack.class);
            if (!Boolean.TRUE.equals(valid.invoke(furnace, 0, tuyere))) return false;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            return false;
        }
        slots.setStackInSlot(0, tuyere.copyWithCount(1));
        furnace.setChanged();
        return true;
    }

    /** The real counts of the real furnace. */
    private static int count(BlockEntity furnace, String name) {
        try {
            Object value = furnace.getClass().getMethod(name).invoke(furnace);
            return value instanceof Number number ? number.intValue() : 0;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            return 0;
        }
    }

    /** The furnace still misses its own stock. */
    private static boolean needsLoad(BlockEntity furnace) {
        return count(furnace, "getFuelCount") <= 0
                || count(furnace, "getCatalystCount") <= 0
                || count(furnace, "getInputCount") <= 0;
    }

    /**
     * The native TFC ignition of the real furnace.
     *
     * <p>TFC lights the furnace itself as soon as the fuel is really there:
     * the routine returns true for a lit furnace and for a furnace that it has
     * just lit, and false for a furnace without fuel.
     */
    private static boolean light(BlockEntity furnace, BlockPos station, ServerLevel level) {
        try {
            furnace.getClass().getMethod("light", Level.class, BlockPos.class, BlockState.class)
                    .invoke(furnace, level, station, level.getBlockState(station));
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            return false;
        }
    }

    /** The real molten metal of the real furnace is poured into a real mold. */
    private static boolean pour(ServerLevel level, KingdomNpcData.Worker w, Container raw,
                                Container finished, BlockPos station, BlockEntity furnace) {
        IFluidHandler fluids = fluids(furnace);
        if (fluids == null) return false;
        FluidStack molten = fluids.drain(1024, FluidAction.EXECUTE);
        if (molten == null || molten.isEmpty()) return false;
        ItemStack mold = take(raw, stack -> isMold(stack));
        if (mold.isEmpty()) {
            // The real metal stays in the real furnace until a real mold exists.
            fluids.fill(molten, FluidAction.EXECUTE);
            return false;
        }
        if (!fill(mold, molten)) {
            fluids.fill(molten, FluidAction.EXECUTE);
            NpcFieldWork.put(w, mold);
            return false;
        }
        if (!KingdomResidentInventory.insert(finished, mold)) {
            NpcFieldWork.put(w, mold);
            return false;
        }
        finished.setChanged();
        w.skillXp++;
        KingdomNpcData.get(level.getServer()).setDirty();
        return true;
    }

    /** The real fluid tank of the real furnace. */
    private static IFluidHandler fluids(BlockEntity furnace) {
        for (Direction side : Direction.values()) {
            try {
                var capability = furnace.getCapability(
                        net.minecraftforge.common.capabilities.ForgeCapabilities.FLUID_HANDLER, side);
                var handler = capability == null ? null : capability.resolve().orElse(null);
                if (handler != null) return handler;
            } catch (RuntimeException ignored) {
                // The next side may still hold the real tank of the furnace.
            }
        }
        return null;
    }

    /** A real mold of TFC carries the real metal. */
    private static boolean isMold(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        try {
            Class<?> type = Class.forName(MOLD);
            Object mold = type.getMethod("get", ItemStack.class).invoke(null, stack);
            return mold != null;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            return false;
        }
    }

    /** The real molten metal enters the real mold. */
    private static boolean fill(ItemStack mold, FluidStack molten) {
        try {
            Class<?> type = Class.forName(MOLD);
            Object capability = type.getMethod("get", ItemStack.class).invoke(null, mold);
            if (!(capability instanceof IFluidHandlerItem handler)) return false;
            return handler.fill(molten, FluidAction.EXECUTE) > 0;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            return false;
        }
    }
}
