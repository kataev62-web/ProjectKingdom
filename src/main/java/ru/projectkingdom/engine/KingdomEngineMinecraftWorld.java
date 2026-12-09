package ru.projectkingdom.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import ru.projectkingdom.administration.AdministrativeBindingRole;
import ru.projectkingdom.administration.KingdomAdministrationData;
import ru.projectkingdom.engine.proto.AssignWorkPlan;
import ru.projectkingdom.enterprise.EnterpriseBindingRole;
import ru.projectkingdom.npc.KingdomCivicsData;
import ru.projectkingdom.npc.KingdomConstructionData;
import ru.projectkingdom.npc.KingdomConstructionWork;
import ru.projectkingdom.npc.KingdomCurrency;
import ru.projectkingdom.npc.KingdomEnterpriseData;
import ru.projectkingdom.npc.KingdomEnterprisePayrollData;
import ru.projectkingdom.npc.KingdomEnterpriseRawStores;
import ru.projectkingdom.npc.KingdomNpcData;
import ru.projectkingdom.npc.KingdomPhysicalCash;
import ru.projectkingdom.npc.KingdomResidentInventory;
import ru.projectkingdom.npc.KingdomTerritories;
import ru.projectkingdom.trade.KingdomMarketData;
import ru.projectkingdom.trade.KingdomMarketService;

/**
 * The physical world seen by the Kingdom Engine.
 *
 * <p>Every method performs a real operation in the Minecraft world or refuses it. The engine can
 * therefore never obtain resources, coins or work that does not exist.</p>
 */
public final class KingdomEngineMinecraftWorld implements KingdomEngineWorld, KingdomEngineOperations {

    private static final char SEPARATOR = '|';

    private final MinecraftServer server;

    public KingdomEngineMinecraftWorld(MinecraftServer server) {
        this.server = server;
    }

    @Override
    public boolean residentExists(String npcId) {
        return worker(npcId) != null;
    }

    @Override
    public boolean residentAlive(String npcId) {
        KingdomNpcData.Worker worker = worker(npcId);
        if (worker == null) {
            return false;
        }
        Entity entity = entity(worker.entityId);
        return entity instanceof Villager villager && villager.isAlive() && !villager.isRemoved();
    }

    @Override
    public String residentName(String npcId) {
        KingdomNpcData.Worker worker = worker(npcId);
        return worker == null ? "" : worker.name;
    }

    @Override
    public boolean residentHasTool(String npcId, String toolId) {
        if (toolId == null || toolId.isEmpty()) {
            return true;
        }
        KingdomNpcData.Worker worker = worker(npcId);
        if (worker == null) {
            return false;
        }
        Entity entity = entity(worker.entityId);
        if (!(entity instanceof Villager resident)) {
            return false;
        }
        Container personal = KingdomResidentInventory.personal(resident);
        if (personal == null) {
            return false;
        }
        for (int slot = 0; slot < personal.getContainerSize(); slot++) {
            ItemStack stack = personal.getItem(slot);
            if (stack.isEmpty()) {
                continue;
            }
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            if (id.equals(toolId) || id.startsWith(toolId + "_")) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean assignWork(String npcId, String enterpriseId, String workplaceId, String kind, String taskId) {
        KingdomNpcData.Worker worker = worker(npcId);
        if (worker == null) {
            return false;
        }
        Entity entity = entity(worker.entityId);
        if (!(entity instanceof Villager resident) || !resident.isAlive()) {
            return false;
        }
        if (worker.order != null && worker.order.equals("work") && !workplaceId.isEmpty()
                && workplaceId.equals(worker.workplaceId)) {
            // The resident already works on this workplace.
            return true;
        }
        worker.order = "work";
        // The engine owns the work of this resident while the flag stands: the
        // planner of the mod does not take the job away from the engine.
        worker.engineAssigned = true;
        worker.autonomousIntent = "CONTINUE_ASSIGNED_JOB";
        if (!workplaceId.isEmpty()) {
            worker.workplaceId = workplaceId;
        }
        if (!enterpriseId.isEmpty()) {
            // The employer of the resident is the owner of the firm: the work
            // happens with the authority of the owner of the land.
            worker.employer = ownerOf(parseUuid(enterpriseId));
        }
        if (kind != null && !kind.isEmpty()) {
            worker.smithRecipeId = "";
        }
        worker.hasWorkstation = true;
        worker.workX = (int) Math.floor(resident.getX());
        worker.workY = (int) Math.floor(resident.getY());
        worker.workZ = (int) Math.floor(resident.getZ());
        KingdomNpcData.get(server).setDirty();
        return true;
    }

    @Override
    public Map<String, Integer> deliverGoods(String carrierId, String fromStorage, String toStorage,
                                              Map<String, Integer> items) {
        Map<String, Integer> missing = new LinkedHashMap<>(items);
        KingdomNpcData.Worker worker = worker(carrierId);
        Entity entity = worker == null ? null : entity(worker.entityId);
        if (!(entity instanceof Villager resident) || !resident.isAlive()) {
            return missing;
        }
        Storage source = storage(fromStorage);
        Storage target = storage(toStorage);
        if (source == null || target == null) {
            return missing;
        }
        // The carrier works in one dimension: the goods of another dimension are
        // not his business.
        String dimension = source.level().dimension().location().toString();
        if (!dimension.equals(target.level().dimension().location().toString())
                || !dimension.equals(worker.dimension)) {
            return missing;
        }
        // The carrier must be employed: the enterprise owns the storages and the
        // route between them.
        if (worker.employer == null) {
            return missing;
        }
        KingdomTerritories access = KingdomTerritories.get(server);
        if (!access.usable(source.level(), source.pos(), worker.employer, "raw")
                || !access.usable(target.level(), target.pos(), worker.employer, "finished")) {
            return missing;
        }
        // The goods must really lie in the source storage.
        Map<String, Integer> available = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : items.entrySet()) {
            if (entry.getValue() <= 0) {
                missing.remove(entry.getKey());
                continue;
            }
            available.put(entry.getKey(), count(source.container(), entry.getKey()));
        }
        boolean something = false;
        for (Map.Entry<String, Integer> entry : available.entrySet()) {
            if (entry.getValue() <= 0) {
                continue;
            }
            something = true;
            missing.remove(entry.getKey());
        }
        if (!something) {
            return missing;
        }
        // The carrier brings the goods himself: the mod binds the real route and
        // the resident walks to the source, takes the goods and walks to the
        // destination. Nothing is moved between the storages by the engine.
        worker.hasSource = true;
        worker.sourceX = source.pos().getX();
        worker.sourceY = source.pos().getY();
        worker.sourceZ = source.pos().getZ();
        worker.hasDestination = true;
        worker.destX = target.pos().getX();
        worker.destY = target.pos().getY();
        worker.destZ = target.pos().getZ();
        worker.order = "haul";
        KingdomNpcData.get(server).setDirty();
        BlockPos pickup = source.pos();
        if (source.level().hasChunkAt(pickup) && resident.level() == source.level()
                && resident.distanceToSqr(pickup.getX() + 0.5, pickup.getY() + 0.5, pickup.getZ() + 0.5) > 6.25
                && resident.getNavigation().isDone()) {
            resident.getNavigation().moveTo(pickup.getX() + 0.5, pickup.getY(), pickup.getZ() + 0.5, 0.8);
        }
        return missing;
    }

    /** Counts the items of a resource that lie in a container. */
    private static int count(Container container, String resource) {
        int amount = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (stack.isEmpty()) {
                continue;
            }
            if (BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(resource)) {
                amount += stack.getCount();
            }
        }
        return amount;
    }

    @Override
    public long cashDeskValue(String enterpriseId) {
        Container till = cashDesk(enterpriseId);
        if (till == null) {
            return 0L;
        }
        return Math.max(0L, KingdomPhysicalCash.value(till));
    }

    @Override
    public boolean wageBookedByMod(String npcId) {
        KingdomNpcData.Worker worker = worker(npcId);
        if (worker == null || worker.employer == null) {
            return false;
        }
        // The ledger of the mod owns the wage of the resident: the engine must
        // not pay it a second time.
        for (KingdomEnterprisePayrollData.Employment contract
                : KingdomEnterprisePayrollData.get(server).all()) {
            if (contract.active() && contract.worker().equals(worker.entityId) && contract.owed() > 0L) {
                return true;
            }
        }
        return false;
    }

    @Override
    public long payResident(String npcId, String enterpriseId, long copper) {
        if (copper <= 0L) {
            return 0L;
        }
        Container till = cashDesk(enterpriseId);
        KingdomNpcData.Worker worker = worker(npcId);
        if (till == null || worker == null) {
            return 0L;
        }
        Entity entity = entity(worker.entityId);
        if (!(entity instanceof Villager resident)) {
            return 0L;
        }
        Container personal = KingdomResidentInventory.personal(resident);
        if (personal == null) {
            return 0L;
        }
        long remaining = copper;
        long paid = 0L;
        for (int slot = 0; slot < till.getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = till.getItem(slot);
            if (stack.isEmpty()) {
                continue;
            }
            long value = KingdomCurrency.value(stack.copyWithCount(1));
            if (value <= 0L) {
                continue;
            }
            while (stack.getCount() > 0 && remaining > 0) {
                ItemStack coin = stack.copyWithCount(1);
                if (!KingdomResidentInventory.insert(personal, coin)) {
                    break;
                }
                stack.shrink(1);
                remaining -= value;
                paid += value;
            }
            till.setItem(slot, stack);
        }
        till.setChanged();
        return paid;
    }

    @Override
    public long nowMillis() {
        return System.currentTimeMillis();
    }

    // ------------------------------------------------------------------
    // The physical operations of the engine.
    // ------------------------------------------------------------------

    @Override
    public int deliveredAmount(String toStorage, Map<String, Integer> expected, Map<String, Integer> baseline) {
        Storage target = storage(toStorage);
        if (target == null || expected == null || expected.isEmpty()) {
            return 0;
        }
        int arrived = 0;
        for (Map.Entry<String, Integer> entry : expected.entrySet()) {
            int want = entry.getValue() == null ? 0 : entry.getValue();
            if (want <= 0) {
                continue;
            }
            int before = baseline == null ? 0 : baseline.getOrDefault(entry.getKey(), 0);
            int now = count(target.container(), entry.getKey());
            arrived += Math.min(want, Math.max(0, now - before));
        }
        return arrived;
    }

    @Override
    public Map<String, Integer> storageContents(String storageId) {
        Map<String, Integer> contents = new LinkedHashMap<>();
        Storage target = storage(storageId);
        if (target == null) {
            return contents;
        }
        for (int slot = 0; slot < target.container().getContainerSize(); slot++) {
            ItemStack stack = target.container().getItem(slot);
            if (stack.isEmpty()) {
                continue;
            }
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            contents.merge(id, stack.getCount(), Integer::sum);
        }
        return contents;
    }

    @Override
    public String carrierOf(String enterpriseId, String settlementId) {
        UUID enterprise = parseUuid(enterpriseId);
        for (KingdomNpcData.Worker worker : KingdomNpcData.get(server).all()) {
            if (enterprise != null && enterprise.equals(worker.employer) && freeCarrier(worker)) {
                return String.valueOf(worker.id);
            }
        }
        for (KingdomNpcData.Worker worker : KingdomNpcData.get(server).all()) {
            if (settlementId != null && settlementId.equals(worker.settlement) && freeCarrier(worker)) {
                return String.valueOf(worker.id);
            }
        }
        return "";
    }

    @Override
    public long buyAtMarket(String enterpriseId, String settlementId, String resource, int quantity,
                            long maxTotalPrice) {
        if (resource == null || resource.isEmpty() || quantity <= 0) {
            return 0L;
        }
        UUID enterprise = parseUuid(enterpriseId);
        KingdomMarketData data = KingdomMarketData.get(server);
        KingdomMarketData.Market market = marketOf(data, enterprise, settlementId);
        if (market == null) {
            return 0L;
        }
        ServerLevel level = level(market.dimension);
        if (level == null) {
            return 0L;
        }
        Container cashbox = KingdomMarketService.cashbox(level, market);
        Container warehouse = KingdomMarketService.warehouse(level, market);
        Container till = enterprise == null ? null : cashDesk(enterpriseId);
        Container buyer = enterprise == null ? null : rawStorage(enterprise);
        UUID actor = actorOf(enterprise, settlementId);
        if (cashbox == null || warehouse == null || till == null || buyer == null || actor == null) {
            return 0L;
        }
        long unit = market.priceCopper;
        long total = unit * quantity;
        if (unit <= 0L || total > maxTotalPrice) {
            return 0L;
        }
        if (!KingdomMarketService.buyFromMarket(data, market, cashbox, warehouse, resource, quantity, unit,
                containerPayment(till), buyer, actor, day())) {
            return 0L;
        }
        return total;
    }

    @Override
    public long sellAtMarket(String enterpriseId, String settlementId, String resource, int quantity,
                             long minTotalPrice) {
        if (resource == null || resource.isEmpty() || quantity <= 0) {
            return 0L;
        }
        UUID enterprise = parseUuid(enterpriseId);
        KingdomMarketData data = KingdomMarketData.get(server);
        KingdomMarketData.Market market = marketOf(data, enterprise, settlementId);
        if (market == null) {
            return 0L;
        }
        ServerLevel level = level(market.dimension);
        if (level == null) {
            return 0L;
        }
        Container cashbox = KingdomMarketService.cashbox(level, market);
        Container warehouse = KingdomMarketService.warehouse(level, market);
        Container seller = enterprise == null ? null : rawStorage(enterprise);
        Container till = enterprise == null ? null : cashDesk(enterpriseId);
        UUID actor = actorOf(enterprise, settlementId);
        if (cashbox == null || warehouse == null || seller == null || till == null || actor == null) {
            return 0L;
        }
        long unit = market.priceCopper;
        long total = unit * quantity;
        if (unit <= 0L || total < minTotalPrice) {
            return 0L;
        }
        if (!KingdomMarketService.sellToMarket(data, market, cashbox, warehouse, resource, quantity, unit, seller,
                containerPayout(), actor, day())) {
            return 0L;
        }
        return total;
    }

    @Override
    public long collectSettlementTax(String settlementId, long amount) {
        if (amount <= 0L) {
            return 0L;
        }
        UUID town = parseUuid(settlementId);
        if (town == null) {
            return 0L;
        }
        KingdomCivicsData civics = KingdomCivicsData.get(server);
        KingdomCivicsData.Town record = civics.townById(town);
        if (record == null || record.nation() == null) {
            return 0L;
        }
        Container from = KingdomPhysicalCash.townVault(server, town, AdministrativeBindingRole.TREASURY_VAULT);
        Container to = KingdomPhysicalCash.townVault(server, record.nation(), AdministrativeBindingRole.TREASURY_VAULT);
        if (from == null || to == null || !KingdomPhysicalCash.canMove(from, to, amount)) {
            return 0L;
        }
        // The coins move first: the bookkeeping follows the real money.
        if (!KingdomPhysicalCash.move(from, to, amount)) {
            return 0L;
        }
        if (!civics.townPaysNation(record.mayor(), amount)) {
            KingdomPhysicalCash.move(to, from, amount);
            return 0L;
        }
        return amount;
    }

    @Override
    public String deliverConstructionMaterials(String siteId, String enterpriseId, String carrierId,
                                               Map<String, Integer> items) {
        UUID site = parseUuid(siteId);
        UUID enterprise = parseUuid(enterpriseId);
        if (site == null || enterprise == null || items == null || items.isEmpty()) {
            return "";
        }
        KingdomConstructionData data = KingdomConstructionData.get(server);
        KingdomConstructionData.Project project = data.find(site);
        if (project == null) {
            return "";
        }
        KingdomConstructionData.Status status = project.status();
        if (status != KingdomConstructionData.Status.WAITING_MATERIALS
                && status != KingdomConstructionData.Status.BUILDING) {
            return "";
        }
        ServerLevel level = level(project.dimension());
        if (level == null) {
            return "";
        }
        BlockPos depot = KingdomConstructionWork.depotPosition(level, data.marker(project), project.owner());
        if (depot == null) {
            return "";
        }
        KingdomEnterpriseRawStores.Source store = rawStore(enterprise);
        if (store == null) {
            return "";
        }
        boolean something = false;
        for (Map.Entry<String, Integer> entry : items.entrySet()) {
            if (entry.getValue() != null && entry.getValue() > 0 && count(store.inventory(), entry.getKey()) > 0) {
                something = true;
            }
        }
        if (!something) {
            return "";
        }
        KingdomNpcData.Worker worker = worker(carrierId);
        Entity entity = worker == null ? null : entity(worker.entityId);
        if (!(entity instanceof Villager resident) || !resident.isAlive()) {
            return "";
        }
        // The carrier walks to the storage, takes the goods and brings them to the depot.
        worker.hasSource = true;
        worker.sourceX = store.pos().getX();
        worker.sourceY = store.pos().getY();
        worker.sourceZ = store.pos().getZ();
        worker.hasDestination = true;
        worker.destX = depot.getX();
        worker.destY = depot.getY();
        worker.destZ = depot.getZ();
        worker.order = "haul";
        KingdomNpcData.get(server).setDirty();
        if (level.hasChunkAt(store.pos()) && resident.level() == level
                && resident.distanceToSqr(store.pos().getX() + 0.5, store.pos().getY() + 0.5,
                        store.pos().getZ() + 0.5) > 6.25 && resident.getNavigation().isDone()) {
            resident.getNavigation().moveTo(store.pos().getX() + 0.5, store.pos().getY(), store.pos().getZ() + 0.5, 0.8);
        }
        return depotStorageId(site.toString(), project.dimension(), depot);
    }

    /** The identifier of a depot: the engine uses it to confirm the delivery. */
    public static String depotStorageId(String siteId, String dimension, BlockPos pos) {
        List<String> parts = new ArrayList<>();
        parts.add("site");
        parts.add(siteId);
        parts.add("raw");
        parts.add(dimension);
        parts.add(String.valueOf(pos.getX()));
        parts.add(String.valueOf(pos.getY()));
        parts.add(String.valueOf(pos.getZ()));
        return String.join(String.valueOf(SEPARATOR), parts);
    }

    @Override
    public long bankOperation(String bankId, String accountId, String action, long amount, String enterpriseId) {
        if (amount <= 0L || action == null || action.isEmpty()) {
            return 0L;
        }
        UUID town = parseUuid(bankId);
        if (town == null) {
            return 0L;
        }
        Container vault = KingdomPhysicalCash.townVault(server, town, AdministrativeBindingRole.BANK_VAULT);
        Container till = cashDesk(enterpriseId);
        if (vault == null || till == null) {
            return 0L;
        }
        KingdomAdministrationData administration = KingdomAdministrationData.get(server);
        switch (action) {
            case "deposit_reserve":
            case "repay_loan": {
                if (!KingdomPhysicalCash.move(till, vault, amount)) {
                    return 0L;
                }
                if (!administration.depositBankReserve(town, amount)) {
                    KingdomPhysicalCash.move(vault, till, amount);
                    return 0L;
                }
                return amount;
            }
            case "withdraw_reserve":
            case "grant_loan": {
                if (!KingdomPhysicalCash.move(vault, till, amount)) {
                    return 0L;
                }
                if (!administration.withdrawBankReserve(town, amount)) {
                    KingdomPhysicalCash.move(till, vault, amount);
                    return 0L;
                }
                return amount;
            }
            default:
                return 0L;
        }
    }

    @Override
    public boolean developEnterprise(String enterpriseId, String settlementId, String feature, long cost) {
        UUID enterprise = parseUuid(enterpriseId);
        UUID town = parseUuid(settlementId);
        if (enterprise == null || town == null || feature == null || feature.isEmpty() || cost <= 0L) {
            return false;
        }
        Container till = cashDesk(enterpriseId);
        Container vault = KingdomPhysicalCash.townVault(server, town, AdministrativeBindingRole.TREASURY_VAULT);
        if (till == null || vault == null) {
            return false;
        }
        KingdomEngineDevelopmentJournal journal = KingdomEngineDevelopmentJournal.get(server);
        if (journal.granted(enterpriseId, feature)) {
            // The development was already paid: the price is never paid twice.
            return false;
        }
        if (!KingdomPhysicalCash.move(till, vault, cost)) {
            return false;
        }
        if (!KingdomCivicsData.get(server).depositVerifiedTax(town, cost)) {
            KingdomPhysicalCash.move(vault, till, cost);
            return false;
        }
        journal.grant(enterpriseId, feature, cost, day());
        return true;
    }

    /** The market of an enterprise or of a settlement, null when there is none. */
    private KingdomMarketData.Market marketOf(KingdomMarketData data, UUID enterprise, String settlementId) {
        UUID settlement = parseUuid(settlementId);
        for (KingdomMarketData.Market market : data.all()) {
            if (enterprise != null && enterprise.equals(market.owner)) {
                return market;
            }
        }
        if (settlement != null) {
            for (KingdomMarketData.Market market : data.all()) {
                if (settlement.equals(market.owner)) {
                    return market;
                }
            }
        }
        return null;
    }

    /** The owner of an enterprise: the resident works with his authority. */
    private UUID ownerOf(UUID enterprise) {
        if (enterprise == null) {
            return null;
        }
        KingdomEnterpriseData.Enterprise firm = KingdomEnterpriseData.get(server).find(enterprise);
        if (firm != null && firm.owner() != null) {
            return firm.owner();
        }
        return enterprise;
    }

    /** The actor of a trade: the owner of the enterprise or the mayor of the settlement. */
    private UUID actorOf(UUID enterprise, String settlementId) {
        if (enterprise != null) {
            KingdomEnterpriseData.Enterprise firm = KingdomEnterpriseData.get(server).find(enterprise);
            if (firm != null && firm.owner() != null) {
                return firm.owner();
            }
        }
        UUID settlement = parseUuid(settlementId);
        if (settlement != null) {
            KingdomCivicsData.Town town = KingdomCivicsData.get(server).townById(settlement);
            if (town != null) {
                return town.mayor();
            }
        }
        return null;
    }

    /** The real money of a cash desk pays into the cashbox of a market. */
    private static KingdomMarketService.Payment containerPayment(Container till) {
        return new KingdomMarketService.Payment() {
            @Override
            public long available() {
                return Math.max(0L, KingdomPhysicalCash.value(till));
            }

            @Override
            public boolean pay(Container cashbox, long amount) {
                return KingdomPhysicalCash.move(till, cashbox, amount);
            }
        };
    }

    /** The cashbox of a market pays the real money into the cash desk of the seller. */
    private static KingdomMarketService.Payout containerPayout() {
        return new KingdomMarketService.Payout() {
            @Override
            public long available(Container cashbox) {
                return Math.max(0L, KingdomPhysicalCash.value(cashbox));
            }

            @Override
            public boolean pay(Container cashbox, long amount, Container recipient) {
                return KingdomPhysicalCash.move(cashbox, recipient, amount);
            }
        };
    }

    /** True when the resident may carry the goods of the engine. */
    private boolean freeCarrier(KingdomNpcData.Worker worker) {
        if (worker == null || worker.order == null) {
            return false;
        }
        if ("haul".equals(worker.order) || "work".equals(worker.order)) {
            return false;
        }
        Entity entity = entity(worker.entityId);
        return entity instanceof Villager resident && resident.isAlive() && !resident.isRemoved();
    }

    /** The raw storage of an enterprise, null when it is not loaded. */
    private Container rawStorage(UUID enterprise) {
        KingdomEnterpriseRawStores.Source store = rawStore(enterprise);
        return store == null ? null : store.inventory();
    }

    /** The loaded raw store of an enterprise, null when it is not loaded. */
    private KingdomEnterpriseRawStores.Source rawStore(UUID enterprise) {
        if (enterprise == null) {
            return null;
        }
        KingdomEnterpriseData data = KingdomEnterpriseData.get(server);
        KingdomEnterpriseData.StorageBinding binding = data.storageBinding(enterprise, EnterpriseBindingRole.RAW_STORAGE);
        if (binding == null) {
            return null;
        }
        ServerLevel level = level(binding.dimension());
        if (level == null) {
            return null;
        }
        for (KingdomEnterpriseRawStores.Source source : KingdomEnterpriseRawStores.loaded(level, enterprise)) {
            return source;
        }
        return null;
    }

    /** The game day of the world. */
    private long day() {
        return Math.max(0L, server.overworld().getDayTime() / 24000L);
    }

    private int insert(Container target, ItemStack stack) {
        if (stack.isEmpty()) {
            return 0;
        }
        int inserted = 0;
        for (int slot = 0; slot < target.getContainerSize() && inserted < stack.getCount(); slot++) {
            ItemStack existing = target.getItem(slot);
            if (!existing.isEmpty() && ItemStack.isSameItemSameTags(existing, stack)) {
                int space = existing.getMaxStackSize() - existing.getCount();
                if (space > 0) {
                    int moved = Math.min(space, stack.getCount() - inserted);
                    existing.grow(moved);
                    target.setItem(slot, existing);
                    inserted += moved;
                }
            }
        }
        for (int slot = 0; slot < target.getContainerSize() && inserted < stack.getCount(); slot++) {
            if (!target.getItem(slot).isEmpty()) {
                continue;
            }
            int moved = Math.min(stack.getCount() - inserted, stack.getMaxStackSize());
            target.setItem(slot, stack.copyWithCount(moved));
            inserted += moved;
        }
        return inserted;
    }

    private Container cashDesk(String enterpriseId) {
        UUID id = parseUuid(enterpriseId);
        if (id == null) {
            return null;
        }
        KingdomEnterpriseData data = KingdomEnterpriseData.get(server);
        KingdomEnterpriseData.StorageBinding binding = data.storageBinding(id, EnterpriseBindingRole.CASHBOX);
        if (binding == null) {
            return null;
        }
        ServerLevel level = level(binding.dimension());
        if (level == null) {
            return null;
        }
        if (level.getBlockEntity(binding.pos()) instanceof Container container) {
            return container;
        }
        return null;
    }

    /** A real container of the world together with its place. */
    private record Storage(Container container, BlockPos pos, ServerLevel level) {
    }

    /** Resolves the storage of an identifier of the engine. */
    private Storage storage(String storageId) {
        String[] parts = storageId.split("\\" + SEPARATOR);
        if (parts.length < 7) {
            return null;
        }
        String dimension = parts[3];
        ServerLevel level = level(dimension);
        if (level == null) {
            return null;
        }
        BlockPos pos = new BlockPos(
                Integer.parseInt(parts[4]),
                Integer.parseInt(parts[5]),
                Integer.parseInt(parts[6]));
        if (!level.isLoaded(pos)) {
            return null;
        }
        if (level.getBlockEntity(pos) instanceof Container container) {
            return new Storage(container, pos, level);
        }
        return null;
    }

    private KingdomNpcData.Worker worker(String npcId) {
        if (npcId == null || npcId.isEmpty()) {
            return null;
        }
        try {
            int id = Integer.parseInt(npcId);
            return KingdomNpcData.get(server).workers.get(id);
        } catch (NumberFormatException error) {
            return null;
        }
    }

    private Entity entity(UUID id) {
        if (id == null) {
            return null;
        }
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(id);
            if (entity != null) {
                return entity;
            }
        }
        return null;
    }

    private ServerLevel level(String dimension) {
        for (ServerLevel level : server.getAllLevels()) {
            if (level.dimension().location().toString().equals(dimension)) {
                return level;
            }
        }
        return null;
    }

    private static UUID parseUuid(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException error) {
            return null;
        }
    }

    /** Builds the identifier of a raw storage container. */
    public static String rawStorageId(String enterpriseId, String dimension, BlockPos pos) {
        List<String> parts = new ArrayList<>();
        parts.add("enterprise");
        parts.add(enterpriseId);
        parts.add("raw");
        parts.add(dimension);
        parts.add(String.valueOf(pos.getX()));
        parts.add(String.valueOf(pos.getY()));
        parts.add(String.valueOf(pos.getZ()));
        return String.join(String.valueOf(SEPARATOR), parts);
    }
}
