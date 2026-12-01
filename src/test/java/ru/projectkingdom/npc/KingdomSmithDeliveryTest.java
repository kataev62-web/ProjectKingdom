package ru.projectkingdom.npc;

import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KingdomSmithDeliveryTest {
    @BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();net.minecraft.server.Bootstrap.bootStrap();
    }
    private static boolean deliver(net.minecraft.world.Container chest,ItemStack product) {
        try {
            var method=KingdomTfcSmithWork.class.getDeclaredMethod("intoChest",net.minecraft.world.Container.class,ItemStack.class);
            method.setAccessible(true);return (boolean)method.invoke(null,chest,product);
        } catch(ReflectiveOperationException e) { throw new AssertionError(e); }
    }
    @Test void outputRespectsContainerLimitAndSplitsAcrossRealSlots() {
        var chest=new SimpleContainer(2) { @Override public int getMaxStackSize(){return 1;} };
        var product=new ItemStack(Items.IRON_INGOT,2);
        assertTrue(deliver(chest,product));
        assertEquals(1,chest.getItem(0).getCount());assertEquals(1,chest.getItem(1).getCount());
        assertEquals(2,product.getCount());
    }
    @Test void insufficientDestinationSpaceDoesNotPartiallyMutateStorage() {
        var chest=new SimpleContainer(1);
        chest.setItem(0,new ItemStack(Items.IRON_INGOT,63));
        assertFalse(deliver(chest,new ItemStack(Items.IRON_INGOT,2)));
        assertEquals(63,chest.getItem(0).getCount());
    }
}
