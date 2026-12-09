package ru.projectkingdom.state;

import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * Правила безопасности городской территории в мирное время.
 *
 * <p>Правила применяются только к территории города и только в мирное
 * время. Исключения для войн, осад и преступлений не утверждены и
 * подключаются через {@link KingdomTerritorySafety#setExceptionSource}.
 */
public final class KingdomTerritoryEvents {
    /** Враждебный моб не появляется на мирной территории города. */
    @SubscribeEvent
    public void onPositionCheck(MobSpawnEvent.PositionCheck event) {
        if (event.getEntity().level() instanceof net.minecraft.server.level.ServerLevel level
                && KingdomTerritorySafety.denyHostileSpawn(level,
                        event.getEntity().blockPosition()))
            event.setResult(MobSpawnEvent.Result.DENY);
    }

    /**
     * Нападения на игроков и мирных жителей на территории города запрещены.
     *
     * <p>Исключение войны учитывает фактическую сторону нападающего; нейтральные
     * игроки и сущности без подтверждённой принадлежности остаются под защитой.
     */
    @SubscribeEvent
    public void onAttack(LivingAttackEvent event) {
        var victim = event.getEntity();
        if (victim.level() instanceof net.minecraft.server.level.ServerLevel level
                && KingdomTerritorySafety.denyAttack(level, event.getSource().getEntity(), victim))
            event.setCanceled(true);
    }
}
