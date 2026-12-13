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
}
