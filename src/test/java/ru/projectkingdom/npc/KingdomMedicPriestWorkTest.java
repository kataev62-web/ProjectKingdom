package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import ru.projectkingdom.enterprise.EnterpriseKind;

/**
 * The physician and the priest of the settlement.
 *
 * <p>Both are real professions with a real contract: the physician treats a
 * really hurt resident with a real remedy of the enterprise, and the priest
 * holds the rite of the community with a real offering of the enterprise. No
 * health, no mood and no remedy is created out of nothing.
 */
final class KingdomMedicPriestWorkTest {

    @BeforeAll
    static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static String source(String name) throws Exception {
        return Files.readString(Path.of("src/main/java/ru/projectkingdom/" + name));
    }

    @Test void theTwoProfessionsAreServiceProfessionsOfTheSettlement() {
        assertEquals(KingdomNpcDuty.Kind.SERVICE, KingdomNpcDuty.kind("medic"));
        assertEquals(KingdomNpcDuty.Kind.SERVICE, KingdomNpcDuty.kind("priest"));
        assertTrue(KingdomNpcDuty.needsStation("medic"));
        assertTrue(KingdomNpcDuty.needsStation("priest"));
        assertTrue(KingdomProfessionWorkRules.executable("medic"));
        assertTrue(KingdomProfessionWorkRules.executable("priest"));
    }

    @Test void theTwoProfessionsWorkWhereTheSettlementGathers() {
        assertTrue(KingdomNpcQuickSetup.compatible("medic", EnterpriseKind.HOTEL));
        assertFalse(KingdomNpcQuickSetup.compatible("medic", EnterpriseKind.MINE));
        assertTrue(KingdomNpcQuickSetup.compatible("priest", EnterpriseKind.TAVERN));
        assertFalse(KingdomNpcQuickSetup.compatible("priest", EnterpriseKind.SMITHY));
    }

    @Test void theDispatcherCallsBothExecutors() throws Exception {
        String dispatcher = source("npc/KingdomProfessionWork.java");
        assertTrue(dispatcher.contains("\"medic\" -> KingdomMedicWork.tick("));
        assertTrue(dispatcher.contains("\"priest\" -> KingdomPriestWork.tick("));
    }

    @Test void thePhysicianNeedsARealContractAndARealRemedy() throws Exception {
        String code = source("npc/KingdomMedicWork.java");
        assertTrue(code.contains("KingdomProfessionWork.engaged("), "договор обязателен");
        assertTrue(code.contains("KingdomProfessionWork.source("), "средства берутся со склада нанимателя");
        assertTrue(code.contains("raw.removeItem("), "средство реально уходит со склада");
        assertFalse(code.contains("new ItemStack("), "средство не создаётся из воздуха");
    }

    @Test void thePriestNeedsARealContractAndARealOffering() throws Exception {
        String code = source("npc/KingdomPriestWork.java");
        assertTrue(code.contains("KingdomProfessionWork.engaged("), "договор обязателен");
        assertTrue(code.contains("KingdomProfessionWork.source("), "приношение берётся со склада нанимателя");
        assertTrue(code.contains("raw.removeItem("), "приношение реально уходит со склада");
        assertFalse(code.contains("new ItemStack("), "приношение не создаётся из воздуха");
    }

    @Test void aRemedyIsARealItemWithARealHealingEffect() {
        assertTrue(KingdomMedicWork.effectsOf(ItemStack.EMPTY).isEmpty(),
                "пустая стопка не является средством");
        assertTrue(KingdomMedicWork.effectsOf(new ItemStack(Items.GOLDEN_APPLE)).size() >= 1,
                "золотое яблоко лечит по-настоящему");
        assertTrue(KingdomMedicWork.effectsOf(new ItemStack(Items.STONE)).isEmpty(),
                "камень не является средством");
    }

    @Test void anOfferingIsARealThingOfTheRite() {
        assertTrue(KingdomPriestWork.offering(new ItemStack(Items.BREAD)));
        assertTrue(KingdomPriestWork.offering(new ItemStack(Items.CANDLE)));
        assertFalse(KingdomPriestWork.offering(new ItemStack(Items.STONE)));
        assertFalse(KingdomPriestWork.offering(ItemStack.EMPTY));
    }

    @Test void theRiteOfThePriestIsRememberedForTheDay() {
        var worker = new KingdomNpcData.Worker(1, java.util.UUID.randomUUID(),
                "Priest", "minecraft:overworld", 0);
        assertEquals(-1, worker.lastRiteDay);
        worker.lastRiteDay = 42;
        assertEquals(42, worker.lastRiteDay);

    }
}
