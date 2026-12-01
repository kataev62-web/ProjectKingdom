package ru.projectkingdom.npc;

import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KingdomWorkshopDeliveryTest {
    @BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();net.minecraft.server.Bootstrap.bootStrap();
    }
    @Test void assembledPhysicalOutputRemainsInCustodyAcrossRestart() {
        var data=new KingdomNpcWorkshopData();UUID worker=UUID.randomUUID(),firm=UUID.randomUUID();
        data.configure(new KingdomNpcWorkshopData.Plan(worker,firm,"minecraft:oak_planks","minecraft:oak_planks",
            List.of("minecraft:oak_log","","","","","","","",""),4,32,200));
        var actual=new ItemStack(Items.OAK_PLANKS,4);
        actual.setHoverName(net.minecraft.network.chat.Component.literal("Native recipe output"));
        assertTrue(data.carryProduct(worker,actual));actual.shrink(4);
        var restored=KingdomNpcWorkshopData.load(data.save(new CompoundTag()));
        assertEquals(4,restored.product(worker).getCount());
        assertEquals("Native recipe output",restored.product(worker).getHoverName().getString());
        assertEquals(4,restored.reservedProduction(firm,"minecraft:oak_planks",UUID.randomUUID()));
        restored.clear(worker);assertEquals(4,restored.product(worker).getCount());
        assertEquals(4,restored.releaseProduct(worker).getCount());
        assertTrue(restored.releaseProduct(worker).isEmpty());
        assertTrue(restored.product(worker).isEmpty());
    }
    @Test void unassignedOrOccupiedWorkerCannotTakeAdditionalOutput() {
        var data=new KingdomNpcWorkshopData();UUID worker=UUID.randomUUID();
        assertFalse(data.carryProduct(worker,new ItemStack(Items.STONE)));
        data.configure(new KingdomNpcWorkshopData.Plan(worker,UUID.randomUUID(),"minecraft:oak_planks","minecraft:oak_planks",
            List.of("minecraft:oak_log","","","","","","","",""),4,32,200));
        assertFalse(data.carryProduct(worker,ItemStack.EMPTY));
        assertFalse(data.carryProduct(worker,new ItemStack(Items.STONE)));
        assertTrue(data.carryProduct(worker,new ItemStack(Items.OAK_PLANKS,4)));
        assertFalse(data.carryProduct(worker,new ItemStack(Items.OAK_PLANKS,4)));
        assertEquals(4,data.product(worker).getCount());
    }
}
