package ru.projectkingdom.engine;

import java.util.Map;

/**
 * The physical operations the engine bridge is allowed to perform.
 *
 * <p>Every method returns the real outcome of the operation. The interface exists so that the
 * executor can be tested without a running Minecraft server and so that the set of physical
 * operations stays small and reviewable.</p>
 */
public interface KingdomEngineWorld {

    /** True when a resident with this identifier exists. */
    boolean residentExists(String npcId);

    /** True when the resident exists and is alive. */
    boolean residentAlive(String npcId);

    /** Name of the resident, empty when unknown. */
    String residentName(String npcId);

    /** True when the resident carries the given tool (for example {@code tfc:metal/pickaxe/steel}). */
    boolean residentHasTool(String npcId, String toolId);

    /**
     * Assigns a work task to a resident.
     *
     * @return false when the resident cannot take the task (dead, busy or unknown workplace)
     */
    boolean assignWork(String npcId, String enterpriseId, String workplaceId, String kind, String taskId);

    /**
     * Sends a carrier for the goods of a delivery.
     *
     * <p>The goods are never moved by the engine itself: the carrier of the plan walks to the
     * source, takes the goods with his own hands and brings them to the destination. A delivery
     * that the carrier may not perform is refused.</p>
     *
     * @param carrierId the resident that carries the goods
     * @param fromStorage the storage the goods leave
     * @param toStorage the storage the goods arrive at
     * @param items the goods of the delivery
     * @return the amount of items that could not be moved
     */
    Map<String, Integer> deliverGoods(String carrierId, String fromStorage, String toStorage,
                                       Map<String, Integer> items);

    /** Amount of copper that lies in the cash desk of an enterprise. */
    long cashDeskValue(String enterpriseId);

    /**
     * True when the ledger of the mod already owes a wage to the resident.
     *
     * <p>The wage is booked only once: the engine does not pay a wage that the
     * ledger of the mod has already booked for the resident.</p>
     */
    boolean wageBookedByMod(String npcId);

    /**
     * Pays a resident physically: the coins leave the cash desk of the enterprise and enter the
     * personal container of the resident.
     *
     * @return the amount that was really paid
     */
    long payResident(String npcId, String enterpriseId, long copper);

    /** Current wall clock in milliseconds, used for the lease deadlines. */
    long nowMillis();
}
