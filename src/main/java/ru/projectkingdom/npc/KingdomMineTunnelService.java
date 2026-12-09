package ru.projectkingdom.npc;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import ru.projectkingdom.enterprise.EnterpriseKind;

/**
 * A horizontal gallery of a mine.
 *
 * <p>The gallery starts at the wall of the registered central shaft on the
 * selected floor and runs in the chosen direction. The cross section is at
 * least 3x3, the floor must be unlocked and the land under the gallery must
 * belong to the owner of the enterprise. Every check is done on the server.
 */
public final class KingdomMineTunnelService {
    public static final int MIN_SECTION=3;
    public static final int DEFAULT_LENGTH=16;
    public record Result(boolean ok,String message){}

    private KingdomMineTunnelService(){}

    /** The start point of a gallery on the wall of the shaft. */
    public static BlockPos origin(KingdomMineSettings.Shaft shaft,int floor,
                                   KingdomMineSettings.Heading heading){
        // Feet stand on top of the finished deck, INSIDE the shaft.
        // The first excavation slice is the adjacent natural wall.
        int y=shaft.surfaceY()-(floor+1)*KingdomMineSettings.LEVEL_INTERVAL+1;
        int cx=(shaft.minX()+shaft.maxX())/2,cz=(shaft.minZ()+shaft.maxZ())/2;
        return switch(heading){
            case NORTH->new BlockPos(cx,y,shaft.minZ());
            case SOUTH->new BlockPos(cx,y,shaft.maxZ());
            case WEST->new BlockPos(shaft.minX(),y,cz);
            case EAST->new BlockPos(shaft.maxX(),y,cz);
        };
    }

    /** Creates a gallery for the owner of the mine. */
    public static Result create(ServerPlayer actor,UUID enterprise,int floor,
                                KingdomMineSettings.Heading heading){
        if(actor==null||enterprise==null||heading==null)
            return new Result(false,"Недопустимый запрос тоннеля.");
        var firms=KingdomEnterpriseData.get(actor.getServer());
        var firm=firms.find(enterprise);
        if(firm==null||!firms.mayManage(actor.getUUID(),enterprise)
                ||firms.kind(enterprise)!=EnterpriseKind.MINE)
            return new Result(false,"Нет прав на шахту.");
        var settings=KingdomMineSettings.get(actor.getServer());
        var shaft=settings.shaft(enterprise);
        if(shaft==null)return new Result(false,"Сначала разметьте центральный ствол.");
        String dimension=actor.serverLevel().dimension().location().toString();
        if(!shaft.dimension().equals(dimension))
            return new Result(false,"Ствол шахты находится в другом измерении.");
        int levels=settings.levels(enterprise);
        if(floor<0||floor>=levels)
            return new Result(false,"Этаж вне шахты: открыты этажи 0…"+(levels-1)+".");
        var level=actor.serverLevel();
        BlockPos origin=origin(shaft,floor,heading);
        if(!level.hasChunkAt(origin))return new Result(false,"Чанк не загружен: подойдите к стволу.");
        // Queue the tunnel before excavation if desired. The worker starts
        // it only after the selected horizon and its landing are ready.
        return register(actor,enterprise,floor,heading,origin,firm.owner());
    }

    /** The clicked floor must be a finished parent gallery between its frames.
     * The new route starts on the existing side edge, not in the parent walkway.
     */
    public static BlockPos branchOrigin(KingdomMineSettings.Tunnel parent,BlockPos floorBlock,
            KingdomMineSettings.Heading heading,int completed){
        if(parent==null||floorBlock==null||heading==null
            ||parent.heading().direction().getAxis()==heading.direction().getAxis()
            ||floorBlock.getY()+1!=parent.origin().getY())return null;
        var forward=parent.heading().direction();
        var across=forward.getClockWise();
        int dx=floorBlock.getX()-parent.origin().getX();
        int dz=floorBlock.getZ()-parent.origin().getZ();
        int along=dx*forward.getStepX()+dz*forward.getStepZ();
        int side=dx*across.getStepX()+dz*across.getStepZ();
        if(along<2||along>=completed||along>=parent.length()
            ||along%KingdomMineSupportPlan.FRAME_PITCH!=3
            ||side< -parent.width()/2||side>(parent.width()-1)/2)return null;
        int offset=heading.direction()==across?(parent.width()-1)/2:parent.width()/2;
        return parent.origin().relative(forward,along).relative(heading.direction(),offset);
    }

    public static Result createBranch(ServerPlayer actor,UUID enterprise,int floor,
            KingdomMineSettings.Heading heading,BlockPos clickedFloor){
        if(actor==null||enterprise==null||heading==null||clickedFloor==null)
            return new Result(false,"Недопустимый запрос ответвления.");
        var firms=KingdomEnterpriseData.get(actor.getServer());
        var firm=firms.find(enterprise);
        var core=firms.core(enterprise);
        if(firm==null||core==null||!core.active()
            ||!firm.owner().equals(actor.getUUID())||firms.kind(enterprise)!=EnterpriseKind.MINE
            ||!core.dimension().equals(actor.serverLevel().dimension().location().toString()))
            return new Result(false,"Нет прав на шахту в этом мире.");
        var settings=KingdomMineSettings.get(actor.getServer());
        var level=actor.serverLevel();
        BlockPos origin=null;
        for(var parent:settings.tunnels(enterprise)){
            if(parent.floor()!=floor)continue;
            BlockPos candidate=branchOrigin(parent,clickedFloor,heading,
                settings.tunnelDistance(enterprise,parent.id()));
            if(candidate==null)continue;
            if(origin!=null&&!origin.equals(candidate))
                return new Result(false,"Выбери участок одного готового тоннеля, не перекрёсток.");
            origin=candidate;
        }
        if(origin==null)return new Result(false,
            "Отметь пол готового тоннеля между опорами: на 3, 8, 13… блоке. Направление должно быть поперечным.");
        if(!level.hasChunkAt(origin)||!level.hasChunkAt(origin.above())
            ||!level.hasChunkAt(origin.below())
            ||!level.getBlockState(origin).getCollisionShape(level,origin).isEmpty()
            ||!level.getBlockState(origin.above()).getCollisionShape(level,origin.above()).isEmpty()
            ||!level.getFluidState(origin).isEmpty()
            ||!level.getBlockState(origin.below()).isFaceSturdy(level,origin.below(),net.minecraft.core.Direction.UP))
            return new Result(false,"Начало ответвления перекрыто или не имеет пола.");
        var shaft=settings.shaft(enterprise);
        var route=new KingdomMineSettings.Tunnel(UUID.randomUUID(),origin,floor,heading,MIN_SECTION,MIN_SECTION,DEFAULT_LENGTH);
        if(shaft!=null&&KingdomMineGalleryPlan.tunnel(route).stream()
            .anyMatch(cell->shaft.contains(cell.target())))
            return new Result(false,"Ответвление пересекает центральный ствол. Выбери другое направление.");
        var result=register(actor,enterprise,floor,heading,origin,firm.owner());
        return result.ok()?new Result(true,"Ответвление: "+origin.toShortString()+", "+heading.label()
            +", этаж "+floor+", 3×3, "+DEFAULT_LENGTH+" блоков."):result;
    }

    /** Graphical planner entry. Client coordinates never grant access to a new origin. */
    public static Result createPlanned(ServerPlayer actor,UUID enterprise,int floor,
            KingdomMineSettings.Heading heading,BlockPos selected,int width,int height,int length){
        if(actor==null||enterprise==null||heading==null||selected==null
            ||!new KingdomMineSettings.Tunnel(UUID.randomUUID(),selected,floor,heading,width,height,length).valid())
            return new Result(false,"Проверьте размеры и этаж тоннеля.");
        var firms=KingdomEnterpriseData.get(actor.getServer());
        var firm=firms.find(enterprise);var core=firms.core(enterprise);
        var level=actor.serverLevel();
        if(firm==null||core==null||!core.active()||!firm.owner().equals(actor.getUUID())
            ||firms.kind(enterprise)!=EnterpriseKind.MINE
            ||!core.dimension().equals(level.dimension().location().toString()))
            return new Result(false,"Нет прав на шахту в этом мире.");
        var settings=KingdomMineSettings.get(actor.getServer());
        var shaft=settings.shaft(enterprise);
        if(shaft==null||!shaft.dimension().equals(core.dimension())||floor<0||floor>=settings.levels(enterprise))
            return new Result(false,"Выберите доступный этаж размеченной шахты.");
        BlockPos origin=null;
        if(selected.equals(origin(shaft,floor,heading)))origin=selected;
        else for(var parent:settings.tunnels(enterprise)){
            if(parent.floor()!=floor)continue;
            var candidate=branchOrigin(parent,selected.below(),heading,settings.tunnelDistance(enterprise,parent.id()));
            if(candidate==null)continue;
            if(origin!=null&&!origin.equals(candidate))return new Result(false,"Выберите участок одного тоннеля.");
            origin=candidate;
        }
        if(origin==null)return new Result(false,"Выберите выход ствола или готовый проход между креплениями.");
        if(!origin.equals(origin(shaft,floor,heading))){
            if(!level.hasChunkAt(origin)||!level.hasChunkAt(origin.above())||!level.hasChunkAt(origin.below())
                ||!level.getBlockState(origin).getCollisionShape(level,origin).isEmpty()
                ||!level.getBlockState(origin.above()).getCollisionShape(level,origin.above()).isEmpty()
                ||!level.getFluidState(origin).isEmpty()
                ||!level.getBlockState(origin.below()).isFaceSturdy(level,origin.below(),net.minecraft.core.Direction.UP))
                return new Result(false,"Начало ответвления перекрыто или не имеет пола.");
            var route=new KingdomMineSettings.Tunnel(UUID.randomUUID(),origin,floor,heading,width,height,length);
            if(KingdomMineGalleryPlan.tunnel(route).stream().anyMatch(cell->shaft.contains(cell.target())))
                return new Result(false,"Ответвление пересекает ствол.");
        }
        return register(actor,enterprise,floor,heading,origin,firm.owner(),width,height,length);
    }

    private static Result register(ServerPlayer actor,UUID enterprise,int floor,
            KingdomMineSettings.Heading heading,BlockPos origin,UUID owner){
        return register(actor,enterprise,floor,heading,origin,owner,MIN_SECTION,MIN_SECTION,DEFAULT_LENGTH);
    }
    private static Result register(ServerPlayer actor,UUID enterprise,int floor,
            KingdomMineSettings.Heading heading,BlockPos origin,UUID owner,int width,int height,int length){
        var level=actor.serverLevel();
        var settings=KingdomMineSettings.get(actor.getServer());
        if(origin.getY()<level.getMinBuildHeight()||origin.getY()+height>level.getMaxBuildHeight())
            return new Result(false,"Тоннель выходит за высоту мира.");
        if(!level.hasChunkAt(origin)||!owner.equals(KingdomTerritories.get(actor.getServer()).owner(level,origin)))
            return new Result(false,"Начало тоннеля вне загруженной земли владельца.");
        if(settings.tunnels(enterprise).stream().anyMatch(route->route.floor()==floor
                &&route.origin().equals(origin)&&route.heading()==heading))
            return new Result(false,"Такой тоннель уже запланирован.");
        var end=origin.relative(heading.direction(),length);
        var territories=KingdomTerritories.get(actor.getServer());
        var across=heading.direction().getClockWise();
        var first=origin.relative(heading.direction());
        var cornerA=first.relative(across,-width/2);
        var cornerB=end.relative(across,(width-1)/2);
        for(int x=Math.min(cornerA.getX(),cornerB.getX())>>4;x<=Math.max(cornerA.getX(),cornerB.getX())>>4;x++)
            for(int z=Math.min(cornerA.getZ(),cornerB.getZ())>>4;z<=Math.max(cornerA.getZ(),cornerB.getZ())>>4;z++){
                var at=new BlockPos(x*16,origin.getY(),z*16);
                if(!level.hasChunk(x,z)||!owner.equals(territories.owner(level,at)))
                    return new Result(false,"Проходка ограничена загруженной землёй владельца.");
            }
        int tier=KingdomEnterpriseTierData.get(actor.getServer()).tierOf(enterprise).ordinal()+1;
        var tunnel=new KingdomMineSettings.Tunnel(UUID.randomUUID(),origin,floor,heading,width,height,length);
        if(!settings.addTunnel(enterprise,tunnel,tier))
            return new Result(false,"Лимит тоннелей или этажей исчерпан.");
        settings.chooseTunnelFloor(enterprise,floor);
        return new Result(true,"Тоннель добавлен: этаж "+floor+", "+heading.label()
                +", сечение "+width+"×"+height+", длина "+length+" блоков.");
    }
}
