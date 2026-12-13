package ru.projectkingdom.npc;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The professions of the Kingdom share one warehouse and tell the real reason of a stop. */
class KingdomWarehouseSourceContractTest {
    private static String source(String file) throws Exception {
        return Files.readString(Path.of("src/main/java/ru/projectkingdom/npc/" + file));
    }

    @Test void theLumberjackWorksThroughTheWarehouseOfHisEnterprise() throws Exception {
        String forestry = source("KingdomTfcForestry.java");
        assertTrue(forestry.contains("KingdomWorkerWarehouse.raw(level,w)"));
        assertTrue(forestry.contains("KingdomWorkerWarehouse.finished(level,w)"));
        assertTrue(forestry.contains("KingdomWorkerWarehouse.message(problem)"));
        // The old vague message is gone: the worker names the real reason.
        assertFalse(forestry.contains("Нет доступа к назначенным складам"));
        assertFalse(forestry.contains("land.usable(level,source,w.employer"));
    }

    @Test void theMinerTakesItsSupportFromTheWarehouseOfTheEnterprise() throws Exception {
        String builder = source("KingdomMineSupportBuilder.java");
        assertTrue(builder.contains("KingdomWorkerWarehouse.raw(level,worker)"));
        assertFalse(builder.contains("usable(level,pos,worker.employer,\"raw\")"));
        assertTrue(builder.contains("Result.NO_ASSIGNED"));
        assertTrue(builder.contains("Result.NO_ACCESS"));
        assertTrue(builder.contains("Result.NO_PATH"));
        String tunnel = source("KingdomMineTunnelWork.java");
        assertTrue(tunnel.contains("case NO_ASSIGNED ->"));
        assertTrue(tunnel.contains("case NO_ACCESS ->"));
        assertTrue(tunnel.contains("case NO_PATH ->"));
    }

    @Test void theDeliveryKeepsThePersonalBelongingsOfTheResident() throws Exception {
        String field = source("NpcFieldWork.java");
        assertTrue(field.contains("KingdomWorkerWarehouse.finished(level,w)"));
        assertTrue(field.contains("KingdomProfessionWork.isCargo(w,s)"));
        assertTrue(field.contains("residentFood(s)"));
        assertTrue(field.contains("KingdomWorkerWarehouse.hasRoom(c,s)"));
    }

    @Test void theAccessOfTheStorageIsRepairedOnTheFirstUse() throws Exception {
        String territories = source("KingdomTerritories.java");
        assertTrue(territories.contains("public boolean ensure(ServerLevel level, BlockPos pos, UUID owner, String role)"));
        // The storage of one enterprise may carry several roles.
        assertTrue(territories.contains("static Node withRole(Node existing,UUID owner,String role)"));
    }

    @Test void theStorageOfTheEnterpriseMayBeAChestABarrelOrAWarehouseControl() throws Exception {
        String access = source("KingdomContainerAccess.java");
        assertTrue(access.contains("ancientwarfare:warehouse_control"));
        assertTrue(access.contains("ancientwarfare:warehouse_storage_"));
        assertTrue(access.contains("implements Container,BulkContainer"));
        // A double chest is one physical storage.
        assertTrue(access.contains("new CompoundContainer(container,other)"));
        // Real items go in and come out by type.
        assertTrue(access.contains("public static int insert(Container container,ItemStack stack)"));
        assertTrue(access.contains("public static int extract(Container container,ItemStack sample,int count)"));
    }

    @Test void theEnterpriseMayUseOneStorageForTheRawAndTheFinishedGoods() throws Exception {
        String enterprises = source("KingdomEnterpriseData.java");
        assertTrue(enterprises.contains("One chest of one enterprise may be the raw and the finished storage."));
        String quick = source("KingdomNpcQuickSetup.java");
        assertTrue(quick.contains("land.storageOwner(level,position)"));
    }

    @Test void theWorkerOpensTheDoorOfItsOwnWorkplace() throws Exception {
        String engine = source("KingdomActionEngine.java");
        // The resident opens the closed door of the hut on its way to the chest.
        assertTrue(engine.contains("public static int openDoorsOnRoute("));
        assertTrue(engine.contains("public static boolean openDoor("));
        assertTrue(engine.contains("instanceof DoorBlock door"));
        // An iron door needs a key and is never forced.
        assertTrue(engine.contains("door.type().canOpenByHand()"));
        // The walk to the storage clears the doors of the route first.
        assertTrue(engine.contains("public static Outcome walkTo("));
        String field = source("NpcFieldWork.java");
        assertTrue(field.contains("KingdomActionEngine.walkTo(level,npc,pos,.8)"));
        String forestry = source("KingdomTfcForestry.java");
        assertTrue(forestry.contains("KingdomActionEngine.walkTo(level,npc,at,.8)"));
    }

    @Test void theWorkerNamesTheMissingMaterialAndTheMissingPath() throws Exception {
        String forestry = source("KingdomTfcForestry.java");
        assertTrue(forestry.contains("KingdomWorkerWarehouse.Problem.NO_MATERIALS"));
        assertTrue(forestry.contains("KingdomWorkerWarehouse.Problem.NO_PATH"));
        // The vague reason of the lumberjack is gone.
        assertFalse(forestry.contains("\u041d\u0435\u0442 \u043f\u043e\u0434\u0445\u043e\u0434\u044f\u0449\u0435\u0433\u043e \u0442\u043e\u043f\u043e\u0440\u0430 TFC"));
        // The storage itself is not a walkable cell: the approach decides.
        String warehouse = source("KingdomWorkerWarehouse.java");
        assertTrue(warehouse.contains("static java.util.List<BlockPos> approach(Villager npc, BlockPos pos)"));
    }

    @Test void theWorkerNamesTheRealReasonOfAStop() throws Exception {
        String diagnostics = source("KingdomNpcWorkDiagnostics.java");
        // The shift and the contract are checked before the trade itself.
        assertTrue(diagnostics.contains("private static Status blocker(ServerLevel level, KingdomNpcData.Worker w)"));
        assertTrue(diagnostics.contains("KingdomResidentSchedule.cause("));
        // The schedule of MCA, the manual order and the sleep are named apart.
        String schedule = source("KingdomResidentSchedule.java");
        assertTrue(schedule.contains("public static String cause(MinecraftServer server, UUID resident, KingdomNpcData.Worker worker)"));
        assertTrue(schedule.contains("\u0433\u0440\u0430\u0444\u0438\u043a MCA \u043d\u0435 \u043f\u0440\u043e\u0447\u0438\u0442\u0430\u043d"));
        assertTrue(schedule.contains("\u0440\u0443\u0447\u043d\u043e\u0439 \u043f\u0440\u0438\u043a\u0430\u0437 MCA"));
        assertTrue(diagnostics.contains("\u043d\u0435\u0442 \u0434\u0435\u0439\u0441\u0442\u0432\u0443\u044e\u0449\u0435\u0433\u043e \u0442\u0440\u0443\u0434\u043e\u0432\u043e\u0433\u043e \u0434\u043e\u0433\u043e\u0432\u043e\u0440\u0430"));
        // The miner names the reason of a stopped delivery instead of a vague status.
        String mine = source("KingdomMineWork.java");
        assertTrue(mine.contains("KingdomWorkerWarehouse.message(delivery.problem())"));
        assertTrue(mine.contains("var delivery=NpcFieldWork.deliver(level,npc,worker);"));
        // The old vague status of the lumberjack is gone from the code of the trade.
        String forestry = source("KingdomTfcForestry.java");
        assertTrue(forestry.contains("KingdomWorkerWarehouse.message(problem)"));
    }
}

