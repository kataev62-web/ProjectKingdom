package ru.projectkingdom.justice;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import ru.projectkingdom.administration.*;
import ru.projectkingdom.npc.*;
import ru.projectkingdom.state.KingdomTerritorySafety;

/** No military mobs or autonomous MCA workers are taken over. */
@Mod.EventBusSubscriber(modid=KingdomNpcMod.MOD_ID,bus=Mod.EventBusSubscriber.Bus.FORGE)
public final class JusticeRuntime {
    private JusticeRuntime(){}
    public static ServerLevel level(MinecraftServer server,String dimension){
        for(ServerLevel level:server.getAllLevels())if(level.dimension().location().toString().equals(dimension))return level;
        return null;
    }
    public static boolean safeCell(ServerLevel level,BlockPos floor){
        return level.hasChunkAt(floor)&&level.getBlockState(floor).isFaceSturdy(level,floor,net.minecraft.core.Direction.UP)
                &&level.getBlockState(floor.above()).isAir()&&level.getBlockState(floor.above(2)).isAir();
    }
    private static void move(ServerPlayer player,ServerLevel level,BlockPos floor){
        player.teleportTo(level,floor.getX()+0.5,floor.getY()+1.0,floor.getZ()+0.5,player.getYRot(),player.getXRot());
    }
    @SubscribeEvent public static void onTick(TickEvent.ServerTickEvent event){
        if(event.phase!=TickEvent.Phase.END)return;
        var server=event.getServer();long now=server.overworld().getGameTime();if(now%20!=0)return;
        var admin=KingdomAdministrationData.get(server);
        var inmates=admin.activePrisoners();
        for(var p:inmates){
            if(!admin.managedSentence(p)||admin.awaitsIntake(p))continue;
            var player=server.getPlayerList().getPlayer(p.prisoner());
            if(now>=p.sentenceEnd()){
                if(player==null||McaJusticeBridge.custody(player))continue; // release at next login, never move an MCA prisoner
                admin.expireSentence(p,now);
                if(player!=null&&!McaJusticeBridge.custody(player)){
                    var core=admin.core(p.townId(),AdministrativeKind.PRISON);
                    if(core!=null){var exitLevel=level(server,core.dimension());var exit=BlockPos.of(core.packedPos());
                        if(exitLevel!=null)for(var direction:net.minecraft.core.Direction.Plane.HORIZONTAL){
                            var floor=exit.relative(direction).below();if(safeCell(exitLevel,floor)&&KingdomCivicsData.get(server).plot(exitLevel,floor)!=null&&p.townId().equals(KingdomCivicsData.get(server).plot(exitLevel,floor).town())){move(player,exitLevel,floor);break;}
                        }
                    }
                    player.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Правосудие] Срок завершён. Вы свободны."));
                }
                continue;
            }
            if(player==null||McaJusticeBridge.custody(player))continue;
            ServerLevel level=level(server,p.cellDimension());BlockPos floor=BlockPos.of(p.cellPos());
            if(level==null||!safeCell(level,floor))continue;
            if(player.serverLevel()!=level||player.blockPosition().distSqr(floor.above())>4)move(player,level,floor);
        }
        var cities=KingdomCivicsData.get(server);
        for(var town:cities.towns()){
            for(int page=0;;page++){
                var guards=admin.guards(town.id(),page,32);if(guards.isEmpty())break;
                for(var r:guards){
                    if(!r.active())continue;
                    var level=level(server,r.patrolDimension());if(level==null)continue;
                    if(!(level.getEntity(r.guardId()) instanceof IronGolem guard)||!guard.isAlive()||guard.getTarget()!=null)continue;
                    var local=cities.townAt(level,guard.blockPosition());
                    if(local==null||!town.id().equals(local.id())||KingdomTerritorySafety.inWarZone(level,guard.blockPosition()))continue;
                    // Use vanilla navigation; never attack a person merely because a warrant exists.
                    ServerPlayer wanted=null;
                    for(var player:level.players()){
                        if(player.distanceToSqr(guard)>256||admin.wanted(town.id(),player.getUUID())==null||McaJusticeBridge.custody(player))continue;
                        var plot=cities.plot(level,player.blockPosition());
                        if(plot!=null&&plot.zone()!=KingdomCivicsData.Zone.MILITARY&&town.id().equals(plot.town())
                                &&!KingdomTerritorySafety.inWarZone(level,player.blockPosition())&&admin.wanted(town.id(),player.getUUID())!=null){
                            wanted=player;break;
                        }
                    }
                    if(wanted!=null){
                        if(guard.distanceToSqr(wanted)<=4&&guard.hasLineOfSight(wanted)){
                            for(var record:inmates)if(record.townId().equals(town.id())&&record.prisoner().equals(wanted.getUUID())&&admin.awaitsIntake(record)){
                                var jail=level(server,record.cellDimension());var floor=BlockPos.of(record.cellPos());
                                if(jail!=null&&safeCell(jail,floor)&&admin.admit(record,now)!=null){
                                    move(wanted,jail,floor);guard.getNavigation().stop();
                                    wanted.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Правосудие] Вы задержаны по решению суда."));break;
                                }
                            }
                        }else guard.getNavigation().moveTo(wanted,1.1);
                        continue;
                    }
                    int x=r.minChunkX()*16+(((now/200)&1)==0?4:12),z=r.minChunkZ()*16+8;
                    var dest=new BlockPos(x,guard.blockPosition().getY(),z);
                    if(level.hasChunkAt(dest)&&cities.plot(level,dest)!=null&&town.id().equals(cities.plot(level,dest).town())&&cities.plot(level,dest).zone()!=KingdomCivicsData.Zone.MILITARY)guard.getNavigation().moveTo(x+.5,dest.getY(),z+.5,0.7);
                }
            }
        }
    }
    /** Record blocked attempts only; protection remains authoritative. */
    public static void propertyAttempt(ServerPlayer player,BlockPos pos,String type){
        if(player.hasPermissions(2))return;
        var level=player.serverLevel();var civics=KingdomCivicsData.get(player.getServer());
        var plot=civics.plot(level,pos);if(plot==null||KingdomTerritorySafety.inWarZone(level,pos))return;
        var town=civics.townById(plot.town());if(town==null||plot.zone()==KingdomCivicsData.Zone.MILITARY)return;
        var law=ru.projectkingdom.state.KingdomStateData.get(player.getServer()).lawValue(town.nation(),ru.projectkingdom.state.KingdomStateLaws.Law.PROPERTY_PROTECTION);
        boolean vault=KingdomBankVaultRooms.get(player.getServer()).at(level,pos)!=null;
        var admin=KingdomAdministrationData.get(player.getServer());
        if(!vault)vault=type.equals("Попытка ограбления банка")||admin.containerBindings(town.id(),AdministrativeBindingRole.BANK_VAULT).stream()
                .anyMatch(b->b.dimension().equals(plot.dimension())&&b.packedPos()==pos.asLong());
        // Blocked actions do not reach MCA's container-open theft event.
        if(vault)type="Попытка ограбления банка";
        else if("OPEN".equals(law))return;
        else if((plot.zone()==KingdomCivicsData.Zone.COMMERCIAL||plot.zone()==KingdomCivicsData.Zone.INDUSTRIAL)&&level.getBlockEntity(pos) instanceof net.minecraft.world.Container)type="Попытка ограбления предприятия";
        UUID victim=vault?town.mayor():plot.tenant()!=null?plot.tenant():civics.plotOwner(plot.dimension(),plot.x(),plot.z());
        if(victim==null)victim=town.mayor();
        KingdomAdministrationData.get(player.getServer()).observeCrime(town.id(),victim,player.getUUID(),type+" "+pos.toShortString(),level.getGameTime());
    }
    @SubscribeEvent(priority=EventPriority.LOWEST,receiveCanceled=true)
    public static void assault(LivingAttackEvent event){
        if(!(event.getSource().getEntity() instanceof ServerPlayer player)||player.hasPermissions(2)||McaJusticeBridge.installed())return;
        var victim=event.getEntity();
        if(!(victim instanceof ServerPlayer)&&!(victim instanceof net.minecraft.world.entity.npc.Villager)&&!KingdomMcaAdapter.isResident(victim))return;
        var level=player.serverLevel();var town=KingdomCivicsData.get(player.getServer()).townAt(level,victim.blockPosition());
        if(town==null||KingdomTerritorySafety.inWarZone(level,victim.blockPosition()))return;
        KingdomAdministrationData.get(player.getServer()).observeCrime(town.id(),victim.getUUID(),player.getUUID(),
                event.isCanceled()?"Попытка нападения":"Нападение",level.getGameTime());
    }
}
