package ru.projectkingdom.state;

import java.util.UUID;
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
 * <p>Исключения для официальных войн, осад и предусмотренных преступлений не
 * утверждены: здесь только интерфейс, который их подключит. По умолчанию
 * исключением считается объявленная война между государствами.
 */
public final class KingdomTerritorySafety {
    private KingdomTerritorySafety() {}

    /** Источник исключений из мирного режима. */
    public interface ExceptionSource {
        /** Разрешён ли враждебный спавн в этой точке. */
        boolean allowsHostileSpawn(ServerLevel level, BlockPos pos);
        /** Разрешено ли нападение на указанную цель. */
        boolean allowsAttack(ServerLevel level, Entity target);
    }

    /** Исключение по войне между государствами. */
    private static final ExceptionSource DEFAULT = new ExceptionSource() {
        @Override
        public boolean allowsHostileSpawn(ServerLevel level, BlockPos pos) {
            return inWarZone(level, pos);
        }

        @Override
        public boolean allowsAttack(ServerLevel level, Entity target) {
            return inWarZone(level, posOf(target));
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
        if (level == null || target == null) return false;
        if (!inPeaceTerritory(level, posOf(target))) return false;
        boolean protected_ = target instanceof Player || target instanceof Villager;
        if (!protected_) return false;
        return !exceptions.allowsAttack(level, target);
    }

    /** Находится ли точка в зоне объявленной войны. */
    public static boolean inWarZone(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) return false;
        var civics = KingdomCivicsData.get(level.getServer());
        var plot = civics.plot(level, pos);
        if (plot == null) return false;
        var town = civics.townById(plot.town());
        if (town == null || town.nation() == null) return false;
        var states = KingdomStateData.get(level.getServer());
        for (var other : states.states()) {
            if (other.id().equals(town.nation())) continue;
            if (states.relationKind(town.nation(), other.id()) == KingdomStateData.Relation.WAR)
                return true;
        }
        return false;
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
