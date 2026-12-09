package ru.projectkingdom.npc;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KingdomConstructionCargoTest {
    @BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }
    @Test void physicalMaterialAndCellAssignmentSurviveRestart() {
        var data=new KingdomConstructionData();
        UUID owner=UUID.randomUUID(), worker=UUID.randomUUID();
        var site=data.add(owner,"minecraft:overworld","HOUSE",0,64,0);
        var material=new ItemStack(Items.OAK_PLANKS,1);
        material.setHoverName(net.minecraft.network.chat.Component.literal("Actual depot stock"));
        assertTrue(data.carry(worker,site.id(),0,material));
        material.shrink(1);
        var restored=KingdomConstructionData.load(data.save(new CompoundTag()));
        var cargo=restored.cargo(worker);
        assertEquals(site.id(),cargo.project());
        assertEquals(0,cargo.cell());
        assertEquals(1,cargo.material().getCount());
        assertEquals("Actual depot stock",cargo.material().getHoverName().getString());
        assertEquals(0,restored.progress(site.id()));
        assertFalse(restored.carry(worker,site.id(),1,new ItemStack(Items.STONE)));
        assertEquals(1,restored.releaseCargo(worker).getCount());
        assertTrue(restored.releaseCargo(worker).isEmpty());
        assertNull(restored.cargo(worker));
    }
    @Test void cargoCannotBeMintedForMissingSiteOrOversizedBatch() {
        var data=new KingdomConstructionData();
        UUID worker=UUID.randomUUID();
        assertFalse(data.carry(worker,UUID.randomUUID(),0,new ItemStack(Items.STONE)));
        var site=data.add(UUID.randomUUID(),"minecraft:overworld","HOUSE",0,64,0);
        assertFalse(data.carry(worker,site.id(),0,ItemStack.EMPTY));
        assertFalse(data.carry(worker,site.id(),0,new ItemStack(Items.STONE,2)));
        assertFalse(data.carry(worker,site.id(),1,new ItemStack(Items.STONE)));
        assertNull(data.cargo(worker));
    }
}
