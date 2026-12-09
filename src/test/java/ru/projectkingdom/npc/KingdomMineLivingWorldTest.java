package ru.projectkingdom.npc;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KingdomMineLivingWorldTest {
    @Test void newMinesHaveFiveFloorsAndBoundedTierExpansion() {
        var settings=new KingdomMineSettings();
        UUID mine=UUID.randomUUID();
        assertEquals(5,settings.levels(mine));
        assertEquals(5,settings.floorLimit(1));
        assertTrue(settings.configureTierLimits(5,8,12));
        assertEquals(12,settings.floorLimit(3));
        assertFalse(settings.chooseLevels(mine,6));
        assertTrue(settings.chooseLevels(mine,8,2));
        assertEquals(0,KingdomMineSettings.floorAtDepth(5));
        assertEquals(4,KingdomMineSettings.floorAtDepth(25));
        assertEquals(-1,KingdomMineSettings.floorAtDepth(0));
        assertEquals(8,KingdomMineSettings.load(settings.save(new CompoundTag())).levels(mine));
    }
    @Test void startedMineCanOnlyExpandWithinItsTier() {
        var settings=new KingdomMineSettings();UUID mine=UUID.randomUUID();settings.markStarted(mine);
        assertFalse(settings.chooseLevels(mine,4));
        assertFalse(settings.expandLevels(mine,8,1));
        assertTrue(settings.expandLevels(mine,8,2));
        assertFalse(settings.expandLevels(mine,7,2));
        assertEquals(8,settings.levels(mine));
    }
    @Test void completedFrontiersSurviveSaveWithoutGeneratingWholeMineEveryTick() {
        var settings=new KingdomMineSettings();UUID mine=UUID.randomUUID(), tunnel=UUID.randomUUID();
        settings.advanceShaftLayer(mine,3);settings.advanceTunnel(mine,tunnel,4);
        var loaded=KingdomMineSettings.load(settings.save(new CompoundTag()));
        assertEquals(3,loaded.shaftLayer(mine));assertEquals(4,loaded.tunnelDistance(mine,tunnel));
        var route=new KingdomMineSettings.Tunnel(tunnel,BlockPos.ZERO,0,KingdomMineSettings.Heading.NORTH,9,9,64);
        assertEquals(81,KingdomMineGalleryPlan.slice(route,4).size());
    }
    @Test void oldConfiguredFloorsSurviveMigration() {
        CompoundTag root=new CompoundTag(), mine=new CompoundTag();
        UUID id=UUID.randomUUID();mine.putUUID("Id",id);mine.putInt("Levels",3);
        var entries=new net.minecraft.nbt.ListTag();entries.add(mine);root.put("Mines",entries);
        assertEquals(3,KingdomMineSettings.load(root).levels(id));
    }
    @Test void configuredTunnelHasFullSectionAndBranchOrigin() {
        var tunnel=new KingdomMineSettings.Tunnel(UUID.randomUUID(),new BlockPos(10,60,10),
            0,KingdomMineSettings.Heading.EAST,3,3,8);
        var cells=KingdomMineGalleryPlan.tunnel(tunnel);
        assertEquals(72,cells.size());
        assertTrue(cells.stream().allMatch(c->c.target().getY()>=60&&c.target().getY()<=62));
        assertEquals(72,cells.stream().map(KingdomMineGalleryPlan.Cell::target).distinct().count());
        assertEquals(4,KingdomMineSupportPlan.SPACING);
        assertEquals(2,KingdomMineSupportPlan.frames(tunnel.origin(),Direction.EAST,8).size());
    }
    @Test void leasesSeparateWorkersAndDimensionsAndExpire() {
        var leases=new KingdomMineReservations();UUID mine=UUID.randomUUID(), a=UUID.randomUUID(),b=UUID.randomUUID();
        BlockPos at=new BlockPos(1,2,3);
        assertTrue(leases.acquire("a",mine,at,a,10));
        assertFalse(leases.acquire("a",mine,at,b,11));
        assertTrue(leases.acquire("b",mine,at,b,11));
        assertTrue(leases.acquire("a",mine,at.east(),b,11));
        assertTrue(leases.acquire("a",mine,at,b,1000));
    }
}
