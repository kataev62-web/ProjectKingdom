package ru.projectkingdom.state;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import ru.projectkingdom.npc.*;
import static ru.projectkingdom.state.KingdomStateData.*;
import static ru.projectkingdom.state.KingdomStateOperations.*;

public final class KingdomStatePanel {
    private KingdomStatePanel(){}
    public enum Tab {
        GOVERNMENT("Управление"), TOWNS("Поселения"), TREASURY("Казна"), DIPLOMACY("Дипломатия"), ARMY("Армия"), WARS("Войны и договоры");
        public final String title;Tab(String t){title=t;}
    }
    public enum Action {
        FOUND(Tab.GOVERNMENT,"Основать: название"), RENAME(Tab.GOVERNMENT,"Переименовать: название"),
        GRANT(Tab.GOVERNMENT,"Гражданство: игрок"), REVOKE(Tab.GOVERNMENT,"Отозвать: игрок"), POWER(Tab.GOVERNMENT,"Передать власть: игрок"),
        APPOINT(Tab.GOVERNMENT,"Назначить: игрок, должность"), DISMISS(Tab.GOVERNMENT,"Уволить: должность"),
        COAT(Tab.GOVERNMENT,"Герб: название"), LAW(Tab.GOVERNMENT,"Закон: значение, тип закона"),
        INVITE(Tab.TOWNS,"Пригласить: город"), JOIN(Tab.TOWNS,"Принять: приглашение"), DECLINE_JOIN(Tab.TOWNS,"Отклонить: приглашение"),
        LEAVE(Tab.TOWNS,"Отделить: город"), CAPITAL(Tab.TOWNS,"Столица: город"),
        RATE(Tab.TREASURY,"Ставка налога: промилле"), TAX(Tab.TREASURY,"Начислить налог: город, способ"),
        TRIBUTE(Tab.TREASURY,"Начислить дань: город, сумма, способ"), APPROVE(Tab.TREASURY,"Разрешить сбор: долг"),
        DISPATCH(Tab.TREASURY,"Получить монеты: долг"), DELIVER(Tab.TREASURY,"Доставить монеты: долг"),
        NEUTRAL(Tab.DIPLOMACY,"Нейтралитет: страна"), TRADE(Tab.DIPLOMACY,"Торговля: страна"), ALLY(Tab.DIPLOMACY,"Союз: страна"),
        WAR(Tab.DIPLOMACY,"Объявить войну: страна"), ARMISTICE(Tab.DIPLOMACY,"Перемирие: страна"),
        PEACE(Tab.WARS,"Мир: страна, уступаемый город (цель 2), сумма"), ACCEPT(Tab.WARS,"Подписать: договор"), REJECT(Tab.WARS,"Отклонить: договор"),
        CREATE_ARMY(Tab.ARMY,"Создать армию: название"), CREATE_REGIMENT(Tab.ARMY,"Создать полк: армия, название"),
        COMMANDER(Tab.ARMY,"Командующий: армия/полк, игрок (цель 2)"), ENROLL(Tab.ARMY,"Зачислить: полк, игрок (цель 2)"),
        WAGE(Tab.ARMY,"Жалование: полк, сумма"), CLAIM(Tab.ARMY,"Получить жалование"), ORDER(Tab.ARMY,"Приказ: полк, тип"),
        SUPPLY(Tab.ARMY,"Склад: полк, координаты x y z"),
        REPORT_BATTLE(Tab.WARS,"Рапорт: армия, враг (цель 2), текст"),
        REPORT_LOSS(Tab.WARS,"Потеря: воин, враг (цель 2), текст"),
        REPORT_PRISONER(Tab.WARS,"Плен: воин, враг (цель 2), текст"),
        REPORT_OCCUPATION(Tab.WARS,"Захват: армия, город (цель 2), текст"),
        RELEASE_PRISONER(Tab.WARS,"Возвращённый пленный: воин");
        public final Tab tab;public final String title;Action(Tab tab,String title){this.tab=tab;this.title=title;}
        public List<String> options(){return switch(this){
            case APPOINT,DISMISS->Arrays.stream(Office.values()).map(Office::title).toList();
            case TAX,TRIBUTE->Arrays.stream(Delivery.values()).map(Delivery::title).toList();
            case LAW->Arrays.stream(KingdomStateLaws.Law.values()).map(KingdomStateLaws.Law::title).toList();
            case ORDER->List.of("Стоять","Следовать","Патруль","Оборона","Атака");
            default->List.of("—");};}
    }
    public record Row(UUID id,String title,String detail){}
    static UUID stateOf(ServerPlayer p){
        var id=KingdomGovernanceApi.stateOf(p.getServer(),p.getUUID());
        return KingdomStateData.get(p.getServer()).stateById(id)==null?null:id;
    }
    static String playerName(ServerPlayer p,UUID id){
        if(id==null)return "—";var profile=p.getServer().getProfileCache();return profile==null?id.toString():profile.get(id).map(x->x.getName()).orElse(id.toString());
    }
    static String stateName(KingdomStateData d,UUID id){var state=d.stateById(id);return state==null?"—":state.name();}
    static String cityName(KingdomCivicsData d,UUID id){var city=d.townById(id);return city==null?"—":city.name();}
    static String date(long millis){return java.time.format.DateTimeFormatter.ofPattern("dd.MM.uuuu HH:mm 'UTC'")
            .withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.ofEpochMilli(millis));}
    static String decision(Decision d){return switch(d){case PENDING->"Ожидает ответа";case ACCEPTED->"Принято";case REJECTED->"Отклонено";};}
    static List<Row> rows(ServerPlayer p,Tab tab,UUID state){
        var s=p.getServer();var d=KingdomStateData.get(s);var ops=KingdomStateOperations.get(s);var civics=KingdomCivicsData.get(s);var rows=new ArrayList<Row>();
        switch(tab){
            case GOVERNMENT->{
                if(state!=null){
                    var st=d.stateById(state);rows.add(new Row(st.id(),st.name(),"Правитель: "+playerName(p,st.ruler())+" | Столица: "+cityName(civics,st.capitalTown())));
                    for(var o:d.offices(state))rows.add(new Row(o.holder(),o.office().title()+": "+playerName(p,o.holder()),"Должность"));
                    for(var l:KingdomStateLaws.Law.values())rows.add(new Row(st.id(),l.title(),d.lawValue(state,l)));
                }
                addPlayers(p,state,rows,d);
            }
            case TOWNS->{
                for(var t:civics.towns())rows.add(new Row(t.id(),t.name(),"Государство: "+stateName(d,t.nation())+" | мэр: "+playerName(p,t.mayor())));
                for(var i:ops.invitations()){var town=civics.townById(i.town());if(Objects.equals(state,i.state())||town!=null&&town.mayor().equals(p.getUUID()))rows.add(new Row(i.id(),"Приглашение: "+cityName(civics,i.town()),stateName(d,i.state())+" | "+decision(i.decision())));}
            }
            case TREASURY->{
                var st=d.stateById(state);
                if(st!=null){var city=civics.townById(st.capitalTown());rows.add(new Row(st.capitalTown(),"Казна столицы", (city==null?0:city.treasury())+" мед. | налог "+d.lawValue(state,KingdomStateLaws.Law.TAXATION)+"‰"));}
                for(var t:civics.towns())if(state!=null&&state.equals(t.nation()))rows.add(new Row(t.id(),t.name(),"Казна: "+t.treasury()+" мед."));
                for(var o:d.obligations()){
                    var t=civics.townById(o.debtor());var sh=ops.shipment(o.id());
                    if(!Objects.equals(state,o.stateId())&&(t==null||!t.mayor().equals(p.getUUID()))&&(sh==null||!sh.carrier().equals(p.getUUID())))continue;
                    String status=switch(o.status()){case OPEN->"Открыто";case OVERDUE->"Просрочено";case PAID->"Оплачено";case CANCELLED->"Отменено";};
                    rows.add(new Row(o.id(),o.kind().title()+": "+cityName(civics,o.debtor()),o.copper()+" мед. | "+status+" | "+o.delivery().title()+(sh!=null&&sh.dispatched()&&!sh.delivered()?" | В пути":"")));
                }
            }
            case DIPLOMACY,WARS->{
                for(var st:d.states())if(!st.id().equals(state))rows.add(new Row(st.id(),st.name(),state==null?"Государство":KingdomStateGovernment.relationTitle(d.relationKind(state,st.id()))));
                if(tab==Tab.WARS){
                    for(var t:civics.towns())if(state!=null&&(state.equals(t.nation())||d.relationKind(state,t.nation())==Relation.WAR))
                        rows.add(new Row(t.id(),"Город: "+t.name(),"Государство: "+stateName(d,t.nation())));
                    for(var army:ops.armies())if(Objects.equals(state,army.state())){
                        rows.add(new Row(army.id(),"Армия: "+army.name(),"Для военного рапорта"));
                        for(var r:ops.regiments())if(army.id().equals(r.army()))
                            for(var soldier:ops.soldiers())if(r.id().equals(soldier.regiment()))
                                rows.add(new Row(soldier.player(),"Воин: "+playerName(p,soldier.player()),soldier.lost()?"Потеря":soldier.prisoner()?"В плену":"В строю"));
                    }
                    for(var t:ops.treaties())if(Objects.equals(state,t.from())||Objects.equals(state,t.to())){
                        rows.add(new Row(t.id(),stateName(d,t.from())+" → "+stateName(d,t.to()),KingdomStateGovernment.relationTitle(t.after())+" | "+decision(t.decision())+" | "+t.reparations()+" мед. | "+cityName(civics,t.cession())));
                    }
                    for(var b:ops.battles()){
                        var a=ops.army(b.army());if(a!=null&&(Objects.equals(state,a.state())||Objects.equals(state,b.enemy())))rows.add(new Row(b.id(),"Сражение: "+b.description(),"Потери: "+b.losses().size()+" | Пленные: "+b.prisoners().size()+" | "+cityName(civics,b.occupiedTown())+" | "+date(b.time())));
                    }
                }
            }
            case ARMY->{
                for(var a:ops.armies())if(Objects.equals(state,a.state())){
                    rows.add(new Row(a.id(),"Армия: "+a.name(),"Командующий: "+playerName(p,a.commander())));
                    for(var r:ops.regiments())if(a.id().equals(r.army())){
                        var stock=KingdomMilitaryApi.stock(s,r.id());var order=KingdomArmyData.get(s).all().stream().filter(u->u.id().equals(r.id())).findFirst();
                        rows.add(new Row(r.id(),"Полк: "+r.name(),"Воинов: "+ops.strength(r.id())+" | "+r.wage()+" мед./сут. | Запасы: "+stock.values().stream().mapToInt(Integer::intValue).sum()+" | "+order.map(u->List.of("Стоять","Следовать","Патруль","Оборона","Атака").get(u.order().ordinal())).orElse("—")));
                        for(var entry:stock.entrySet())rows.add(new Row(r.id(),"Снабжение: "+entry.getKey(),entry.getValue()+" шт."));
                        for(var soldier:ops.soldiers())if(r.id().equals(soldier.regiment()))rows.add(new Row(soldier.player(),"Воин: "+playerName(p,soldier.player()),soldier.lost()?"Потеря":soldier.prisoner()?"В плену":"В строю"));
                    }
                }addPlayers(p,state,rows,d);
            }
        }return rows;
    }
    private static void addPlayers(ServerPlayer p,UUID state,List<Row> rows,KingdomStateData d){
        Set<UUID> players=new LinkedHashSet<>();
        if(state!=null)for(var c:d.citizens(state))players.add(c.player());
        for(var online:p.getServer().getPlayerList().getPlayers())players.add(online.getUUID());
        for(var id:players)rows.add(new Row(id,"Игрок: "+playerName(p,id),state!=null&&d.isCitizen(state,id)?"Гражданин":"Не гражданин"));
    }
    private static String lawInput(String value){
        return switch(value.strip().toLowerCase(Locale.ROOT)){
            case "открыто","открытый"->"OPEN";case "закрыто","закрытый"->"CLOSED";
            case "ограничено"->"RESTRICTED";case "по должности"->"BY_OFFICE";
            case "только правитель"->"RULER_ONLY";case "делегировано"->"DELEGATED";case "по полномочиям"->"OFFICE_ONLY";
            case "строго"->"STRICT";case "стандартно"->"STANDARD";default->value;};
    }
    static String execute(ServerPlayer p,Tab tab,Action a,UUID state,UUID id,UUID second,String input,int option){
        if(a==null||a.tab!=tab||option<0||option>=a.options().size())return KingdomStateGovernment.DENIED;
        try{
            return switch(a){
                case FOUND->KingdomStateService.foundState(p,input).message();
                case RENAME->KingdomStateService.renameState(p,state,input).message();
                case GRANT->KingdomStateService.grantCitizenship(p,state,id).message();
                case REVOKE->KingdomStateService.revokeCitizenship(p,state,id).message();
                case POWER->KingdomStateService.transferPower(p,state,id).message();
                case APPOINT->KingdomStateService.appoint(p,state,Office.values()[option],id).message();
                case DISMISS->KingdomStateService.dismiss(p,state,Office.values()[option]).message();
                case COAT->KingdomStateService.setCoatOfArms(p,state,input).message();
                case LAW->KingdomStateService.setLaw(p,state,KingdomStateLaws.Law.values()[option],lawInput(input)).message();
                case INVITE->KingdomStateGovernment.invite(p,state,id);
                case JOIN->KingdomStateGovernment.join(p,id,true);
                case DECLINE_JOIN->KingdomStateGovernment.join(p,id,false);
                case LEAVE->KingdomStateService.detachTown(p,state,id).message();
                case CAPITAL->KingdomStateService.setCapital(p,state,id).message();
                case RATE->KingdomStateGovernment.setTaxRate(p,state,input);
                case TAX->KingdomStateGovernment.assess(p,state,id,true,0,Delivery.values()[option]);
                case TRIBUTE->KingdomStateGovernment.assess(p,state,id,false,Long.parseLong(input),Delivery.values()[option]);
                case APPROVE->KingdomStateGovernment.approveCollector(p,id);
                case DISPATCH->KingdomStateGovernment.dispatch(p,id);
                case DELIVER->KingdomStateGovernment.deliver(p,id);
                case NEUTRAL,TRADE,ALLY,WAR,ARMISTICE->KingdomStateGovernment.propose(p,state,id,Relation.valueOf(a.name()),0,null);
                case PEACE->KingdomStateGovernment.propose(p,state,id,Relation.NEUTRAL,input.isBlank()?0:Long.parseLong(input),second);
                case ACCEPT->KingdomStateGovernment.decide(p,id,true);
                case REJECT->KingdomStateGovernment.decide(p,id,false);
                case CREATE_ARMY->KingdomMilitaryApi.createArmy(p,state,input);
                case CREATE_REGIMENT->KingdomMilitaryApi.createRegiment(p,id,input);
                case COMMANDER->KingdomMilitaryApi.appoint(p,id,second);
                case ENROLL->KingdomMilitaryApi.enroll(p,id,second);
                case WAGE->KingdomMilitaryApi.wage(p,id,Long.parseLong(input));
                case CLAIM->KingdomMilitaryApi.claimWage(p);
                case ORDER->KingdomMilitaryApi.order(p,id,KingdomArmyData.Order.values()[option]);
                case REPORT_BATTLE->KingdomMilitaryApi.report(p,id,second,input,0);
                case REPORT_LOSS->KingdomMilitaryApi.report(p,id,second,input,1);
                case REPORT_PRISONER->KingdomMilitaryApi.report(p,id,second,input,2);
                case REPORT_OCCUPATION->KingdomMilitaryApi.report(p,id,second,input,3);
                case RELEASE_PRISONER->KingdomMilitaryApi.releaseReportedPrisoner(p,id);
                case SUPPLY->{String[] xyz=input.strip().split("\\s+");if(xyz.length!=3)yield "Укажите три координаты через пробел.";yield KingdomMilitaryApi.bindSupply(p,id,new BlockPos(Integer.parseInt(xyz[0]),Integer.parseInt(xyz[1]),Integer.parseInt(xyz[2])));}
            };
        }catch(IllegalArgumentException e){return "Неверное значение.";}
    }
}
