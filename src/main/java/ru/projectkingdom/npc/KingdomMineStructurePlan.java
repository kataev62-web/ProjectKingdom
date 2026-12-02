package ru.projectkingdom.npc;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;

/** Exact construction coordinates for shaft floors.
 * A full wooden floor leaves a 2x2 opening at the wall ladder.
 */
public final class KingdomMineStructurePlan {
    private KingdomMineStructurePlan(){}
    public static final int FLOOR_BAND=2;
    public static boolean isLevel(int depth){
        return depth>0&&depth<=KingdomMineSettings.MAX_LEVELS*KingdomMineSettings.LEVEL_INTERVAL
            &&depth%KingdomMineSettings.LEVEL_INTERVAL==0;
    }
    /** A finished floor, except for a 2x2 descent opening in the ladder corner. */
    public static boolean shaftDeckCell(KingdomMineSettings.Shaft area,int depth,BlockPos at) {
        if(area==null||at==null||!isLevel(depth)||!area.contains(at)
                ||at.getY()!=area.surfaceY()-depth
                )return false;
        return !(at.getX()<area.minX()+2 && at.getZ()>area.maxZ()-2);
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
        // Place outer cells first; the next ring can attach to already laid
        // boards even where the floor is suspended over a lower horizon.
        result.sort(java.util.Comparator.comparingInt(at->Math.min(
            Math.min(at.getX()-area.minX(),area.maxX()-at.getX()),
            Math.min(at.getZ()-area.minZ(),area.maxZ()-at.getZ()))));
        return List.copyOf(result);
    }

    /** At the final horizon build immediately; otherwise leave two layers of working headroom first. */
    public static int deckDueAt(int layer,int maxDepth){
        if(layer==maxDepth&&isLevel(layer))return layer;
        return isLevel(layer-2)&&layer<=maxDepth?layer-2:-1;
    }

    public static int deckReadyAfter(int depth,int maxDepth){
        return depth==maxDepth?depth:depth+2;
    }

    /** Surface rim OUTSIDE the excavation; leave the western ladder entrance open. */
    public static List<BlockPos> surfaceRim(KingdomMineSettings.Shaft area){
        if(area==null)return List.of();
        var result=new ArrayList<BlockPos>();
        for(int x=area.minX()-1;x<=area.maxX()+1;x++)
            for(int z=area.minZ()-1;z<=area.maxZ()+1;z++){
                if(x>=area.minX()&&x<=area.maxX()&&z>=area.minZ()&&z<=area.maxZ())continue;
                if(x==area.minX()-1 && (z==area.maxZ()||z==area.maxZ()-1))continue;
                result.add(new BlockPos(x,area.surfaceY(),z));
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