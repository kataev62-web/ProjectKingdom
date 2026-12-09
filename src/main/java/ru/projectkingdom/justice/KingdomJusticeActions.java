package ru.projectkingdom.justice;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import ru.projectkingdom.administration.*;
import ru.projectkingdom.npc.*;

/** Server-authoritative operations reached only through an active municipal block. */
public final class KingdomJusticeActions {
    private KingdomJusticeActions(){}
    public static boolean service(AdministrativeKind kind){
        return kind==AdministrativeKind.COURT||kind==AdministrativeKind.PRISON||kind==AdministrativeKind.GUARD_ADMINISTRATION;
    }
    public static String status(JusticeCase.Status status){
        return switch(status){case OPEN->"открыто";case HEARING->"слушание";case DECIDED->"решение";case CLOSED->"закрыто";};
    }
    private static void say(ServerPlayer p,String message){p.sendSystemMessage(Component.literal("[Правосудие] "+message));}
    private static UUID uuid(String value){return UUID.fromString(value);}
    public static void handle(ServerPlayer player,AdministrativeCoreMenu menu,String raw){
        if(!service(menu.kind())||!menu.stillValid(player))return;
        var city=KingdomCivicsData.get(player.getServer());var town=city.townById(menu.townId());
        if(town==null)return;
        var data=KingdomAdministrationData.get(player.getServer());UUID actor=player.getUUID(),id=town.id();
        var roles=data.roles(id,actor);
        boolean manager=AdministrativePermissionService.mayManage(actor,data.founder(id),town.mayor(),roles,menu.kind());
        String[] parts=raw==null?new String[0]:raw.strip().split(" +",4);
        if(parts.length==0||raw==null||raw.length()>96||raw.indexOf('§')>=0||raw.chars().anyMatch(Character::isISOControl))return;
        try{
            switch(parts[0]){
                case "репутация" -> {say(player,McaJusticeBridge.status(player));say(player,McaJusticeBridge.reputation(player));}
                case "дела" -> {
                    int page=parts.length>1?Integer.parseInt(parts[1]):0;
                    if(page<0)return;
                    for(var c:data.justiceCases(id,page,8))if(manager||actor.equals(c.defendant())||actor.equals(c.complainant()))
                        say(player,c.id()+" | "+status(c.status())+" | "+c.summary()+" | "+c.decision()+" | остаток: "+c.fineCopper()+" мед.");
                    for(var ref:JusticeEvidenceData.get(player.getServer()).page(id,page))if(manager||actor.equals(ref.defendant()))
                        say(player,ref.id()+" | "+McaJusticeBridge.record(player.getServer(),ref.id()));
                }
                case "оплата", "взыскать" -> {
                    if(menu.kind()!=AdministrativeKind.COURT||parts.length!=2)return;
                    var c=data.justiceCase(id,uuid(parts[1]));
                    if(c==null||c.status()!=JusticeCase.Status.DECIDED||c.fineCopper()<=0)return;
                    ServerPlayer payer=player;
                    if(parts[0].equals("взыскать")){
                        if(!manager||!actor.equals(c.judge()))return;
                        payer=player.getServer().getPlayerList().getPlayer(c.defendant());
                        if(payer==null||payer.serverLevel()!=player.serverLevel()||payer.distanceToSqr(player)>16)return;
                    }else if(!c.defendant().equals(actor))return;
                    long amount=c.fineCopper();
                    var vault=KingdomPhysicalCash.townVault(player,id,AdministrativeBindingRole.BANK_VAULT);
                    if(vault==null||KingdomBankData.freePhysicalCopper(KingdomPhysicalCash.value(vault),data.bankReserve(id),data.treasuryReserve(id),data.heldExpansionProceeds(id))<0||town.treasury()>Long.MAX_VALUE-amount||data.treasuryReserve(id)>Long.MAX_VALUE-amount
                            ||!KingdomPhysicalCash.deposit(payer,vault,amount)){say(player,"Нет монет или доступного банковского сейфа.");return;}
                    if(!city.creditTownBankFunds(id,amount)){
                        if(!KingdomPhysicalCash.withdraw(payer,vault,amount))throw new IllegalStateException("Fine compensation failed");
                        say(player,"Казна недоступна.");return;
                    }
                    if(!data.settleJusticeFine(id,c.id(),payer.getUUID(),amount))throw new IllegalStateException("Fine ledger changed during payment");
                    say(player,"Штраф оплачен реальными монетами.");
                    if(payer!=player)say(payer,"Монеты взысканы по решению суда "+c.id());
                }
                case "назначить" -> {
                    if(!manager||menu.kind()!=AdministrativeKind.COURT||parts.length!=3)return;
                    say(player,data.assignCaseJudge(id,actor,town.mayor(),roles,uuid(parts[1]),uuid(parts[2]))?"Судья назначен.":"Назначение отклонено.");
                }
                case "решение" -> {
                    if(!manager||menu.kind()!=AdministrativeKind.COURT||parts.length!=4)return;
                    say(player,data.decideCase(id,actor,town.mayor(),roles,uuid(parts[1]),parts[3],Long.parseLong(parts[2]))?"Решение внесено.":"Решение отклонено.");
                }
                case "срок" -> {
                    if(!manager||menu.kind()!=AdministrativeKind.COURT||parts.length!=3)return;
                    var c=data.justiceCase(id,uuid(parts[1]));if(c==null)return;
                    long minutes=Long.parseLong(parts[2]);if(minutes<1||minutes>43200)return;
                    var target=player.getServer().getPlayerList().getPlayer(c.defendant());
                    if(target==null||McaJusticeBridge.custody(target)){say(player,"Подсудимый недоступен или уже под стражей MCA.");return;}
                    for(var cell:data.containerBindings(id,AdministrativeBindingRole.PRISON_CELL)){
                        var level=JusticeRuntime.level(player.getServer(),cell.dimension());
                        if(level==null||!JusticeRuntime.safeCell(level,BlockPos.of(cell.packedPos())))continue;
                        long now=player.getServer().overworld().getGameTime();
                        if(data.sentence(id,actor,town.mayor(),roles,c.defendant(),c.id(),cell.dimension(),cell.packedPos(),now,now+minutes*1200,"Решение суда")){
                            say(player,"Срок назначен.");return;
                        }
                    }
                    say(player,"Нет безопасной камеры или полномочий.");
                }
                case "розыск" -> {
                    if(!manager||menu.kind()!=AdministrativeKind.GUARD_ADMINISTRATION||parts.length!=2)return;
                    var c=data.justiceCase(id,uuid(parts[1]));if(c==null||c.status()!=JusticeCase.Status.DECIDED||data.hasSentence(id,c.id()))return;
                    say(player,data.issueWarrant(id,actor,town.mayor(),roles,c.defendant(),c.id(),"Решение суда",player.level().getGameTime())?"Ордер зарегистрирован.":"Ордер уже есть.");
                }
                case "страж" -> {
                    if(!manager||menu.kind()!=AdministrativeKind.GUARD_ADMINISTRATION||parts.length!=2)return;
                    var guard=parts[1].equals("ближайший")?player.serverLevel().getEntitiesOfClass(net.minecraft.world.entity.animal.IronGolem.class,player.getBoundingBox().inflate(8)).stream()
                            .min(Comparator.comparingDouble(e->e.distanceToSqr(player))).orElse(null):player.serverLevel().getEntity(uuid(parts[1]));
                    if(!(guard instanceof net.minecraft.world.entity.animal.IronGolem)||guard.distanceToSqr(player)>64
                            ||city.plot(player.serverLevel(),guard.blockPosition())==null||city.plot(player.serverLevel(),guard.blockPosition()).zone()==KingdomCivicsData.Zone.MILITARY
                            ||!id.equals(city.townAt(player.serverLevel(),guard.blockPosition())==null?null:city.townAt(player.serverLevel(),guard.blockPosition()).id()))return;
                    int x=guard.blockPosition().getX()>>4,z=guard.blockPosition().getZ()>>4;
                    say(player,data.registerGuard(id,actor,town.mayor(),roles,new GuardRecord(guard.getUUID(),id,guard.getUUID(),"Городской страж",player.serverLevel().dimension().location().toString(),x,z,x,z,true))?"Страж назначен.":"Страж уже зарегистрирован.");
                }
                case "стражи" -> {
                    if(!manager||menu.kind()!=AdministrativeKind.GUARD_ADMINISTRATION)return;
                    int page=parts.length>1?Integer.parseInt(parts[1]):0;
                    for(var guard:data.guards(id,page,8))say(player,guard.id()+" | "+guard.name()+" | "+(guard.active()?"на службе":"снят"));
                    for(var w:data.wantedEntries(id,page,8))say(player,"Розыск: "+w.target()+" | дело "+w.caseId());
                }
                case "снять" -> {
                    if(!manager||menu.kind()!=AdministrativeKind.GUARD_ADMINISTRATION||parts.length!=2)return;
                    say(player,data.deactivateGuard(id,actor,town.mayor(),roles,uuid(parts[1]))?"Страж снят.":"Страж не найден.");
                }
                default -> say(player,"дела [страница], репутация, оплата UUID, взыскать UUID, назначить UUID UUID, решение UUID сумма текст, срок UUID минуты, розыск UUID, страж ближайший, стражи [страница], снять UUID");
            }
        }catch(IllegalArgumentException failure){say(player,"Неверный формат команды.");}
    }
}
