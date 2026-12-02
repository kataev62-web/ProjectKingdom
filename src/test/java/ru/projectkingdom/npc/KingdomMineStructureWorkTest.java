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
        assertEquals(8,stances.size());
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
}
