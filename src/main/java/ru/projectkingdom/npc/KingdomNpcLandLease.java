package ru.projectkingdom.npc;

import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import ru.projectkingdom.administration.AdministrativeKind;
import ru.projectkingdom.administration.AdministrativePermissionService;
import ru.projectkingdom.administration.KingdomAdministrationData;

/**
 * A resident NPC can rent a parcel of its own city.
 *
 * <p>The city pays the nominal rent from its treasury, so the NPC receives real
 * land rights: the plot of the city lists the NPC as the tenant and the NPC may
 * build and work there. No money is created: the treasury is debited and the
 * contract is written only after that debit succeeded.
 */
public final class KingdomNpcLandLease {
    /** A symbolic city rent for a resident: one copper coin from the treasury. */
    public static final long RESIDENT_RENT=1L;
    public static final long DURATION_MS=7L*24*60*60*1000;

    private KingdomNpcLandLease(){}

    /** True when the identity is a registered resident NPC of the city. */
    public static boolean isResidentNpc(ServerPlayer actor,UUID townId,UUID npcId){
        if(actor==null||townId==null||npcId==null)return false;
        var civics=KingdomCivicsData.get(actor.getServer());
        if(!civics.isMember(townId,npcId))return false;
        return KingdomNpcData.get(actor.getServer()).workers.values().stream()
                .anyMatch(worker->npcId.equals(worker.entityId));
    }

    /** The city leases one of its parcels to a resident NPC. */
    public static boolean leaseToResident(ServerPlayer actor,UUID townId,String dimension,
                                           int x,int z,UUID npcId){
        if(actor==null||townId==null||npcId==null||dimension==null)return false;
        var civics=KingdomCivicsData.get(actor.getServer());
        var town=civics.townById(townId);
        if(town==null)return false;
        var plot=civics.plot(dimension,x,z);
        if(plot==null||!townId.equals(plot.town()))return false;
        if(!isResidentNpc(actor,townId,npcId))return false;
        var admin=KingdomAdministrationData.get(actor.getServer());
        if(!AdministrativePermissionService.mayManage(actor.getUUID(),admin.founder(townId),town.mayor(),
                admin.roles(townId,actor.getUUID()),AdministrativeKind.LAND_OFFICE))return false;
        UUID owner=civics.plotOwner(dimension,x,z);
        // Only the parcels of the city itself can be rented to a resident.
        if(owner==null||!owner.equals(town.mayor()))return false;
        if(civics.leaseContract(dimension,x,z)!=null)return false;
        if(civics.leaseOffer(dimension,x,z)!=null)return false;
        if(!civics.payTownObligation(townId,RESIDENT_RENT))return false;
        long now=System.currentTimeMillis();
        if(!civics.offerLease(owner,dimension,x,z,RESIDENT_RENT,DURATION_MS)
                ||!civics.acceptLease(npcId,dimension,x,z,now)){
            civics.refundTown(townId,RESIDENT_RENT);
            return false;
        }
        return true;
    }

    /** Human readable reason of a refused resident lease. */
    public static String refusal(ServerPlayer actor,UUID townId,UUID npcId){
        if(actor==null||townId==null)return "Город не найден.";
        var civics=KingdomCivicsData.get(actor.getServer());
        var town=civics.townById(townId);
        if(town==null)return "Город не найден.";
        if(!isResidentNpc(actor,townId,npcId))return "Этот житель не является NPC вашего города.";
        var admin=KingdomAdministrationData.get(actor.getServer());
        if(!AdministrativePermissionService.mayManage(actor.getUUID(),admin.founder(townId),town.mayor(),
                admin.roles(townId,actor.getUUID()),AdministrativeKind.LAND_OFFICE))
            return "Нужны полномочия земельного управляющего.";
        if(town.treasury()<RESIDENT_RENT)return "В казне нет 1 медной монеты на аренду жителя.";
        return "Участок занят или не принадлежит городу.";
    }
}
