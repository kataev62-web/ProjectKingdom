package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The belongings of a resident and the goods of his enterprise.
 *
 * <p>The bag of a resident of MCA holds his own things: a ladder, planks,
 * seeds, a tool. Only the goods that the enterprise itself handed over are the
 * cargo of the enterprise, and only they reach the storage of the employer.
 * The food, the drink, the money, the weapons and the clothes of the resident
 * are his own and never lie on the storage of an employer.
 */
final class KingdomResidentBelongingsTest {

    @BeforeAll
    static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static KingdomNpcData.Worker worker() {
        return new KingdomNpcData.Worker(1, UUID.randomUUID(), "Resident", "minecraft:overworld", 0);
    }

    @Test void theFoodTheDrinkAndTheMoneyOfTheResidentAreHisOwn() {
        assertTrue(KingdomResidentInventory.isPersonalBelonging(new ItemStack(Items.BREAD)));
        assertTrue(KingdomResidentInventory.isPersonalBelonging(new ItemStack(Items.POTION)));
        assertTrue(KingdomResidentInventory.isPersonalBelonging(new ItemStack(Items.IRON_SWORD)));
        assertTrue(KingdomResidentInventory.isPersonalBelonging(new ItemStack(Items.IRON_CHESTPLATE)));
        assertTrue(KingdomResidentInventory.isPersonalBelonging(new ItemStack(Items.IRON_PICKAXE)));
        assertTrue(KingdomResidentInventory.isPersonalBelonging(new ItemStack(Items.BUCKET)));
    }

    @Test void theGoodsOfTheEnterpriseAreNotTheBelongingsOfTheResident() {
        assertFalse(KingdomResidentInventory.isPersonalBelonging(new ItemStack(Items.COBBLESTONE)));
        assertFalse(KingdomResidentInventory.isPersonalBelonging(new ItemStack(Items.OAK_LOG)));
        assertFalse(KingdomResidentInventory.isPersonalBelonging(new ItemStack(Items.LADDER)));
    }

    @Test void onlyTheGoodsOfTheEnterpriseReachTheStorageOfTheEmployer() {
        KingdomNpcData.Worker w = worker();
        // The enterprise handed over two apples.
        KingdomProfessionWork.markCargo(w, new ItemStack(Items.APPLE, 2));
        // The bag of the resident holds the goods of the enterprise, his own
        // things and the things that MCA gave to his villager.
        w.fieldInventory.add(new ItemStack(Items.APPLE, 2));
        w.fieldInventory.add(new ItemStack(Items.LADDER, 3));
        w.fieldInventory.add(new ItemStack(Items.DIRT, 5));
        SimpleContainer finished = new SimpleContainer(27);
        assertTrue(KingdomProfessionWork.hasDeliverable(w), "в сумке есть груз предприятия");
        assertTrue(KingdomProfessionWork.deliverTo(finished, w, null));
        assertEquals(2, finished.getItem(0).getCount(), "на складе только груз предприятия");
        assertEquals("minecraft:apple", KingdomResidentInventory.itemId(finished.getItem(0)));
        assertEquals(3, w.fieldInventory.get(0).getCount(), "лестница осталась у жителя");
        assertEquals(5, w.fieldInventory.get(1).getCount(), "земля осталась у жителя");
    }

    @Test void thePersonalBelongingsNeverReachTheStorageEvenWhenTheyAreTheSameGood() {
        KingdomNpcData.Worker w = worker();
        // The enterprise handed over one apple, the resident carries three.
        KingdomProfessionWork.markCargo(w, new ItemStack(Items.APPLE, 1));
        w.fieldInventory.add(new ItemStack(Items.APPLE, 3));
        SimpleContainer finished = new SimpleContainer(27);
        assertTrue(KingdomProfessionWork.deliverTo(finished, w, null));
        assertEquals(1, finished.getItem(0).getCount(), "только груз предприятия ушёл на склад");
        assertEquals(2, w.fieldInventory.get(0).getCount(), "остальное осталось у жителя");
    }

    @Test void theThingsThatMcaGaveToTheVillagerAreNeverTheCargoOfTheEnterprise() {
        KingdomNpcData.Worker w = worker();
        KingdomProfessionWork.markCargo(w, new ItemStack(Items.LADDER, 1));
        w.fieldInventory.add(new ItemStack(Items.LADDER, 1));
        assertTrue(KingdomProfessionWork.isCargo(w, new ItemStack(Items.LADDER, 1)),
                "лестница, которую выдало предприятие, является его грузом");
        SimpleContainer finished = new SimpleContainer(27);
        assertTrue(KingdomProfessionWork.deliverTo(finished, w, null),
                "груз, который предприятие выдало, уходит на склад");
        assertEquals(1, finished.getItem(0).getCount());
    }

    @Test void thePersonalFoodOfTheResidentStaysInHisBag() {
        KingdomNpcData.Worker w = worker();
        // The enterprise handed over one apple, the resident keeps his own bread.
        KingdomProfessionWork.markCargo(w, new ItemStack(Items.APPLE, 1));
        w.fieldInventory.add(new ItemStack(Items.BREAD, 4));
        SimpleContainer finished = new SimpleContainer(27);
        assertFalse(KingdomProfessionWork.deliverTo(finished, w, null),
                "еда жителя не уходит на склад предприятия");
        assertEquals(4, w.fieldInventory.get(0).getCount(), "хлеб остался у жителя");
        assertTrue(finished.isEmpty(), "на складе предприятия пусто");
    }
}
