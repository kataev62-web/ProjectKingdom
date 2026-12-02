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
                if(distance>KingdomMineSupportPlan.SPACING&&(distance-1)%KingdomMineSupportPlan.SPACING==0){
                    var frame=KingdomMineSupportPlan.frames(route.origin(),route.heading().direction(),distance-1).get((distance-1)/KingdomMineSupportPlan.SPACING-1);
                    var support=KingdomMineSupportBuilder.tick(level,npc,worker,frame);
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
                    if(KingdomMineSupportSafety.inspect(level,target)!=KingdomMineSupportSafety.Result.SAFE){
                        var frame=KingdomMineSupportPlan.emergency(approach,target);
                        if(frame==null)return status(level,worker,"Нужны безопасные крепления TFC до проходки");
                        var preparation=KingdomMineSupportExcavation.tick(level,npc,worker,frame);
                        if(preparation!=KingdomMineSupportExcavation.Result.CLEAR)return preparation==KingdomMineSupportExcavation.Result.EXCAVATED;
                        var built=KingdomMineSupportBuilder.tick(level,npc,worker,frame);
                        status(level,worker,"Подготовка крепления: "+built);return built==KingdomMineSupportBuilder.Result.PLACED;
                    }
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
                if(distance%KingdomMineSupportPlan.SPACING==0){
                    var frames=KingdomMineSupportPlan.frames(route.origin(),route.heading().direction(),distance);
                    var support=KingdomMineSupportBuilder.tick(level,npc,worker,frames.get(frames.size()-1));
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
    private static boolean standing(ServerLevel level,BlockPos at){
        return level.hasChunkAt(at)&&level.hasChunkAt(at.above())&&level.hasChunkAt(at.below())
            &&KingdomMineMaintenance.passable(level.getBlockState(at))&&level.getBlockState(at.above()).isAir()
            &&level.getFluidState(at).isEmpty()&&level.getFluidState(at.above()).isEmpty()
            &&level.getBlockState(at.below()).isFaceSturdy(level,at.below(),Direction.UP);
    }
    private static boolean status(ServerLevel level,KingdomNpcData.Worker worker,String message){
        if(!message.equals(worker.mineStatus)){worker.mineStatus=message;KingdomNpcData.get(level.getServer()).setDirty();}return false;
    }
}
