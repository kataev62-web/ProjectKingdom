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
        String blocked=null;
        routes: for(var route:routes){
            // Every four completed metres, native posts and beam must exist
            // before extending the next slice. Emergency support still protects earlier rock.
            int distance=settings.tunnelDistance(mine,route.id())+1;
            if(distance<=route.length()){
                var excavation=KingdomMineGalleryPlan.slice(route,distance);
                BlockPos approach=route.origin().relative(route.heading().direction(),distance-1);
                var approaches=approachCells(route,distance).stream()
                    .filter(at->standing(level,at)).toList();
                if(approaches.isEmpty()){
                    blocked="Нет свободной площадки у тоннеля: этаж "+route.floor()+", "+approach.toShortString();
                    continue;
                }
                for(var cell:excavation){
                    if(!level.hasChunkAt(cell.target())||!level.hasChunkAt(cell.target().below())
                        ||!level.getFluidState(cell.target()).isEmpty()){
                        blocked="Тоннель: незагруженный участок или жидкость "+cell.target().toShortString();continue routes;
                    }
                }
                if(frameCheckpoint(distance-1)){
                    var frame=KingdomMineSupportPlan.tunnelFrame(route,distance-1);
                    var support=buildFrame(level,npc,worker,mine,frame);
                    if(support!=KingdomMineSupportBuilder.Result.COMPLETE){
                        status(level,worker,"Крепление тоннеля: "+support);return support==KingdomMineSupportBuilder.Result.PLACED;
                    }
                }
                boolean reserved=false,unreachable=false;
                for(var cell:excavation){
                    if(!cell.approach().equals(approach))continue;
                    BlockPos target=cell.target();
                    if(!level.hasChunkAt(target)||!level.hasChunkAt(target.below()))return false;
                    var state=level.getBlockState(target);
                    if(KingdomMineMaintenance.passable(state)||KingdomMineSupportSafety.isTfcHorizontalSupport(state))continue;
                    BlockPos stance=workingStance(level,npc,target,approaches);
                    if(stance==null){
                        unreachable=true;
                        blocked="Нет пути или видимой грани у блока тоннеля "+target.toShortString();
                        continue;
                    }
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
                    if(!approaches.contains(npc.blockPosition())
                        ||KingdomActionEngine.visibleMiningFace(level,npc,npc.getEyePosition(),target)==null){
                        var move=KingdomActionEngine.navigate(level,npc,stance,.75);
                        if(move.done())npc.getMoveControl().setWantedPosition(
                            stance.getX()+.5,stance.getY(),stance.getZ()+.5,.55);
                        return status(level,worker,"Подход к тоннелю: "+move.message()+" ("+stance.toShortString()+")");
                    }
                    var outcome=KingdomActionEngine.breakBlock(level,npc,worker,target,KingdomActionEngine.toolOf(npc,worker,needed));
                    status(level,worker,outcome.message());
                    if(outcome.done()){
                        reservations(level).release(worker.entityId);
                        KingdomMineSettings.get(level.getServer()).markStarted(mine);
                        KingdomResidentDevelopment.get(level.getServer()).award(worker.entityId,"mining",1);
                    }return outcome.done();
                }
                if(unreachable)continue; // Never advance while an actual block remains.
                if(reserved){blocked="Участок тоннеля занят другим шахтёром";continue;}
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
        }return status(level,worker,blocked!=null?blocked:"Тоннели пройдены");
    }
    /** Search only behind the excavation frontier, including other cells of
     * the previous slice. A support, ladder opening or uneven floor at its
     * centre must not prevent use of an adjacent safe stance. */
    static java.util.List<BlockPos> approachCells(KingdomMineSettings.Tunnel route,int distance){
        if(route==null||!route.valid()||distance<1||distance>route.length())return java.util.List.of();
        var direction=route.heading().direction();
        var across=direction.getClockWise();
        BlockPos front=route.origin().relative(direction,distance-1);
        var cells=new java.util.LinkedHashSet<BlockPos>();
        for(int back=0;back<=2;back++){
            BlockPos center=front.relative(direction.getOpposite(),back);
            cells.add(center);
            for(int offset=1;offset<=route.width()/2;offset++){
                cells.add(center.relative(across.getOpposite(),offset));
                if(offset<=(route.width()-1)/2)cells.add(center.relative(across,offset));
            }
        }
        return java.util.List.copyOf(cells);
    }

    private static BlockPos workingStance(ServerLevel level,Villager npc,BlockPos target,
            java.util.List<BlockPos> candidates){
        BlockPos current=npc.blockPosition();
        if(candidates.contains(current)&&!current.below().equals(target)
            &&KingdomActionEngine.visibleMiningFace(level,npc,npc.getEyePosition(),target)!=null)
            return current;
        return candidates.stream().filter(at->!at.below().equals(target))
            .sorted(java.util.Comparator.comparingDouble(at->npc.distanceToSqr(at.getX()+.5,at.getY(),at.getZ()+.5)))
            .filter(at->KingdomActionEngine.visibleMiningFace(level,npc,
                new net.minecraft.world.phys.Vec3(at.getX()+.5,at.getY()+npc.getEyeHeight(),at.getZ()+.5),target)!=null)
            .filter(at->at.equals(current)||KingdomActionEngine.reaches(npc.getNavigation().createPath(at,0),at))
            .findFirst().orElse(null);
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
