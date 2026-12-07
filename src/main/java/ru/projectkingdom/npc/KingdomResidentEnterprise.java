package ru.projectkingdom.npc;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import ru.projectkingdom.enterprise.EnterpriseBindingRole;
import ru.projectkingdom.enterprise.EnterpriseKind;
import ru.projectkingdom.trade.KingdomMarketData;
import ru.projectkingdom.trade.KingdomMarketService;

/**
 * The full business cycle of an NPC entrepreneur.
 *
 * <p>The cycle of a resident is: capital, renting a room, opening an
 * enterprise, buying raw material, hiring workers, producing, trading and
 * expanding. Every step uses the mechanics of the Kingdom and never a virtual
 * balance:
 *
 * <ul>
 *   <li>the capital of the entrepreneur is the real coins of its wage purse;</li>
 *   <li>the rent is paid with those real coins into a real cashbox;</li>
 *   <li>the raw material is bought on a real market with real coins;</li>
 *   <li>a worker is hired only when the till of the enterprise really holds
 *       the wage and only into a free workplace;</li>
 *   <li>the production and the trade use the existing systems of the
 *       professions and of the city market.</li>
 * </ul>
 *
 * <p>A step that cannot be paid is postponed and the reason is written for
 * the operator. Nothing is ever minted: a missing coin, a missing container
 * or an absent core stops the cycle instead of inventing a result.
 */
public final class KingdomResidentEnterprise {
    private KingdomResidentEnterprise() {}

    /** The steps of the cycle in their natural order. */
    public enum Stage {
        CAPITAL, RENT, OPEN, SUPPLY, HIRE, PRODUCE, TRADE, EXPAND
    }

    /** The result of one step of the cycle. */
    public record Step(Stage stage, boolean changed, String reason) {
        public static Step of(Stage stage, boolean changed, String reason) {
            return new Step(stage, changed, reason);
        }
    }

    /** The venture of one entrepreneur: the firm, its player owner and the NPC manager. */
    public record Venture(UUID enterprise, UUID owner, EnterpriseKind kind, UUID manager) {}

    /** The largest room rent that the purse of a resident can pay in one go. */
    public static final long MAX_RESIDENT_RENT = 10_000L;

    /** The living money of a resident is never spent on a venture. */
    public static long reserve(KingdomNpcData.Worker worker) {
        if (worker == null) return 0L;
        return Math.max(2, worker.dailyWage) * 3L;
    }

    /** Real coins of the resident minus the living reserve. */
    public static long freeCapital(KingdomNpcData.Worker worker) {
        if (worker == null) return 0L;
        long saved = KingdomNpcCareerPolicy.physicalSavings(worker);
        long keep = reserve(worker);
        return saved <= keep ? 0L : saved - keep;
    }

    // ------------------------------------------------------------- venture

    /**
     * The venture of the resident: a firm owned by a player and managed by the
     * resident itself under a signed mandate.
     */
    public static Venture ventureOf(MinecraftServer server, KingdomNpcData.Worker worker) {
        if (server == null || worker == null || worker.entityId == null) return null;
        var firms = KingdomEnterpriseData.get(server);
        var managers = KingdomEnterpriseManagerData.get(server);
        var mandates = KingdomResidentAutonomyData.get(server);
        for (var firm : firms.all()) {
            UUID manager = managers.managerOf(firm.id());
            if (!worker.entityId.equals(manager)) continue;
            var mandate = mandates.mandate(firm.id());
            if (mandate == null || !worker.entityId.equals(mandate.manager())
                    || !firm.owner().equals(mandate.owner())) continue;
            return new Venture(firm.id(), firm.owner(), firms.kind(firm.id()), manager);
        }
        return null;
    }

    /** The step the venture of the resident is standing at right now. */
    public static Stage stageOf(MinecraftServer server, KingdomNpcData.Worker worker) {
        var venture = ventureOf(server, worker);
        if (venture == null) return Stage.CAPITAL;
        return stageOf(server, venture);
    }

    /** The first unfinished step of a known venture. */
    public static Stage stageOf(MinecraftServer server, Venture venture) {
        if (server == null || venture == null) return Stage.CAPITAL;
        var firms = KingdomEnterpriseData.get(server);
        var core = firms.core(venture.enterprise());
        if (core == null || !core.active()) return Stage.OPEN;
        if (!rentPaid(server, venture)) return Stage.RENT;
        if (rawStock(server, venture) <= 0) return Stage.SUPPLY;
        if (workers(server, venture) <= 0) return Stage.HIRE;
        if (!storagesBound(server, venture)) return Stage.PRODUCE;
        if (!hasGoods(server, venture)) return Stage.PRODUCE;
        if (canExpand(server, venture)) return Stage.EXPAND;
        return Stage.TRADE;
    }

    // --------------------------------------------------------------- cycle

    /**
     * Performs exactly one step of the cycle of the resident.
     *
     * <p>The step follows the real state of the world, so a resident without
     * money, without a permit or without a loaded container waits instead of
     * breaking the books.
     */
    public static Step advance(MinecraftServer server, ServerLevel level, Villager npc,
                                KingdomNpcData.Worker worker) {
        if (server == null || level == null || npc == null || worker == null)
            return Step.of(Stage.CAPITAL, false, "нет жителя");
        var venture = ventureOf(server, worker);
        if (venture == null) return open(server, level, worker);
        return switch (stageOf(server, venture)) {
            case OPEN -> Step.of(Stage.OPEN, false, "ядро предприятия ещё не установлено владельцем");
            case RENT -> rent(server, level, worker, venture);
            case SUPPLY -> supply(server, level, npc, worker, venture);
            case HIRE -> hire(server, level, worker, venture);
            case PRODUCE -> produce(server, level, venture);
            case TRADE -> trade(server, level, venture);
            case EXPAND -> expand(server, level, venture);
            default -> Step.of(Stage.CAPITAL, false, "предприятие работает");
        };
    }

    // --------------------------------------------------------------- opening

    /**
     * The resident opens its own enterprise.
     *
     * <p>The owner of the firm is the mayor of the city that granted the
     * charter: the player stays the legal owner of the business, the resident
     * becomes its manager and signs the mandate of the city. The core of the
     * enterprise is placed by the owner, so the venture waits for it.
     */
    public static Step open(MinecraftServer server, ServerLevel level, KingdomNpcData.Worker worker) {
        if (server == null || level == null || worker == null)
            return Step.of(Stage.CAPITAL, false, "нет жителя");
        if (worker.ageYears < 18) return Step.of(Stage.CAPITAL, false, "житель ещё несовершеннолетний");
        var civics = KingdomCivicsData.get(server);
        var town = civics.townOf(worker.entityId);
        if (town == null) return Step.of(Stage.CAPITAL, false, "город не выдал мандат");
        UUID owner = town.mayor();
        if (owner == null) return Step.of(Stage.CAPITAL, false, "у города нет мэра");
        if (freeCapital(worker) <= 0)
            return Step.of(Stage.CAPITAL, false, "свободного капитала нет: копи и береги резерв");
        var firms = KingdomEnterpriseData.get(server);
        var managers = KingdomEnterpriseManagerData.get(server);
        for (var firm : firms.ownedAll(owner))
            if (worker.entityId.equals(managers.managerOf(firm.id())))
                return Step.of(Stage.OPEN, false, "у жителя уже есть предприятие");
        EnterpriseKind kind = kindFor(worker);
        if (kind == null) return Step.of(Stage.CAPITAL, false, "нет подходящего дела");
        String name = kind.defaultPrefix() + " " + (firms.ownedAll(owner).size() + 1);
        var firm = firms.create(owner, name, kind);
        if (firm == null) return Step.of(Stage.OPEN, false, "предприятие не создано: лимит владельца");
        if (!managers.appointNpc(server, owner, firm.id(), worker.entityId, name))
            return Step.of(Stage.OPEN, false, "управляющий не назначен");
        long wage = Math.max(1, Math.min(1000, worker.dailyWage));
        if (!KingdomEnterpriseManagerBehavior.authorize(server, owner, firm.id(), wage * 4L, wage, 1))
            return Step.of(Stage.OPEN, false, "мандат не подписан");
        KingdomResidentDevelopment.get(server).recordVentureStep(worker.entityId, dayOf(level),
                "OPEN", firm.id(), 0L);
        return Step.of(Stage.OPEN, true, "предприятие «" + name + "» зарегистрировано; ждём ядро владельца");
    }

    /** The kind of the business that fits the real trade of the resident. */
    public static EnterpriseKind kindFor(KingdomNpcData.Worker worker) {
        if (worker == null) return null;
        String job = worker.job == null ? "" : worker.job;
        return switch (job) {
            case "farmer" -> EnterpriseKind.FARM;
            case "miner" -> EnterpriseKind.MINE;
            case "lumberjack" -> EnterpriseKind.LUMBER;
            case "smith" -> EnterpriseKind.SMITHY;
            case "baker" -> EnterpriseKind.BAKERY;
            case "potter" -> EnterpriseKind.POTTERY;
            case "weaver" -> EnterpriseKind.TEXTILE;
            case "tanner" -> EnterpriseKind.TANNERY;
            case "builder" -> EnterpriseKind.CONSTRUCTION;
            case "courier" -> EnterpriseKind.COURIER;
            default -> null;
        };
    }

    // --------------------------------------------------------------- renting

    /** True when the venture already rents a room of a real building. */
    public static boolean rentPaid(MinecraftServer server, Venture venture) {
        if (server == null || venture == null) return false;
        var rentals = ru.projectkingdom.property.KingdomRentalsData.get(server);
        for (var room : rentals.rooms())
            if (venture.enterprise().equals(room.tenant())) return true;
        return false;
    }

    /**
     * The entrepreneur rents a real room of a real building and pays the rent
     * with the real coins of its own purse.
     */
    public static Step rent(MinecraftServer server, ServerLevel level, KingdomNpcData.Worker worker,
                            Venture venture) {
        if (server == null || level == null || worker == null || venture == null)
            return Step.of(Stage.RENT, false, "нет данных");
        var rentals = ru.projectkingdom.property.KingdomRentalsData.get(server);
        var deeds = KingdomCivicsData.get(server);
        long now = System.currentTimeMillis();
        long capital = freeCapital(worker);
        for (var room : rentals.rooms()) {
            if (!room.listed() || room.reserved() || room.priceCopper() < 1) continue;
            if (room.priceCopper() > capital || room.priceCopper() > MAX_RESIDENT_RENT) continue;
            var building = rentals.building(room.buildingId());
            if (building == null) continue;
            if (!rentals.canRent(deeds, venture.enterprise(), room.id(), now)) continue;
            var target = rentTarget(server, level, building);
            if (target == null) continue;
            if (!payRent(worker, target, room.priceCopper())) continue;
            if (!rentals.rentPaid(deeds, venture.enterprise(), room.id(), now)) {
                refund(worker, target, room.priceCopper());
                continue;
            }
            KingdomResidentDevelopment.get(server).recordVentureStep(worker.entityId, dayOf(level),
                    "RENT", venture.enterprise(), room.priceCopper());
            return Step.of(Stage.RENT, true, "аренда «" + room.name() + "» оплачена: "
                    + room.priceCopper() + " мед.");
        }
        return Step.of(Stage.RENT, false, "подходящее помещение не найдено или денег не хватает");
    }

    /**
     * The real container that receives the rent of a room: the till of the
     * enterprise that operates the building, otherwise the bank vault of the
     * city of the landlord.
     */
    public static Container rentTarget(MinecraftServer server, ServerLevel level,
                                        ru.projectkingdom.property.KingdomRentalsData.Building building) {
        if (server == null || level == null || building == null) return null;
        var firms = KingdomEnterpriseData.get(server);
        for (var firm : firms.ownedAll(building.owner())) {
            var core = firms.core(firm.id());
            if (core == null || !core.active()) continue;
            if (!core.dimension().equals(level.dimension().location().toString())) continue;
            if (!building.bounds().contains(BlockPos.of(core.packedPos()))) continue;
            var cash = ru.projectkingdom.enterprise.EnterpriseAccessService.snapshot(level, firms,
                    firm.id(), EnterpriseBindingRole.CASHBOX);
            if (cash.status() != ru.projectkingdom.enterprise.EnterpriseAccessService.Status.BOUND_AVAILABLE)
                continue;
            if (cash.container() == null) continue;
            return cash.container();
        }
        var civics = KingdomCivicsData.get(server);
        var town = civics.townOf(building.owner());
        if (town == null) return null;
        return KingdomPhysicalCash.townVault(server, town.id(),
                ru.projectkingdom.administration.AdministrativeBindingRole.BANK_VAULT);
    }

    /** Real coins of the wage purse of the resident into a real cashbox. */
    public static boolean payRent(KingdomNpcData.Worker worker, Container target, long amount) {
        if (worker == null || target == null || amount < 1 || amount > MAX_RESIDENT_RENT) return false;
        if (KingdomNpcCareerPolicy.physicalSavings(worker) < amount) return false;
        return KingdomMarketService.pursePayment(worker).pay(target, amount);
    }

    /** Returns the coins of a failed payment to the resident. */
    public static void refund(KingdomNpcData.Worker worker, Container from, long amount) {
        if (worker == null || from == null || amount < 1 || amount > MAX_RESIDENT_RENT) return;
        var plan = ResidentPhysicalPurchase.cashWage(worker.wagePurse, from, amount, KingdomCurrency::value, KingdomCurrency.coins());
        if (plan == null) return;
        try { plan.commit(); } catch (RuntimeException uncertain) { /* the coins stay where they are */ }
    }

    // ------------------------------------------------------------- supplying

    /** The raw material of the kind of the business. */
    public static String rawItem(EnterpriseKind kind) {
        if (kind == null) return null;
        return switch (kind) {
            case FARM -> "minecraft:wheat_seeds";
            case MINE -> "minecraft:iron_ore";
            case LUMBER -> "minecraft:oak_log";
            case SMITHY -> "minecraft:iron_ingot";
            case BAKERY -> "minecraft:wheat";
            case POTTERY -> "minecraft:clay_ball";
            case TEXTILE -> "minecraft:string";
            case TANNERY -> "minecraft:leather";
            case CONSTRUCTION -> "minecraft:cobblestone";
            case COURIER -> "minecraft:paper";
            default -> null;
        };
    }

    /**
     * Buys the real raw material of the business on a real market and puts it
     * into the real raw storage of the enterprise.
     */
    public static Step supply(MinecraftServer server, ServerLevel level, Villager npc,
                               KingdomNpcData.Worker worker, Venture venture) {
        if (server == null || level == null || npc == null || worker == null || venture == null)
            return Step.of(Stage.SUPPLY, false, "нет данных");
        String item = rawItem(venture.kind());
        if (item == null) return Step.of(Stage.SUPPLY, false, "у дела нет сырья");
        long capital = freeCapital(worker);
        if (capital <= 0) return Step.of(Stage.SUPPLY, false, "свободного капитала нет");
        var storage = rawStorage(server, level, venture);
        if (storage == null) return Step.of(Stage.SUPPLY, false, "нет привязанного склада сырья");
        var marketData = KingdomMarketData.get(server);
        var offers = KingdomMarketService.offers(marketData, item, market -> true);
        if (offers.isEmpty()) return Step.of(Stage.SUPPLY, false, "сырьё не продаётся на рынке");
        var offer = KingdomMarketService.chooseOffer(offers, capital);
        if (offer == null) return Step.of(Stage.SUPPLY, false, "сырьё дороже свободного капитала");
        var market = marketData.market(offer.marketId());
        if (market == null) return Step.of(Stage.SUPPLY, false, "рынок не найден");
        int amount = Math.max(1, Math.min(offer.available(),
                (int) Math.min(16, capital / Math.max(1, offer.unitPrice()))));
        if (!KingdomMarketService.buyForNpc(server, level, npc, worker, market, item, amount))
            return Step.of(Stage.SUPPLY, false, "рынок недоступен или денег не хватает");
        var bag = KingdomResidentInventory.personal(npc);
        if (bag == null) return Step.of(Stage.SUPPLY, false, "нет личного инвентаря");
        int delivered = KingdomMarketService.deliver(storage, bag, item, amount);
        KingdomResidentInventory.syncToWorker(worker, bag);
        KingdomNpcData.get(server).setDirty();
        if (delivered <= 0) return Step.of(Stage.SUPPLY, false, "сырьё не доставлено на склад");
        KingdomResidentDevelopment.get(server).recordVentureStep(worker.entityId, dayOf(level),
                "SUPPLY", venture.enterprise(), offer.unitPrice() * amount);
        return Step.of(Stage.SUPPLY, true, "закуплено сырьё: " + delivered + " шт. " + item);
    }

    /** The real container of the raw storage of the venture. */
    public static Container rawStorage(MinecraftServer server, ServerLevel level, Venture venture) {
        if (server == null || level == null || venture == null) return null;
        var binding = KingdomEnterpriseData.get(server).storageBinding(venture.enterprise(),
                EnterpriseBindingRole.RAW_STORAGE);
        if (binding == null) return null;
        if (!binding.dimension().equals(level.dimension().location().toString())) return null;
        if (!level.hasChunkAt(binding.pos())) return null;
        return KingdomContainerAccess.resolve(level, binding.pos());
    }

    /** The amount of the real raw material of the venture. */
    public static long rawStock(MinecraftServer server, Venture venture) {
        if (server == null || venture == null) return 0L;
        String item = rawItem(venture.kind());
        if (item == null) return 0L;
        var firms = KingdomEnterpriseData.get(server);
        for (var level : server.getAllLevels()) {
            var binding = firms.storageBinding(venture.enterprise(), EnterpriseBindingRole.RAW_STORAGE);
            if (binding == null) return 0L;
            if (!binding.dimension().equals(level.dimension().location().toString())) continue;
            if (!level.hasChunkAt(binding.pos())) continue;
            var container = KingdomContainerAccess.resolve(level, binding.pos());
            if (container == null) continue;
            long count = 0;
            for (int i = 0; i < container.getContainerSize(); i++) {
                var stack = container.getItem(i);
                if (!stack.isEmpty() && net.minecraft.core.registries.BuiltInRegistries.ITEM
                        .getKey(stack.getItem()).toString().equals(item)) count += stack.getCount();
            }
            if (count > 0) return count;
        }
        return 0L;
    }

    // ---------------------------------------------------------------- hiring

    /** The number of the real workers of the venture. */
    public static int workers(MinecraftServer server, Venture venture) {
        if (server == null || venture == null) return 0;
        int count = 0;
        for (var contract : KingdomEnterprisePayrollData.get(server).all())
            if (contract.enterprise().equals(venture.enterprise()) && contract.active()) count++;
        return count;
    }

    /**
     * Hires a real worker into a free workplace of the venture.
     *
     * <p>The wage is a real wage: the till of the enterprise must really hold
     * it before the contract is concluded, and only a free workplace of the
     * level of the enterprise may be filled.
     */
    public static Step hire(MinecraftServer server, ServerLevel level, KingdomNpcData.Worker worker,
                            Venture venture) {
        if (server == null || level == null || worker == null || venture == null)
            return Step.of(Stage.HIRE, false, "нет данных");
        var firms = KingdomEnterpriseData.get(server);
        var core = firms.core(venture.enterprise());
        if (core == null || !core.active()) return Step.of(Stage.HIRE, false, "ядро предприятия не активно");
        var mandate = KingdomResidentAutonomyData.get(server).mandate(venture.enterprise());
        if (mandate == null) return Step.of(Stage.HIRE, false, "мандат не подписан");
        int limit = KingdomEnterpriseTierData.get(server).limitsOf(venture.enterprise()).workplaces();
        int used = workers(server, venture);
        if (used >= limit) return Step.of(Stage.HIRE, false, "нет свободного рабочего места");
        var cash = ru.projectkingdom.enterprise.EnterpriseAccessService.snapshot(level, firms,
                venture.enterprise(), EnterpriseBindingRole.CASHBOX);
        if (cash.status() != ru.projectkingdom.enterprise.EnterpriseAccessService.Status.BOUND_AVAILABLE)
            return Step.of(Stage.HIRE, false, "касса предприятия недоступна");
        long funded = Math.min(firms.find(venture.enterprise()).cash(), KingdomPhysicalCash.value(cash.container()));
        long wage = mandate.offeredDailyWage();
        long committed = 0;
        for (var contract : KingdomEnterprisePayrollData.get(server).all())
            if (contract.enterprise().equals(venture.enterprise())) committed += contract.owed();
        if (!KingdomEnterpriseManagerBehavior.canHire(used, mandate.workers(), committed, wage,
                mandate.dailyPayrollLimit(), funded))
            return Step.of(Stage.HIRE, false, "в кассе нет денег на зарплату");
        String profession = KingdomLivingWorldService.profession(venture.kind());
        if (profession == null) return Step.of(Stage.HIRE, false, "у дела нет профессии");
        var candidate = candidate(server, profession);
        if (candidate == null) return Step.of(Stage.HIRE, false, "нет свободного работника подходящей профессии");
        var result = KingdomLivingWorldService.hire(server, venture.manager(), venture.enterprise(),
                candidate.entityId, wage, false);
        if (!result.accepted()) return Step.of(Stage.HIRE, false, "наём не состоялся: " + result.reason());
        KingdomResidentDevelopment.get(server).recordVentureStep(worker.entityId, dayOf(level),
                "HIRE", venture.enterprise(), wage);
        return Step.of(Stage.HIRE, true, "нанят работник: " + profession + ", ставка " + wage + " мед.");
    }

    /** A free resident whose trade fits the business. */
    public static KingdomNpcData.Worker candidate(MinecraftServer server, String profession) {
        if (server == null || profession == null) return null;
        for (var person : KingdomNpcData.get(server).all()) {
            if (person.ageYears < 18 || person.employer != null || person.contractPaused) continue;
            if (person.inventoryRecoveryRequired) continue;
            if (!profession.equals(person.job)) continue;
            return person;
        }
        return null;
    }

    // -------------------------------------------------------------- producing

    /** True when both storages of the venture are bound to real containers. */
    public static boolean storagesBound(MinecraftServer server, Venture venture) {
        if (server == null || venture == null) return false;
        var firms = KingdomEnterpriseData.get(server);
        return firms.storageBinding(venture.enterprise(), EnterpriseBindingRole.RAW_STORAGE) != null
                && firms.storageBinding(venture.enterprise(), EnterpriseBindingRole.FINISHED_STORAGE) != null;
    }

    /**
     * Binds the real containers of the venture to the real enterprise, so the
     * existing production systems of the profession can work with them.
     */
    public static Step produce(MinecraftServer server, ServerLevel level, Venture venture) {
        if (server == null || level == null || venture == null)
            return Step.of(Stage.PRODUCE, false, "нет данных");
        if (storagesBound(server, venture))
            return Step.of(Stage.PRODUCE, false, "работа мастерской идёт");
        if (!bindStorages(server, level, venture))
            return Step.of(Stage.PRODUCE, false, "нужны свои сундуки сырья и продукции рядом с ядром");
        return Step.of(Stage.PRODUCE, true, "склады предприятия привязаны к настоящим сундукам");
    }

    /**
     * Binds the free containers around the core of the venture to the
     * enterprise. A container of another enterprise is never taken.
     */
    public static boolean bindStorages(MinecraftServer server, ServerLevel level, Venture venture) {
        if (server == null || level == null || venture == null) return false;
        var firms = KingdomEnterpriseData.get(server);
        var core = firms.core(venture.enterprise());
        if (core == null || !core.active()) return false;
        if (!core.dimension().equals(level.dimension().location().toString())) return false;
        BlockPos center = BlockPos.of(core.packedPos());
        boolean bound = false;
        int found = 0;
        for (int x = -6; x <= 6 && found < 2; x++)
            for (int y = -3; y <= 3 && found < 2; y++)
                for (int z = -6; z <= 6 && found < 2; z++) {
                    BlockPos pos = center.offset(x, y, z);
                    if (!level.hasChunkAt(pos)) continue;
                    if (!(level.getBlockEntity(pos) instanceof Container)) continue;
                    if (firms.storageClaimedByOther(venture.enterprise(),
                            level.dimension().location().toString(), pos)) continue;
                    var role = found == 0 ? EnterpriseBindingRole.RAW_STORAGE : EnterpriseBindingRole.FINISHED_STORAGE;
                    if (firms.storageBinding(venture.enterprise(), role) != null) continue;
                    if (!firms.bindStorage(venture.manager(), venture.enterprise(), role,
                            level.dimension().location().toString(), pos)) continue;
                    found++;
                    bound = true;
                }
        return bound;
    }

    // ---------------------------------------------------------------- trading

    /** True when the finished storage of the venture really holds goods. */
    public static boolean hasGoods(MinecraftServer server, Venture venture) {
        if (server == null || venture == null) return false;
        var firms = KingdomEnterpriseData.get(server);
        for (var level : server.getAllLevels()) {
            var binding = firms.storageBinding(venture.enterprise(), EnterpriseBindingRole.FINISHED_STORAGE);
            if (binding == null) return false;
            if (!binding.dimension().equals(level.dimension().location().toString())) continue;
            if (!level.hasChunkAt(binding.pos())) continue;
            var container = KingdomContainerAccess.resolve(level, binding.pos());
            if (container == null) continue;
            for (int i = 0; i < container.getContainerSize(); i++)
                if (!container.getItem(i).isEmpty()) return true;
        }
        return false;
    }

    /**
     * Sells the real goods of the venture: the goods leave the real finished
     * storage and the real coins of the city market arrive in the real till.
     */
    public static Step trade(MinecraftServer server, ServerLevel level, Venture venture) {
        if (server == null || level == null || venture == null)
            return Step.of(Stage.TRADE, false, "нет данных");
        var firms = KingdomEnterpriseData.get(server);
        var finished = finishedStorage(server, level, venture);
        if (finished == null) return Step.of(Stage.TRADE, false, "нет привязанного склада продукции");
        var cash = ru.projectkingdom.enterprise.EnterpriseAccessService.snapshot(level, firms,
                venture.enterprise(), EnterpriseBindingRole.CASHBOX);
        if (cash.status() != ru.projectkingdom.enterprise.EnterpriseAccessService.Status.BOUND_AVAILABLE)
            return Step.of(Stage.TRADE, false, "касса предприятия недоступна");
        var till = cash.container();
        var marketData = KingdomMarketData.get(server);
        for (var market : marketData.all()) {
            if (!market.dimension.equals(level.dimension().location().toString())) continue;
            var cashbox = KingdomMarketService.cashbox(level, market);
            var warehouse = KingdomMarketService.warehouse(level, market);
            if (cashbox == null || warehouse == null) continue;
            String item = null;
            int available = 0;
            for (int i = 0; i < finished.getContainerSize(); i++) {
                var stack = finished.getItem(i);
                if (stack.isEmpty()) continue;
                String id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                if (item == null) { item = id; available = stack.getCount(); }
                else if (id.equals(item)) available += stack.getCount();
            }
            if (item == null || available <= 0) continue;
            var payout = new KingdomMarketService.Payout() {
                @Override public long available(Container box) { return KingdomPhysicalCash.value(box); }
                @Override public boolean pay(Container box, long amount, Container recipient) {
                    return KingdomPhysicalCash.move(box, till, amount);
                }
            };
            boolean sold = KingdomMarketService.sellToMarket(marketData, market, cashbox, warehouse, item,
                    available, market.priceCopper, finished, payout, venture.manager(),
                    Math.max(0, level.getDayTime() / 24000L));
            if (!sold) continue;
            firms.creditTill(level, venture.enterprise(), market.priceCopper * available);
            KingdomResidentDevelopment.get(server).recordVentureStep(venture.manager(), dayOf(level),
                    "TRADE", venture.enterprise(), market.priceCopper * available);
            return Step.of(Stage.TRADE, true, "продано на рынке: " + available + " шт. " + item);
        }
        return Step.of(Stage.TRADE, false, "нет покупателя на городском рынке");
    }

    /** The real container of the finished storage of the venture. */
    public static Container finishedStorage(MinecraftServer server, ServerLevel level, Venture venture) {
        if (server == null || level == null || venture == null) return null;
        var binding = KingdomEnterpriseData.get(server).storageBinding(venture.enterprise(),
                EnterpriseBindingRole.FINISHED_STORAGE);
        if (binding == null) return null;
        if (!binding.dimension().equals(level.dimension().location().toString())) return null;
        if (!level.hasChunkAt(binding.pos())) return null;
        return KingdomContainerAccess.resolve(level, binding.pos());
    }

    // --------------------------------------------------------------- expanding

    /** True when the venture may grow: a free level and a funded till. */
    public static boolean canExpand(MinecraftServer server, Venture venture) {
        if (server == null || venture == null) return false;
        var tiers = KingdomEnterpriseTierData.get(server);
        if (tiers.tierOf(venture.enterprise()).next() == null) return false;
        var mandate = KingdomResidentAutonomyData.get(server).mandate(venture.enterprise());
        if (mandate == null) return false;
        return workers(server, venture) < tiers.limitsOf(venture.enterprise()).workplaces();
    }

    /**
     * Expands the venture: the next level of the enterprise is granted when
     * the real building proves it and the till holds the reserve of the
     * payroll.
     */
    public static Step expand(MinecraftServer server, ServerLevel level, Venture venture) {
        if (server == null || level == null || venture == null)
            return Step.of(Stage.EXPAND, false, "нет данных");
        var tiers = KingdomEnterpriseTierData.get(server);
        var tier = tiers.tierOf(venture.enterprise());
        if (tier.next() == null) return Step.of(Stage.EXPAND, false, "максимальный уровень предприятия");
        var firms = KingdomEnterpriseData.get(server);
        var cash = ru.projectkingdom.enterprise.EnterpriseAccessService.snapshot(level, firms,
                venture.enterprise(), EnterpriseBindingRole.CASHBOX);
        if (cash.status() != ru.projectkingdom.enterprise.EnterpriseAccessService.Status.BOUND_AVAILABLE)
            return Step.of(Stage.EXPAND, false, "касса предприятия недоступна");
        long funded = Math.min(firms.find(venture.enterprise()).cash(), KingdomPhysicalCash.value(cash.container()));
        var mandate = KingdomResidentAutonomyData.get(server).mandate(venture.enterprise());
        long wage = mandate == null ? 1L : Math.max(1L, mandate.offeredDailyWage());
        if (funded < wage * 4L)
            return Step.of(Stage.EXPAND, false, "доход пока не покрывает расширение");
        var status = tiers.upgrade(server, venture.enterprise(), venture.manager());
        if (status != KingdomEnterpriseTierData.UpgradeStatus.GRANTED)
            return Step.of(Stage.EXPAND, false, "уровень не выдан: " + status);
        KingdomResidentDevelopment.get(server).recordVentureStep(venture.manager(), dayOf(level),
                "EXPAND", venture.enterprise(), 0L);
        return Step.of(Stage.EXPAND, true, "предприятие выросло: рабочих "
                + tiers.limitsOf(venture.enterprise()).workplaces());
    }

    // -------------------------------------------------------------- helpers

    /** The game day of the world: the day a step of the cycle belongs to. */
    public static long dayOf(ServerLevel level) {
        return level == null ? 0L : level.getDayTime() / 24000L;
    }

    /** The list of the storages of the venture that are really bound. */
    public static List<String> storages(MinecraftServer server, Venture venture) {
        List<String> result = new ArrayList<>();
        if (server == null || venture == null) return result;
        var firms = KingdomEnterpriseData.get(server);
        for (var role : new EnterpriseBindingRole[]{EnterpriseBindingRole.RAW_STORAGE,
                EnterpriseBindingRole.FINISHED_STORAGE}) {
            var binding = firms.storageBinding(venture.enterprise(), role);
            if (binding == null) continue;
            result.add(role.title() + ": " + binding.dimension() + " " + binding.pos());
        }
        return result;
    }
}
