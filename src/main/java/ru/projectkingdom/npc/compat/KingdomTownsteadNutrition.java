package ru.projectkingdom.npc.compat;

import java.lang.reflect.Method;
import java.util.OptionalInt;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.food.FoodProperties;
import net.minecraftforge.fml.ModList;
import ru.projectkingdom.npc.KingdomMcaAdapter;

/** Live Townstead 0.8 needs are authoritative: 0 empty, 100 satiated. */
public final class KingdomTownsteadNutrition {
    private KingdomTownsteadNutrition() {}
    private record Access(Method get, Method needs, Method hunger, Method food, Method ate, Method setHunger) {}
    private static final ClassValue<Access> ACCESS = new ClassValue<>() {
        @Override protected Access computeValue(Class<?> type) {
            try {
                ClassLoader loader = type.getClassLoader();
                Class<?> mca = Class.forName("forge.net.conczin.mca.entity.VillagerEntityMCA", false, loader);
                Class<?> states = Class.forName("com.aetherianartificer.townstead.villager.TownsteadVillagers", false, loader);
                Method get = states.getMethod("get", mca);
                Method needs = get.getReturnType().getMethod("needs");
                Class<?> n = needs.getReturnType();
                return new Access(get, needs, n.getMethod("hunger"),
                        n.getMethod("applyFood", FoodProperties.class), n.getMethod("setLastAteTime", long.class),
                        n.getMethod("setHunger", int.class));
            } catch (ReflectiveOperationException | LinkageError error) { return null; }
        }
    };
    private static Object needs(Villager resident, Access access) throws ReflectiveOperationException {
        return access.needs().invoke(access.get().invoke(null, resident));
    }
    private static Access access(Villager resident) {
        return resident != null && !resident.level().isClientSide && KingdomMcaAdapter.isResident(resident)
                && ModList.get().isLoaded("townstead") ? ACCESS.get(resident.getClass()) : null;
    }
    /** Empty means the integration cannot supply a value, never a manufactured full belly. */
    public static OptionalInt hunger(Villager resident) {
        Access a = access(resident);
        if (a == null) return OptionalInt.empty();
        try { return OptionalInt.of((Integer) a.hunger().invoke(needs(resident, a))); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) { return OptionalInt.empty(); }
    }
    /**
     * Sets the real hunger of a resident: the authoritative Townstead need.
     *
     * <p>The operator uses it to put a resident into the path of hunger; the
     * Kingdom never invents a belly of its own.
     */
    public static boolean setHunger(Villager resident, int hunger) {
        Access a = access(resident);
        if (a == null) return false;
        try {
            a.setHunger().invoke(needs(resident, a), Math.max(0, Math.min(100, hunger)));
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) { return false; }
    }
    /** Call exactly once for a real consumed food item, before consuming it on success. */
    public static boolean applyMeal(Villager resident, FoodProperties food, long gameTime) {
        Access a = access(resident);
        if (a == null || food == null) return false;
        try {
            Object n = needs(resident, a);
            a.food().invoke(n, food);
            a.ate().invoke(n, gameTime);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) { return false; }
    }
}
