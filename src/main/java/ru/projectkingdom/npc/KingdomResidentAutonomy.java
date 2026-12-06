package ru.projectkingdom.npc;

import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;

/** Loaded-only daily decisions on a bounded rotating registry cursor. */
public final class KingdomResidentAutonomy {
    private KingdomResidentAutonomy() {}
    private static final Map<MinecraftServer, Cursor> CURSORS = new WeakHashMap<>();
    private static final class Cursor {
        Iterator<KingdomNpcData.Worker> workers = Collections.emptyIterator();
        long lastTick = Long.MIN_VALUE;
    }
    public static long businessBudget(long physicalSavings, long needsReserve) {
        return physicalSavings <= 0 || needsReserve < 0 || physicalSavings <= needsReserve
                ? 0 : physicalSavings - needsReserve;
    }
    /** At most four registry identities per second; getEntity never forces chunks to load. */
    public static void tick(MinecraftServer server) {
        if (server == null || server.getTickCount() % 20 != 0) return;
        Cursor cursor = CURSORS.computeIfAbsent(server, ignored -> new Cursor());
        if (cursor.lastTick == server.getTickCount()) return;
        cursor.lastTick = server.getTickCount();
        try {
            if (!cursor.workers.hasNext()) cursor.workers = KingdomNpcData.get(server).all().iterator();
            for (int i = 0; i < 4 && cursor.workers.hasNext(); i++) {
                var worker = cursor.workers.next();
                for (var level : server.getAllLevels()) {
                    if (!worker.dimension.equals(level.dimension().location().toString())) continue;
                    if (level.getEntity(worker.entityId) instanceof Villager npc && npc.isAlive())
                        act(server, level, npc, worker);
                    break;
                }
            }
        } catch (ConcurrentModificationException registryChanged) {
            cursor.workers = Collections.emptyIterator();
        }
    }
    private static void act(MinecraftServer server, ServerLevel level, Villager npc, KingdomNpcData.Worker worker) {
        if (worker.ageYears < 18 || worker.inventoryRecoveryRequired) return;
        var state = KingdomResidentAutonomyData.get(server);
        long day = Math.max(0, server.overworld().getDayTime() / 24000L);
        if (!state.begin(worker.entityId, day)) return;
        // Existing payroll owns money and checks a physical visit before settling a real debt.
        if (KingdomEnterprisePayrollData.get(server).all().size() <= 512)
            KingdomEnterprisePayrollData.get(server).claimNpc(server, worker);
        if (eatPersonal(level, npc, worker)) {
            state.reason(worker.entityId, "съел настоящую еду из личного инвентаря");
            return;
        }
        var food = food(server, level, npc, worker);
        if (food != null) {
            boolean bought = KingdomResidentLife.apply(server, npc, worker, food);
            if (bought) eatPersonal(level, npc, worker);
            state.reason(worker.entityId, bought ? "купил настоящую еду" : "покупка еды отложена: деньги, доступ или журнал");
            return;
        }
        var decision = KingdomResidentLife.decide(server, worker, day);
        if (decision.action() == KingdomResidentLife.Action.APPLY_FOR_VACANCY
                && KingdomEnterpriseManagerBehavior.offerJob(server, level, worker)) {
            state.reason(worker.entityId, "принял оплаченную вакансию по поручению владельца"); return;
        }
        KingdomEnterpriseManagerBehavior.inspectStock(server, level, worker);
        boolean changed = KingdomResidentLife.apply(server, npc, worker, decision);
        if (decision.action() == KingdomResidentLife.Action.PROPOSE_ENTERPRISE) {
            long reserve = Math.max(2, worker.dailyWage) * 3L;
            long budget = businessBudget(KingdomNpcCareerPolicy.physicalSavings(worker), reserve);
            state.reason(worker.entityId, "свободный бюджет " + budget
                    + "; аренда, кредит, стройзаказ и закупки предприятия пока не реализованы");
        } else state.reason(worker.entityId, decision.reason() + (changed ? "" : "; действие отложено"));
    }
    private static boolean eatPersonal(ServerLevel level, Villager npc, KingdomNpcData.Worker worker) {
        if (worker.hunger >= 50 || !worker.physicalBag) return false;
        long today = KingdomSeasonCalendar.totalDays(level.getServer());
        if (today < 0 || KingdomResidentMeals.coolingDown(worker,level.getGameTime())) return false;
        var bag = KingdomResidentInventory.personal(npc);
        if (!KingdomResidentLife.knownPersonalBag(bag)) return false;
        for (int slot = 0; slot < Math.min(64, bag.getContainerSize()); slot++) {
            var stack = bag.getItem(slot);
            var meal = KingdomNpcNutrition.inspect(stack);
            if (meal == null || !bag.canTakeItem(bag, slot, stack)) continue;
            var consumed = bag.removeItem(slot, 1);
            if (consumed.isEmpty()) continue;
            if(!KingdomNpcNutrition.eatPhysical(npc,worker,consumed)) {
                var rest=bag.getItem(slot);if(rest.isEmpty())bag.setItem(slot,consumed);else rest.grow(consumed.getCount());
                bag.setChanged();return false;
            }
            worker.lastMealDay = today;
            bag.setChanged();
            KingdomResidentInventory.syncToWorker(worker, bag);
            KingdomNpcData.get(level.getServer()).setDirty();
            return true;
        }
        return false;
    }
    /** Inspect actual fresh TFC lots; no guessed food IDs, virtual meals, or shopping teleports. */
    private static KingdomResidentLife.Decision food(MinecraftServer server, ServerLevel level,
                                                     Villager npc, KingdomNpcData.Worker worker) {
        if (worker.hunger >= 50 || !worker.physicalBag) return null;
        var bag = KingdomResidentInventory.personal(npc);
        if (bag == null) return null;
        for (int slot = 0; slot < Math.min(64, bag.getContainerSize()); slot++)
            if (KingdomNpcNutrition.inspect(bag.getItem(slot)) != null) return null;
        int examined = 0;
        for (var stall : KingdomWarehouseMarket.get(server).all()) {
            if (++examined > 128) break;
            if (!stall.dimension().equals(worker.dimension) || stall.owner().equals(worker.entityId)
                    || npc.distanceToSqr(stall.pos().getX()+0.5,stall.pos().getY()+0.5,stall.pos().getZ()+0.5) > 36
                    || !level.hasChunkAt(stall.pos())) continue;
            var inventory = KingdomContainerAccess.resolve(level, stall.pos());
            if (inventory == null) continue;
            for (int slot = 0; slot < Math.min(64, inventory.getContainerSize()); slot++) {
                var stack = inventory.getItem(slot);
                if (KingdomNpcNutrition.inspect(stack) == null || stall.copperPerItem() < 1
                        || KingdomNpcCareerPolicy.physicalSavings(worker) < stall.copperPerItem()) continue;
                return new KingdomResidentLife.Decision(KingdomResidentLife.Action.BUY, null, worker.job,
                        BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), 1, stall.copperPerItem(), "нужна свежая еда");
            }
        }
        return null;
    }
}
