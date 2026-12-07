package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The private life of a resident and the work of its enterprise.
 *
 * <p>The personal inventory of a resident holds only the personal supply:
 * food, drink and money. The tools and the goods of the work belong to the
 * enterprise and never to the private life.
 */
final class KingdomResidentSupplySeparationTest {

    @BeforeAll
    static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test void aToolIsWorkAndNeverPersonalSupply() {
        ItemStack pick = new ItemStack(Items.IRON_PICKAXE);
        assertTrue(KingdomResidentInventory.isWorkTool(pick), "a pickaxe is a tool of the work");
        assertTrue(KingdomResidentInventory.isWorkSupply(pick));
        assertFalse(KingdomResidentInventory.isPersonalSupply(pick),
                "a tool is never the food of the resident");
    }

    @Test void aDrinkIsThePersonalSupplyOfTheResident() {
        ItemStack potion = new ItemStack(Items.POTION);
        assertTrue(KingdomResidentInventory.isPersonalSupply(potion));
        assertFalse(KingdomResidentInventory.isWorkSupply(potion));
        assertFalse(KingdomResidentInventory.isWorkTool(potion));
    }

    @Test void aRawProductIsWorkAndNeverPersonalSupply() {
        ItemStack stone = new ItemStack(Items.COBBLESTONE);
        assertFalse(KingdomResidentInventory.isPersonalSupply(stone));
        assertTrue(KingdomResidentInventory.isWorkSupply(stone));
    }

    @Test void theFoodOfTheResidentIsItsPersonalSupply() {
        ItemStack bread = new ItemStack(Items.BREAD);
        assertTrue(KingdomResidentInventory.isPersonalSupply(bread));
        assertFalse(KingdomResidentInventory.isWorkSupply(bread));
    }

    @Test void anEmptyStackIsNothingAtAll() {
        assertFalse(KingdomResidentInventory.isPersonalSupply(ItemStack.EMPTY));
        assertFalse(KingdomResidentInventory.isWorkSupply(ItemStack.EMPTY));
        assertFalse(KingdomResidentInventory.isWorkTool(ItemStack.EMPTY));
        assertEquals("", KingdomResidentInventory.itemId(ItemStack.EMPTY));
        assertEquals("minecraft:iron_pickaxe",
                KingdomResidentInventory.itemId(new ItemStack(Items.IRON_PICKAXE)));
    }
}
