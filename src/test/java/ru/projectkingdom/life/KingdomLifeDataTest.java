package ru.projectkingdom.life;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

final class KingdomLifeDataTest {
    @Test
    void persistsAgeDeathSpiritAndSingleUseInheritance() {
        UUID player = UUID.randomUUID();
        UUID heir = UUID.randomUUID();
        long start = 80_000L;
        KingdomLifeData data = new KingdomLifeData();

        assertEquals(18, data.age(player, start));
        assertEquals(19, data.age(player, start + KingdomLifeData.YEAR_TICKS));
        assertTrue(data.nominateHeir(player, heir, start));
        assertTrue(data.recordDeath(player, "minecraft:overworld", 42L, start + 1, false));
        assertFalse(data.recordDeath(player, "minecraft:overworld", 42L, start + 2, false));
        assertTrue(data.canClaim(player, heir));
        assertTrue(data.beginSpiritReturn(player, start + 10));
        assertFalse(data.canReturn(player, start + 10 + KingdomLifeData.SPIRIT_RETURN_TICKS - 1));
        assertTrue(data.canReturn(player, start + 10 + KingdomLifeData.SPIRIT_RETURN_TICKS));

        CompoundTag saved = data.save(new CompoundTag());
        KingdomLifeData restored = KingdomLifeData.load(saved);
        assertEquals(KingdomLifeData.State.SPIRIT, restored.find(player).state());
        assertEquals("minecraft:overworld", restored.find(player).deathDimension());
        assertEquals(42L, restored.find(player).deathPos());
        assertEquals(heir, restored.find(player).nominatedHeir());
        assertTrue(restored.revive(player, start + 11 + KingdomLifeData.SPIRIT_RETURN_TICKS));
        assertEquals(KingdomLifeData.State.ALIVE, restored.find(player).state());

        UUID deceased = UUID.randomUUID();
        restored.person(deceased, start);
        assertTrue(restored.nominateHeir(deceased, heir, start));
        assertTrue(restored.recordDeath(deceased, "minecraft:overworld", 7L, start + 1, false));
        assertTrue(restored.markEstateClaimed(deceased, heir));
        assertFalse(restored.markEstateClaimed(deceased, heir));
        assertEquals(KingdomLifeData.State.ARCHIVED, restored.find(deceased).state());
    }

    @Test
    void officialBattleMarkersPersistAndCompleteOnlyNamedBattle() {
        UUID player = UUID.randomUUID();
        long now = 15_000L;
        KingdomLifeData data = new KingdomLifeData();
        assertTrue(data.beginOfficialBattle(player, "siege-17"));
        assertTrue(data.recordDeath(player, "minecraft:overworld", 9L, now, false));
        assertTrue(data.find(player).battleDeath());
        assertEquals("siege-17", data.find(player).officialBattleId());
        assertFalse(data.battleComplete("siege-17"));

        KingdomLifeData restored = KingdomLifeData.load(data.save(new CompoundTag()));
        assertFalse(restored.battleComplete("siege-17"));
        restored.completeOfficialBattle("siege-17");
        assertTrue(restored.battleComplete("siege-17"));
        assertFalse(restored.battleComplete("another-battle"));
    }
}
