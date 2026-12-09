package ru.projectkingdom.npc;

import java.util.Locale;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;

import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandlerItem;

/**
 * The thirst of a resident.
 *
 * <p>The thirst is a reserve, exactly like the hunger: a real drink of TFC or
 * of vanilla fills it, the work in the heat empties it. Nothing is created
 * here. Only a real item of the real inventory of the resident can quench the
 * thirst, and the empty vessel stays with the resident.
 */
public final class KingdomResidentThirst {
    private KingdomResidentThirst() {}

    /** The thirst at which the resident looks for a drink. */
    public static final int SEEK = 30;
    /** The thirst at which the resident must drink at once. */
    public static final int CRITICAL = 10;
    /** The hydration of a full jug of water. */
    public static final int WATER = 30;
    /** The thirst of one working day. */
    public static final int WORK_DAY = 8;
    /** The thirst of one hot day without work. */
    public static final int HEAT_DAY = 4;

    /** The hydration of the real drinks, by the identifier of their fluid. */
    private static final Map<String, Integer> FLUIDS = Map.ofEntries(
            Map.entry("minecraft:water", WATER),
            Map.entry("forge:milk", 20),
            Map.entry("minecraft:milk", 20),
            Map.entry("tfc:spring_water", WATER),
            Map.entry("tfc:beer", 20),
            Map.entry("tfc:cider", 20),
            Map.entry("tfc:rum", 25),
            Map.entry("tfc:sake", 20),
            Map.entry("tfc:vodka", 25),
            Map.entry("tfc:whiskey", 25),
            Map.entry("tfc:corn_whiskey", 25),
            Map.entry("tfc:rye_whiskey", 25));

    /** The hydration of the real drinks of vanilla, by the identifier of the item. */
    private static final Map<String, Integer> ITEMS = Map.of(
            "minecraft:potion", 20,
            "minecraft:honey_bottle", 10,
            "minecraft:milk_bucket", 20,
            "minecraft:water_bucket", WATER);

    /**
     * The hydration of a real drink, zero when the stack is not a drink.
     *
     * <p>A container of TFC counts by its real fluid, a bottle of vanilla by
     * its real item. Neither a tool nor a raw product is a drink.
     */
    public static int hydrationOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return 0;
        Integer fluid = fluidHydration(stack);
        if (fluid != null) return fluid;
        String id = identifier(stack);
        Integer known = ITEMS.get(id);
        if (known != null) return known;
        return 0;
    }

    /** Whether the stack is a real drink of TFC or of vanilla. */
    public static boolean isDrink(ItemStack stack) {
        return hydrationOf(stack) > 0;
    }

    /**
     * The hydration of a real drink by its identifier, zero when it is none.
     *
     * <p>The market lists items, not stacks: the goods of a market are real
     * items and this method tells whether such an item can quench the thirst.
     */
    public static int hydrationOfId(String itemId) {
        if (itemId == null || itemId.isBlank()) return 0;
        Integer known = ITEMS.get(itemId);
        if (known != null) return known;
        try {
            var item = BuiltInRegistries.ITEM.get(new ResourceLocation(itemId));
            if (item == null || item == net.minecraft.world.item.Items.AIR) return 0;
            return hydrationOf(new ItemStack(item));
        } catch (RuntimeException unknown) {
            return 0;
        }
    }

    /** Whether the identifier names a real drink. */
    public static boolean isDrinkId(String itemId) {
        return hydrationOfId(itemId) > 0;
    }

    /**
     * The part of the drink that stays with the resident.
     *
     * <p>A bottle of vanilla is consumed. A vessel of TFC becomes the empty
     * vessel of the resident, because the drink itself was the content.
     */
    public static ItemStack consume(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return ItemStack.EMPTY;
        String id = identifier(stack);
        if ("minecraft:milk_bucket".equals(id)) return new ItemStack(Items.BUCKET);
        if ("minecraft:water_bucket".equals(id)) return new ItemStack(Items.BUCKET);
        try {
            IFluidHandlerItem handler = stack.getCapability(ForgeCapabilities.FLUID_HANDLER_ITEM).orElse(null);
            if (handler == null) return ItemStack.EMPTY;
            FluidStack inside = handler.drain(Integer.MAX_VALUE, IFluidHandlerItem.FluidAction.SIMULATE);
            if (inside == null || inside.isEmpty()) return ItemStack.EMPTY;
            FluidStack drained = handler.drain(inside.getAmount(), IFluidHandlerItem.FluidAction.EXECUTE);
            if (drained == null || drained.isEmpty()) return ItemStack.EMPTY;
            return handler.getContainer();
        } catch (RuntimeException | LinkageError failure) {
            return ItemStack.EMPTY;
        }
    }

    /**
     * Quenches the thirst of the resident with a real drink.
     *
     * <p>The drink was already physically removed from the inventory of the
     * resident. The thirst rises and the day of the drink is remembered.
     *
     * @return true when the item really was a drink.
     */
    public static boolean drink(KingdomNpcData.Worker worker,
                                ItemStack removed, long day) {
        if (worker == null || removed == null || removed.isEmpty()) return false;
        int hydration = hydrationOf(removed);
        if (hydration <= 0) return false;
        worker.thirst = NpcLife.clamp(worker.thirst + hydration);
        worker.lastDrinkDay = day;
        return true;
    }

    /** The work in the heat and the fatigue empty the thirst of the resident. */
    public static void drain(KingdomNpcData.Worker worker, int amount) {
        if (worker == null || amount <= 0) return;
        worker.thirst = NpcLife.clamp(worker.thirst - amount);
    }

    /**
     * The thirst of the elapsed days of work or of heat.
     *
     * <p>A day of work costs more than a day of rest, and the thirst never
     * falls below zero and never rises above the full reserve.
     */
    public static void age(KingdomNpcData.Worker worker, long days, boolean worked) {
        if (worker == null || days <= 0) return;
        int cost = (int) Math.min(30, days) * (worked ? WORK_DAY : HEAT_DAY);
        drain(worker, cost);
    }

    /** Whether the resident looks for a drink now. */
    public static boolean needsDrink(KingdomNpcData.Worker worker) {
        return worker != null && worker.thirst <= SEEK;
    }

    /** Whether the resident must drink at once, whatever it costs. */
    public static boolean critical(KingdomNpcData.Worker worker) {
        return worker != null && worker.thirst <= CRITICAL;
    }

    /**
     * A source of water near the resident.
     *
     * <p>Only the loaded chunks are read and the search never leaves the
     * dimension of the resident.
     *
     * @return the position of the water, null when there is none nearby.
     */
    public static BlockPos findWater(ServerLevel level, BlockPos from, int radius) {
        if (level == null || from == null || radius <= 0) return null;
        int limit = Math.min(radius, 16);
        BlockPos found = null;
        for (int x = -limit; x <= limit && found == null; x++)
            for (int z = -limit; z <= limit && found == null; z++)
                for (int y = -4; y <= 4 && found == null; y++) {
                    BlockPos pos = from.offset(x, y, z);
                    if (!level.hasChunkAt(pos)) continue;
                    FluidState fluid = level.getFluidState(pos);
                    if (fluid.getType() != net.minecraft.world.level.material.Fluids.WATER) continue;
                    if (!fluid.isSource()) continue;
                    found = pos.immutable();
                }
        return found;
    }

    /**
     * Whether the stack is a vessel that can carry water.
     *
     * <p>A vanilla bucket and every vessel of TFC with the real capability of
     * a fluid container are vessels.
     */
    public static boolean isVessel(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (stack.is(Items.BUCKET)) return true;
        return handlerOf(stack) != null;
    }

    /**
     * Whether the stack is a vessel that can still take water.
     *
     * <p>A full vessel of TFC is not an empty one: the resident never pours
     * the water of a full jug away.
     */
    public static boolean isEmptyVessel(ItemStack stack) {
        if (!isVessel(stack)) return false;
        if (stack.is(Items.BUCKET)) return true;
        IFluidHandlerItem handler = handlerOf(stack);
        if (handler == null) return false;
        try {
            FluidStack inside = handler.drain(Integer.MAX_VALUE, IFluidHandlerItem.FluidAction.SIMULATE);
            return inside == null || inside.isEmpty();
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    /** The first empty vessel of a container, a copy. */
    public static ItemStack findVessel(Container container) {
        if (container == null) return ItemStack.EMPTY;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (stack.isEmpty() || !isEmptyVessel(stack)) continue;
            return stack.copy();
        }
        return ItemStack.EMPTY;
    }

    /**
     * Fills an empty vessel from a real source of water.
     *
     * @return the filled vessel, an empty stack when the vessel refuses.
     */
    public static ItemStack fillFromWater(ServerLevel level, BlockPos water, ItemStack vessel) {
        if (level == null || water == null || vessel == null || vessel.isEmpty()) return ItemStack.EMPTY;
        if (vessel.is(Items.BUCKET)) return new ItemStack(Items.WATER_BUCKET);
        if (!level.hasChunkAt(water)) return ItemStack.EMPTY;
        FluidState state = level.getFluidState(water);
        Fluid fluid = state.getType();
        if (fluid == null || state.isEmpty()) return ItemStack.EMPTY;
        try {
            IFluidHandlerItem handler = vessel.getCapability(ForgeCapabilities.FLUID_HANDLER_ITEM).orElse(null);
            if (handler == null) return ItemStack.EMPTY;
            int accepted = handler.fill(new FluidStack(fluid, 1000), IFluidHandlerItem.FluidAction.EXECUTE);
            if (accepted <= 0) return ItemStack.EMPTY;
            return handler.getContainer();
        } catch (RuntimeException | LinkageError failure) {
            return ItemStack.EMPTY;
        }
    }

    /** The thirst of the resident for the operator. */
    public static String summary(KingdomNpcData.Worker worker) {
        if (worker == null) return "Жажда: нет жителя";
        return String.format(Locale.ROOT, "Жажда %d%% | %s", worker.thirst, state(worker.thirst));
    }

    /** The state of the thirst for the operator. */
    public static String state(int thirst) {
        if (thirst <= CRITICAL) return "обезвожен";
        if (thirst <= SEEK) return "хочет пить";
        return "не хочет пить";
    }

    private static IFluidHandlerItem handlerOf(ItemStack stack) {
        try {
            return stack.getCapability(ForgeCapabilities.FLUID_HANDLER_ITEM).orElse(null);
        } catch (RuntimeException | LinkageError failure) {
            // Without Forge there is no fluid capability: a drink of vanilla
            // still counts, a vessel of TFC simply cannot be read.
            return null;
        }
    }

    /**
     * The hydration of the fluid inside a container, null when there is none.
     *
     * <p>The fluid is read through the real capability of the item, so an
     * empty jug stays an empty jug and a full one stays a full one.
     */
    private static Integer fluidHydration(ItemStack stack) {
        IFluidHandlerItem handler = handlerOf(stack);
        if (handler == null) return null;
        try {
            FluidStack inside = handler.drain(Integer.MAX_VALUE, IFluidHandlerItem.FluidAction.SIMULATE);
            if (inside == null || inside.isEmpty()) return null;
            Fluid fluid = inside.getFluid();
            if (fluid == null) return null;
            String id = BuiltInRegistries.FLUID.getKey(fluid).toString();
            Integer hydration = FLUIDS.get(id);
            if (hydration != null) return hydration;
            // A fresh TFC drink is named after its drink, a strong one after its strength.
            String name = id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
            if (name.contains("water") && !name.contains("salt")) return WATER;
            if (name.contains("milk")) return 20;
            if (name.contains("beer") || name.contains("cider") || name.contains("sake")) return 20;
            if (name.contains("rum") || name.contains("vodka") || name.contains("whiskey")) return 25;
            return 0;
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /** The registry identifier of an item, an empty string for an unknown one. */
    private static String identifier(ItemStack stack) {
        try {
            return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        } catch (RuntimeException failure) {
            return "";
        }
    }
}
