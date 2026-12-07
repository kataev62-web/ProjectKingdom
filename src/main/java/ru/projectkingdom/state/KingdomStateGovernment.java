package ru.projectkingdom.state;

import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.vehicle.MinecartChest;
import net.minecraft.world.phys.AABB;
import ru.projectkingdom.administration.*;
import ru.projectkingdom.npc.*;
import static ru.projectkingdom.state.KingdomStateData.*;
import static ru.projectkingdom.state.KingdomStateOperations.*;
import static ru.projectkingdom.state.KingdomGovernanceRights.Permission.*;

/** Server-thread transactions shared by menus and commands. */
public final class KingdomStateGovernment {
    private KingdomStateGovernment(){}
    static final String OK="Готово.", DENIED="Недостаточно полномочий или неверные данные.";
    static boolean ready(ServerPlayer p){return p!=null&&p.getServer()!=null&&p.getServer().isSameThread();}
    static boolean may(ServerPlayer p,UUID state,KingdomGovernanceRights.Permission perm){
        return ready(p)&&KingdomGovernanceRights.mayState(p.getServer(),p.getUUID(),state,perm);
    }
    public static String relationTitle(Relation r){return switch(r){
        case NEUTRAL->"Нейтралитет";case TRADE->"Торговое соглашение";case ALLY->"Союз";
        case VASSAL->"Вассалитет";case WAR->"Война";case ARMISTICE->"Перемирие";};}
    public static String propose(ServerPlayer p,UUID from,UUID to,Relation after,long amount,UUID cession){
        if(!may(p,from,DIPLOMACY)||to==null||from.equals(to)||after==null||amount<0||amount>10000)return DENIED;
        var server=p.getServer();var states=KingdomStateData.get(server);var ops=KingdomStateOperations.get(server);
        if(states.stateById(to)==null)return DENIED;
        Relation before=states.relationKind(from,to);
        if(!validTransition(before,after,amount,cession))return "Недопустимый переход отношений или условия договора.";
        if(cession!=null&&!canTransfer(server,cession,from,to))return "Недопустимая территориальная уступка.";
        boolean unilateral=after==Relation.WAR;
        if(ops.treaties().stream().anyMatch(t->t.decision()==Decision.PENDING&&t.from().equals(from)&&t.to().equals(to)&&t.after()==after))return "Такое предложение уже ожидает ответа.";
        var t=new Treaty(UUID.randomUUID(),from,to,before,after,amount,cession,unilateral?Decision.ACCEPTED:Decision.PENDING,System.currentTimeMillis());
        if(unilateral&&!states.setRelation(from,to,after,t.time()))return DENIED;
        ops.put(t);return unilateral?"Война объявлена.":"Предложение направлено другой стороне.";
    }
    static boolean validTransition(Relation before,Relation after,long amount,UUID cession){
        if(before==after)return false;
        if(after==Relation.WAR)return amount==0&&cession==null;
        if(after==Relation.ARMISTICE)return before==Relation.WAR&&amount==0&&cession==null;
        if(before==Relation.WAR||before==Relation.ARMISTICE)return after==Relation.NEUTRAL;
        return amount==0&&cession==null&&after!=Relation.ARMISTICE;
    }
    public static String decide(ServerPlayer p,UUID id,boolean accept){
        if(!ready(p))return DENIED;
        var server=p.getServer();var ops=KingdomStateOperations.get(server);var t=ops.treaty(id);
        if(t==null||t.decision()!=Decision.PENDING||!may(p,t.to(),DIPLOMACY))return DENIED;
        var states=KingdomStateData.get(server);
        if(accept){
            if(states.relationKind(t.from(),t.to())!=t.before()||!validTransition(t.before(),t.after(),t.reparations(),t.cession()))return "Отношения изменились. Отклоните устаревший договор.";
            var source=states.stateById(t.from());var dest=states.stateById(t.to());
            if(source==null||dest==null)return DENIED;
            if(t.cession()!=null&&!canTransfer(server,t.cession(),t.from(),t.to()))return "Уступка больше невозможна.";
            if(t.reparations()>0&&(source.capitalTown()==null||dest.capitalTown()==null))return DENIED;
            if(t.cession()!=null&&!transfer(server,t.cession(),t.from(),t.to()))return DENIED;
            if(t.reparations()>0&&!states.createObligation(t.id(),t.to(),ObligationKind.REPARATIONS,source.capitalTown(),dest.capitalTown(),t.reparations(),System.currentTimeMillis()+86400000L,Delivery.CARAVAN,System.currentTimeMillis()))throw new IllegalStateException("Duplicate treaty obligation");
            states.setRelation(t.from(),t.to(),t.after(),System.currentTimeMillis());
        }
        ops.put(new Treaty(t.id(),t.from(),t.to(),t.before(),t.after(),t.reparations(),t.cession(),accept?Decision.ACCEPTED:Decision.REJECTED,System.currentTimeMillis()));
        return accept?"Договор подписан.":"Договор отклонён.";
    }
    public static String invite(ServerPlayer p,UUID state,UUID town){
        if(!may(p,state,MANAGE_CITIZENSHIP)||!canTransfer(p.getServer(),town,null,state))return DENIED;
        var ops=KingdomStateOperations.get(p.getServer());
        if(ops.invitations().stream().anyMatch(i->i.town().equals(town)&&i.state().equals(state)&&i.decision()==Decision.PENDING))return "Приглашение уже отправлено.";
        ops.put(new Invitation(UUID.randomUUID(),state,town,Decision.PENDING));return "Приглашение отправлено мэру.";
    }
    public static String join(ServerPlayer p,UUID id,boolean accept){
        if(!ready(p))return DENIED;
        var s=p.getServer();var ops=KingdomStateOperations.get(s);var i=ops.invitation(id);
        if(i==null||i.decision()!=Decision.PENDING)return DENIED;
        var town=KingdomCivicsData.get(s).townById(i.town());
        if(town==null||!p.getUUID().equals(town.mayor()))return DENIED;
        if(accept&&!transfer(s,town.id(),null,i.state()))return "Поселение уже присоединено или граница занята.";
        ops.put(new Invitation(i.id(),i.state(),i.town(),accept?Decision.ACCEPTED:Decision.REJECTED));return OK;
    }
    static boolean canTransfer(MinecraftServer s,UUID townId,UUID from,UUID to){
        if(townId==null||Objects.equals(from,to))return false;
        var civics=KingdomCivicsData.get(s);var states=KingdomStateData.get(s);var town=civics.townById(townId);
        if(town==null||!Objects.equals(town.nation(),from))return false;
        if(from!=null&&(states.stateById(from)==null||townId.equals(states.stateById(from).capitalTown())))return false;
        if(to!=null&&states.stateById(to)==null)return false;
        for(int page=0;;page++){
            var plots=civics.townPlots(townId,page,32);
            for(var plot:plots){var owner=states.borderOwner(plot.dimension(),plot.x(),plot.z());if(owner!=null&&!owner.equals(from)&&!owner.equals(to))return false;}
            if(plots.size()<32)break;
        }return true;
    }
    static boolean transfer(MinecraftServer s,UUID townId,UUID from,UUID to){
        if(!canTransfer(s,townId,from,to))return false;
        var civics=KingdomCivicsData.get(s);var states=KingdomStateData.get(s);
        if(to!=null){var state=states.stateById(to);civics.mirrorNation(to,state.name(),state.ruler());}
        if(!civics.setNation(townId,to))return false;
        for(int page=0;;page++){
            var plots=civics.townPlots(townId,page,32);
            for(var plot:plots){if(from!=null)states.releaseBorder(plot.dimension(),plot.x(),plot.z(),from);if(to!=null)states.claimBorder(plot.dimension(),plot.x(),plot.z(),to);}
            if(plots.size()<32)break;
        }
        var directory=KingdomSettlementDirectory.get(s);
        for(var e:directory.entries())if(townId.equals(e.townId()))directory.attachState(e.id(),to);
        return true;
    }
    public static String setTaxRate(ServerPlayer p,UUID state,String value){
        if(!may(p,state,SET_TAXES))return DENIED;
        return KingdomStateData.get(p.getServer()).setLaw(state,KingdomStateLaws.Law.TAXATION,value,System.currentTimeMillis())?"Ставка установлена.":"Допустимая ставка: 0–1000 промилле.";
    }
    public static String assess(ServerPlayer p,UUID state,UUID town,boolean tax,long amount,Delivery delivery){
        if(!may(p,state,COLLECT_TAX)||delivery==null)return DENIED;
        var s=p.getServer();var states=KingdomStateData.get(s);var city=KingdomCivicsData.get(s).townById(town);
        var st=states.stateById(state);
        if(city==null||!state.equals(city.nation())||city.id().equals(st.capitalTown()))return DENIED;
        if(tax)amount=Math.min(10000,city.treasury()/1000*KingdomStateTaxation.get(s).stateRate(s,state)
                +(city.treasury()%1000)*KingdomStateTaxation.get(s).stateRate(s,state)/1000);
        if(amount<=0||amount>10000)return "Сумма должна составлять 1–10000 медных монет.";
        var kind=tax?ObligationKind.TAX:ObligationKind.TRIBUTE;
        if(states.obligations().stream().anyMatch(o->o.debtor().equals(town)&&o.stateId().equals(state)&&o.kind()==kind&&open(o)))return "Сначала погасите существующее обязательство.";
        return states.createObligation(UUID.randomUUID(),state,kind,town,st.capitalTown(),amount,System.currentTimeMillis()+86400000L,delivery,System.currentTimeMillis())?OK:DENIED;
    }
    static boolean open(Obligation o){return o.status()==ObligationStatus.OPEN||o.status()==ObligationStatus.OVERDUE;}
    static Container bank(ServerPlayer p,UUID town){
        if(!ready(p)||town==null||!town.equals(KingdomMainMenu.nearbyAdministrativeTown(p,AdministrativeKind.BANK)))return null;
        var s=p.getServer();var a=KingdomAdministrationData.get(s);var vault=KingdomPhysicalCash.townVault(p,town,AdministrativeBindingRole.BANK_VAULT);
        return vault!=null&&KingdomBankData.freePhysicalCopper(KingdomPhysicalCash.value(vault),a.bankReserve(town),a.treasuryReserve(town),a.heldExpansionProceeds(town))>=0?vault:null;
    }
    public static String approveCollector(ServerPlayer p,UUID id){
        if(!ready(p))return DENIED;
        var s=p.getServer();var states=KingdomStateData.get(s);var ops=KingdomStateOperations.get(s);var o=states.obligation(id);
        if(o==null||!open(o)||o.delivery()!=Delivery.ROYAL_COLLECTOR||ops.shipment(id)!=null||!KingdomGovernanceRights.mayTown(s,p.getUUID(),o.debtor(),MANAGE_TREASURY))return DENIED;
        var office=states.office(o.stateId(),Office.TAX_COLLECTOR);var destination=destination(states,o);
        if(office==null||destination==null||destination.equals(o.debtor()))return "Назначьте государственного сборщика и столицу.";
        ops.put(new Shipment(id,office.holder(),o.debtor(),destination,null,false,false));return "Сборщику разрешено забрать дань в банке.";
    }
    static UUID destination(KingdomStateData states,Obligation o){
        if(o.creditor()!=null)return o.creditor();var state=states.stateById(o.stateId());return state==null?null:state.capitalTown();
    }
    public static String dispatch(ServerPlayer p,UUID id){
        if(!ready(p))return DENIED;
        var s=p.getServer();var states=KingdomStateData.get(s);var ops=KingdomStateOperations.get(s);var o=states.obligation(id);
        if(o==null||!open(o)||o.copper()>10000||!Set.of(ObligationKind.TRIBUTE,ObligationKind.TAX,ObligationKind.REPARATIONS).contains(o.kind()))return DENIED;
        var existing=ops.shipment(id);UUID dest=destination(states,o);
        if(dest==null||KingdomCivicsData.get(s).townById(dest)==null||dest.equals(o.debtor())||existing!=null&&existing.dispatched())return DENIED;
        if(o.delivery()==Delivery.CARAVAN){
            if(existing!=null||!KingdomGovernanceRights.mayTown(s,p.getUUID(),o.debtor(),MANAGE_TREASURY))return DENIED;
        }else if(existing==null||!p.getUUID().equals(existing.carrier())||!may(p,o.stateId(),COLLECT_TAX))return DENIED;
        var vault=bank(p,o.debtor());if(vault==null)return "Подойдите к действующему банку города-должника.";
        if(o.delivery()==Delivery.CARAVAN){
            // A player-operated vanilla chest minecart is the physical convoy. No cart is spawned.
            var cart=p.serverLevel().getEntitiesOfClass(MinecartChest.class,new AABB(p.blockPosition()).inflate(5),
                    c->c.isEmpty()&&!c.getPersistentData().hasUUID("KingdomTributeShipment")).stream()
                    .min(Comparator.comparingDouble(c->c.distanceToSqr(p))).orElse(null);
            if(cart==null)return "Подведите к банку пустую вагонетку с сундуком для обоза.";
            if(!KingdomPhysicalCash.move(vault,cart,o.copper()))return "В казне недостаточно монет или нет места в обозе.";
            if(!KingdomCivicsData.get(s).payTownObligation(o.debtor(),o.copper())){
                if(!KingdomPhysicalCash.move(cart,vault,o.copper()))throw new IllegalStateException("Convoy compensation failed");
                return "Недостаточно средств казны.";
            }
            cart.getPersistentData().putUUID("KingdomTributeShipment",id);
            ops.put(new Shipment(id,p.getUUID(),o.debtor(),dest,cart.getUUID(),true,false));
            return "Монеты загружены в обоз. Доставьте эту вагонетку к банку получателя.";
        }
        if(!withdraw(p,o.debtor(),vault,o.copper()))return "Недостаточно реальных монет или места в кошельке.";
        ops.put(new Shipment(id,p.getUUID(),o.debtor(),dest,null,true,false));return "Монеты получены сборщиком. Доставьте их лично в банк получателя.";
    }
    static boolean withdraw(ServerPlayer p,UUID town,Container vault,long amount){
        var civics=KingdomCivicsData.get(p.getServer());
        if(!KingdomPhysicalCash.withdraw(p,vault,amount))return false;
        if(!civics.payTownObligation(town,amount)){
            if(!KingdomPhysicalCash.deposit(p,vault,amount))throw new IllegalStateException("Treasury compensation failed");
            return false;
        }return true;
    }
    public static String deliver(ServerPlayer p,UUID id){
        if(!ready(p))return DENIED;
        var s=p.getServer();var states=KingdomStateData.get(s);var ops=KingdomStateOperations.get(s);var o=states.obligation(id);var sh=ops.shipment(id);
        if(o==null||!open(o)||sh==null||!sh.dispatched()||sh.delivered()||!p.getUUID().equals(sh.carrier()))return DENIED;
        var vault=bank(p,sh.destination());if(vault==null)return "Подойдите к банку получателя.";
        MinecartChest cart=null;
        if(sh.cart()!=null){
            var entity=p.serverLevel().getEntity(sh.cart());
            if(!(entity instanceof MinecartChest c)||c.distanceToSqr(p)>25||!c.getPersistentData().hasUUID("KingdomTributeShipment")||!id.equals(c.getPersistentData().getUUID("KingdomTributeShipment")))
                return "Доставьте тот же обоз к банку получателя.";
            cart=c;
            if(!KingdomPhysicalCash.move(cart,vault,o.copper()))return "В обозе недостаточно монет или нет места в хранилище.";
        }else if(!KingdomPhysicalCash.deposit(p,vault,o.copper()))return "Недостаточно монет в кошельке или места в хранилище.";
        if(!KingdomCivicsData.get(s).creditTownBankFunds(sh.destination(),o.copper())){
            boolean restored=cart==null?KingdomPhysicalCash.withdraw(p,vault,o.copper()):KingdomPhysicalCash.move(vault,cart,o.copper());
            if(!restored)throw new IllegalStateException("Delivery compensation failed");return DENIED;
        }
        if(cart!=null)cart.getPersistentData().remove("KingdomTributeShipment");
        states.closeObligation(id,ObligationStatus.PAID);ops.put(new Shipment(id,sh.carrier(),sh.source(),sh.destination(),sh.cart(),true,true));
        if(o.kind()==ObligationKind.TRIBUTE){
            ru.projectkingdom.quest.AvalonQuestHooks.recordVerified(p,ru.projectkingdom.quest.AvalonQuestHooks.Fact.TRIBUTE_RECEIVED);
            var city=KingdomCivicsData.get(s).townById(o.debtor());if(city!=null)
                ru.projectkingdom.quest.AvalonQuestHooks.recordVerified(s,city.mayor(),ru.projectkingdom.quest.AvalonQuestHooks.Fact.TRIBUTE_RECEIVED);
        }
        return "Дань доставлена и зачислена в казну.";
    }
}
