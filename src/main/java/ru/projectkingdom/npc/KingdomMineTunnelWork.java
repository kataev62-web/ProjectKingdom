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
                var approaches=frontierStances(route,distance).stream()
                    .filter(at->KingdomMineSupportBuilder.clearStance(level,npc,at)).toList();
                var shaft=settings.shaft(mine);
                int first=firstFrameDistance(route,shaft);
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
                if(frameCheckpoint(distance-1,first)){
                    var frame=KingdomMineSupportPlan.tunnelFrame(route,distance-1);
                    var support=buildFrame(level,npc,worker,mine,route,frame);
                    if(support!=KingdomMineSupportBuilder.Result.COMPLETE){
                        status(level,worker,supportMessage(support,route,distance-1));return support==KingdomMineSupportBuilder.Result.PLACED;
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
                    if(safety==KingdomMineSupportSafety.Result.NEEDS_HORIZONTAL_BEAM&&distance>1){
                        // TFC's loaded support radius can end before the next
                        // planned frame. Secure the already cleared frontier
                        // with real stock before exposing unsupported rock.
                        var frontier=KingdomMineSupportPlan.tunnelFrame(route,distance-1);
                        var built=buildFrame(level,npc,worker,mine,route,frontier);
                        if(built!=KingdomMineSupportBuilder.Result.COMPLETE){
                            status(level,worker,supportMessage(built,route,distance-1));
                            return built==KingdomMineSupportBuilder.Result.PLACED;
                        }
                        safety=KingdomMineSupportSafety.inspect(level,target);
                    }
                    if(safety!=KingdomMineSupportSafety.Result.SAFE
                        &&!(distance==1&&safety==KingdomMineSupportSafety.Result.NEEDS_HORIZONTAL_BEAM))
                        return status(level,worker,"Тоннель: крепление не защищает породу "+target.toShortString());
                    var needed=KingdomMineTools.required(state);
                    if(!KingdomMineTools.equip(level,npc,worker,needed))return status(level,worker,KingdomMineTools.lastReason());
                    if(!KingdomMineWork.safeToBreak(level,target,worker))return status(level,worker,"Опасный или защищённый блок тоннеля");
                    if(!approaches.contains(npc.blockPosition())
                        ||KingdomActionEngine.visibleMiningFace(level,npc,npc.getEyePosition(),target)==null){
                        boolean walking=KingdomMineSupportBuilder.moveToStance(npc,stance);
                        return status(level,worker,(walking?"Идёт к тоннелю: ":"Нет пути к тоннелю: ")+stance.toShortString());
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
                if(frameCheckpoint(distance,first)){
                    var support=buildFrame(level,npc,worker,mine,route,KingdomMineSupportPlan.tunnelFrame(route,distance));
                    if(support!=KingdomMineSupportBuilder.Result.COMPLETE){
                        status(level,worker,supportMessage(support,route,distance));return support==KingdomMineSupportBuilder.Result.PLACED;
                    }
                }
                var lighting=KingdomMineMaintenance.lightGallery(level,npc,worker,route,distance);
                if(lighting!=KingdomMineMaintenance.Result.READY){
                    status(level,worker,switch(lighting){
                        case PLACED -> "Устанавливает факел на стене тоннеля";
                        case NO_SUPPLIES -> "Нужны факелы на складе сырья";
                        case WALKING_TO_SITE -> "Идёт освещать тоннель";
                        case WALKING_TO_SUPPLIES -> "Идёт за факелами на склад";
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

    /** A partially opened slice may already have a safe standing cell.
     * Include it and the preceding four-block bay: a frame in the previous
     * slice must not leave the worker with only obstructed positions.
     * The runtime still requires solid ground, clearance, reach and a real path.
     */
    static java.util.List<BlockPos> frontierStances(KingdomMineSettings.Tunnel route,int distance){
        var cells=new java.util.LinkedHashSet<>(approachCells(route,distance));
        if(cells.isEmpty())return java.util.List.of();
        var direction=route.heading().direction();
        var across=direction.getClockWise();
        for(int along:new int[]{distance,distance-4,distance-5}){
            // Behind the entrance only use its already planned landing cells.
            if(along<0)continue;
            BlockPos center=route.origin().relative(direction,along);
            for(int offset=0;offset<route.width();offset++)
                cells.add(center.relative(across,offset-route.width()/2));
        }
        return java.util.List.copyOf(cells);
    }

    private static BlockPos workingStance(ServerLevel level,Villager npc,BlockPos target,
            java.util.List<BlockPos> candidates){
        BlockPos current=npc.blockPosition();
        if(candidates.contains(current)&&!current.equals(target)&&!current.above().equals(target)&&!current.below().equals(target)
            &&KingdomActionEngine.visibleMiningFace(level,npc,npc.getEyePosition(),target)!=null)
            return current;
        return candidates.stream().filter(at->!at.equals(target)&&!at.above().equals(target)&&!at.below().equals(target))
            .filter(at->KingdomMineSupportBuilder.canAttemptStance(npc,at))
            .sorted(java.util.Comparator.comparingDouble(at->npc.distanceToSqr(at.getX()+.5,at.getY(),at.getZ()+.5)))
            .filter(at->KingdomActionEngine.visibleMiningFace(level,npc,
                new net.minecraft.world.phys.Vec3(at.getX()+.5,at.getY()+npc.getEyeHeight(),at.getZ()+.5),target)!=null)
            .filter(at->at.equals(current)||KingdomActionEngine.reaches(npc.getNavigation().createPath(at,0),at))
            .findFirst().orElse(null);
    }

    public static int firstFrameDistance(KingdomMineSettings.Tunnel route,KingdomMineSettings.Shaft shaft){
        // Only a primary gallery has a landing in the shaft. A branch starts
        // its frame in the new passage, never across its parent's walkway.
        return shaft!=null&&route.origin().equals(KingdomMineTunnelService.origin(shaft,route.floor(),route.heading()))?0:1;
    }
    static boolean frameCheckpoint(int distance,int first){
        return distance>=first&&(distance-first)%KingdomMineSupportPlan.FRAME_PITCH==0;
    }
    private static KingdomMineSupportBuilder.Result buildFrame(ServerLevel level,Villager npc,
            KingdomNpcData.Worker worker,UUID mine,KingdomMineSettings.Tunnel route,KingdomMineSupportPlan.Frame frame){
        if(frame==null)return KingdomMineSupportBuilder.Result.INACCESSIBLE;
        // Recognize an existing native TFC frame, even when a player placed it
        // one/two cells away from the planned checkpoint. Require actual
        // posts, crossbeam and TFC coverage of the planned cell.
        var area=KingdomMineSettings.get(level.getServer()).shaft(mine);
        int first=firstFrameDistance(route,area);
        // No arbitrary posts inside the shaft. The sole exception is the
        // fixed entrance frame, directly on the selected floor's wall edge.
        if(!allowedFrame(area,route,frame,first))return KingdomMineSupportBuilder.Result.INACCESSIBLE;
        // Exact frame first. Recognize an old/manual adjacent frame only if
        // it really protects the planned section; never place a duplicate.
        for(int offset:new int[]{0,-1,1,-2,2}){
            var existing=KingdomMineSupportPlan.tunnelFrame(route,frame.depth()+offset);
            if(existing==null||!allowedFrame(area,route,existing,first)||!frameLoaded(level,existing))continue;
            if(KingdomMineSupportBuilder.frameComplete(level,existing)
                &&KingdomMineSupportSafety.hasHorizontalSupport(level,frame.protectedCell()))
                return KingdomMineSupportBuilder.Result.COMPLETE;
        }
        return KingdomMineSupportBuilder.tickFixed(level,npc,worker,frame);
    }
    private static boolean allowedFrame(KingdomMineSettings.Shaft shaft,KingdomMineSettings.Tunnel route,
            KingdomMineSupportPlan.Frame frame,int first){
        if(frame.depth()==0)return first==0;
        return shaft==null||!shaft.contains(frame.leftPost())&&!shaft.contains(frame.rightPost())
            &&!shaft.contains(frame.crossbeam());
    }
    private static boolean frameLoaded(ServerLevel level,KingdomMineSupportPlan.Frame frame){
        if(!level.hasChunkAt(frame.crossbeam())||!level.hasChunkAt(frame.protectedCell()))return false;
        for(BlockPos post:new BlockPos[]{frame.leftPost(),frame.rightPost()})
            for(int y=0;y<3;y++)if(!level.hasChunkAt(post.above(y)))return false;
        return true;
    }

    private static String supportMessage(KingdomMineSupportBuilder.Result result,
            KingdomMineSettings.Tunnel route,int distance){
        String detail=switch(result){
            case NO_ASSIGNED -> "Склад сырья предприятия не назначен";
            case NO_ACCESS -> "Нет прав доступа к складу сырья предприятия";
            case NO_PATH -> "Нет пути к складу сырья предприятия";
            case UNSUPPORTED -> "Склад сырья недоступен или несовместим";
            case NO_STOCK -> "Нужны крепления TFC на доступном складе сырья (2 для балки, 3 для стойки), проверь место в сумке";
            case WALKING -> "Идёт за креплениями или к месту установки";
            case SUPPLIED -> "Взял крепления со склада";
            case PLACED -> "Устанавливает крепления";
            case INACCESSIBLE -> "Недоступно место крепления";
            case NEED_CLEAR_POCKETS -> "Место крепления занято блоками";
            case FAILED_NATIVE_PLACEMENT -> "TFC не принял установку или крепление повреждено";
            case COMPLETE -> "Крепление готово";
        };
        return detail+"; этаж "+route.floor()+", блок "+distance;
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
