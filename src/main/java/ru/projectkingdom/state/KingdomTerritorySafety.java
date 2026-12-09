package ru.projectkingdom.state;

import java.util.UUID;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.WaterAnimal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import ru.projectkingdom.npc.KingdomCivicsData;

/**
 * Безопасность городской территории в мирное время.
 *
 * <p>Внутри территории города запрещён естественный спавн враждебных мобов и
 * нападения на игроков и мирных жителей. Нападения на домашних животных и
 * хозяйственный забой скота остаются разрешёнными.
 *
 * <p>Военное исключение для атак применяется только к игроку, чьё гражданство
 * или поселение подтверждает сторону, находящуюся в войне с государством цели.
 * Одна лишь война не открывает для атак города, а осадный спавн требует
 * отдельного источника, знающего конкретную активную осаду.
 */
public final class KingdomTerritorySafety {
    private KingdomTerritorySafety() {}

    /** Источник исключений из мирного режима. */
    public interface ExceptionSource {
        /** Разрешён ли враждебный спавн в этой точке. */
        boolean allowsHostileSpawn(ServerLevel level, BlockPos pos);
        /** Разрешено ли нападение на указанную цель. */
        boolean allowsAttack(ServerLevel level, Entity target);

        /** Разрешено ли именно этому нападающему атаковать цель. */
        default boolean allowsAttack(ServerLevel level, Entity attacker, Entity target) {
            return allowsAttack(level, target);
        }
    }

    /** Исключение по войне между государствами. */
    private static final ExceptionSource DEFAULT = new ExceptionSource() {
        @Override
        public boolean allowsHostileSpawn(ServerLevel level, BlockPos pos) {
            // Объявление войны само по себе не превращает все города в поле боя.
            // Разрешать осадный спавн должен отдельный источник, знающий активную осаду.
            return false;
        }

        @Override
        public boolean allowsAttack(ServerLevel level, Entity target) {
            return false;
        }

        @Override
        public boolean allowsAttack(ServerLevel level, Entity attacker, Entity target) {
            if (level == null || !(attacker instanceof Player player) || target == null) return false;
            UUID defendingState = stateAt(level, posOf(target));
            UUID attackingState = stateOf(level, player);
            return isEnemyCombatant(attackingState, defendingState,
                    (left, right) -> KingdomStateData.get(level.getServer()).relationKind(left, right)
                            == KingdomStateData.Relation.WAR);
        }
    };

    private static volatile ExceptionSource exceptions = DEFAULT;

    /** Подключение источника исключений (войны, осады, преступления). */
    public static void setExceptionSource(ExceptionSource source) {
        exceptions = source == null ? DEFAULT : source;
    }

    public static ExceptionSource exceptionSource() { return exceptions; }

    /** Находится ли точка на территории города. */
    public static boolean inPeaceTerritory(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) return false;
        var settings = KingdomSettlementGrowthSettings.get(level.getServer());
        if (!settings.peaceTerritory()) return false;
        var civics = KingdomCivicsData.get(level.getServer());
        return civics.plot(level, pos) != null;
    }

    /** Является ли моб враждебным для правил мира. */
    public static boolean hostile(MobKind kind) {
        return kind == MobKind.HOSTILE;
    }

    /** Разряды мобов, важные для правил территории. */
    public enum MobKind { HOSTILE, PASSIVE, NEUTRAL }

    /** Определяет разряд моба по классу сущности. */
    public static MobKind kindOf(Entity entity) {
        if (entity == null) return MobKind.NEUTRAL;
        if (entity instanceof Monster) return MobKind.HOSTILE;
        if (entity instanceof Animal || entity instanceof WaterAnimal) return MobKind.PASSIVE;
        return MobKind.NEUTRAL;
    }

    /**
     * Запрет враждебного спавна на мирной территории.
     *
     * @return true, если спавн должен быть запрещён
     */
    public static boolean denyHostileSpawn(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) return false;
        if (!inPeaceTerritory(level, pos)) return false;
        return !exceptions.allowsHostileSpawn(level, pos);
    }

    /**
     * Запрет нападения на игрока и на мирного жителя.
     *
     * <p>Домашние животные и скот не защищены: на них нападать можно.
     */
    public static boolean denyAttack(ServerLevel level, Entity target) {
        return denyAttack(level, null, target);
    }

    /** Нападение проверяет сторону, к которой действительно принадлежит нападающий. */
    public static boolean denyAttack(ServerLevel level, Entity attacker, Entity target) {
        if (level == null || target == null) return false;
        if (!inPeaceTerritory(level, posOf(target))) return false;
        boolean protected_ = target instanceof Player || target instanceof Villager;
        if (!protected_) return false;
        return !exceptions.allowsAttack(level, attacker, target);
    }

    /**
     * Legacy-проверка для интеграций. Связь между государствами не задаёт
     * боевую географию, поэтому сама по себе не создаёт «зону войны».
     * Используйте {@link #isEnemyCombatant(UUID, UUID, BiPredicate)} для проверки сторон.
     * @deprecated подключите источник конкретной осады/боевой зоны.
     */
    @Deprecated
    public static boolean inWarZone(ServerLevel level, BlockPos pos) {
        return false;
    }

    /** Чистая проверка участника войны, вынесенная для регрессионных тестов. */
    static boolean isEnemyCombatant(UUID attackerState, UUID defendingState,
                                    BiPredicate<UUID, UUID> atWar) {
        return attackerState != null && defendingState != null
                && !attackerState.equals(defendingState) && atWar != null
                && atWar.test(attackerState, defendingState);
    }

    private static UUID stateAt(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) return null;
        var plot = KingdomCivicsData.get(level.getServer()).plot(level, pos);
        if (plot == null) return null;
        var town = KingdomCivicsData.get(level.getServer()).townById(plot.town());
        return town == null ? null : town.nation();
    }

    private static UUID stateOf(ServerLevel level, Player player) {
        if (level == null || player == null) return null;
        var states = KingdomStateData.get(level.getServer());
        for (var state : states.states())
            if (states.isCitizen(state.id(), player.getUUID())) return state.id();
        var town = KingdomCivicsData.get(level.getServer()).townOf(player.getUUID());
        return town == null ? null : town.nation();
    }

    private static BlockPos posOf(Entity entity) {
        return entity == null ? null : entity.blockPosition();
    }

    /** Владелец территории точки — для интерфейсов и карт. */
    public static UUID ownerOf(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) return null;
        var civics = KingdomCivicsData.get(level.getServer());
        var plot = civics.plot(level, pos);
        if (plot == null) return null;
        var town = civics.townById(plot.town());
        return town == null ? null : town.mayor();
    }

    /** Мирный житель: житель, который не участвует в бою. */
    public static boolean peaceful(LivingEntity entity) {
        return entity instanceof Villager;
    }
}
