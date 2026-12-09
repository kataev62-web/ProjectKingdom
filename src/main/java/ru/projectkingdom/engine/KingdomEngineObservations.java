package ru.projectkingdom.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.entity.npc.Villager;
import ru.projectkingdom.engine.proto.ChunkRef;
import ru.projectkingdom.engine.proto.NpcObservation;
import ru.projectkingdom.engine.proto.Observation;
import ru.projectkingdom.engine.proto.ObservationBatch;
import ru.projectkingdom.engine.proto.ResourceAmount;
import ru.projectkingdom.npc.KingdomCivicsData;
import ru.projectkingdom.npc.KingdomEnterpriseData;
import ru.projectkingdom.npc.KingdomEnterprisePayrollData;
import ru.projectkingdom.npc.KingdomEnterpriseRawStores;
import ru.projectkingdom.npc.KingdomNpcData;
import ru.projectkingdom.npc.KingdomPayrollData;
import ru.projectkingdom.npc.KingdomPhysicalCash;
import ru.projectkingdom.npc.KingdomResidentAttendance;
import ru.projectkingdom.npc.KingdomResidentInventory;
import ru.projectkingdom.enterprise.EnterpriseBindingRole;
import ru.projectkingdom.enterprise.EnterpriseCoreBinding;

/**
 * Collects the facts of the Minecraft world for the Kingdom Engine.
 *
 * <p>Only real, already existing things are reported: residents that are registered, coins that
 * lie in a container, items that lie in a warehouse. The engine never learns about anything that
 * the mod did not observe.</p>
 */
public final class KingdomEngineObservations {

    private KingdomEngineObservations() {
    }

    /** Builds the observation batch of the current world state. */
    public static ObservationBatch collect(MinecraftServer server, long serverTick) {
        ObservationBatch.Builder batch = ObservationBatch.newBuilder()
                .setEngineTick(serverTick)
                .setGameTime(server.overworld().getDayTime())
                .setGameDay((int) (server.overworld().getDayTime() / 24000L));

        for (ChunkRef chunk : loadedChunks(server)) {
            batch.addLoadedChunks(chunk);
        }
        for (Observation observation : residents(server)) {
            batch.addObservations(observation);
        }
        for (Observation observation : money(server)) {
            batch.addObservations(observation);
        }
        for (Observation observation : purses(server)) {
            batch.addObservations(observation);
        }
        for (Observation observation : stocks(server)) {
            batch.addObservations(observation);
        }
        for (Observation observation : settlements(server)) {
            batch.addObservations(observation);
        }
        for (Observation observation : plots(server)) {
            batch.addObservations(observation);
        }
        for (Observation observation : enterprises(server)) {
            batch.addObservations(observation);
        }
        return batch.build();
    }

    /**
     * The enterprises of the world: their trade, their place and their workplace.
     *
     * <p>The engine hires a resident only when it knows the enterprise that needs a worker and the
     * workplace where the worker has to go.</p>
     */
    private static List<Observation> enterprises(MinecraftServer server) {
        List<Observation> observations = new ArrayList<>();
        KingdomEnterpriseData enterprises = KingdomEnterpriseData.get(server);
        KingdomNpcData data = KingdomNpcData.get(server);
        for (KingdomEnterpriseData.Enterprise firm : enterprises.all()) {
            EnterpriseCoreBinding core = enterprises.core(firm.id());
            if (core == null) {
                continue;
            }
            String dimension = core.dimension();
            if (level(server, dimension) == null) {
                continue;
            }
            BlockPos pos = BlockPos.of(core.packedPos());
            // The settlement of the enterprise: the residents that work there know it.
            String settlement = "";
            for (KingdomNpcData.Worker worker : data.all()) {
                if (firm.id().toString().equals(worker.workplaceId)
                        && worker.settlement != null
                        && !worker.settlement.isBlank()
                        && !"wilderness".equals(worker.settlement)) {
                    settlement = worker.settlement;
                    break;
                }
            }
            ru.projectkingdom.engine.proto.EnterpriseObservation.Builder enterprise =
                    ru.projectkingdom.engine.proto.EnterpriseObservation.newBuilder()
                            .setEnterpriseId(firm.id().toString())
                            .setName(firm.name())
                            .setKind(core.kind().id())
                            .setSettlementId(settlement)
                            .setLocation(ru.projectkingdom.engine.proto.Location.newBuilder()
                                    .setDimension(dimension)
                                    .setX(pos.getX())
                                    .setY(pos.getY())
                                    .setZ(pos.getZ())
                                    .build())
                            .setWorkplaceId(firm.id().toString())
                            .setWorkplaceLocation(ru.projectkingdom.engine.proto.Location.newBuilder()
                                    .setDimension(dimension)
                                    .setX(pos.getX())
                                    .setY(pos.getY())
                                    .setZ(pos.getZ())
                                    .build())
                            .setOperational(core.active());
            observations.add(Observation.newBuilder().setEnterprise(enterprise).build());
        }
        return observations;
    }

    private static List<ChunkRef> loadedChunks(MinecraftServer server) {
        List<ChunkRef> chunks = new ArrayList<>();
        for (net.minecraft.server.level.ServerPlayer player : server.getPlayerList().getPlayers()) {
            ChunkPos pos = player.chunkPosition();
            chunks.add(ChunkRef.newBuilder()
                    .setDimension(player.level().dimension().location().toString())
                    .setChunkX(pos.x)
                    .setChunkZ(pos.z)
                    .build());
        }
        return chunks;
    }

    private static List<Observation> residents(MinecraftServer server) {
        List<Observation> observations = new ArrayList<>();
        KingdomNpcData data = KingdomNpcData.get(server);
        for (KingdomNpcData.Worker worker : data.all()) {
            Entity entity = findEntity(server, worker.entityId);
            Villager resident = entity instanceof Villager villager ? villager : null;
            NpcObservation.Builder builder = NpcObservation.newBuilder()
                    .setNpcId(String.valueOf(worker.id))
                    .setName(worker.name)
                    .setGender(worker.gender)
                    .setAgeYears(worker.ageYears)
                    .setProfession(worker.job)
                    .setSettlementId(worker.settlement == null ? "" : worker.settlement)
                    .setState(state(worker.order))
                    .setHealth(1.0f)
                    .setHunger(worker.hunger / 100.0f)
                    .setRest(worker.energy / 100.0f)
                    .setSocial(worker.morale / 100.0f)
                    .setSafety(worker.safety / 100.0f)
                    // The agreed daily rate of the contract, in copper: the engine
                    // needs it to split the wage into the hours of the world.
                    .setWagePerDay(Math.max(0, worker.dailyWage))
                    // The really observed work ticks: the wage follows the work.
                    .setWorkedTicks(Math.max(0L, KingdomResidentAttendance.get(server).ticks(worker.entityId)))
                    // The ledger of the mod owns the wage of this resident: the
                    // engine must not pay the same work a second time.
                    .setWageManagedByMod(wageManagedByMod(server, worker));
            // The enterprise of the resident is the firm that hired him; the
            // employer is the owner of that firm.
            if (worker.workplaceId != null && !worker.workplaceId.isEmpty()) {
                builder.setEnterpriseId(worker.workplaceId);
                builder.setWorkplaceId(worker.workplaceId);
            }
            if (resident != null) {
                builder.setLocation(ru.projectkingdom.engine.proto.Location.newBuilder()
                        .setDimension(resident.level().dimension().location().toString())
                        .setX(resident.getX())
                        .setY(resident.getY())
                        .setZ(resident.getZ())
                        .build());
                for (ResourceAmount amount : carried(resident)) {
                    builder.addCarried(amount);
                }
            }
            observations.add(Observation.newBuilder().setNpc(builder).build());
        }
        return observations;
    }

    /**
     * The purse of every resident: the coins that really lie in the personal
     * bag of the resident. The account name is the one the engine uses for the
     * ledger of the residents ({@code npc:<id>}), so the engine never plans a
     * wage for money that does not exist.
     */
    private static List<Observation> purses(MinecraftServer server) {
        List<Observation> observations = new ArrayList<>();
        KingdomNpcData data = KingdomNpcData.get(server);
        for (KingdomNpcData.Worker worker : data.all()) {
            Entity entity = findEntity(server, worker.entityId);
            if (!(entity instanceof Villager resident)) {
                continue;
            }
            Container personal = KingdomResidentInventory.personal(resident);
            if (personal == null) {
                continue;
            }
            observations.add(Observation.newBuilder()
                    .setMoney(ru.projectkingdom.engine.proto.MoneyObservation.newBuilder()
                            .setAccountId("npc:" + worker.id)
                            .setOwnerKind("resident")
                            .setOwnerId(String.valueOf(worker.id))
                            .setAmount(Math.max(0L, KingdomPhysicalCash.value(personal)))
                            .setSealed(false)
                            .build())
                    .build());
        }
        return observations;
    }

    private static List<ResourceAmount> carried(Villager resident) {
        List<ResourceAmount> carried = new ArrayList<>();
        Container personal = KingdomResidentInventory.personal(resident);
        if (personal == null) {
            return carried;
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (int slot = 0; slot < personal.getContainerSize(); slot++) {
            ItemStack stack = personal.getItem(slot);
            if (stack.isEmpty()) {
                continue;
            }
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            counts.merge(id, stack.getCount(), Integer::sum);
        }
        counts.forEach((id, count) -> carried.add(ResourceAmount.newBuilder()
                .setResource(id)
                .setAmount(count)
                .build()));
        return carried;
    }

    private static List<Observation> money(MinecraftServer server) {
        List<Observation> observations = new ArrayList<>();
        KingdomEnterpriseData enterprises = KingdomEnterpriseData.get(server);
        for (KingdomEnterpriseData.Enterprise enterprise : enterprises.all()) {
            long value = 0L;
            KingdomEnterpriseData.StorageBinding binding =
                    enterprises.storageBinding(enterprise.id(), EnterpriseBindingRole.CASHBOX);
            if (binding != null) {
                ServerLevel level = level(server, binding.dimension());
                if (level != null) {
                    Container till = container(level, binding.pos());
                    if (till != null) {
                        value = Math.max(0L, KingdomPhysicalCash.value(till));
                    }
                }
            }
            observations.add(Observation.newBuilder()
                    .setMoney(ru.projectkingdom.engine.proto.MoneyObservation.newBuilder()
                            .setAccountId("enterprise:" + enterprise.id() + ":cash")
                            .setOwnerKind("enterprise")
                            .setOwnerId(enterprise.id().toString())
                            .setAmount(value)
                            .setSealed(false)
                            .build())
                    .build());
        }
        KingdomCivicsData civics = KingdomCivicsData.get(server);
        for (KingdomCivicsData.Town town : civics.towns()) {
            observations.add(Observation.newBuilder()
                    .setMoney(ru.projectkingdom.engine.proto.MoneyObservation.newBuilder()
                            .setAccountId("settlement:" + town.id() + ":treasury")
                            .setOwnerKind("settlement")
                            .setOwnerId(town.id().toString())
                            .setAmount(town.treasury())
                            .setSealed(false)
                            .build())
                    .build());
        }
        for (KingdomCivicsData.Nation nation : civics.nations()) {
            // The new state treasury aliases its capital, already observed above.
            if (ru.projectkingdom.state.KingdomStateData.get(server).stateById(nation.id()) != null) continue;
            observations.add(Observation.newBuilder()
                    .setMoney(ru.projectkingdom.engine.proto.MoneyObservation.newBuilder()
                            .setAccountId("nation:" + nation.id() + ":treasury")
                            .setOwnerKind("nation")
                            .setOwnerId(nation.id().toString())
                            .setAmount(nation.treasury())
                            .setSealed(false)
                            .build())
                    .build());
        }
        return observations;
    }

    private static List<Observation> stocks(MinecraftServer server) {
        List<Observation> observations = new ArrayList<>();
        KingdomEnterpriseData enterprises = KingdomEnterpriseData.get(server);
        for (KingdomEnterpriseData.Enterprise enterprise : enterprises.all()) {
            KingdomEnterpriseData.StorageBinding binding =
                    enterprises.storageBinding(enterprise.id(), EnterpriseBindingRole.RAW_STORAGE);
            if (binding == null) {
                continue;
            }
            ServerLevel level = level(server, binding.dimension());
            if (level == null) {
                continue;
            }
            for (KingdomEnterpriseRawStores.Source source : KingdomEnterpriseRawStores.loaded(level, enterprise.id())) {
                Map<String, Integer> counts = new LinkedHashMap<>();
                Container container = source.inventory();
                for (int slot = 0; slot < container.getContainerSize(); slot++) {
                    ItemStack stack = container.getItem(slot);
                    if (stack.isEmpty()) {
                        continue;
                    }
                    String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                    counts.merge(id, stack.getCount(), Integer::sum);
                }
                List<ResourceAmount> contents = new ArrayList<>();
                counts.forEach((id, count) -> contents.add(ResourceAmount.newBuilder()
                        .setResource(id)
                        .setAmount(count)
                        .build()));
                String stockId = KingdomEngineMinecraftWorld.rawStorageId(
                        enterprise.id().toString(), binding.dimension(), source.pos());
                observations.add(Observation.newBuilder()
                        .setStock(ru.projectkingdom.engine.proto.StockObservation.newBuilder()
                                .setStockId(stockId)
                                .setOwnerKind("enterprise")
                                .setOwnerId(enterprise.id().toString())
                                .addAllContents(contents)
                                .setCapacity(container.getContainerSize())
                                .setSealed(false)
                                .build())
                        .build());
            }
        }
        return observations;
    }

    private static List<Observation> settlements(MinecraftServer server) {
        List<Observation> observations = new ArrayList<>();
        KingdomCivicsData civics = KingdomCivicsData.get(server);
        KingdomNpcData data = KingdomNpcData.get(server);
        Map<String, Integer> population = new LinkedHashMap<>();
        for (KingdomNpcData.Worker worker : data.all()) {
            if (worker.settlement != null && !worker.settlement.isEmpty()) {
                population.merge(worker.settlement, 1, Integer::sum);
            }
        }
        for (KingdomCivicsData.Town town : civics.towns()) {
            int plots = 0;
            for (KingdomCivicsData.Plot plot : civics.mapPlots("minecraft:overworld")) {
                if (town.id().equals(plot.town())) {
                    plots++;
                }
            }
            var settlement = ru.projectkingdom.engine.proto.SettlementObservation.newBuilder()
                            .setSettlementId(town.id().toString())
                            .setName(town.name())
                            .setKind("village")
                            .setNationId(town.nation() == null ? "" : town.nation().toString())
                            .setPopulation(population.getOrDefault(town.id().toString(), 0))
                            .setRankIndex(1)
                            .setPlotCount(plots)
                            .setPlotCapacity(Math.max(64, plots));
            var states = ru.projectkingdom.state.KingdomStateData.get(server);
            var state = states.stateById(town.nation());
            if (state != null && town.id().equals(state.capitalTown())) {
                settlement.setStateName(state.name()).setStateTaxPerMille(
                        ru.projectkingdom.state.KingdomStateTaxation.get(server).stateRate(server,state.id()));
                for (var rel : states.relations(state.id())) {
                    UUID other = state.id().equals(rel.left()) ? rel.right() : rel.left();
                    settlement.putStateRelations(other.toString(),rel.relation().name());
                }
            }
            observations.add(Observation.newBuilder().setSettlement(settlement).build());
        }
        return observations;
    }

    private static List<Observation> plots(MinecraftServer server) {
        List<Observation> observations = new ArrayList<>();
        KingdomCivicsData civics = KingdomCivicsData.get(server);
        for (KingdomCivicsData.Plot plot : civics.mapPlots("minecraft:overworld")) {
            if (plot.town() == null) {
                continue;
            }
            String status = plot.tenant() != null ? "leased" : (plot.publicUse() ? "reserved" : "free");
            observations.add(Observation.newBuilder()
                    .setPlot(ru.projectkingdom.engine.proto.PlotObservation.newBuilder()
                            .setPlotId(plot.dimension() + ":" + plot.x() + ":" + plot.z())
                            .setSettlementId(plot.town().toString())
                            .setChunkX(plot.x())
                            .setChunkZ(plot.z())
                            .setDimension(plot.dimension())
                            .setArea(256L)
                            .setPrice(0L)
                            .setOwnerId(plot.town() == null ? "" : plot.town().toString())
                            .setLeaseHolderId(plot.tenant() == null ? "" : plot.tenant().toString())
                            .setStatus(status)
                            .build())
                    .build());
        }
        return observations;
    }

    /**
     * True when the ledger of the mod already pays the wage of the resident.
     *
     * <p>The payroll of the mod books the wage of every employed resident from the really
     * observed work ticks. The engine must leave this wage alone: two books of the same work
     * would pay the resident twice.</p>
     */
    private static boolean wageManagedByMod(MinecraftServer server, KingdomNpcData.Worker worker) {
        for (KingdomEnterprisePayrollData.Employment contract
                : KingdomEnterprisePayrollData.get(server).all()) {
            if (contract.active() && contract.worker().equals(worker.entityId)) {
                return true;
            }
        }
        for (KingdomPayrollData.Contract contract : KingdomPayrollData.get(server).all()) {
            if (contract.worker().equals(worker.entityId)) {
                return true;
            }
        }
        return false;
    }

    private static Entity findEntity(MinecraftServer server, UUID id) {
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(id);
            if (entity != null) {
                return entity;
            }
        }
        return null;
    }

    private static ServerLevel level(MinecraftServer server, String dimension) {
        for (ServerLevel level : server.getAllLevels()) {
            if (level.dimension().location().toString().equals(dimension)) {
                return level;
            }
        }
        return null;
    }

    private static Container container(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !level.isLoaded(pos)) {
            return null;
        }
        if (level.getBlockEntity(pos) instanceof Container container) {
            return container;
        }
        return null;
    }

    private static String state(String order) {
        if (order == null) {
            return "idle";
        }
        return switch (order) {
            case "work" -> "working";
            case "sleep" -> "sleeping";
            case "haul", "courier" -> "travelling";
            default -> "idle";
        };
    }
}
