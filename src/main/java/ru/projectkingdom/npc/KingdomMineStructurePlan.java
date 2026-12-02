package ru.projectkingdom.npc;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;

/** Exact construction coordinates. Floor is two blocks IN from the walls;
 * a central opening remains to serve as the continuation of the shaft.
 */
public final class KingdomMineStructurePlan {
    private KingdomMineStructurePlan(){}
    public static final int FLOOR_BAND=2;
    public static boolean isLevel(int depth){
        return depth>0&&depth<=KingdomMineSettings.MAX_LEVELS*KingdomMineSettings.LEVEL_INTERVAL
            &&depth%KingdomMineSettings.LEVEL_INTERVAL==0;
    }
    /** Finished landing perimeter in an already excavated layer.
     * The central opening and the ladder column stay free on every floor.
     */
    public static boolean shaftDeckCell(KingdomMineSettings.Shaft area,int depth,BlockPos at) {
        if(area==null||at==null||!isLevel(depth)||!area.contains(at)
                ||at.getY()!=area.surfaceY()-depth
                ||at.equals(KingdomMineCentralShaftPlan.descent(area,depth)))return false;
        int edge=Math.min(Math.min(at.getX()-area.minX(),area.maxX()-at.getX()),
                          Math.min(at.getZ()-area.minZ(),area.maxZ()-at.getZ()));
        return edge<FLOOR_BAND;
    }

    public static List<BlockPos> shaftDeck(KingdomMineSettings.Shaft area,int depth) {
        if(area==null||!isLevel(depth))return List.of();
        List<BlockPos> result=new ArrayList<>();
        int y=area.surfaceY()-depth;
        for(int x=area.minX();x<=area.maxX();x++)
            for(int z=area.minZ();z<=area.maxZ();z++){
                BlockPos at=new BlockPos(x,y,z);
                if(shaftDeckCell(area,depth,at))result.add(at);
            }
        return List.copyOf(result);
    }

    public static boolean requiresLadder(int depth){
        return depth>0&&depth<=KingdomMineSettings.MAX_LEVELS*KingdomMineSettings.LEVEL_INTERVAL&&depth%2==0;
    }
    public static List<BlockPos> flooring(KingdomMineSettings.Shaft area,int depth){
        return flooring(area,depth,null,3,KingdomMineSettings.Heading.NORTH);
    }

    public static List<BlockPos> flooring(
            KingdomMineSettings.Shaft area,int depth,BlockPos core){
        return flooring(area,depth,core,3,KingdomMineSettings.Heading.NORTH);
    }
    public static List<BlockPos> flooring(
            KingdomMineSettings.Shaft area,int depth,BlockPos core,
            int levels,KingdomMineSettings.Heading heading){
        if(area==null||!isLevel(depth)||depth>levels*KingdomMineSettings.LEVEL_INTERVAL
            ||area.width()<7||area.length()<7)
            return List.of();
        int y=area.surfaceY()-depth-1;
        BlockPos reserved=null;
        if(core!=null&&depth<levels*KingdomMineSettings.LEVEL_INTERVAL)
            for(var cell:KingdomMineCentralShaftPlan.cells(core,area,levels,heading))
                if(cell.target().getY()==y
                    &&cell.approach().getY()==y+1){
                    reserved=cell.target();break;
                }
        List<BlockPos> result=new ArrayList<>();
        for(int x=area.minX();x<=area.maxX();x++)
            for(int z=area.minZ();z<=area.maxZ();z++){
                int edge=Math.min(Math.min(x-area.minX(),area.maxX()-x),
                                  Math.min(z-area.minZ(),area.maxZ()-z));
                if(edge<FLOOR_BAND){
                    BlockPos at=new BlockPos(x,y,z);
                    // The following descending stair step must stay open.
                    if(at.equals(reserved))continue;
                    result.add(at);
                }
            }
        return List.copyOf(result);
    }
}