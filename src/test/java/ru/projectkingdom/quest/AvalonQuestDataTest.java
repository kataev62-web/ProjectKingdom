package ru.projectkingdom.quest;

import org.junit.jupiter.api.Test;
import net.minecraft.nbt.CompoundTag;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static ru.projectkingdom.quest.AvalonQuestProgress.Status.*;

class AvalonQuestDataTest {
    @Test void persistsSeparatePlayersAndRejectsDuplicates() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        var data = new AvalonQuestData();
        assertTrue(data.record(a,"TAVERN_VISIT"));
        assertTrue(data.record(a,"WALLET_OPENED"));
        assertFalse(data.record(a,"WALLET_OPENED"));
        assertFalse(data.record(b,"INVALID"));
        var loaded = AvalonQuestData.load(data.save(new CompoundTag()));
        assertEquals(data.snapshot(a), loaded.snapshot(a));
        assertEquals(AVAILABLE, loaded.snapshot(b).get(0).status());
        assertEquals(COMPLETED, loaded.snapshot(a).get(0).status());
        assertFalse(loaded.record(a,"TAVERN_VISIT"));
        assertTrue(loaded.record(b,"TAVERN_VISIT"));
    }
}
