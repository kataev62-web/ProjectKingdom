package ru.projectkingdom.enterprise;

import net.minecraft.core.BlockPos;
import ru.projectkingdom.npc.*;

/** Shared planner geometry: selecting a passage snaps to a legal gap between frames. */
public final class MinePlanGeometry {
    private MinePlanGeometry(){}
    public static BlockPos snap(KingdomMineSettings.Tunnel route,int completed,BlockPos click,KingdomMineSettings.Heading heading){
        var forward=route.heading().direction();var across=forward.getClockWise();
        if(forward.getAxis()==heading.direction().getAxis())return null;
        int dx=click.getX()-route.origin().getX(),dz=click.getZ()-route.origin().getZ();
        int along=dx*forward.getStepX()+dz*forward.getStepZ(),side=dx*across.getStepX()+dz*across.getStepZ();
        if(along<1||along>completed||Math.abs(side)>route.width()/2+1)return null;
        int pitch=KingdomMineSupportPlan.FRAME_PITCH;
        int station=3+Math.round((along-3)/(float)pitch)*pitch;
        if(station<3||station>=completed||station>=route.length())return null;
        return route.origin().relative(forward,station);
    }
}
