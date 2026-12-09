package ru.projectkingdom.engine;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * The contract between the mod and the Rust core: the names of the accounts of
 * the ledger are the same on both sides, and the goods of a delivery are
 * carried by a resident instead of being moved by the engine.
 */
final class KingdomEngineObservationContractTest {

    private static String src(String path) throws Exception {
        return Files.readString(Path.of("src/main/java/ru/projectkingdom/engine/" + path));
    }

    @Test void theAccountsOfTheLedgerAreTheSameOnBothSides() throws Exception {
        String observations = src("KingdomEngineObservations.java");
        assertTrue(observations.contains("\"enterprise:\" + enterprise.id() + \":cash\""),
                "the cash desk of the enterprise is the account of the engine");
        assertTrue(observations.contains("\"settlement:\" + town.id() + \":treasury\""),
                "the treasury of the settlement is the account of the engine");
        assertTrue(observations.contains("\"nation:\" + nation.id() + \":treasury\""),
                "the treasury of the nation is the account of the engine");
        assertTrue(observations.contains("\"npc:\" + worker.id"),
                "the purse of the resident is the account of the engine");
        assertTrue(observations.contains("setWagePerDay"),
                "the engine needs the agreed daily rate of the contract");
    }

    @Test void theGoodsAreCarriedByAResidentAndNeverTeleported() throws Exception {
        String world = src("KingdomEngineMinecraftWorld.java");
        assertTrue(world.contains("public Map<String, Integer> deliverGoods(String carrierId"),
                "the delivery of the goods needs the carrier");
        assertTrue(world.contains("worker.order = \"haul\""),
                "the carrier takes the goods himself");
        String executor = src("KingdomEngineExecutor.java");
        assertTrue(executor.contains("world.deliverGoods(body.getNpcId()"),
                "the carrier of the plan is the resident that brings the goods");
    }

    @Test void theJournalOfThePlansSurvivesTheRestart() throws Exception {
        String journal = src("KingdomEnginePlanJournal.java");
        assertTrue(journal.contains("kingdom_engine_plan_journal_v1"));
        String bridge = src("KingdomEngineBridge.java");
        assertTrue(bridge.contains("journal.remember(planId)"),
                "an executed plan is written into the journal");
        assertTrue(bridge.contains("journal.contains(planId)"),
                "a plan of the journal is not executed a second time");
    }
}
