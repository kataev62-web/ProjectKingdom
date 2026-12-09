package ru.projectkingdom.npc;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The wall of the ladder of the descent.
 *
 * <p>The ladder of the descent leans on the rock outside of the footprint:
 * the inner walls of the shaft become galleries and are dug away. The vanilla
 * ladder survives on the side opposite to its FACING, so the resident climbs
 * it from the side that looks into the shaft.
 */
class KingdomMineStructureWorkTest {
    @BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        ru.projectkingdom.testutil.McTags.load();
    }
    private static KingdomMineSettings.Shaft shaft() {
        return new KingdomMineSettings.Shaft(0,6,0,6,80,"minecraft:overworld");
    }

    @Test void onlyTheOuterWallsMayHoldTheLadderOfTheDescent() {
        var area = shaft();
        var descent = KingdomMineCentralShaftPlan.descent(area,1);
        var walls = KingdomMineStructureWork.permanentWalls(area,descent);
        assertEquals(2,walls.size(),"the corner of the shaft has two outer walls");
        assertTrue(walls.contains(Direction.SOUTH));
        assertTrue(walls.contains(Direction.WEST));
        assertFalse(walls.contains(Direction.NORTH),"the north wall is a gallery of the shaft");
        assertFalse(walls.contains(Direction.EAST),"the east wall is a gallery of the shaft");
    }

    @Test void theResidentClimbsTheLadderFromInsideOfTheShaft() {
        var area = shaft();
        for (int layer = 1; layer <= 3; layer++) {
            BlockPos descent = KingdomMineCentralShaftPlan.descent(area,layer);
            for (Direction wall : KingdomMineStructureWork.permanentWalls(area,descent)) {
                Direction facing = KingdomMineStructureWork.ladderFacing(wall);
                assertTrue(area.contains(descent.relative(facing)),
                    "the ladder of "+descent.toShortString()+" is climbed from inside the shaft");
                assertFalse(area.contains(descent.relative(wall)),
                    "the wall of the ladder stands outside of the footprint");
            }
        }
    }

    @Test void theChosenWallAndTheFinishedLadderAgree() {
        var area = shaft();
        var descent = KingdomMineCentralShaftPlan.descent(area,2);
        var wall = KingdomMineStructureWork.permanentWalls(area,descent).get(0);
        var ladder = Blocks.LADDER.defaultBlockState()
            .setValue(LadderBlock.FACING,KingdomMineStructureWork.ladderFacing(wall));
        assertTrue(KingdomMineLayerWork.cleared(area,2,descent,ladder),
            "the ladder of the chosen wall is the finished structure of the descent");
    }

    @Test void aRefusedWallDoesNotStopTheExcavation() {
        assertFalse(KingdomMineLayerWork.pauses(KingdomMineStructureWork.Result.UNSAFE),
            "a missing wall must not stop the work");
        assertFalse(KingdomMineLayerWork.pauses(KingdomMineStructureWork.Result.BUILT));
        assertFalse(KingdomMineLayerWork.pauses(KingdomMineStructureWork.Result.READY));
        assertTrue(KingdomMineLayerWork.pauses(KingdomMineStructureWork.Result.NEED_MATERIAL));
        assertTrue(KingdomMineLayerWork.pauses(KingdomMineStructureWork.Result.WALKING));
    }

    @Test void landingUsesFloorOrSolidSideWithoutStandingInsideTheBlock() {
        BlockPos at=new BlockPos(2,75,3);
        assertEquals(Direction.DOWN,KingdomMineStructureWork.deckSupportDirection(d->true));
        assertEquals(Direction.WEST,KingdomMineStructureWork.deckSupportDirection(d->d==Direction.WEST));
        assertNull(KingdomMineStructureWork.deckSupportDirection(d->false));
        var stances=KingdomMineStructureWork.deckStances(at);
        assertEquals(16,stances.size());
        assertFalse(stances.contains(at));
        assertFalse(stances.contains(at.above()));
        assertTrue(stances.contains(at.east()));
        assertTrue(stances.contains(at.west().above()));
    }

    @Test void shaftExcavationDistinguishesOpenVerticalCutFromNaturalRoof() {
        var area=shaft();
        var target=new BlockPos(3,75,3);
        assertTrue(KingdomMineLayerWork.openShaftColumn(area,target,p->Blocks.AIR.defaultBlockState()));
        assertFalse(KingdomMineLayerWork.openShaftColumn(area,target,p->
            p.equals(target.above(2))?Blocks.STONE.defaultBlockState():Blocks.AIR.defaultBlockState()));
        assertFalse(KingdomMineLayerWork.openShaftColumn(area,new BlockPos(9,75,3),
            p->Blocks.AIR.defaultBlockState()));
    }

    @Test void fullHorizonHasSolidWoodenFloorAndSingleLadderCell() {
        for(int width=7;width<=12;width++) {
            var area=new KingdomMineSettings.Shaft(0,width-1,0,8,80,"minecraft:overworld");
            var deck=KingdomMineStructurePlan.shaftDeck(area,5);
            assertEquals(width*9-1,deck.size());
            assertEquals(deck.size(),new java.util.HashSet<>(deck).size());
            assertFalse(deck.contains(KingdomMineCentralShaftPlan.descent(area,5)));
            assertTrue(deck.contains(new BlockPos(width/2,75,4)));
            assertTrue(deck.contains(KingdomMineCentralShaftPlan.descent(area,5).east()));
            assertTrue(deck.contains(KingdomMineCentralShaftPlan.descent(area,5).north()));
            assertTrue(deck.contains(KingdomMineCentralShaftPlan.descent(area,5).east().north()));
            for(var heading:KingdomMineSettings.Heading.values()){
                var start=KingdomMineTunnelService.origin(area,0,heading);
                assertTrue(area.contains(start));
                assertTrue(deck.contains(start.below()),"tunnel must start standing on deck");
                assertFalse(area.contains(start.relative(heading.direction())));
            }
        }
        assertTrue(KingdomMineStructurePlan.shaftDeck(shaft(),4).isEmpty());
        assertEquals(5,KingdomMineStructurePlan.deckDueAt(5,5));
        assertEquals(-1,KingdomMineStructurePlan.deckDueAt(5,10));
        assertEquals(5,KingdomMineStructurePlan.deckDueAt(7,10));
        assertEquals(7,KingdomMineStructurePlan.deckReadyAfter(5,10));
        assertEquals(10,KingdomMineStructurePlan.deckDueAt(10,10));
    }

    @Test void minerProgressOnlyUsesActualTicksAndNeverWaitsForDietModulo() {
        var miner=new KingdomNpcData.Worker(1,java.util.UUID.randomUUID(),"Miner","minecraft:overworld",0);
        miner.job="miner";
        miner.dietGrain=miner.dietFruit=miner.dietVegetables=miner.dietProtein=miner.dietDairy=38;
        for(int tick=1;tick<=240;tick++)assertTrue(KingdomNpcNutrition.permittedWorkTick(miner,tick));
        assertEquals(1,KingdomActionEngine.miningTicks(true,20,20));
        assertEquals(0,KingdomActionEngine.miningTicks(false,20,20));
        assertEquals(1,KingdomActionEngine.miningTicks(false,21,20));
        assertEquals(1,KingdomActionEngine.miningTicks(false,100,20));
    }

    @Test void woodenRimNeverOccupiesShaftOrClosesLadderEntrance(){
        var area=shaft();
        var rim=KingdomMineStructurePlan.surfaceRim(area);
        assertEquals(30,rim.size());
        assertEquals(rim.size(),new java.util.HashSet<>(rim).size());
        assertFalse(rim.contains(KingdomMineCentralShaftPlan.entrance(area)));
        assertFalse(rim.contains(KingdomMineCentralShaftPlan.entrance(area).north()));
        assertTrue(rim.stream().noneMatch(area::contains));
        assertTrue(KingdomMineStructureWork.isFence(Blocks.OAK_FENCE.defaultBlockState()));
    }

    @Test void branchLeavesParentWalkwayAndDoesNotIntersectItsRegularFrames(){
        var parent=new KingdomMineSettings.Tunnel(java.util.UUID.randomUUID(),
            new BlockPos(10,76,10),0,KingdomMineSettings.Heading.NORTH,3,3,16);
        BlockPos floor=parent.origin().north(8).below();
        assertEquals(parent.origin().north(8).east(),KingdomMineTunnelService.branchOrigin(
            parent,floor,KingdomMineSettings.Heading.EAST,10));
        assertNull(KingdomMineTunnelService.branchOrigin(parent,floor,KingdomMineSettings.Heading.NORTH,8));
        assertNull(KingdomMineTunnelService.branchOrigin(parent,parent.origin().north(4).below(),
            KingdomMineSettings.Heading.EAST,8));
        assertNull(KingdomMineTunnelService.branchOrigin(parent,floor,KingdomMineSettings.Heading.EAST,8));
        for(int i=0;i<=16;i++){
            assertEquals(i%5==0,KingdomMineTunnelWork.frameCheckpoint(i,0));
            assertEquals(i>=1&&(i-1)%5==0,KingdomMineTunnelWork.frameCheckpoint(i,1));
        }
        var entry=KingdomMineSupportPlan.tunnelFrame(parent,0);
        assertEquals(parent.origin(),entry.walkway());
        assertEquals(parent.origin().south(),entry.access());
        assertFalse(KingdomMineSupportBuilder.placementStances(entry).contains(entry.leftPost()));
        assertFalse(KingdomMineSupportBuilder.placementStances(entry).contains(entry.rightPost()));
        assertEquals(2,entry.beamHeight());
    }

    @Test void tunnelApproachCanUseOtherCellsBehindTheFrontier(){
        for(var heading:KingdomMineSettings.Heading.values()){
            var route=new KingdomMineSettings.Tunnel(java.util.UUID.randomUUID(),
                new BlockPos(10,76,10),0,heading,3,3,16);
            var cells=KingdomMineTunnelWork.approachCells(route,1);
            var direction=heading.direction();
            assertEquals(9,cells.size());
            assertEquals(route.origin(),cells.get(0));
            assertTrue(cells.contains(route.origin().relative(direction.getClockWise())));
            assertTrue(cells.contains(route.origin().relative(direction.getOpposite())));
            assertTrue(cells.stream().allMatch(at->
                (at.getX()-route.origin().getX())*direction.getStepX()
                +(at.getZ()-route.origin().getZ())*direction.getStepZ()<=0));
            assertTrue(KingdomMineTunnelWork.approachCells(route,0).isEmpty());
            assertTrue(KingdomMineTunnelWork.approachCells(route,17).isEmpty());
        }
    }

    @Test void supportSupplyOnlyRequestsMissingPiecesForNextNativePlacement(){
        assertEquals(2,KingdomMineSupportBuilder.missingForPlacement(2,0));
        assertEquals(1,KingdomMineSupportBuilder.missingForPlacement(3,2));
        assertEquals(3,KingdomMineSupportBuilder.missingForPlacement(3,0));
        assertEquals(0,KingdomMineSupportBuilder.missingForPlacement(2,3));
    }

    @Test void resumedTunnelIncludesOpenedFrontierAndPreviousSupportBay(){
        var route=new KingdomMineSettings.Tunnel(java.util.UUID.randomUUID(),
            new BlockPos(10,76,10),0,KingdomMineSettings.Heading.NORTH,3,3,16);
        var cells=KingdomMineTunnelWork.frontierStances(route,6);
        assertTrue(cells.contains(route.origin().north(6)));
        assertTrue(cells.contains(route.origin().north(2)));
        assertTrue(cells.contains(route.origin().north(1)));
        assertTrue(cells.stream().allMatch(at->at.getY()==76&&at.getZ()>=4));
        assertTrue(KingdomMineTunnelWork.frontierStances(route,17).isEmpty());
    }
}
