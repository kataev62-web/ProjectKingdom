package ru.projectkingdom.npc.compat;

import net.minecraft.world.entity.npc.VillagerProfession;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KingdomMcaEmploymentTest {
    @BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }
    @Test void unsupportedJobsDoNotAdvertiseUnrelatedNativeTrades() {
        assertEquals(VillagerProfession.NONE, KingdomMcaEmployment.profession("miner"));
        assertEquals(VillagerProfession.NONE, KingdomMcaEmployment.profession("lumberjack"));
        assertEquals(VillagerProfession.NONE, KingdomMcaEmployment.profession("warehouse"));
        assertEquals(VillagerProfession.NONE, KingdomMcaEmployment.profession("courier"));
        assertEquals(VillagerProfession.NONE, KingdomMcaEmployment.profession(null));
    }
    @Test void realVanillaProfessionsAreKept() {
        assertEquals(VillagerProfession.FARMER, KingdomMcaEmployment.profession("farmer"));
        assertEquals(VillagerProfession.TOOLSMITH, KingdomMcaEmployment.profession("smith"));
    }
    @Test void absentNativeNutritionNeverManufacturesHungerOrFood() {
        assertTrue(KingdomTownsteadNutrition.hunger(null).isEmpty());
        assertFalse(KingdomTownsteadNutrition.applyMeal(null, null, 0));
    }
}
