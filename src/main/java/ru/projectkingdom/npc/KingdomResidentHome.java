package ru.projectkingdom.npc;

import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.Level;

/** Home assignment uses MCA's own bed/POI transaction before saving Kingdom coordinates. */
public final class KingdomResidentHome {
    private KingdomResidentHome() {}

    public record Result(boolean assigned, String message) {}

    /**
     * The real bed of a resident.
     *
     * <p>The bed is the one of the MCA registration, the one of the Kingdom
     * record is the fallback. A bed of TerraFirmaCraft is a bed too: it is a
     * real block of the world with an occupied head.
     */
    public static BlockPos bedOf(ServerLevel level, Villager resident, KingdomNpcData.Worker worker) {
        if (level == null) return null;
        var memory = resident == null ? Optional.<GlobalPos>empty()
                : resident.getBrain().getMemory(MemoryModuleType.HOME);
        if (memory.isPresent() && memory.get().dimension().equals(level.dimension())
                && isBed(level, memory.get().pos())) return memory.get().pos();
        if (worker != null && worker.hasHome) {
            var recorded = new BlockPos(worker.homeX, worker.homeY, worker.homeZ);
            if (isBed(level, recorded)) return recorded;
        }
        return null;
    }

    /** Whether the position is the head of a real bed of the world. */
    public static boolean isBed(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !level.hasChunkAt(pos)) return false;
        return ru.projectkingdom.settlement.KingdomTavernImmigration.isSleepingPlace(level.getBlockState(pos));
    }

    /**
     * Assigns the home of a resident without a click.
     *
     * <p>The bed of the resident is used, the bed near the player otherwise:
     * the coordinates of the player are never a bed.
     */
    public static Result assign(ServerPlayer player, KingdomNpcData.Worker worker) {
        if (player == null || worker == null) return new Result(false, "Player and resident required");
        var level = player.serverLevel();
        if (!(level.getEntity(worker.entityId) instanceof Villager resident) || !resident.isAlive())
            return new Result(false, "Load the resident before assigning a home");
        var bed = bedOf(level, resident, worker);
        if (bed == null) bed = bedNear(level, player.blockPosition());
        if (bed == null) return new Result(false, "Рядом нет настоящей кровати: подойдите к изголовью.");
        return assign(player, worker, bed);
    }

    /** The nearest real bed head around a position. */
    public static BlockPos bedNear(ServerLevel level, BlockPos around) {
        if (level == null || around == null) return null;
        for (int radius = 1; radius <= 4; radius++)
            for (int dx = -radius; dx <= radius; dx++)
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    for (int dy = -2; dy <= 2; dy++) {
                        var candidate = around.offset(dx, dy, dz);
                        if (isBed(level, candidate)) return candidate.immutable();
                    }
                }
        return null;
    }

    public static Result assign(ServerPlayer player, KingdomNpcData.Worker worker, BlockPos bedHead) {
        if (player == null || worker == null) return new Result(false, "Player and resident required");
        var level = player.serverLevel();
        if (!worker.dimension.equals(level.dimension().location().toString()))
            return new Result(false, "Home and resident must be in the same dimension");
        if (!(level.getEntity(worker.entityId) instanceof Villager resident) || !resident.isAlive())
            return new Result(false, "Load the resident before assigning a home");
        if (bedHead == null || !isBed(level, bedHead))
            return new Result(false, "Это не изголовье кровати");
        if (!KingdomMcaAdapter.isResident(resident)) {
            // A plain villager has no MCA registry: the Kingdom binds the bed
            // itself, the coordinates of the head of the bed and its memory.
            bindBed(resident, worker, bedHead);
            return new Result(true, "Кровать занята: " + bedHead.toShortString());
        }
        var before = resident.getBrain().getMemory(MemoryModuleType.HOME);
        if (syncExistingHome(worker, before, level.dimension(), bedHead,
                KingdomResidentRestController.inspectBed(level, resident)
                    == KingdomResidentRestController.Status.SEEKING_BED))
            return new Result(true, "Existing MCA bed retained for #" + worker.id);
        try {
            // This is the real MCA 7.7.1 Residency transaction. It finds a free
            // nearby bed POI, claims it, releases the previous claim and sets
            // HOME + MCA FORCED_HOME. A rejection leaves the old HOME intact.
            Object residency = resident.getClass().getMethod("getResidency").invoke(resident);
            residency.getClass().getMethod("setHome", ServerPlayer.class).invoke(residency, player);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            // MCA claims beds by POI: a bed of TerraFirmaCraft has no POI and
            // stays unclaimed. The Kingdom binds it anyway, the resident keeps
            // a real bed of the world.
            bindBed(resident, worker, bedHead);
            return new Result(true, "Кровать занята: " + bedHead.toShortString());
        }
        var after = resident.getBrain().getMemory(MemoryModuleType.HOME);
        boolean validBed = KingdomResidentRestController.inspectBed(level, resident)
                == KingdomResidentRestController.Status.SEEKING_BED;
        if (!commitRegisteredHome(worker, before, after, level.dimension(), bedHead, validBed)) {
            // MCA refused the bed (no free POI): the Kingdom binds it itself.
            bindBed(resident, worker, bedHead);
            return new Result(true, "Кровать занята: " + bedHead.toShortString());
        }
        return new Result(true, "MCA bed registered for #" + worker.id + ": " + after.get().pos().toShortString());
    }

    /** Binds a real bed to a resident: the memory of the bed and the record. */
    private static void bindBed(Villager resident, KingdomNpcData.Worker worker, BlockPos bed) {
        if (resident != null)
            resident.getBrain().setMemory(MemoryModuleType.HOME,
                    GlobalPos.of(resident.level().dimension(), bed.immutable()));
        saveCoordinates(worker, bed);
    }

    /**
     * A resident takes a real bed of a house.
     *
     * <p>The bed is a real sleeping place of the world, MCA keeps the claim of
     * the bed and the Kingdom record keeps the coordinates of the same bed.
     * Nothing is invented: an unloaded chunk or a block that is not a bed is
     * refused.
     */
    public static Result assignBed(ServerLevel level, Villager resident,
                                   KingdomNpcData.Worker worker, BlockPos bed) {
        if (level == null || resident == null || worker == null || bed == null)
            return new Result(false, "Кровать не найдена");
        if (!level.hasChunkAt(bed)) return new Result(false, "Кровать не загружена");
        if (!ru.projectkingdom.settlement.KingdomTavernImmigration.isSleepingPlace(level.getBlockState(bed)))
            return new Result(false, "Это не изголовье кровати");
        resident.getBrain().setMemory(MemoryModuleType.HOME,
                GlobalPos.of(level.dimension(), bed.immutable()));
        saveCoordinates(worker, bed);
        return new Result(true, "Кровать занята: " + bed.toShortString());
    }

    /** The resident gives the bed back to the world. */
    public static void forgetBed(KingdomNpcData.Worker worker, Villager resident) {
        if (resident != null) resident.getBrain().eraseMemory(MemoryModuleType.HOME);
        if (worker != null) {
            worker.hasHome = false;
            worker.homeX = 0;
            worker.homeY = 0;
            worker.homeZ = 0;
            worker.homeIsTemporary = false;
        }
    }

    /**
     * The previous place of a resident, kept across a failed settlement.
     *
     * <p>A refused settlement must not destroy the place of the resident: the
     * resident keeps the bed of the tavern or the house he lived in before.
     */
    public record Previous(boolean hasHome, int x, int y, int z, boolean temporary,
                           Optional<GlobalPos> memory) {
        public static Previous of(KingdomNpcData.Worker worker, Villager resident) {
            return new Previous(worker != null && worker.hasHome,
                    worker == null ? 0 : worker.homeX,
                    worker == null ? 0 : worker.homeY,
                    worker == null ? 0 : worker.homeZ,
                    worker != null && worker.homeIsTemporary,
                    resident == null ? Optional.empty()
                            : resident.getBrain().getMemory(MemoryModuleType.HOME));
        }
    }

    /** Restores the previous place of a resident after a failed settlement. */
    public static void restore(KingdomNpcData.Worker worker, Villager resident, Previous previous) {
        if (worker == null || previous == null) return;
        worker.hasHome = previous.hasHome();
        worker.homeX = previous.x();
        worker.homeY = previous.y();
        worker.homeZ = previous.z();
        worker.homeIsTemporary = previous.temporary();
        if (resident != null) {
            if (previous.memory().isPresent())
                resident.getBrain().setMemory(MemoryModuleType.HOME, previous.memory().get());
            else resident.getBrain().eraseMemory(MemoryModuleType.HOME);
        }
    }

    static boolean syncExistingHome(KingdomNpcData.Worker worker, Optional<GlobalPos> home,
                                    ResourceKey<Level> dimension, BlockPos playerPosition, boolean validBed) {
        if (!validBed || home.isEmpty() || !home.get().dimension().equals(dimension)
                || home.get().pos().distSqr(playerPosition) > 64) return false;
        saveCoordinates(worker, home.get().pos());
        return true;
    }

    static boolean commitRegisteredHome(KingdomNpcData.Worker worker, Optional<GlobalPos> before,
                                        Optional<GlobalPos> after, ResourceKey<Level> dimension,
                                        BlockPos playerPosition, boolean validBed) {
        if (!validBed || after.isEmpty() || after.equals(before)
                || !after.get().dimension().equals(dimension)
                || after.get().pos().distSqr(playerPosition) > 64) return false;
        saveCoordinates(worker, after.get().pos());
        return true;
    }

    private static void saveCoordinates(KingdomNpcData.Worker worker, BlockPos position) {
        worker.homeX = position.getX();
        worker.homeY = position.getY();
        worker.homeZ = position.getZ();
        worker.hasHome = true;
    }
}
