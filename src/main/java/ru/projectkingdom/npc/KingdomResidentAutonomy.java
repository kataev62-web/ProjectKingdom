package ru.projectkingdom.npc;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import ru.projectkingdom.trade.KingdomMarketData;
import ru.projectkingdom.trade.KingdomMarketService;

/** Loaded-only daily decisions on a bounded rotating registry cursor. */
public final class KingdomResidentAutonomy {
    private KingdomResidentAutonomy() {}
    private static final Map<MinecraftServer, Cursor> CURSORS = new WeakHashMap<>();
    private static final Map<MinecraftServer, Map<UUID, Trip>> TRIPS = new WeakHashMap<>();
    private static final class Cursor {
        Iterator<KingdomNpcData.Worker> workers = Collections.emptyIterator();
        long lastTick = Long.MIN_VALUE;
    }
    /** A physical trip of a resident: to a market, and back home with the purchase. */
    private static final class Trip {
        UUID marketId;
        String itemId = "";
        int amount = 1;
        long unitPrice;
        long started;
        boolean bought;
        int delivered;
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
        // A trip to a market is a physical movement over many ticks: it continues
        // before the daily guard and never repeats the daily decision.
        if (continueTrip(server, level, npc, worker, state)) return;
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
        beginTrip(server, level, npc, worker, state);
    }

    /**
     * The trip of a resident to a market and back home.
     *
     * <p>The resident looks for the cheapest market that sells the tool it
     * misses, walks there, pays with the real coins of its wage purse, takes
     * the real goods and carries them home into its own chest. A resident
     * without the money never buys and never starts a trip.
     */
    private static boolean continueTrip(MinecraftServer server, ServerLevel level, Villager npc,
                                        KingdomNpcData.Worker worker, KingdomResidentAutonomyData state) {
        var trips = TRIPS.get(server);
        if (trips == null) return false;
        Trip trip = trips.get(worker.entityId);
        if (trip == null) return false;
        if (level.getGameTime() - trip.started > 24000L) {
            trips.remove(worker.entityId);
            state.reason(worker.entityId, "поход на рынок отменён: резидент не дошёл");
            return true;
        }
        var market = KingdomMarketData.get(server).market(trip.marketId);
        if (market == null || !market.dimension.equals(worker.dimension)) {
            trips.remove(worker.entityId);
            return false;
        }
        if (!trip.bought) {
            if (!walkTo(level, npc, market.pos)) {
                state.reason(worker.entityId, "идёт на рынок за " + trip.itemId);
                return true;
            }
            if (!KingdomMarketService.buyForNpc(server, level, npc, worker, market, trip.itemId, trip.amount)) {
                trips.remove(worker.entityId);
                state.reason(worker.entityId, "покупка на рынке не состоялась: деньги, склад или доступ");
                return true;
            }
            trip.bought = true;
        }
        return carryHome(server, level, npc, worker, trip, trips, state);
    }

    /** The purchase really travels home and really enters the personal chest. */
    private static boolean carryHome(MinecraftServer server, ServerLevel level, Villager npc,
                                     KingdomNpcData.Worker worker, Trip trip,
                                     Map<UUID, Trip> trips, KingdomResidentAutonomyData state) {
        var binding = KingdomResidentHomeStorage.get(server).binding(worker.entityId);
        if (binding == null || binding.employer() == null || !binding.employer().equals(worker.employer)
                || !binding.dimension().equals(worker.dimension)) {
            trips.remove(worker.entityId);
            state.reason(worker.entityId, "купил " + trip.itemId
                    + ", но личный сундук не закреплён: товар остался в инвентаре");
            return true;
        }
        BlockPos chest = binding.chest();
        if (!walkTo(level, npc, chest)) {
            state.reason(worker.entityId, "несёт покупку домой");
            return true;
        }
        var container = KingdomResidentHomeStorage.chest(level, chest);
        var bag = KingdomResidentInventory.personal(npc);
        if (container == null || bag == null) {
            trips.remove(worker.entityId);
            state.reason(worker.entityId, "личный сундук недоступен: покупка осталась в инвентаре");
            return true;
        }
        int moved = KingdomMarketService.deliver(container, bag, trip.itemId, trip.amount - trip.delivered);
        trip.delivered += moved;
        KingdomResidentInventory.syncToWorker(worker, bag);
        KingdomNpcData.get(server).setDirty();
        if (trip.delivered >= trip.amount) {
            trips.remove(worker.entityId);
            state.reason(worker.entityId, "купил " + trip.itemId + " и отнёс покупку в личный сундук");
        } else state.reason(worker.entityId, "личный сундук полон: покупка частично осталась в инвентаре");
        return true;
    }

    /** The resident looks for a market that sells the tool it misses and can pay for. */
    private static void beginTrip(MinecraftServer server, ServerLevel level, Villager npc,
                                  KingdomNpcData.Worker worker, KingdomResidentAutonomyData state) {
        if (!worker.physicalBag || worker.hunger < 50) return;
        String itemId = KingdomResidentLife.missingTool(worker);
        if (itemId == null) return;
        var offers = KingdomMarketService.offers(KingdomMarketData.get(server), itemId,
                market -> market.dimension.equals(worker.dimension));
        if (offers.isEmpty()) return;
        long savings = KingdomNpcCareerPolicy.physicalSavings(worker);
        var offer = KingdomMarketService.chooseOffer(offers, savings);
        if (offer == null) {
            state.reason(worker.entityId, "рынки дороже сбережений: " + itemId + " не куплен");
            return;
        }
        Trip trip = new Trip();
        trip.marketId = offer.marketId();
        trip.itemId = itemId;
        trip.amount = 1;
        trip.unitPrice = offer.unitPrice();
        trip.started = level.getGameTime();
        TRIPS.computeIfAbsent(server, ignored -> new HashMap<>()).put(worker.entityId, trip);
        state.reason(worker.entityId, "идёт на рынок за " + itemId + " за " + offer.unitPrice() + " мед.");
    }

    /** Physical movement only: the resident walks, it never teleports. */
    private static boolean walkTo(ServerLevel level, Villager npc, BlockPos pos) {
        if (pos == null || !level.hasChunkAt(pos)) return false;
        if (npc.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= 9.0) {
            npc.getNavigation().stop();
            return true;
        }
        if (npc.getNavigation().isDone())
            npc.getNavigation().moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0.8);
        return false;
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
