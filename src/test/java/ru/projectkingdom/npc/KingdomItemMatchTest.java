package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The comparison of the items of the resident.
 *
 * <p>The mark of the enterprise is bookkeeping: it says who owns the tool, but
 * it does not make another tool. The number of a stack is not a part of the
 * item either.
 */
final class KingdomItemMatchTest {

    @BeforeAll
    static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test void theMarkOfTheEnterpriseDoesNotMakeAnotherItem() {
        ItemStack plain = new ItemStack(Items.IRON_AXE);
        ItemStack marked = KingdomResidentInventory.markEnterpriseTool(new ItemStack(Items.IRON_AXE));
        assertTrue(KingdomResidentInventory.isEnterpriseTool(marked), "the mark is set");
        assertTrue(KingdomItemMatch.same(plain, marked), "the mark is bookkeeping, not the item");
    }

    @Test void theNumberOfTheStackIsNotTheItem() {
        assertTrue(KingdomItemMatch.same(new ItemStack(Items.WHEAT, 1), new ItemStack(Items.WHEAT, 32)),
            "one wheat and thirty two wheat are the same wheat");
        assertFalse(KingdomItemMatch.same(new ItemStack(Items.WHEAT, 1), new ItemStack(Items.OAK_LOG, 1)),
            "wheat and a log are different items");
    }

    @Test void theEmptyStackIsTheSameOnlyWithTheEmptyStack() {
        assertTrue(KingdomItemMatch.same(ItemStack.EMPTY, ItemStack.EMPTY),
            "an empty stack is an empty stack");
        assertFalse(KingdomItemMatch.same(new ItemStack(Items.WHEAT), ItemStack.EMPTY),
            "an empty stack holds nothing");
        assertFalse(KingdomItemMatch.same(ItemStack.EMPTY, new ItemStack(Items.WHEAT)),
            "an empty stack holds nothing");
    }

    @Test void theVanillaComparisonOfTheGame() {
        // The vanilla rule of the game ignores the number of the stack, and
        // this is the base of the comparison of the storage. The difference of
        // Kingdom is the mark of the enterprise: it is bookkeeping, and it
        // never makes another item.
        assertTrue(ItemStack.isSameItemSameTags(new ItemStack(Items.WHEAT, 1),
            new ItemStack(Items.WHEAT, 32)), "the number of the stack is not the item");
        assertFalse(ItemStack.isSameItemSameTags(new ItemStack(Items.IRON_AXE),
            KingdomResidentInventory.markEnterpriseTool(new ItemStack(Items.IRON_AXE))),
            "the vanilla comparison does not know the mark of Kingdom");
    }

    @Test void theStorageCountsTheWholeStackOfTheItems() {
        SimpleContainer chest = new SimpleContainer(9);
        chest.setItem(0, new ItemStack(Items.OAK_LOG, 32));
        chest.setItem(1, new ItemStack(Items.OAK_LOG, 16));
        assertEquals(48, KingdomWorkerWarehouse.count(chest, new ItemStack(Items.OAK_LOG, 1)),
            "the whole number of the logs is counted");
    }

    @Test void theStorageHasRoomForOneMoreStack() {
        SimpleContainer chest = new SimpleContainer(9);
        chest.setItem(0, new ItemStack(Items.OAK_LOG, 32));
        assertTrue(KingdomWorkerWarehouse.hasRoom(chest, new ItemStack(Items.OAK_LOG, 1)),
            "the stack joins the logs of the chest");
    }

    @Test void theMarkedToolJoinsTheToolsOfTheChest() {
        SimpleContainer chest = new SimpleContainer(9);
        chest.setItem(0, KingdomResidentInventory.markEnterpriseTool(new ItemStack(Items.IRON_AXE)));
        assertTrue(KingdomWorkerWarehouse.hasRoom(chest, new ItemStack(Items.IRON_AXE)),
            "the marked tool joins the tools of the chest");
        assertEquals(1, KingdomWorkerWarehouse.count(chest, new ItemStack(Items.IRON_AXE)),
            "the marked tool is counted");
    }
}
