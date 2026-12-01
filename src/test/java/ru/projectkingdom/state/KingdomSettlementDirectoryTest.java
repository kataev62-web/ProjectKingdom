package ru.projectkingdom.state;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Единый реестр поселений: постоянный идентификатор, привязка внешних
 * поселений MCA и Living Villages и невозможность дублей.
 */
class KingdomSettlementDirectoryTest {

    @Test void everySettlementGetsOnePermanentIdentifier() {
        var directory = new KingdomSettlementDirectory();
        UUID id = UUID.randomUUID();
        assertTrue(directory.register(id, "Хутор", "minecraft:overworld", 4, 7, id, 100L));
        assertEquals(id, directory.entry(id).id());
        assertEquals("Хутор", directory.entry(id).name());
        assertEquals(id, directory.idAtChunk("minecraft:overworld", 4, 7));
        assertFalse(directory.register(id, "Другое", "minecraft:overworld", 8, 9, id, 101L),
                "идентификатор не переиспользуется");
        assertEquals(1, directory.entries().size());
    }

    @Test void externalSettlementsAreBoundOnlyOnce() {
        var directory = new KingdomSettlementDirectory();
        assertTrue(directory.bindExternal(KingdomSettlementDirectory.Source.MCA, "mca:42",
                "Деревня MCA", "minecraft:overworld", 10, 12, null, 100L));
        UUID first = directory.idOfExternal(KingdomSettlementDirectory.Source.MCA, "mca:42");
        assertNotNull(first);
        assertEquals(1, directory.entries().size());

        assertFalse(directory.bindExternal(KingdomSettlementDirectory.Source.MCA, "mca:42",
                "Деревня MCA", "minecraft:overworld", 20, 22, null, 101L),
                "одно и то же внешнее поселение не регистрируется дважды");
        assertEquals(1, directory.entries().size());
        assertEquals(first, directory.idOfExternal(KingdomSettlementDirectory.Source.MCA, "mca:42"));
    }

    @Test void twoSettlementsCannotStandOnOneChunk() {
        var directory = new KingdomSettlementDirectory();
        assertTrue(directory.bindExternal(KingdomSettlementDirectory.Source.LIVING_VILLAGES, "lv:1",
                "Посёлок", "minecraft:overworld", 30, 30, null, 100L));
        assertFalse(directory.bindExternal(KingdomSettlementDirectory.Source.MCA, "mca:9",
                "Деревня", "minecraft:overworld", 30, 30, null, 101L),
                "на одном чанке не может стоять два поселения");
        assertEquals(1, directory.entries().size());
    }

    @Test void oneTownKeepsOneSettlement() {
        var directory = new KingdomSettlementDirectory();
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        UUID town = UUID.randomUUID();
        assertTrue(directory.register(first, "Первое", "minecraft:overworld", 1, 1, town, 100L));
        assertFalse(directory.register(second, "Второе", "minecraft:overworld", 2, 2, town, 101L),
                "город не может быть закреплён за двумя поселениями");
        assertFalse(directory.attachTown(second, town),
                "второе поселение не привязывается к тому же городу");
        assertEquals(1, directory.entries().size());
        assertEquals(first, directory.idAtChunk("minecraft:overworld", 1, 1));
    }

    @Test void externalSourcesAreNotConfusedWithEachOther() {
        var directory = new KingdomSettlementDirectory();
        assertTrue(directory.bindExternal(KingdomSettlementDirectory.Source.MCA, "shared",
                "MCA", "minecraft:overworld", 40, 40, null, 100L));
        assertTrue(directory.bindExternal(KingdomSettlementDirectory.Source.LIVING_VILLAGES, "shared",
                "LV", "minecraft:overworld", 41, 41, null, 100L));
        assertEquals(2, directory.entries().size());
        assertNotEquals(directory.idOfExternal(KingdomSettlementDirectory.Source.MCA, "shared"),
                directory.idOfExternal(KingdomSettlementDirectory.Source.LIVING_VILLAGES, "shared"));
    }

    @Test void populationAndBordersAreReportedByTheIntegration() {
        var directory = new KingdomSettlementDirectory();
        UUID id = UUID.randomUUID();
        directory.register(id, "Хутор", "minecraft:overworld", 0, 0, id, 100L);
        assertTrue(directory.reportPopulation(id, 12));
        assertTrue(directory.reportBuildings(id, 5));
        assertTrue(directory.reportBorders(id, java.util.List.of("minecraft:overworld|1|1")));
        assertEquals(12, directory.population(id));
        assertEquals(5, directory.buildingCount(id));
        assertTrue(directory.reportedBorders(id).contains("minecraft:overworld|1|1"));
        assertFalse(directory.reportPopulation(id, -1), "отрицательное население не принимается");
    }

    @Test void theDirectorySurvivesSaveAndRestore() {
        var directory = new KingdomSettlementDirectory();
        UUID id = UUID.randomUUID();
        directory.register(id, "Хутор", "minecraft:overworld", 4, 7, id, 100L);
        directory.bindExternal(KingdomSettlementDirectory.Source.MCA, "mca:42", "MCA",
                "minecraft:overworld", 10, 12, null, 101L);
        directory.reportPopulation(id, 7);

        CompoundTag tag = directory.save(new CompoundTag());
        var restored = KingdomSettlementDirectory.load(tag);
        assertEquals(2, restored.entries().size());
        assertEquals(id, restored.idAtChunk("minecraft:overworld", 4, 7));
        assertNotNull(restored.idOfExternal(KingdomSettlementDirectory.Source.MCA, "mca:42"));
        assertEquals(7, restored.population(id));
    }

    @Test void externalAliasUsesOneLegalRecordAndPersistsWithoutLosingAssets() {
        var directory = new KingdomSettlementDirectory();
        UUID id=UUID.randomUUID();
        directory.register(id,"Legal","minecraft:overworld",1,2,id,0);
        directory.reportPopulation(id,9);
        assertTrue(directory.linkExternal(id,KingdomSettlementDirectory.Source.MCA,"village42"));
        assertTrue(directory.linkExternal(id,KingdomSettlementDirectory.Source.LIVING_VILLAGES,"village7"));
        var restored=KingdomSettlementDirectory.load(directory.save(new CompoundTag()));
        assertEquals(1,restored.entries().size());
        assertEquals(id,restored.idOfExternal(KingdomSettlementDirectory.Source.MCA,"village42"));
        assertEquals(id,restored.idOfExternal(KingdomSettlementDirectory.Source.LIVING_VILLAGES,"village7"));
        assertEquals(9,restored.population(id));
    }

    @Test void linkingNeverStealsAnotherExternalVillageOrMergesExistingPropertyRecords() {
        var directory = new KingdomSettlementDirectory();
        UUID first=UUID.randomUUID(), second=UUID.randomUUID();
        directory.register(first,"A","minecraft:overworld",0,0,first,0);
        directory.register(second,"B","minecraft:overworld",1,1,second,0);
        assertTrue(directory.linkExternal(first,KingdomSettlementDirectory.Source.MCA,"same"));
        assertTrue(directory.linkExternal(first,KingdomSettlementDirectory.Source.MCA,"same"));
        assertFalse(directory.linkExternal(second,KingdomSettlementDirectory.Source.MCA,"same"));
        assertFalse(directory.linkExternal(UUID.randomUUID(),KingdomSettlementDirectory.Source.MCA,"x"));
        assertFalse(directory.linkExternal(second,KingdomSettlementDirectory.Source.KINGDOM,"x"));
        assertEquals(2,directory.entries().size());
    }
}
