package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import ru.projectkingdom.enterprise.EnterpriseKind;

/**
 * The third stage of the professions: hunter, fisher, charcoal burner,
 * smelter, merchant, warehouse keeper, innkeeper and guard.
 *
 * <p>Every one of them must have a real executor, a real duty kind and a real
 * enterprise to work in. The medic and the priest stay a separate stage.
 */
final class KingdomProfessionCompletionTest {

    @BeforeAll
    static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static String source(String name) throws Exception {
        return Files.readString(Path.of("src/main/java/ru/projectkingdom/" + name));
    }

    private static final Map<String, KingdomNpcDuty.Kind> DUTY = Map.of(
            "hunter", KingdomNpcDuty.Kind.FIELD,
            "fisher", KingdomNpcDuty.Kind.FIELD,
            "charcoal_burner", KingdomNpcDuty.Kind.WORKSHOP,
            "smelter", KingdomNpcDuty.Kind.WORKSHOP,
            "merchant", KingdomNpcDuty.Kind.SERVICE,
            "warehouse", KingdomNpcDuty.Kind.SERVICE,
            "innkeeper", KingdomNpcDuty.Kind.SERVICE,
            "guard", KingdomNpcDuty.Kind.SERVICE);

    @Test void everyNewProfessionHasARealExecutorAndARealDuty() {
        for (var entry : DUTY.entrySet()) {
            String job = entry.getKey();
            assertTrue(KingdomProfessionWorkRules.executable(job), "исполнитель профессии: " + job);
            assertEquals(entry.getValue(), KingdomNpcDuty.kind(job), "вид работы: " + job);
            assertTrue(KingdomNpcDuty.hasPhysicalExecutor(job), "физический исполнитель: " + job);
            assertTrue(KingdomNpcDuty.mayExecute(job, "work", "CONTINUE_ASSIGNED_JOB", true),
                    "работа по договору: " + job);
            assertFalse(KingdomNpcDuty.mayExecute(job, "stay", "CONTINUE_ASSIGNED_JOB", true),
                    "чужая команда не запускает работу: " + job);
            assertFalse(KingdomNpcDuty.mayExecute(job, "work", "CONTINUE_ASSIGNED_JOB", false),
                    "без договора работа не идёт: " + job);
        }
    }

    @Test void theOldTradesAndTheCareOfTheSettlementKeepTheirExecutors() {
        assertTrue(KingdomProfessionWorkRules.executable("miner"));
        assertTrue(KingdomProfessionWorkRules.executable("lumberjack"));
        assertTrue(KingdomProfessionWorkRules.executable("farmer"));
        // The physician and the priest of the settlement work in the game.
        assertTrue(KingdomProfessionWorkRules.executable("medic"));
        assertTrue(KingdomProfessionWorkRules.executable("priest"));
        assertFalse(KingdomProfessionWorkRules.executable("farrier"));
        assertFalse(KingdomProfessionWorkRules.executable(null));
    }

    @Test void everyNewProfessionHasAnEnterpriseToWorkIn() {
        assertTrue(KingdomNpcQuickSetup.compatible("hunter", EnterpriseKind.FARM));
        assertTrue(KingdomNpcQuickSetup.compatible("fisher", EnterpriseKind.FARM));
        assertTrue(KingdomNpcQuickSetup.compatible("charcoal_burner", EnterpriseKind.LUMBER));
        assertTrue(KingdomNpcQuickSetup.compatible("smelter", EnterpriseKind.SMITHY));
        assertTrue(KingdomNpcQuickSetup.compatible("merchant", EnterpriseKind.COURIER));
        assertTrue(KingdomNpcQuickSetup.compatible("warehouse", EnterpriseKind.COURIER));
        assertTrue(KingdomNpcQuickSetup.compatible("innkeeper", EnterpriseKind.TAVERN));
        assertTrue(KingdomNpcQuickSetup.compatible("guard", EnterpriseKind.HOTEL));
        assertFalse(KingdomNpcQuickSetup.compatible("hunter", EnterpriseKind.SMITHY));
        assertFalse(KingdomNpcQuickSetup.compatible("innkeeper", EnterpriseKind.SMITHY));
        assertFalse(KingdomNpcQuickSetup.compatible("guard", EnterpriseKind.FARM));
    }

    @Test void theDispatcherReachesEveryExecutorAndTheShiftScheduler() throws Exception {
        var dispatcher = source("npc/KingdomProfessionWork.java");
        for (String job : DUTY.keySet()) {
            assertTrue(dispatcher.contains("\"" + job + "\""), "исполнитель вызывается: " + job);
        }
        assertTrue(dispatcher.contains("public static boolean tick("), "у диспетчера есть единая точка входа");
        assertTrue(source("npc/KingdomNpcMod.java")
                .contains("KingdomProfessionWork.tick(level,resident,w)"), "смена вызывает диспетчер");
        assertTrue(source("npc/KingdomNpcWorkday.java")
                .contains("KingdomCharcoalBurnerWork.isLogPile(level, worker)"), "кострище — станок углежега");
        assertTrue(source("npc/KingdomNpcWorkday.java")
                .contains("KingdomSmelterWork.isFurnace(level, worker)"), "домна — станок плавильщика");
    }

    @Test void everyExecutorRefusesToWorkWithoutARealContract() throws Exception {
        for (String name : List.of("KingdomHunterWork", "KingdomFisherWork", "KingdomCharcoalBurnerWork",
                "KingdomSmelterWork", "KingdomMerchantWork", "KingdomWarehouseWork",
                "KingdomInnkeeperWork", "KingdomGuardWork")) {
            String code = source("npc/" + name + ".java");
            assertTrue(code.contains("KingdomProfessionWork.engaged("), "договор обязателен: " + name);
        }
        var shared = source("npc/KingdomProfessionWork.java");
        assertTrue(shared.contains("contract.active()"), "договор должен быть живым");
        assertTrue(shared.contains("firm.owner().equals(w.employer)"), "наниматель должен быть настоящим");
    }

    @Test void theExecutorsNeverMintGoodsOfTheirOwn() throws Exception {
        for (String name : List.of("KingdomHunterWork", "KingdomFisherWork", "KingdomCharcoalBurnerWork",
                "KingdomSmelterWork", "KingdomMerchantWork", "KingdomWarehouseWork",
                "KingdomInnkeeperWork", "KingdomGuardWork")) {
            String code = source("npc/" + name + ".java");
            assertFalse(code.contains("new ItemStack(Items."), "предмет не создаётся из воздуха: " + name);
            assertFalse(code.contains("new ItemStack("), "предмет не создаётся из воздуха: " + name);
        }
        // The real drops of a carcass arrive through the native loot table.
        assertTrue(source("npc/KingdomProfessionWork.java").contains("onRealDrops"));
        assertTrue(source("npc/KingdomNpcMod.java").contains("KingdomProfessionWork.onRealDrops(event)"));
    }
}
