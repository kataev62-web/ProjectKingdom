package ru.projectkingdom.settlement;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import ru.projectkingdom.state.KingdomSettlementDirectory;

/**
 * Единая система поселений: дубликат чужой деревни против города Kingdom
 * сливается с городом, ничего не удаляя и повторяя себя без вреда.
 */
final class KingdomSettlementUnifierTest {

    private static KingdomSettlementDirectory withKingdomTown(UUID townId) {
        var directory = new KingdomSettlementDirectory();
        assertTrue(directory.register(townId, "Город", "minecraft:overworld", 4, 7, townId, 100L));
        return directory;
    }

    @Test void externalVillageOfATownIsMergedIntoTheTown() {
        UUID townId = UUID.randomUUID();
        var directory = withKingdomTown(townId);
        assertTrue(directory.bindExternal(KingdomSettlementDirectory.Source.MCA, "mca:42",
                "Деревня MCA", "minecraft:overworld", 10, 12, townId, 101L));
        UUID duplicate = directory.idOfExternal(KingdomSettlementDirectory.Source.MCA, "mca:42");
        assertNotNull(duplicate);
        assertNotEquals(townId, duplicate);

        var report = KingdomSettlementUnifier.unify(directory);
        assertEquals(1, report.checked());
        assertEquals(1, report.merged());
        assertEquals(1, report.linked());
        // Внешний идентификатор мода теперь указывает на легальное поселение.
        assertEquals(townId, directory.idOfExternal(KingdomSettlementDirectory.Source.MCA, "mca:42"));
        assertEquals(townId, directory.mergedInto(duplicate));
        assertTrue(directory.isMerged(duplicate));
        assertFalse(directory.isMerged(townId));
        assertEquals(1, directory.visibleEntries().size());
        assertEquals(1, directory.mergedEntries(townId).size());
    }

    @Test void theMergeDeletesNothing() {
        UUID townId = UUID.randomUUID();
        var directory = withKingdomTown(townId);
        assertTrue(directory.bindExternal(KingdomSettlementDirectory.Source.MCA, "mca:42",
                "Деревня MCA", "minecraft:overworld", 10, 12, townId, 101L));
        UUID duplicate = directory.idOfExternal(KingdomSettlementDirectory.Source.MCA, "mca:42");
        // Семья, дома и постройки чужой деревни остаются у неё.
        assertTrue(directory.reportPopulation(duplicate, 7));
        assertTrue(directory.reportBuildings(duplicate, 3));
        assertTrue(directory.reportBorders(duplicate, java.util.List.of("minecraft:overworld|10|12")));

        KingdomSettlementUnifier.unify(directory);

        assertEquals(2, directory.entries().size(), "запись о дублике не удаляется");
        assertNotNull(directory.entry(duplicate));
        assertEquals(7, directory.population(duplicate));
        assertEquals(3, directory.buildingCount(duplicate));
        assertEquals(1, directory.reportedBorders(duplicate).size());
    }

    @Test void theMergeIsIdempotent() {
        UUID townId = UUID.randomUUID();
        var directory = withKingdomTown(townId);
        assertTrue(directory.bindExternal(KingdomSettlementDirectory.Source.MCA, "mca:42",
                "Деревня MCA", "minecraft:overworld", 10, 12, townId, 101L));

        var first = KingdomSettlementUnifier.unify(directory);
        var second = KingdomSettlementUnifier.unify(directory);
        var third = KingdomSettlementUnifier.unify(directory);
        assertEquals(1, first.merged());
        assertEquals(0, second.merged());
        assertEquals(0, second.linked());
        assertEquals(0, third.merged());
        assertEquals(2, directory.entries().size());
        assertEquals(1, directory.visibleEntries().size());
    }

    @Test void aStandaloneVillageStaysItsOwnSettlement() {
        UUID townId = UUID.randomUUID();
        var directory = withKingdomTown(townId);
        assertTrue(directory.bindExternal(KingdomSettlementDirectory.Source.LIVING_VILLAGES, "lv:1",
                "Посёлок", "minecraft:overworld", 30, 30, null, 102L));

        var report = KingdomSettlementUnifier.unify(directory);
        assertEquals(0, report.merged());
        assertEquals(2, directory.visibleEntries().size(), "чужое поселение без города остаётся отдельным");
        assertNotNull(directory.idOfExternal(KingdomSettlementDirectory.Source.LIVING_VILLAGES, "lv:1"));
    }
}
