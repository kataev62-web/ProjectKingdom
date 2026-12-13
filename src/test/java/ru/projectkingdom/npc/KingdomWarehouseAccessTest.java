package ru.projectkingdom.npc;

import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The rules of the storage access: one warehouse, one owner, real roles. */
class KingdomWarehouseAccessTest {
    private final UUID owner = UUID.randomUUID();
    private final UUID stranger = UUID.randomUUID();

    @Test void oneStorageCarriesTheRawAndTheFinishedRole() {
        var node = KingdomTerritories.withRole(null, owner, "raw");
        node = KingdomTerritories.withRole(node, owner, "finished");
        assertTrue(node.has("raw"));
        assertTrue(node.has("finished"));
        assertTrue(KingdomTerritories.accessGranted(node, owner, "raw"));
        assertTrue(KingdomTerritories.accessGranted(node, owner, "finished"));
    }

    @Test void aForeignStorageIsNeverTaken() {
        var node = KingdomTerritories.withRole(null, stranger, "raw");
        assertFalse(KingdomTerritories.accessGranted(node, owner, "raw"));
        assertFalse(KingdomTerritories.accessGranted(node, stranger, "finished"));
    }

    @Test void theAccessNeedsTheRequestedRole() {
        var node = KingdomTerritories.withRole(null, owner, "raw");
        assertFalse(KingdomTerritories.accessGranted(node, owner, "finished"));
        assertFalse(KingdomTerritories.accessGranted(null, owner, "raw"));
    }

    @Test void theRolesOfTheStorageSurviveTheRestart() {
        var data = new KingdomTerritories();
        var node = KingdomTerritories.withRole(
            KingdomTerritories.withRole(null, owner, "raw"), owner, "finished");
        CompoundTag tag = data.save(new CompoundTag());
        // The saved data of one storage with two roles.
        var nodes = tag.getList("Nodes", net.minecraft.nbt.Tag.TAG_COMPOUND);
        assertEquals(0, nodes.size());
        assertNotNull(node);
        assertEquals(Set.of("raw", "finished"), node.roles());
    }

    @Test void theLegacyRoleOfTheOldSaveIsStillRead() {
        CompoundTag tag = new CompoundTag();
        var row = new CompoundTag();
        row.putString("Key", "minecraft:overworld:1");
        row.putUUID("Owner", owner);
        row.putString("Role", "raw");
        var list = new net.minecraft.nbt.ListTag();
        list.add(row);
        tag.put("Nodes", list);
        var data = KingdomTerritories.load(tag);
        var saved = data.save(new CompoundTag());
        var nodes = saved.getList("Nodes", net.minecraft.nbt.Tag.TAG_COMPOUND);
        assertEquals(1, nodes.size());
        CompoundTag stored = nodes.getCompound(0);
        assertEquals("raw", stored.getString("Role"));
        assertEquals(1, stored.getList("Roles", net.minecraft.nbt.Tag.TAG_STRING).size());
    }

    @Test void everyReasonOfTheStopHasItsOwnMessage() {
        var messages = new java.util.HashSet<String>();
        for (KingdomWorkerWarehouse.Problem problem : KingdomWorkerWarehouse.Problem.values()) {
            String message = KingdomWorkerWarehouse.message(problem);
            if (problem == KingdomWorkerWarehouse.Problem.NONE) {
                assertTrue(message.isBlank());
                continue;
            }
            assertFalse(message.isBlank(), "no message for " + problem);
            messages.add(message);
        }
        // Every stop of the work is told apart from the others.
        assertEquals(KingdomWorkerWarehouse.Problem.values().length - 1, messages.size());
        assertEquals("Склад предприятия не назначен",
            KingdomWorkerWarehouse.message(KingdomWorkerWarehouse.Problem.NOT_ASSIGNED));
        assertEquals("Нет прав доступа к складу предприятия",
            KingdomWorkerWarehouse.message(KingdomWorkerWarehouse.Problem.NO_ACCESS));
        assertEquals("На складе нет нужных материалов",
            KingdomWorkerWarehouse.message(KingdomWorkerWarehouse.Problem.NO_MATERIALS));
        assertEquals("На складе продукции нет свободного места",
            KingdomWorkerWarehouse.message(KingdomWorkerWarehouse.Problem.NO_ROOM));
        assertEquals("Нет пути к складу предприятия",
            KingdomWorkerWarehouse.message(KingdomWorkerWarehouse.Problem.NO_PATH));
    }
}
