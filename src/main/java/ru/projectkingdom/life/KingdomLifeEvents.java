package ru.projectkingdom.life;

import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import ru.projectkingdom.npc.KingdomNpcMod;

/** Player-driven appointment of real residents to a life-service workplace. */
public final class KingdomLifeEvents {
    @SubscribeEvent
    public void appointResident(PlayerInteractEvent.EntityInteract event) {
        if (event.getHand() != net.minecraft.world.InteractionHand.MAIN_HAND
                || !event.getEntity().isShiftKeyDown()
                || !(event.getEntity() instanceof ServerPlayer owner)) return;
        if (event.getTarget() instanceof ServerPlayer patient) {
            KingdomLifeInstitutionEntity clinic = nearestClinic(owner, patient.blockPosition());
            if (clinic == null) return;
            clinic.treat(owner, patient);
            event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            event.setCanceled(true);
            return;
        }
        if (!(event.getTarget() instanceof Villager villager)) return;
        KingdomLifeInstitutionEntity facility = nearestOwned(owner, villager.blockPosition());
        if (facility == null) return;
        var worker = KingdomNpcMod.enrollResident(owner, villager);
        if (worker == null) {
            owner.sendSystemMessage(Component.literal("[Жизнь] Не удалось зарегистрировать жителя как работника."));
        } else {
            if (worker.employer != null && !worker.employer.equals(owner.getUUID())) {
                owner.sendSystemMessage(Component.literal("[Жизнь] Житель уже работает на другого работодателя."));
                event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
                event.setCanceled(true); return;
            }
            UUID previousEmployer = worker.employer;
            worker.employer = owner.getUUID();
            if (!facility.hireStaff(owner, villager, 25)) {
                worker.employer = previousEmployer;
                owner.sendSystemMessage(Component.literal("[Жизнь] Не удалось заключить трудовой договор. Проверьте занятость жителя и лимит рабочих мест."));
            } else {
                ru.projectkingdom.npc.KingdomNpcData.get(owner.getServer()).setDirty();
                owner.sendSystemMessage(Component.literal("[Жизнь] Житель назначен работником учреждения. Зарплата начисляется за подтверждённую работу и выплачивается настоящими монетами."));
            }
        }
        event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
        event.setCanceled(true);
    }
    private static KingdomLifeInstitutionEntity nearestClinic(ServerPlayer player, net.minecraft.core.BlockPos center) {
        var level = player.serverLevel();
        KingdomLifeInstitutionEntity nearest = null;
        double best = 12 * 12;
        var cursor = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int x=-12;x<=12;x++) for (int y=-6;y<=6;y++) for (int z=-12;z<=12;z++) {
            cursor.set(center.getX()+x,center.getY()+y,center.getZ()+z);
            if(!level.hasChunkAt(cursor)||!(level.getBlockEntity(cursor) instanceof KingdomLifeInstitutionEntity candidate)
                    ||candidate.kind()==KingdomLifeRegistry.Kind.TEMPLE)continue;
            double distance=cursor.distToCenterSqr(center.getX()+.5,center.getY()+.5,center.getZ()+.5);
            if(distance<best){best=distance;nearest=candidate;}
        }
        return nearest;
    }
    private static KingdomLifeInstitutionEntity nearestOwned(ServerPlayer owner, net.minecraft.core.BlockPos center) {
        var level = owner.serverLevel();
        KingdomLifeInstitutionEntity nearest = null;
        double best = 12 * 12;
        var cursor = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int x=-12;x<=12;x++) for (int y=-6;y<=6;y++) for (int z=-12;z<=12;z++) {
            cursor.set(center.getX()+x,center.getY()+y,center.getZ()+z);
            if(!level.hasChunkAt(cursor)||!(level.getBlockEntity(cursor) instanceof KingdomLifeInstitutionEntity candidate)
                    ||!candidate.canManage(owner))continue;
            double distance=cursor.distToCenterSqr(center.getX()+.5,center.getY()+.5,center.getZ()+.5);
            if(distance<best){best=distance;nearest=candidate;}
        }
        return nearest;
    }
}
