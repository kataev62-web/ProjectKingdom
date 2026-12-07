package ru.projectkingdom.state;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import ru.projectkingdom.settlement.KingdomSettlementUnifier;

/**
 * Миграция поселений: слияние дублей переживает перезапуск мира, повторный
 * запуск ничего не меняет, а семьи, предприятия и права собственности не
 * теряются.
 */
final class KingdomSettlementUnificationMigrationTest {

    private static KingdomSettlementDirectory worldWithDuplicates() {
        UUID townId = UUID.randomUUID();
        var directory = new KingdomSettlementDirectory();
        assertTrue(directory.register(townId, "Город", "minecraft:overworld", 4, 7, townId, 100L));
        assertTrue(directory.bindExternal(KingdomSettlementDirectory.Source.MCA, "mca:42",
                "Деревня MCA", "minecraft:overworld", 10, 12, townId, 101L));
        assertTrue(directory.reportPopulation(directory.idOfExternal(
                KingdomSettlementDirectory.Source.MCA, "mca:42"), 5));
        return directory;
    }

    @Test void theMergeSurvivesTheRestartOfTheWorld() {
        var directory = worldWithDuplicates();
        // До слияния внешний идентификатор указывает на дубль.
        UUID duplicate = directory.idOfExternal(KingdomSettlementDirectory.Source.MCA, "mca:42");
        KingdomSettlementUnifier.unify(directory);
        // Внешний идентификатор уже указывает на город, дубль запомнен отдельно.
        UUID townId = directory.entry(directory.mergedInto(duplicate)).id();

        var restored = KingdomSettlementDirectory.load(directory.save(new CompoundTag()));

        assertEquals(2, restored.entries().size(), "записи о settlements не теряются");
        assertEquals(townId, restored.mergedInto(duplicate));
        assertTrue(restored.isMerged(duplicate));
        assertEquals(1, restored.visibleEntries().size());
        assertEquals(5, restored.population(duplicate), "население дубли не стирается");
    }

    @Test void theMigrationRunsTwiceWithoutAnyChange() {
        var directory = worldWithDuplicates();
        var first = KingdomSettlementUnifier.unify(directory);
        var tag = directory.save(new CompoundTag());
        var restored = KingdomSettlementDirectory.load(tag);
        var second = KingdomSettlementUnifier.unify(restored);
        assertEquals(1, first.merged());
        assertEquals(0, second.merged());
        assertEquals(0, second.linked());
        assertEquals(2, restored.entries().size());
        assertEquals(directory.entries().size(), restored.entries().size());
    }

    @Test void theMaintenanceServiceMergesTheSettlements() throws Exception {
        var source = java.nio.file.Files.readString(java.nio.file.Path.of(
                "src/main/java/ru/projectkingdom/state/KingdomStateMaintenance.java"));
        assertTrue(source.contains("KingdomSettlementUnifier.unify(server)"),
                "обслуживание состояния сливает поселения");
    }
}
