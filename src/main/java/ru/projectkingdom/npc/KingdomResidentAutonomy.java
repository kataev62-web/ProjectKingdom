package ru.projectkingdom.npc;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import ru.projectkingdom.trade.KingdomMarketData;
import ru.projectkingdom.trade.KingdomMarketService;

/** Loaded-only daily decisions on a bounded rotating registry cursor. */
public final class KingdomResidentAutonomy {
    private KingdomResidentAutonomy() {}
    private static final Map<MinecraftServer, Cursor> CURSORS = new WeakHashMap<>();
    private static final Map<MinecraftServer, Map<UUID, Trip>> TRIPS = new WeakHashMap<>();
    private static final Map<MinecraftServer, Map<UUID, Drink>> DRINKS = new WeakHashMap<>();
    private static final Map<MinecraftServer, Map<UUID, KingdomResidentSchedule.Mode>> MODES = new WeakHashMap<>();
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
        /** The reason of the trip: a tool of the work or a drink of the body. */
        String purpose = "tool";
    }
    /** A physical trip of a resident to a real source of water. */
    private static final class Drink {
        BlockPos water;
        long started;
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
    private static void act(MinecraftServer server, ServerLevel level, Villager npc,
                            KingdomNpcData.Worker worker) {
        if (worker.ageYears < 18 || worker.inventoryRecoveryRequired) return;
        var state = KingdomResidentAutonomyData.get(server);
        long day = Math.max(0, server.overworld().getDayTime() / 24000L);
        // A trip to a market or to a source of water is a physical movement over
        // many ticks: it continues before the daily guard and never repeats the
        // daily decision.
        if (continueTrip(server, level, npc, worker, state)) return;
        if (continueDrink(server, level, npc, worker, state)) return;
        // The rest of the Kingdom ends with the work of the Kingdom: the
        // resident walks back to its working place.
        resumeWork(server, level, npc, worker, state);
        // The body of the resident does not wait for the next day: a hungry or
        // thirsty resident eats, drinks and buys in the same shift and returns
        // to its duties afterwards.
        if (body(server, level, npc, worker, state, day)) return;
        if (!state.begin(worker.entityId, day)) return;
        // Existing payroll owns money and checks a physical visit before settling a real debt.
        if (KingdomEnterprisePayrollData.get(server).all().size() <= 512)
            KingdomEnterprisePayrollData.get(server).claimNpc(server, worker);
        // The work of the day and the heat empty the thirst of the resident.
        KingdomResidentThirst.age(worker, 1, KingdomNpcWorkday.employed(server, worker));
        // A thirsty resident looks for a drink before it looks for a contract.
        if (KingdomResidentThirst.needsDrink(worker)) {
            if (KingdomResidentThirst.critical(worker) && beginWaterTrip(server, level, npc, worker, state)) return;
            if (beginDrinkTrip(server, level, npc, worker, state)) return;
            if (beginWaterTrip(server, level, npc, worker, state)) return;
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
     * The needs of the body of a resident: drink, eat, stow the provisions and
     * buy fresh food with the real money of the purse.
     *
     * <p>The body is served during the shift. The daily guard of the decisions
     * of the resident must not postpone a meal or a purchase of food until the
     * next day: a hungry resident interrupts its work, satisfies the need and
     * returns to its duties.
     *
     * @return true when the resident has just satisfied a need.
     */
    private static boolean body(MinecraftServer server, ServerLevel level, Villager npc,
                                KingdomNpcData.Worker worker, KingdomResidentAutonomyData state, long day) {
        // The body comes first: a real drink of the bag or of the chest quenches
        // the thirst before any decision about the work.
        if (KingdomResidentThirst.needsDrink(worker)) {
            if (drinkPersonal(level, npc, worker, day)) {
                state.reason(worker.entityId, "выпил настоящий напиток из личного инвентаря"); return true;
            }
            if (drinkHome(level, npc, worker, day)) {
                state.reason(worker.entityId, "выпил настоящий напиток из личного сундука"); return true;
            }
        }
        if (eatPersonal(level, npc, worker)) {
            state.reason(worker.entityId, "съел настоящую еду из личного инвентаря");
            return true;
        }
        // The home supply comes before the market: the personal chest of the
        // resident is its own pantry.
        if (eatHome(server, level, npc, worker)) {
            state.reason(worker.entityId, "съел провизию из личного сундука");
            return true;
        }
        if (stowHome(server, level, npc, worker)) {
            state.reason(worker.entityId, "сложил провизию в личный сундук");
            return true;
        }
        var food = food(server, level, npc, worker);
        if (food != null) {
            boolean bought = KingdomResidentLife.apply(server, npc, worker, food);
            if (bought) eatPersonal(level, npc, worker);
            state.reason(worker.entityId, bought ? "купил настоящую еду" : "покупка еды отложена: деньги, доступ или журнал");
            return true;
        }
        return false;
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
        // A free resident owns its chest as well: only a chest of another
        // resident or of another employer is refused.
        boolean sameEmployer = binding != null && (binding.employer() == null
                ? worker.employer == null : binding.employer().equals(worker.employer));
        if (!sameEmployer || !binding.dimension().equals(worker.dimension)) {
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
        trip.purpose = "tool";
        TRIPS.computeIfAbsent(server, ignored -> new HashMap<>()).put(worker.entityId, trip);
        state.reason(worker.entityId, "идёт на рынок за " + itemId + " за " + offer.unitPrice() + " мед.");
    }

    /**
     * The resident looks for a real drink on the market and can pay for it.
     *
     * <p>Only a good that is really a drink is bought, and the purchase
     * travels home into the personal chest like every other purchase.
     */
    private static boolean beginDrinkTrip(MinecraftServer server, ServerLevel level, Villager npc,
                                          KingdomNpcData.Worker worker, KingdomResidentAutonomyData state) {
        if (!worker.physicalBag) return false;
        var data = KingdomMarketData.get(server);
        long savings = KingdomNpcCareerPolicy.physicalSavings(worker);
        for (var market : data.all()) {
            if (!market.dimension.equals(worker.dimension)) continue;
            for (var good : market.goods.entrySet()) {
                if (!KingdomResidentThirst.isDrinkId(good.getKey())) continue;
                var offers = KingdomMarketService.offers(data, good.getKey(),
                        other -> other.dimension.equals(worker.dimension));
                if (offers.isEmpty()) continue;
                var offer = KingdomMarketService.chooseOffer(offers, savings);
                if (offer == null) continue;
                Trip trip = new Trip();
                trip.marketId = offer.marketId();
                trip.itemId = good.getKey();
                trip.amount = 1;
                trip.unitPrice = offer.unitPrice();
                trip.started = level.getGameTime();
                trip.purpose = "drink";
                TRIPS.computeIfAbsent(server, ignored -> new HashMap<>()).put(worker.entityId, trip);
                state.reason(worker.entityId, "идёт на рынок за напитком " + trip.itemId
                        + " за " + offer.unitPrice() + " мед.");
                return true;
            }
        }
        return false;
    }

    /**
     * The resident looks for a real source of water near its working place.
     *
     * <p>The water is a real block of the world and the vessel is a real
     * vessel of the personal bag. Nothing is created here.
     */
    private static boolean beginWaterTrip(MinecraftServer server, ServerLevel level, Villager npc,
                                          KingdomNpcData.Worker worker, KingdomResidentAutonomyData state) {
        if (!worker.physicalBag) return false;
        var bag = KingdomResidentInventory.personal(npc);
        if (bag == null || KingdomResidentThirst.findVessel(bag).isEmpty()) return false;
        BlockPos water = KingdomResidentThirst.findWater(level, npc.blockPosition(), 16);
        if (water == null) return false;
        Drink drink = new Drink();
        drink.water = water;
        drink.started = level.getGameTime();
        DRINKS.computeIfAbsent(server, ignored -> new HashMap<>()).put(worker.entityId, drink);
        state.reason(worker.entityId, "идёт к источнику воды");
        return true;
    }

    /**
     * The trip to the water: the resident fills a real vessel and drinks it.
     *
     * <p>The vessel leaves the bag, the water comes from the real source and
     * the empty vessel comes back into the bag of the resident.
     */
    private static boolean continueDrink(MinecraftServer server, ServerLevel level, Villager npc,
                                         KingdomNpcData.Worker worker, KingdomResidentAutonomyData state) {
        var drinks = DRINKS.get(server);
        if (drinks == null) return false;
        Drink drink = drinks.get(worker.entityId);
        if (drink == null) return false;
        if (level.getGameTime() - drink.started > 24000L) {
            drinks.remove(worker.entityId);
            state.reason(worker.entityId, "поход к воде отменён: резидент не дошёл");
            return true;
        }
        if (!walkTo(level, npc, drink.water)) {
            state.reason(worker.entityId, "идёт к источнику воды");
            return true;
        }
        var bag = KingdomResidentInventory.personal(npc);
        if (bag == null) {
            drinks.remove(worker.entityId);
            return true;
        }
        int slot = vesselSlot(bag);
        if (slot < 0) {
            drinks.remove(worker.entityId);
            state.reason(worker.entityId, "нет пустого сосуда для воды");
            return true;
        }
        ItemStack vessel = bag.removeItem(slot, 1);
        if (vessel.isEmpty()) {
            drinks.remove(worker.entityId);
            return true;
        }
        ItemStack filled = KingdomResidentThirst.fillFromWater(level, drink.water, vessel);
        if (filled.isEmpty()) {
            bag.setItem(slot, vessel);
            bag.setChanged();
            drinks.remove(worker.entityId);
            state.reason(worker.entityId, "сосуд не наполнился водой");
            return true;
        }
        long day = Math.max(0, level.getServer().overworld().getDayTime() / 24000L);
        boolean drank = KingdomResidentThirst.drink(worker, filled, day);
        ItemStack empty = KingdomResidentThirst.consume(filled);
        if (empty.isEmpty()) empty = vessel;
        KingdomResidentInventory.insert(bag, empty);
        bag.setChanged();
        KingdomResidentInventory.syncToWorker(worker, bag);
        KingdomNpcData.get(server).setDirty();
        drinks.remove(worker.entityId);
        state.reason(worker.entityId, drank ? "напился настоящей водой из источника" : "вода не утолила жажду");
        return true;
    }

    /** The slot of the first empty vessel of a container, -1 when there is none. */
    private static int vesselSlot(Container container) {
        for (int slot = 0; slot < Math.min(64, container.getContainerSize()); slot++) {
            ItemStack stack = container.getItem(slot);
            if (!stack.isEmpty() && KingdomResidentThirst.isEmptyVessel(stack)) return slot;
        }
        return -1;
    }

    /** The resident drinks a real drink that it carries in its own bag. */
    private static boolean drinkPersonal(ServerLevel level, Villager npc, KingdomNpcData.Worker worker, long day) {
        var bag = KingdomResidentInventory.personal(npc);
        if (bag == null || !worker.physicalBag) return false;
        for (int slot = 0; slot < Math.min(64, bag.getContainerSize()); slot++) {
            var stack = bag.getItem(slot);
            if (!KingdomResidentThirst.isDrink(stack)) continue;
            if (!bag.canTakeItem(bag, slot, stack)) continue;
            var consumed = bag.removeItem(slot, 1);
            if (consumed.isEmpty()) continue;
            if (!KingdomResidentThirst.drink(worker, consumed, day)) {
                var rest = bag.getItem(slot);
                if (rest.isEmpty()) bag.setItem(slot, consumed); else rest.grow(consumed.getCount());
                bag.setChanged();
                return false;
            }
            ItemStack empty = KingdomResidentThirst.consume(consumed);
            if (!empty.isEmpty()) KingdomResidentInventory.insert(bag, empty);
            bag.setChanged();
            KingdomResidentInventory.syncToWorker(worker, bag);
            KingdomNpcData.get(level.getServer()).setDirty();
            return true;
        }
        return false;
    }

    /** The resident drinks a real drink from its own chest, at home. */
    private static boolean drinkHome(ServerLevel level, Villager npc, KingdomNpcData.Worker worker, long day) {
        var chest = homeChest(level, worker);
        if (chest == null) return false;
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            var stack = chest.getItem(slot);
            if (!KingdomResidentThirst.isDrink(stack)) continue;
            if (!chest.canTakeItem(chest, slot, stack)) continue;
            var removed = chest.removeItem(slot, 1);
            if (removed.isEmpty()) continue;
            if (!KingdomResidentThirst.drink(worker, removed, day)) {
                chest.setItem(slot, removed);
                chest.setChanged();
                return false;
            }
            ItemStack empty = KingdomResidentThirst.consume(removed);
            if (!empty.isEmpty()) KingdomResidentInventory.insert(chest, empty);
            chest.setChanged();
            KingdomNpcData.get(level.getServer()).setDirty();
            return true;
        }
        return false;
    }

    /** The resident eats the real food of its own chest, at home. */
    private static boolean eatHome(MinecraftServer server, ServerLevel level, Villager npc,
                                   KingdomNpcData.Worker worker) {
        if (worker.hunger >= 50 || !worker.physicalBag) return false;
        var chest = homeChest(level, worker);
        if (chest == null) return false;
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            var stack = chest.getItem(slot);
            if (KingdomNpcNutrition.inspect(stack) == null) continue;
            // The product of the enterprise is not the food of the resident.
            if (workProduct(server, worker, stack)) continue;
            if (KingdomResidentHomeStorage.consumeOne(chest, slot,
                    item -> KingdomNpcNutrition.eatPhysical(npc, worker, item))) {
                KingdomNpcData.get(server).setDirty();
                return true;
            }
            return false;
        }
        return false;
    }

    /**
     * The private supplies of the bag go into the personal chest.
     *
     * <p>Only the personal supply is stored: the tool and the goods of the
     * enterprise stay in the bag of the resident.
     */
    private static boolean stowHome(MinecraftServer server, ServerLevel level, Villager npc,
                                    KingdomNpcData.Worker worker) {
        if (!worker.physicalBag) return false;
        var chest = homeChest(level, worker);
        var bag = KingdomResidentInventory.personal(npc);
        if (chest == null || bag == null) return false;
        boolean moved = false;
        for (int slot = 0; slot < Math.min(64, bag.getContainerSize()); slot++) {
            var stack = bag.getItem(slot);
            if (stack.isEmpty()) continue;
            if (!KingdomResidentInventory.isPersonalSupply(stack)) continue;
            if (workProduct(server, worker, stack)) continue;
            var taken = bag.removeItem(slot, 1);
            if (taken.isEmpty()) continue;
            if (!KingdomResidentInventory.insert(chest, taken)) {
                var rest = bag.getItem(slot);
                if (rest.isEmpty()) bag.setItem(slot, taken); else rest.grow(taken.getCount());
                bag.setChanged();
                break;
            }
            moved = true;
        }
        if (!moved) return false;
        bag.setChanged();
        chest.setChanged();
        KingdomResidentInventory.syncToWorker(worker, bag);
        KingdomNpcData.get(server).setDirty();
        return true;
    }

    /** The personal chest of the resident, when the resident is really at home. */
    private static Container homeChest(ServerLevel level, KingdomNpcData.Worker worker) {
        var binding = KingdomResidentHomeStorage.get(level.getServer()).binding(worker.entityId);
        if (binding == null || !binding.dimension().equals(level.dimension().location().toString())) return null;
        BlockPos pos = binding.chest();
        if (!level.hasChunkAt(pos)) return null;
        if (!(level.getEntity(worker.entityId) instanceof Villager resident)) return null;
        if (resident.distanceToSqr(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5) > 6.25) return null;
        return KingdomResidentHomeStorage.chest(level, pos);
    }

    /**
     * Whether the item is a product of the enterprise of the resident.
     *
     * <p>The product of the work is delivered to the enterprise and never
     * eaten at home as a private meal.
     */
    static boolean workProduct(MinecraftServer server, KingdomNpcData.Worker worker, ItemStack stack) {
        if (worker == null || stack == null || stack.isEmpty()) return false;
        var plan = KingdomNpcWorkshopData.get(server).plan(worker.entityId);
        if (plan == null) return false;
        String output = plan.output();
        if (output == null || output.isBlank()) return false;
        return output.equals(KingdomResidentInventory.itemId(stack));
    }

    /**
     * The resident goes back to its working place after the rest.
     *
     * <p>The rest of the Kingdom ends with the work of the Kingdom: the
     * resident walks to its real working place and continues there.
     */
    private static void resumeWork(MinecraftServer server, ServerLevel level, Villager npc,
                                   KingdomNpcData.Worker worker, KingdomResidentAutonomyData state) {
        var modes = MODES.computeIfAbsent(server, ignored -> new HashMap<>());
        var current = KingdomResidentSchedule.modeOf(server, worker.entityId, worker);
        var previous = modes.put(worker.entityId, current);
        if (current != KingdomResidentSchedule.Mode.KINGDOM_WORK) return;
        if (!KingdomNpcWorkday.hasAssignment(server, level, worker)) return;
        BlockPos site = KingdomNpcWorkday.site(server, level, worker);
        if (site == null || !level.hasChunkAt(site)) return;
        if (npc.distanceToSqr(site.getX() + .5, site.getY() + .5, site.getZ() + .5) <= 36) return;
        if (!npc.getNavigation().isDone()) return;
        walkTo(level, npc, site);
        state.reason(worker.entityId, KingdomResidentSchedule.resumesWork(previous, current)
                ? "возвращается на рабочее место после отдыха"
                : "идёт на рабочее место");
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
        int best=-1, score=Integer.MIN_VALUE;
        long expires=Long.MAX_VALUE, now=KingdomFoodFreshness.now();
        for (int slot = 0; slot < Math.min(64, bag.getContainerSize()); slot++) {
            var stack = bag.getItem(slot);
            var meal = KingdomNpcNutrition.inspect(stack);
            if (meal == null || !bag.canTakeItem(bag, slot, stack)) continue;
            // The product of the enterprise is not the food of the resident.
            if (workProduct(level.getServer(), worker, stack)) continue;
            long expiry=KingdomFoodFreshness.expiry(stack);
            int rank=KingdomFoodFreshness.mealScore(worker,meal,expiry,now);
            if(rank>score || rank==score && KingdomFoodFreshness.prefers(expiry,expires)){
                best=slot;score=rank;expires=expiry;
            }
        }
        if(best>=0){
            int slot=best;
            var consumed = bag.removeItem(slot, 1);
            if (consumed.isEmpty()) return false;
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
            if (KingdomNpcNutrition.inspect(bag.getItem(slot)) != null
                    && !workProduct(server, worker, bag.getItem(slot))) return null;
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
