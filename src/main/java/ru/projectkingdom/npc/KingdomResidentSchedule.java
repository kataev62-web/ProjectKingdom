package ru.projectkingdom.npc;

import java.util.UUID;
import net.minecraft.server.MinecraftServer;

/** Individual MCA schedules govern MCA residents; the legacy clock is a vanilla fallback. */
public final class KingdomResidentSchedule {
    private KingdomResidentSchedule() {}

    /** Who owns the resident at this moment. */
    public enum Mode {
        /** The ordinary life of MCA: the schedule, the family, the bed. */
        MCA_LIFE,
        /** The work of the Kingdom: the contract, the tools, the goods. */
        KINGDOM_WORK,
        /** The rest of the Kingdom: the tavern, the meal, the bed. */
        KINGDOM_REST,
        /** Bounded safe exit before native rest; never permits production. */
        EVACUATING,
        /** A complex order of the planner. */
        PLAYER2_TASK,
        /** Danger: the resident may run away and must not be held. */
        EMERGENCY
    }

    /** The hour of the day in the ticks of Minecraft. */
    public static int tickOfHour(int hour) {
        int wrapped = ((hour - 6) % 24 + 24) % 24;
        return wrapped * 1000;
    }

    /** The hour of the day of a tick of Minecraft. */
    public static int hourOfTick(long dayTime) {
        int tick = (int) Math.floorMod(dayTime, 24000L);
        return (tick / 1000 + 6) % 24;
    }

    /**
     * The mode of a resident at the given time of the day.
     *
     * @param dayTime the time of the day in the ticks of Minecraft.
     * @param employed whether the resident has a contract of the Kingdom.
     * @param task whether a complex order of the planner is waiting.
     * @param emergency whether the resident is in danger.
     */
    public static Mode modeOf(long dayTime, boolean employed, boolean task, boolean emergency) {
        if (emergency) return Mode.EMERGENCY;
        int tick = (int) Math.floorMod(dayTime, 24000L);
        // 06:00-12:00: the work of the Kingdom.
        // A world whose clock stands in the morning must not stay idle: the
        // settlement works from the sunrise, as the village of Minecraft does.
        if (tick < tickOfHour(12)) return employed ? (task ? Mode.PLAYER2_TASK : Mode.KINGDOM_WORK) : Mode.MCA_LIFE;
        // 12:00-13:00: the rest.
        if (tick < tickOfHour(13)) return employed ? Mode.KINGDOM_REST : Mode.MCA_LIFE;
        // 13:00-18:00: the work of the Kingdom.
        if (tick < tickOfHour(18)) return employed ? (task ? Mode.PLAYER2_TASK : Mode.KINGDOM_WORK) : Mode.MCA_LIFE;
        // 18:00-06:00: the ordinary life of MCA, the sleep included.
        return Mode.MCA_LIFE;
    }

    /** Whether the Kingdom owns the navigation of the resident in this mode. */
    public static boolean kingdomOwns(Mode mode) {
        return mode == Mode.KINGDOM_WORK || mode == Mode.EVACUATING || mode == Mode.PLAYER2_TASK;
    }

    /** Whether the resident must work in this mode. */
    public static boolean working(Mode mode) {
        return mode == Mode.KINGDOM_WORK || mode == Mode.PLAYER2_TASK;
    }

    /**
     * Whether the resident leaves the rest of the Kingdom for its work.
     *
     * <p>The rest of the Kingdom ends when the resident wakes up and is no
     * longer tired. The contract and the working place stay untouched: only
     * the ownership of the resident changes.
     */
    public static boolean resumesWork(Mode previous, Mode current) {
        return previous == Mode.KINGDOM_REST && current == Mode.KINGDOM_WORK;
    }

    /**
     * Whether the resident may work right now.
     *
     * <p>Every production executor asks this question first: during the rest
     * of the Kingdom the resident only lives its ordinary life.
     */
    public static boolean working(net.minecraft.server.MinecraftServer server,
                                  KingdomNpcData.Worker worker) {
        if (server == null || worker == null) return false;
        return working(modeOf(server, worker.entityId, worker));
    }

    /** Whether the resident may do its ordinary life of MCA in this mode. */
    public static boolean mcaLife(Mode mode) {
        return mode == Mode.MCA_LIFE || mode == Mode.KINGDOM_REST || mode == Mode.EMERGENCY;
    }

    /**
     * The mode of a resident.
     *
     * <p>The contract of the Kingdom decides whether the resident works at
     * all, the planner decides whether a complex order waits and the danger
     * decides whether the resident may run away.
     */
    public static Mode modeOf(net.minecraft.server.MinecraftServer server, UUID resident,
                              KingdomNpcData.Worker worker) {
        if (server == null || worker == null) return Mode.MCA_LIFE;
        boolean employed = participatesInShift(worker.employer == null,
                "farmer".equals(worker.job) && KingdomNpcDuty.autonomousOrder(worker.order),
                !worker.contractPaused && worker.ageYears >= 18,
                KingdomNpcWorkday.employed(server, worker));
        // A complex order of the planner is a real task of the planner, not
        // the ordinary intention of looking for work.
        boolean task = worker != null && "PLAYER2_TASK".equals(worker.autonomousIntent);
        boolean emergency = worker.safety < 25;
        for (var level : server.getAllLevels()) {
            if (!level.dimension().location().toString().equals(worker.dimension)) continue;
            if (level.getEntity(resident) instanceof net.minecraft.world.entity.npc.Villager npc) {
                emergency |= threatened(npc);
                if (KingdomMcaAdapter.isResident(npc)) {
                    var nativeState = KingdomMcaSchedule.inspect(npc, npc.getBrain().getSchedule());
                    boolean kingdomWindow = working(modeOf(level.getDayTime(), true, false, false));
                    return mcaMode(nativeState, employed, task, emergency, npc.isSleeping(),
                        KingdomResidentRestController.requiresRest(worker),
                        KingdomResidentRestController.evacuating(resident), kingdomWindow);
                }
            }
            break;
        }
        return modeOf(server.overworld().getDayTime(), employed, task, emergency);
    }

    static Mode mcaMode(KingdomMcaSchedule.Snapshot state, boolean employed, boolean task,
                        boolean emergency, boolean sleeping, boolean tired, boolean evacuating) {
        return mcaMode(state, employed, task, emergency, sleeping, tired, evacuating, false);
    }

    /**
     * The mode of a resident of MCA.
     *
     * <p>The shift of the Kingdom owns the paid resident during its workday:
     * the private schedule of MCA never closes a signed contract. The player
     * keeps his own orders, the exhausted resident keeps his bed and the
     * danger always wins over both.
     */
    static Mode mcaMode(KingdomMcaSchedule.Snapshot state, boolean employed, boolean task,
                        boolean emergency, boolean sleeping, boolean tired, boolean evacuating,
                        boolean kingdomWindow) {
        if (emergency) return Mode.EMERGENCY;
        if (!state.controlsAvailable() || state.manualOverride()) return Mode.MCA_LIFE;
        if (evacuating && !sleeping) return Mode.EVACUATING;
        if (tired) return Mode.KINGDOM_REST;
        if (employed && kingdomWindow) return task ? Mode.PLAYER2_TASK : Mode.KINGDOM_WORK;
        if (sleeping) return Mode.KINGDOM_REST;
        if (!state.workAllowed()) return Mode.MCA_LIFE;
        return employed ? (task ? Mode.PLAYER2_TASK : Mode.KINGDOM_WORK) : Mode.MCA_LIFE;
    }

    /** Keep the existing independent crop worker without inventing an employment contract. */
    public static boolean participatesInShift(boolean independent, boolean independentCropOrder,
                                               boolean eligible, boolean contracted) {
        return eligible && (contracted || independent && independentCropOrder);
    }

    public static boolean threatened(net.minecraft.world.entity.npc.Villager npc) {
        // The collapse of the resident is a danger. The ordinary rest of
        // another mod is not: the shift of the Kingdom owns the paid resident.
        return ru.projectkingdom.npc.compat.TownsteadNpcCompatibility.collapsed(npc)
            || npc.isOnFire() || npc.isInWaterOrBubble() || npc.getLastHurtByMob() != null
            && npc.tickCount - npc.getLastHurtByMobTimestamp() < 100
            || npc.getBrain().isActive(net.minecraft.world.entity.schedule.Activity.PANIC)
            || npc.getBrain().isActive(net.minecraft.world.entity.schedule.Activity.HIDE)
            || npc.getBrain().isActive(net.minecraft.world.entity.schedule.Activity.RAID);
    }

    /** The same authority gate is used by every profession, builder and courier. */
    public static boolean mayProduce(net.minecraft.server.MinecraftServer server,
                                     KingdomNpcData.Worker worker) {
        return worker != null && !worker.inventoryRecoveryRequired
            && !KingdomNpcBagMenu.isOpen(worker.entityId)
            && working(modeOf(server, worker.entityId, worker));
    }

    /**
     * The reason of the mode of a resident, named in one line.
     *
     * <p>The ordinary life of MCA has several causes: an unreadable schedule,
     * the manual order of the player, the sleep of the resident or a day that
     * is not a working day. The worker must know which one it is.
     */
    public static String cause(MinecraftServer server, UUID resident, KingdomNpcData.Worker worker) {
        if (server == null || worker == null) return "нет данных о жителе";
        for (var level : server.getAllLevels()) {
            if (!level.dimension().location().toString().equals(worker.dimension)) continue;
            if (level.getEntity(resident) instanceof net.minecraft.world.entity.npc.Villager npc) {
                if (KingdomMcaAdapter.isResident(npc)) {
                    var state = KingdomMcaSchedule.inspect(npc, npc.getBrain().getSchedule());
                    if (!state.controlsAvailable()) return "график MCA не прочитан";
                    if (state.manualOverride()) return "ручной приказ MCA: движение "
                        + state.moveState() + ", дело " + state.chore();
                    if (npc.isSleeping()) return "житель спит";
                    if (KingdomResidentRestController.requiresRest(worker)) return "житель устал";
                    if (!state.workAllowed()) return "в графике MCA сейчас "
                        + state.scheduledActivity();
                    return "рабочее время MCA";
                }
            }
            break;
        }
        return describe(modeOf(server, resident, worker));
    }

    /** The name of a mode for the operator. */
    public static String describe(Mode mode) {
        if (mode == null) return "—";
        return switch (mode) {
            case MCA_LIFE -> "жизнь MCA";
            case KINGDOM_WORK -> "работа Kingdom";
            case KINGDOM_REST -> "отдых MCA";
            case EVACUATING -> "выход из шахты к отдыху";
            case PLAYER2_TASK -> "поручение Player2";
            case EMERGENCY -> "опасность";
        };
    }
}
