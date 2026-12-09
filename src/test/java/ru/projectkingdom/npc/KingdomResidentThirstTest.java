package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The thirst of a resident.
 *
 * <p>The thirst is a reserve, exactly like the hunger: a real drink fills it
 * and the work empties it. Nothing is created here, so only a real drink of
 * the real inventory of the resident can quench the thirst.
 */
final class KingdomResidentThirstTest {

    @BeforeAll
    static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static KingdomNpcData.Worker worker(int thirst) {
        var worker = new KingdomNpcData.Worker(1, UUID.randomUUID(), "Resident", "minecraft:overworld", 0);
        worker.thirst = thirst;
        return worker;
    }

    @Test void aRealDrinkFillsTheThirstAndIsRemembered() {
        var worker = worker(50);
        assertTrue(KingdomResidentThirst.drink(worker, new ItemStack(Items.POTION), 7));
        assertEquals(70, worker.thirst, "a real drink fills the thirst");
        assertEquals(7, worker.lastDrinkDay, "the day of the drink is remembered");
    }

    @Test void onlyARealDrinkQuenchesTheThirst() {
        var worker = worker(50);
        assertFalse(KingdomResidentThirst.drink(worker, new ItemStack(Items.IRON_PICKAXE), 1));
        assertEquals(50, worker.thirst, "a tool never quenches the thirst");
        assertEquals(0, KingdomResidentThirst.hydrationOf(new ItemStack(Items.STONE)));
        assertEquals(0, KingdomResidentThirst.hydrationOf(ItemStack.EMPTY));
    }

    @Test void theRealDrinksOfVanillaAndOfTfcAreKnown() {
        assertTrue(KingdomResidentThirst.hydrationOfId("minecraft:potion") > 0);
        assertEquals(KingdomResidentThirst.WATER,
                KingdomResidentThirst.hydrationOfId("minecraft:water_bucket"));
        assertTrue(KingdomResidentThirst.isDrinkId("minecraft:milk_bucket"));
        assertFalse(KingdomResidentThirst.isDrinkId("minecraft:iron_pickaxe"));
        assertFalse(KingdomResidentThirst.isDrinkId("not:a:drink"));
        assertEquals(0, KingdomResidentThirst.hydrationOfId(null));
    }

    @Test void theWorkAndTheHeatEmptyTheThirst() {
        var working = worker(80);
        KingdomResidentThirst.age(working, 2, true);
        assertEquals(80 - 2 * KingdomResidentThirst.WORK_DAY, working.thirst);
        var resting = worker(80);
        KingdomResidentThirst.age(resting, 2, false);
        assertEquals(80 - 2 * KingdomResidentThirst.HEAT_DAY, resting.thirst);
    }

    @Test void theResidentLooksForADrinkAndThenInsistsOnIt() {
        assertFalse(KingdomResidentThirst.needsDrink(worker(80)));
        assertTrue(KingdomResidentThirst.needsDrink(worker(KingdomResidentThirst.SEEK)));
        assertFalse(KingdomResidentThirst.critical(worker(KingdomResidentThirst.SEEK)));
        assertTrue(KingdomResidentThirst.critical(worker(KingdomResidentThirst.CRITICAL)));
        assertTrue(KingdomResidentThirst.needsDrink(worker(0)));
    }

    @Test void theEmptyVesselStaysWithTheResident() {
        var empty = KingdomResidentThirst.consume(new ItemStack(Items.WATER_BUCKET));
        assertTrue(empty.is(Items.BUCKET), "the empty vessel is never destroyed");
        assertTrue(KingdomResidentThirst.isVessel(new ItemStack(Items.BUCKET)));
        assertFalse(KingdomResidentThirst.isVessel(new ItemStack(Items.STONE)));
    }

    @Test void theStateOfTheThirstIsReadable() {
        assertEquals("обезвожен", KingdomResidentThirst.state(0));
        assertEquals("хочет пить", KingdomResidentThirst.state(KingdomResidentThirst.SEEK));
        assertNotEquals("хочет пить", KingdomResidentThirst.state(100));
    }
}
