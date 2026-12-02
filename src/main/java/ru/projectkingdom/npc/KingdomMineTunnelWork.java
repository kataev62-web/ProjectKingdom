package ru.projectkingdom.npc;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;

/** Configured full-section galleries and branches, using the existing native physical action pipeline. */
public final class KingdomMineTunnelWork {
    private KingdomMineTunnelWork() {}
    private static final java.util.Map<net.minecraft.server.MinecraftServer,KingdomMineReservations> LEASES=new java.util.WeakHashMap<>();
    static KingdomMineReservations reservations(ServerLevel level){return LEASES.computeIfAbsent(level.getServer(),s->new KingdomMineReservations());}
    public static boolean tick(ServerLevel level,Villager npc,KingdomNpcData.Worker worker,UUID mine,
                               java.util.List<KingdomMineSettings.Tunnel> routes){
        var settings=KingdomMineSettings.get(level.getServer());
        routes: for(var route:routes){
            // Every four completed metres, native posts and beam must exist
            // before extending the next slice. Emergency support still protects earlier rock.
            int distance=settings.tunnelDistance(mine,route.id())+1;
            if(distance<=route.length()){
                var excavation=KingdomMineGalleryPlan.slice(route,distance);
                BlockPos approach=route.origin().relative(route.heading().direction(),distance-1);
                if(!standing(level,approach)){status(level,worker,"Нет безопасного подхода к тоннелю");continue;}
                for(var cell:excavation){
                    if(!level.hasChunkAt(cell.target())||!level.hasChunkAt(cell.target().below())
                        ||!level.getFluidState(cell.target()).isEmpty()){
                        status(level,worker,"Тоннель: незагруженный участок или жидкость");continue routes;
                    }
                }
                if(frameCheckpoint(distance-1)){
                    var frame=KingdomMineSupportPlan.tunnelFrame(route,distance-1);
                    var support=buildFrame(level,npc,worker,mine,frame);
                    if(support!=KingdomMineSupportBuilder.Result.COMPLETE){
                        status(level,worker,"Крепление тоннеля: "+support);return support==KingdomMineSupportBuilder.Result.PLACED;
                    }
                }
                boolean reserved=false;
                for(var cell:excavation){
                    if(!cell.approach().equals(approach))continue;
                    BlockPos target=cell.target();
                    if(!level.hasChunkAt(target)||!level.hasChunkAt(target.below()))return false;
                    var state=level.getBlockState(target);
                    if(KingdomMineMaintenance.passable(state)||KingdomMineSupportSafety.isTfcHorizontalSupport(state))continue;
                    if(!reservations(level).acquire(worker.dimension,mine,target,worker.entityId,level.getGameTime())){reserved=true;continue;}
                    var safety=KingdomMineSupportSafety.inspect(level,target);
                    // The exposed entrance is cut from the open shaft. No
                    // emergency frame is ever installed in the shaft itself.
                    // Native Forge/TFC collapse events still execute on break.
                    if(safety!=KingdomMineSupportSafety.Result.SAFE
                        &&!(distance==1&&safety==KingdomMineSupportSafety.Result.NEEDS_HORIZONTAL_BEAM))
                        return status(level,worker,"Тоннель: крепление не защищает породу "+target.toShortString());
                    var needed=KingdomMineTools.required(state);
                    if(!KingdomMineTools.equip(level,npc,worker,needed))return status(level,worker,KingdomMineTools.lastReason());
                    if(!KingdomMineWork.safeToBreak(level,target,worker))return status(level,worker,"Опасный или защищённый блок тоннеля");
                    if(npc.distanceToSqr(approach.getX()+.5,approach.getY(),approach.getZ()+.5)>KingdomActionEngine.REACH_SQR){
                        KingdomActionEngine.navigate(level,npc,approach,.75);return false;
                    }
                    var outcome=KingdomActionEngine.breakBlock(level,npc,worker,target,KingdomActionEngine.toolOf(npc,worker,needed));
                    status(level,worker,outcome.message());
                    if(outcome.done()){
                        reservations(level).release(worker.entityId);
                        KingdomMineSettings.get(level.getServer()).markStarted(mine);
                        KingdomResidentDevelopment.get(level.getServer()).award(worker.entityId,"mining",1);
                    }return outcome.done();
                }
                if(reserved)continue; // Another miner opens this slice; try an independent route.
                if(frameCheckpoint(distance)){
                    var support=buildFrame(level,npc,worker,mine,KingdomMineSupportPlan.tunnelFrame(route,distance));
                    if(support!=KingdomMineSupportBuilder.Result.COMPLETE){
                        status(level,worker,"Крепление тоннеля: "+support);return support==KingdomMineSupportBuilder.Result.PLACED;
                    }
                }
                var lighting=KingdomMineMaintenance.lightGallery(level,npc,worker,route,distance);
                if(lighting!=KingdomMineMaintenance.Result.READY){
                    status(level,worker,switch(lighting){
                        case PLACED -> "Устанавливает факел на стене тоннеля";
                        case NO_SUPPLIES -> "Нужны факелы на складе сырья";
                        case WALKING_TO_SITE,WALKING_TO_SUPPLIES -> "Идёт освещать тоннель";
                        default -> "Нет доступной стены для факела";
                    });
                    return lighting==KingdomMineMaintenance.Result.PLACED;
                }
                settings.advanceTunnel(mine,route.id(),distance);
                return false;
            }
        }return status(level,worker,"Тоннели пройдены или заняты другими шахтёрами");
    }
    static boolean frameCheckpoint(int distance){
        return distance==1||distance>0&&distance%KingdomMineSupportPlan.SPACING==0;
    }
    private static KingdomMineSupportBuilder.Result buildFrame(ServerLevel level,Villager npc,
            KingdomNpcData.Worker worker,UUID mine,KingdomMineSupportPlan.Frame frame){
        if(frame==null)return KingdomMineSupportBuilder.Result.INACCESSIBLE;
        var resolved=KingdomMineSupportBuilder.resolveFrame(level,frame,worker);
        var shaft=KingdomMineSettings.get(level.getServer()).shaft(mine);
        // Planned tunnel frames may not rotate or migrate into the shaft or
        // into the parent walkway when a branch is opened.
        if(!resolved.leftPost().equals(frame.leftPost())||!resolved.rightPost().equals(frame.rightPost())
            ||shaft!=null&&(shaft.contains(frame.leftPost())||shaft.contains(frame.rightPost())
                ||shaft.contains(frame.crossbeam())))
            return KingdomMineSupportBuilder.Result.INACCESSIBLE;
        return KingdomMineSupportBuilder.tick(level,npc,worker,frame);
    }
    private static boolean standing(ServerLevel level,BlockPos at){
        return level.hasChunkAt(at)&&level.hasChunkAt(at.above())&&level.hasChunkAt(at.below())
            &&level.getBlockState(at).getCollisionShape(level,at).isEmpty()
            &&level.getBlockState(at.above()).getCollisionShape(level,at.above()).isEmpty()
            &&level.getFluidState(at).isEmpty()&&level.getFluidState(at.above()).isEmpty()
            &&level.getBlockState(at.below()).isFaceSturdy(level,at.below(),Direction.UP);
    }
    private static boolean status(ServerLevel level,KingdomNpcData.Worker worker,String message){
        if(!message.equals(worker.mineStatus)){worker.mineStatus=message;KingdomNpcData.get(level.getServer()).setDirty();}return false;
    }
}
