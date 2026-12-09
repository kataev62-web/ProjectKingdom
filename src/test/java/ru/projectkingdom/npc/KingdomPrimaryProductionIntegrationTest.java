package ru.projectkingdom.npc;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Integration wiring guards; native game interactions additionally require a loaded server. */
final class KingdomPrimaryProductionIntegrationTest {
    private static String source(String name) throws Exception {
        return Files.readString(Path.of("src/main/java/ru/projectkingdom/npc/" + name + ".java"));
    }
    @Test void feedingUsesMappedAnimalFoodCheckAndNativeConsumption() throws Exception {
        String work=source("KingdomLivestockWork");
        assertFalse(work.contains("getMethod(\"isFood\""),
            "TFC 3.2.26 interface exports production m_6898_, not reflective isFood");
        assertTrue(work.contains("animal.isFood(item)"));
        assertTrue(work.contains("\"eatFood\""));
        assertFalse(work.contains("lastFed.invoke"), "TFC must own age-specific familiarity and feed state");
    }
    @Test void shearingAcceptsNativeTfcMetalShears() throws Exception {
        String work=source("KingdomLivestockWork");
        assertFalse(work.contains("shears.is(Items.SHEARS)"),
            "TFC registers metal shears as ShearsItem; vanilla item identity rejects real tools");
        assertTrue(work.contains("instanceof net.minecraft.world.item.ShearsItem"));
    }
    @Test void soilPreparationAcceptsOnlyNativeDirtAndGrass() {
        assertTrue(KingdomPrimaryProductionSoil.tillable("tfc:dirt/loam"));
        assertTrue(KingdomPrimaryProductionSoil.tillable("tfc:grass/silt"));
        for(String id:new String[]{"minecraft:dirt","tfc:farmland/loam","tfc:clay/loam",
                "tfc:peat","tfc:mud/loam","tfc:wood/log/oak","other:dirt/loam",""})
            assertFalse(KingdomPrimaryProductionSoil.tillable(id),id);
        assertFalse(KingdomPrimaryProductionSoil.tillable(null));
    }
    @Test void fieldPreparationUsesRealHoeWhenNoCropActionIsAvailable() throws Exception {
        String work=source("KingdomFarmWorker");
        assertTrue(work.contains("KingdomPrimaryProductionSoil.tick("),
            "Configured empty field soil needs the native hoe action before crop placement");
        String helper=source("KingdomPrimaryProductionSoil");
        assertTrue(helper.contains("w.fieldTool.useOn(new UseOnContext("));
        assertTrue(helper.contains("stack.canPerformAction(ToolActions.HOE_TILL)"));
        assertTrue(helper.contains("raw.removeItem(slot,1)"));
    }
    @Test void cropClimateDoesNotLoadNativeHydrationNeighbours() throws Exception {
        assertTrue(source("KingdomFarmWorker").contains("KingdomPrimaryProductionSoil.climateAreaLoaded(level,crop)"));
        String helper=source("KingdomPrimaryProductionSoil");
        assertTrue(helper.contains("level.hasChunk(cx,cz)"));
        assertTrue(helper.contains("crop.getX()-4"));
        assertTrue(helper.contains("crop.getZ()+4"));
    }
    @Test void forestSeedWithdrawalChecksCarryingCapacity() throws Exception {
        String work=source("KingdomTfcForestry");
        assertTrue(work.contains("NpcFieldWork.canFit(w,List.of(stack.copyWithCount(1)))"),
            "Saplings must not be removed from RAW when NPC cannot physically carry them");
    }
}
