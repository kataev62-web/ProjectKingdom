package ru.projectkingdom.npc;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import ru.projectkingdom.state.KingdomSettlementDirectory;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Одно поселение MCA и Kingdom: одно название, один уровень, одни границы.
 */
final class KingdomMcaSettlementBridgeTest {

    @Test void theBordersOfMcaUseTheChunkKeysOfTheRegistry() {
        var keys = KingdomMcaSettlementBridge.chunkKeys("minecraft:overworld", 0, 31, 0, 15);
        assertEquals(2, keys.size());
        assertTrue(keys.contains("minecraft:overworld|0|0"));
        assertTrue(keys.contains("minecraft:overworld|1|0"));
        assertFalse(keys.contains("minecraft:overworld|2|0"));
        assertEquals(java.util.List.of("minecraft:overworld|0|0", "minecraft:overworld|1|0"),
                keys);
        var wide = KingdomMcaSettlementBridge.chunkKeys("minecraft:overworld", 0, 31, 0, 16);
        assertEquals(4, wide.size());
        assertTrue(wide.contains("minecraft:overworld|0|1"));
        assertTrue(wide.contains("minecraft:overworld|1|1"));
    }

    @Test void theNameAndTheLevelOfASettlementSurviveTheRestart() {
        var directory = new KingdomSettlementDirectory();
        UUID id = UUID.randomUUID();
        assertTrue(directory.register(id, "Старое имя", "minecraft:overworld", 1, 1, id, 10L));
        assertTrue(directory.rename(id, "Авалон"));
        assertEquals("Авалон", directory.entry(id).name());
        assertTrue(directory.reportLevel(id, "Деревня"));
        assertEquals("Деревня", directory.level(id));

        var restored = KingdomSettlementDirectory.load(directory.save(new CompoundTag()));
        assertEquals("Авалон", restored.entry(id).name());
        assertEquals("Деревня", restored.level(id));
    }

    @Test void anEmptyNameOrLevelNeverReplacesTheSettlement() {
        var directory = new KingdomSettlementDirectory();
        UUID id = UUID.randomUUID();
        directory.register(id, "Авалон", "minecraft:overworld", 2, 2, id, 11L);
        assertFalse(directory.rename(id, "   "));
        assertFalse(directory.reportLevel(id, ""));
        assertEquals("Авалон", directory.entry(id).name());
        assertEquals("", directory.level(id));
    }

    @Test void aVillageOfMcaStaysAnAliasOfTheLegalSettlement() {
        var directory = new KingdomSettlementDirectory();
        UUID id = UUID.randomUUID();
        directory.register(id, "Авалон", "minecraft:overworld", 3, 3, id, 12L);
        assertTrue(directory.linkExternal(id, KingdomSettlementDirectory.Source.MCA,
                "minecraft:overworld:7"));
        assertEquals(id, directory.idOfExternal(KingdomSettlementDirectory.Source.MCA,
                "minecraft:overworld:7"));
        assertEquals(1, directory.visibleEntries().size(),
                "деревня MCA не становится вторым поселением");
    }
}
