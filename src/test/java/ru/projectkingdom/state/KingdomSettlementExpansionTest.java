package ru.projectkingdom.state;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.projectkingdom.npc.KingdomCivicsData;
import ru.projectkingdom.npc.KingdomTerritories;
import ru.projectkingdom.settlement.KingdomSettlementGrowth;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Развитие поселений: размеры территорий настраиваются, при повышении
 * уровня территория растёт сама, чужая земля не перехватывается.
 */
class KingdomSettlementExpansionTest {

    private static final String DIMENSION = "minecraft:overworld";

    private static KingdomCivicsData civicsWithTown(UUID mayor) {
        var civics = new KingdomCivicsData();
        civics.foundTown(mayor, "Хутор");
        return civics;
    }

    @Test void hamletStartsWithSixtyFourChunks() {
        var settings = new KingdomSettlementGrowthSettings();
        assertEquals(64, settings.territoryChunks(KingdomSettlementGrowth.Rank.HAMLET));
        assertEquals(144, settings.territoryChunks(KingdomSettlementGrowth.Rank.VILLAGE));
        assertEquals(256, settings.territoryChunks(KingdomSettlementGrowth.Rank.SETTLEMENT));
        assertEquals(400, settings.territoryChunks(KingdomSettlementGrowth.Rank.CITY));
    }

    @Test void hamletExpansionCreatesSixtyFourRealClaimsAndSurvivesReload() {
        UUID mayor=UUID.randomUUID();
        var civics=civicsWithTown(mayor);
        var territory=new KingdomTerritories();
        var town=civics.townOf(mayor);
        assertTrue(civics.claim(mayor,DIMENSION,0,0));
        assertTrue(territory.claimByChunk(DIMENSION,0,0,mayor));
        var report=KingdomSettlementExpansion.apply(civics,territory,
                new KingdomSettlementGrowthSettings(),new KingdomStateData(),town.id(),
                KingdomSettlementGrowth.Rank.HAMLET);
        assertEquals(63,report.added());
        var restored=KingdomCivicsData.load(civics.save(new net.minecraft.nbt.CompoundTag()));
        int claimed=0;
        for(int page=0;page<2;page++)for(var plot:restored.townPlots(town.id(),page,32)){
            assertEquals(mayor,territory.legacyClaimOwner(plot.dimension(),plot.x(),plot.z()));
            claimed++;
        }
        assertEquals(64,claimed);
    }

    @Test void territorySizesAreConfigurable() {
        var settings = new KingdomSettlementGrowthSettings();
        assertTrue(settings.setTerritoryChunks(KingdomSettlementGrowth.Rank.CITY, 512));
        assertEquals(512, settings.territoryChunks(KingdomSettlementGrowth.Rank.CITY));
        assertFalse(settings.setTerritoryChunks(KingdomSettlementGrowth.Rank.CITY, 0));
        assertFalse(settings.setTerritoryChunks(KingdomSettlementGrowth.Rank.CITY, 100000));
        assertEquals(512, settings.territoryChunks(KingdomSettlementGrowth.Rank.CITY));
    }

    @Test void settingsSurviveSaveAndRestore() {
        var settings = new KingdomSettlementGrowthSettings();
        settings.setTerritoryChunks(KingdomSettlementGrowth.Rank.VILLAGE, 200);
        settings.setCityPermissionDistance(6);
        settings.setStatePermissionDistance(9);
        settings.setDefaultTaxRate(150);
        settings.setPeaceTerritory(false);
        var restored = KingdomSettlementGrowthSettings.load(settings.save(new net.minecraft.nbt.CompoundTag()));
        assertEquals(200, restored.territoryChunks(KingdomSettlementGrowth.Rank.VILLAGE));
        assertEquals(6, restored.cityPermissionDistance());
        assertEquals(9, restored.statePermissionDistance());
        assertEquals(150, restored.defaultTaxRate());
        assertFalse(restored.peaceTerritory());
    }

    @Test void theTargetAreaIsASquareAroundTheSettlement() {
        var plots = new ArrayList<KingdomCivicsData.Plot>();
        plots.add(new KingdomCivicsData.Plot(DIMENSION, 10, 10, UUID.randomUUID(), null,
                KingdomCivicsData.Zone.PUBLIC, false));
        var cells = KingdomSettlementExpansion.targetCells(plots, 64);
        assertEquals(64, cells.size());
        assertTrue(cells.contains(DIMENSION + "|10|10"));
    }

    @Test void promotionGrowsTheTerritoryOfTheSettlement() {
        UUID mayor = UUID.randomUUID();
        var civics = civicsWithTown(mayor);
        var territory = new KingdomTerritories();
        var settings = new KingdomSettlementGrowthSettings();
        settings.setTerritoryChunks(KingdomSettlementGrowth.Rank.VILLAGE, 16);
        var states = new KingdomStateData();

        var town = civics.townOf(mayor);
        civics.claim(mayor, DIMENSION, 0, 0);
        territory.claimByChunk(DIMENSION, 0, 0, mayor);

        var report = KingdomSettlementExpansion.apply(civics, territory, settings, states,
                town.id(), KingdomSettlementGrowth.Rank.VILLAGE);
        assertTrue(report.changed(), "территория должна вырасти");
        assertEquals(15, report.added(), "добавленных чанков");
        assertEquals(16, civics.townPlots(town.id(), 0, 32).size());
    }

    @Test void foreignLandIsNeverTaken() {
        UUID mayor = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();
        var civics = civicsWithTown(mayor);
        var territory = new KingdomTerritories();
        var settings = new KingdomSettlementGrowthSettings();
        settings.setTerritoryChunks(KingdomSettlementGrowth.Rank.VILLAGE, 16);
        var states = new KingdomStateData();

        var town = civics.townOf(mayor);
        civics.claim(mayor, DIMENSION, 0, 0);
        territory.claimByChunk(DIMENSION, 0, 0, mayor);

        // The neighbouring settlement already holds the land around.
        var other = civics.foundTown(stranger, "Соседний хутор");
        for (int x = 1; x <= 3; x++)
            for (int z = 1; z <= 3; z++) {
                civics.claim(stranger, DIMENSION, x, z);
                territory.claimByChunk(DIMENSION, x, z, stranger);
            }

        UUID state=UUID.randomUUID();
        states.createState(state,"Наше государство",town.id(),mayor,"",1L);
        civics.mirrorNation(state,"Наше государство",mayor);
        civics.setNation(town.id(),state);
        var report = KingdomSettlementExpansion.apply(civics, territory, settings, states,
                town.id(), KingdomSettlementGrowth.Rank.VILLAGE);
        assertNull(states.borderOwner(DIMENSION,1,1),"чужой город не попадает в границу нашего государства");
        assertTrue(report.skippedForeign() > 0, "чужие чанки должны быть пропущены");
        for (int x = 1; x <= 3; x++)
            for (int z = 1; z <= 3; z++)
                assertEquals(other.id(), civics.plot(DIMENSION, x, z).town(),
                        "чужой участок остался у прежнего владельца");
    }

    @Test void aLegacyClaimOfAnotherPlayerBlocksTheGrowth() {
        UUID mayor = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();
        var civics = civicsWithTown(mayor);
        var territory = new KingdomTerritories();
        var settings = new KingdomSettlementGrowthSettings();
        settings.setTerritoryChunks(KingdomSettlementGrowth.Rank.VILLAGE, 16);
        var states = new KingdomStateData();
        var town = civics.townOf(mayor);
        civics.claim(mayor, DIMENSION, 0, 0);
        territory.claimByChunk(DIMENSION, 0, 0, mayor);
        // An old claim of another player on the neighbouring chunk.
        territory.claimByChunk(DIMENSION, 1, 0, stranger);

        var report = KingdomSettlementExpansion.apply(civics, territory, settings, states,
                town.id(), KingdomSettlementGrowth.Rank.VILLAGE);
        assertTrue(report.skippedForeign() >= 1);
        assertEquals(stranger, territory.legacyClaimOwner(DIMENSION, 1, 0));
    }

    @Test void theGrowthKeepsTheBuildingsAndTheResidents() {
        UUID mayor = UUID.randomUUID();
        var civics = civicsWithTown(mayor);
        var territory = new KingdomTerritories();
        var settings = new KingdomSettlementGrowthSettings();
        settings.setTerritoryChunks(KingdomSettlementGrowth.Rank.VILLAGE, 16);
        var states = new KingdomStateData();
        var town = civics.townOf(mayor);
        civics.claim(mayor, DIMENSION, 0, 0);
        territory.claimByChunk(DIMENSION, 0, 0, mayor);

        KingdomSettlementExpansion.apply(civics, territory, settings, states, town.id(),
                KingdomSettlementGrowth.Rank.VILLAGE);
        // The mayor is still the mayor and the town still has its name.
        assertEquals(mayor, civics.townById(town.id()).mayor());
        assertEquals("Хутор", civics.townById(town.id()).name());
        assertEquals(town.id(), civics.townOf(mayor).id());
    }

    @Test void theStateBorderFollowsTheCityButTakesNothing() {
        UUID mayor = UUID.randomUUID();
        var civics = civicsWithTown(mayor);
        var territory = new KingdomTerritories();
        var settings = new KingdomSettlementGrowthSettings();
        settings.setTerritoryChunks(KingdomSettlementGrowth.Rank.VILLAGE, 16);
        var states = new KingdomStateData();
        var town = civics.townOf(mayor);
        civics.claim(mayor, DIMENSION, 0, 0);
        territory.claimByChunk(DIMENSION, 0, 0, mayor);
        UUID state = UUID.randomUUID();
        states.createState(state, "Север", town.id(), mayor, "", 1L);
        // The legacy civic registry keeps a mirror of the state with the same
        // identifier, so the old systems keep working.
        civics.mirrorNation(state, "Север", mayor);
        civics.setNation(town.id(), state);

        KingdomSettlementExpansion.apply(civics, territory, settings, states, town.id(),
                KingdomSettlementGrowth.Rank.VILLAGE);
        assertEquals(state, states.borderOwner(DIMENSION, 0, 0));
        assertEquals(16, states.borderSize(state));
    }

    @Test void theExpansionOfAnUnknownTownIsEmpty() {
        var report = KingdomSettlementExpansion.apply(new KingdomCivicsData(),
                new KingdomTerritories(), new KingdomSettlementGrowthSettings(),
                new KingdomStateData(), UUID.randomUUID(), KingdomSettlementGrowth.Rank.VILLAGE);
        assertEquals(0, report.added());
        assertFalse(report.changed());
        assertEquals(List.of(), List.of());
    }
}
