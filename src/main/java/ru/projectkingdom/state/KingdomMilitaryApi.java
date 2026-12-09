package ru.projectkingdom.state;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import ru.projectkingdom.npc.*;
import static ru.projectkingdom.state.KingdomStateOperations.*;
import static ru.projectkingdom.state.KingdomGovernanceRights.Permission.*;

/** Integration boundary for Recruits/Siegeworks; calls are on the logical server thread.
 * Combat integrations supply real entity/event IDs; nothing summons soldiers or simulates a battle.
 */
public final class KingdomMilitaryApi {
    private KingdomMilitaryApi(){}
    private static final String NO=KingdomStateGovernment.DENIED;
    private static boolean valid(MinecraftServer s){return s!=null&&s.isSameThread();}
    private static boolean citizen(MinecraftServer s,UUID state,UUID actor){return actor!=null&&KingdomStateData.get(s).isCitizen(state,actor);}
    private static boolean name(String n){return n!=null&&!n.isBlank()&&n.length()<=48;}
    public static List<Army> armies(MinecraftServer s){return valid(s)?KingdomStateOperations.get(s).armies():List.of();}
    public static List<Regiment> regiments(MinecraftServer s){return valid(s)?KingdomStateOperations.get(s).regiments():List.of();}
    public static List<Soldier> soldiers(MinecraftServer s){return valid(s)?KingdomStateOperations.get(s).soldiers():List.of();}
    public static String createArmy(ServerPlayer p,UUID state,String title){
        if(!KingdomStateGovernment.may(p,state,MANAGE_ARMY)||!name(title))return NO;
        KingdomStateOperations.get(p.getServer()).put(new Army(UUID.randomUUID(),state,title.strip(),p.getUUID()));
        return "Армия зарегистрирована.";
    }
    public static String createRegiment(ServerPlayer p,UUID army,String title){
        if(!KingdomStateGovernment.ready(p)||!name(title))return NO;
        var s=p.getServer();var d=KingdomStateOperations.get(s);var a=d.army(army);
        if(a==null||!canCommand(p,a))return NO;
        var unit=KingdomArmyData.get(s).create(p.getUUID(),title.strip());
        d.put(new Regiment(unit.id(),army,title.strip(),p.getUUID(),0));return "Подразделение зарегистрировано.";
    }
    public static String appoint(ServerPlayer p,UUID id,UUID commander){
        if(!KingdomStateGovernment.ready(p))return NO;
        var s=p.getServer();var d=KingdomStateOperations.get(s);var a=d.army(id);var r=d.regiment(id);
        if(a==null&&r!=null)a=d.army(r.army());
        if(a==null||!KingdomStateGovernment.may(p,a.state(),MANAGE_ARMY)||!citizen(s,a.state(),commander))return NO;
        if(r==null)d.put(new Army(a.id(),a.state(),a.name(),commander));
        else {if(!KingdomArmyData.get(s).transferRegistered(r.id(),commander))return NO;d.put(new Regiment(r.id(),r.army(),r.name(),commander,r.wage()));}
        return "Командующий назначен.";
    }
    private static boolean canCommand(ServerPlayer p,Army a){
        return KingdomStateGovernment.may(p,a.state(),MANAGE_ARMY)||(p.getUUID().equals(a.commander())&&citizen(p.getServer(),a.state(),p.getUUID()));
    }
    private static boolean canCommand(ServerPlayer p,Army a,Regiment r){
        return canCommand(p,a)||(p.getUUID().equals(r.commander())&&citizen(p.getServer(),a.state(),p.getUUID()));
    }
    public static String enroll(ServerPlayer p,UUID regiment,UUID member){
        if(!KingdomStateGovernment.ready(p))return NO;
        var s=p.getServer();var d=KingdomStateOperations.get(s);var r=d.regiment(regiment);var a=r==null?null:d.army(r.army());
        if(a==null||!canCommand(p,a,r)||!citizen(s,a.state(),member)||d.soldier(member)!=null)return NO;
        d.put(new Soldier(member,regiment,System.currentTimeMillis(),false,false));
        ru.projectkingdom.quest.AvalonQuestHooks.recordVerified(s,member,ru.projectkingdom.quest.AvalonQuestHooks.Fact.MILITARY_ENLISTED);return "Воин зачислен.";
    }
    /** Adapter registration uses real externally managed entity IDs; cannot duplicate a roster entry. */
    public static boolean registerExternalSoldier(MinecraftServer s,UUID regiment,UUID entity){
        if(!valid(s)||entity==null)return false;
        var d=KingdomStateOperations.get(s);
        if(d.regiment(regiment)==null||d.soldier(entity)!=null)return false;
        boolean present=false;for(var level:s.getAllLevels())if(level.getEntity(entity) instanceof net.minecraft.world.entity.LivingEntity){present=true;break;}
        if(!present)return false;
        d.put(new Soldier(entity,regiment,System.currentTimeMillis(),false,false));return true;
    }
    public static String wage(ServerPlayer p,UUID regiment,long copper){
        if(!KingdomStateGovernment.ready(p)||copper<0||copper>10000)return NO;
        var d=KingdomStateOperations.get(p.getServer());var r=d.regiment(regiment);var a=r==null?null:d.army(r.army());
        if(a==null||!KingdomStateGovernment.may(p,a.state(),MANAGE_TREASURY))return NO;
        d.put(new Regiment(r.id(),r.army(),r.name(),r.commander(),copper));return "Установлено суточное жалование.";
    }
    public static String claimWage(ServerPlayer p){
        if(!KingdomStateGovernment.ready(p))return NO;
        var s=p.getServer();var d=KingdomStateOperations.get(s);var soldier=d.soldier(p.getUUID());
        var r=soldier==null?null:d.regiment(soldier.regiment());var a=r==null?null:d.army(r.army());
        if(a==null||soldier.lost()||soldier.prisoner()||r.wage()==0||!citizen(s,a.state(),p.getUUID()))return NO;
        long now=System.currentTimeMillis();if(now-soldier.paidAt()<86400000L)return "Жалование доступно один раз в сутки.";
        var state=KingdomStateData.get(s).stateById(a.state());if(state==null)return NO;
        var vault=KingdomStateGovernment.bank(p,state.capitalTown());
        if(vault==null)return "Подойдите к банку столицы.";
        if(!KingdomStateGovernment.withdraw(p,state.capitalTown(),vault,r.wage()))return "Недостаточно средств или места в кошельке.";
        d.put(new Soldier(soldier.player(),soldier.regiment(),now,false,false));return "Жалование выдано реальными монетами.";
    }
    public static String order(ServerPlayer p,UUID regiment,KingdomArmyData.Order order){
        if(!KingdomStateGovernment.ready(p)||order==null)return NO;
        var s=p.getServer();var d=KingdomStateOperations.get(s);var r=d.regiment(regiment);var a=r==null?null:d.army(r.army());
        if(a==null||!canCommand(p,a,r))return NO;
        return KingdomArmyData.get(s).orderRegistered(r.id(),r.commander(),order)?"Приказ записан.":NO;
    }
    /** Bind only a real barrel on a military plot controlled by the settlement. */
    public static String bindSupply(ServerPlayer p,UUID regiment,BlockPos pos){
        if(!KingdomStateGovernment.ready(p)||pos==null||pos.distSqr(p.blockPosition())>36)return NO;
        var s=p.getServer();var d=KingdomStateOperations.get(s);var r=d.regiment(regiment);var a=r==null?null:d.army(r.army());
        if(a==null||!canCommand(p,a,r)||!p.serverLevel().hasChunkAt(pos)||!(p.serverLevel().getBlockEntity(pos) instanceof BarrelBlockEntity))return NO;
        var civics=KingdomCivicsData.get(s);var plot=civics.plot(p.serverLevel(),pos);var town=plot==null?null:civics.townById(plot.town());
        if(town==null||!a.state().equals(town.nation())||plot.zone()!=KingdomCivicsData.Zone.MILITARY||!KingdomGovernanceRights.mayTown(s,p.getUUID(),town.id(),MANAGE_LAND))return NO;
        String dim=p.level().dimension().location().toString();
        for(var other:d.regiments()){var supply=d.supply(other.id());if(!other.id().equals(regiment)&&supply!=null&&supply.dimension().equals(dim)&&supply.pos()==pos.asLong())return "Склад уже закреплён за другим подразделением.";}
        d.put(new Supply(regiment,dim,pos.asLong()));return "Физический склад снабжения закреплён.";
    }
    private static Container supply(MinecraftServer s,UUID regiment){
        if(!valid(s))return null;
        var d=KingdomStateOperations.get(s);var ref=d.supply(regiment);var r=d.regiment(regiment);var a=r==null?null:d.army(r.army());
        if(ref==null||a==null)return null;
        for(var level:s.getAllLevels())if(level.dimension().location().toString().equals(ref.dimension())){
            var pos=BlockPos.of(ref.pos());var civics=KingdomCivicsData.get(s);var plot=civics.plot(level,pos);var town=plot==null?null:civics.townById(plot.town());
            if(town==null||!a.state().equals(town.nation())||plot.zone()!=KingdomCivicsData.Zone.MILITARY||!level.hasChunkAt(pos)||!(level.getBlockEntity(pos) instanceof BarrelBlockEntity b))return null;
            return b;
        }return null;
    }
    public static Map<String,Integer> stock(MinecraftServer s,UUID regiment){
        var inv=supply(s,regiment);if(inv==null)return Map.of();
        Map<String,Integer> result=new TreeMap<>();
        for(int i=0;i<inv.getContainerSize();i++){var stack=inv.getItem(i);if(!stack.isEmpty())result.merge(net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.getItem()).toString(),stack.getCount(),Integer::sum);}
        return Map.copyOf(result);
    }
    /** Consume actual items, all or nothing; caller is the trusted combat integration. */
    public static boolean consumeSupply(MinecraftServer s,UUID regiment,Item item,int count){
        var inv=supply(s,regiment);if(inv==null||item==null||count<=0)return false;
        int have=0;for(int i=0;i<inv.getContainerSize();i++)if(inv.getItem(i).is(item))have+=inv.getItem(i).getCount();
        if(have<count)return false;
        for(int i=0;i<inv.getContainerSize()&&count>0;i++)if(inv.getItem(i).is(item)){int n=Math.min(count,inv.getItem(i).getCount());inv.removeItem(i,n);count-=n;}
        inv.setChanged();return true;
    }
    /** Records verifiable integration events exactly once; occupation is not sovereign ownership. */
    public static boolean recordBattle(MinecraftServer s,UUID event,UUID army,UUID enemy,String description,List<UUID> losses,List<UUID> prisoners,UUID occupiedTown){
        if(!valid(s)||event==null||description==null||description.isBlank()||description.length()>128||losses==null||prisoners==null||losses.stream().anyMatch(Objects::isNull)||prisoners.stream().anyMatch(Objects::isNull))return false;
        var d=KingdomStateOperations.get(s);var a=d.army(army);var states=KingdomStateData.get(s);
        if(a==null||enemy==null||states.stateById(enemy)==null||states.relationKind(a.state(),enemy)!=KingdomStateData.Relation.WAR)return false;
        if(occupiedTown!=null){var town=KingdomCivicsData.get(s).townById(occupiedTown);if(town==null||!enemy.equals(town.nation()))return false;}
        return d.applyBattle(new Battle(event,army,enemy,description,losses,prisoners,occupiedTown,System.currentTimeMillis()));
    }
    /** Official's manual after-action report; verified external combat uses recordBattle. */
    public static String report(ServerPlayer p,UUID selected,UUID target,String description,int kind){
        if(!KingdomStateGovernment.ready(p)||description==null||description.isBlank()||description.length()>115)return NO;
        var s=p.getServer();var d=KingdomStateOperations.get(s);
        var soldier=kind==1||kind==2?d.soldier(selected):null;
        var regiment=soldier==null?null:d.regiment(soldier.regiment());
        var army=regiment==null?d.army(selected):d.army(regiment.army());
        if(army==null||!KingdomStateGovernment.may(p,army.state(),MANAGE_ARMY))return NO;
        UUID enemy=target, town=null;
        if(kind==3){var city=KingdomCivicsData.get(s).townById(target);if(city==null)return NO;enemy=city.nation();town=city.id();}
        var losses=kind==1&&soldier!=null?List.of(soldier.player()):List.<UUID>of();
        var prisoners=kind==2&&soldier!=null?List.of(soldier.player()):List.<UUID>of();
        if((kind==1||kind==2)&&soldier==null)return NO;
        return recordBattle(s,UUID.randomUUID(),army.id(),enemy,"Рапорт: "+description,losses,prisoners,town)?"Рапорт зарегистрирован.":NO;
    }
    public static String releaseReportedPrisoner(ServerPlayer p, UUID player){
        if(!KingdomStateGovernment.ready(p))return NO;
        var d=KingdomStateOperations.get(p.getServer());var soldier=d.soldier(player);
        var r=soldier==null?null:d.regiment(soldier.regiment());var a=r==null?null:d.army(r.army());
        if(a==null||!KingdomStateGovernment.may(p,a.state(),MANAGE_ARMY))return NO;
        return releasePrisoner(p.getServer(),player)?"Возвращение пленного зарегистрировано.":NO;
    }
    public static boolean releasePrisoner(MinecraftServer s,UUID soldier){
        if(!valid(s))return false;var d=KingdomStateOperations.get(s);var member=d.soldier(soldier);
        if(member==null||!member.prisoner()||member.lost())return false;
        d.put(new Soldier(soldier,member.regiment(),System.currentTimeMillis(),false,false));return true;
    }
}
