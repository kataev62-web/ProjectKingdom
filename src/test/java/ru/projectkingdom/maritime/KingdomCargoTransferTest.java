package ru.projectkingdom.maritime;

import static org.junit.jupiter.api.Assertions.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

class KingdomCargoTransferTest {
    @Test void partialTransferIsLosslessAndKeepsNbt() {
        SimpleContainer source = new SimpleContainer(1), target = new SimpleContainer(1);
        ItemStack cargo = new ItemStack(Items.DIAMOND, 10);
        cargo.getOrCreateTag().putString("cargo_label", "island-lot");
        source.setItem(0, cargo);
        ItemStack existing = new ItemStack(Items.DIAMOND, 60);
        existing.getOrCreateTag().putString("cargo_label", "island-lot");
        target.setItem(0, existing);

        assertEquals(4, KingdomCargoTransfer.moveAll(source, target));
        assertEquals(6, source.getItem(0).getCount());
        assertEquals(64, target.getItem(0).getCount());
        assertEquals("island-lot", source.getItem(0).getTag().getString("cargo_label"));
        assertEquals(10, source.getItem(0).getCount() + target.getItem(0).getCount() - 60);
    }

    @Test void fullDestinationLeavesCargoAtOrigin() {
        SimpleContainer source = new SimpleContainer(1), target = new SimpleContainer(1);
        source.setItem(0, new ItemStack(Items.APPLE, 7));
        target.setItem(0, new ItemStack(Items.STONE, 64));
        assertEquals(0, KingdomCargoTransfer.moveAll(source, target));
        assertEquals(7, source.getItem(0).getCount());
        assertFalse(KingdomCargoTransfer.isEmpty(source));
    }

    @Test void manifestDeliveryMovesOnlyTheCargoSelectedForTheVoyage() {
        SimpleContainer origin = new SimpleContainer(2), ship = new SimpleContainer(2), destination = new SimpleContainer(2);
        ItemStack tagged = new ItemStack(Items.APPLE, 8);
        tagged.getOrCreateTag().putString("lot", "A");
        origin.setItem(0, tagged);
        ship.setItem(0, new ItemStack(Items.DIAMOND, 3)); // player's other cargo is not part of this manifest

        KingdomCargoTransfer.Transfer loaded = KingdomCargoTransfer.transferAll(origin, ship);
        assertEquals(8, loaded.count());
        KingdomCargoTransfer.Transfer delivered = KingdomCargoTransfer.transferManifest(ship, destination, loaded.manifest());
        assertEquals(8, delivered.count());
        assertTrue(delivered.manifest().isEmpty());
        assertEquals(3, ship.getItem(0).getCount());
        assertEquals("A", destination.getItem(0).getTag().getString("lot"));
        assertEquals(8, destination.getItem(0).getCount());
    }
}
