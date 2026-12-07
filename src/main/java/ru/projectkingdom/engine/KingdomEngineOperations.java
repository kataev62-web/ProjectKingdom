package ru.projectkingdom.engine;

import java.util.Map;

/**
 * The physical operations of the Kingdom Engine that reach beyond a single container.
 *
 * <p>Every method performs a real operation in the world or refuses it. The engine learns about
 * the outcome from the acknowledgement, so a refused operation is never counted as a success.
 * The interface exists so that the executor can be tested without a running server.</p>
 */
public interface KingdomEngineOperations {

    /**
     * The goods that really arrived in the destination of a delivery.
     *
     * @param toStorage the storage the goods had to reach
     * @param expected the goods of the delivery
     * @param baseline the goods the storage already held when the carrier left
     * @return the number of the goods that arrived
     */
    int deliveredAmount(String toStorage, Map<String, Integer> expected, Map<String, Integer> baseline);

    /**
     * The goods that lie in a storage right now.
     *
     * @return the counted goods of the storage, empty when the storage is unknown
     */
    Map<String, Integer> storageContents(String storageId);

    /**
     * A resident that may carry the goods of an enterprise or of a settlement.
     *
     * @return the identifier of the resident, empty when nobody is free
     */
    String carrierOf(String enterpriseId, String settlementId);

    /**
     * Buys goods at the market of an enterprise or of a settlement.
     *
     * @param maxTotalPrice the highest price the engine is willing to pay
     * @return the copper that was really paid, zero when nothing was bought
     */
    long buyAtMarket(String enterpriseId, String settlementId, String resource, int quantity, long maxTotalPrice);

    /**
     * Sells goods at the market of an enterprise or of a settlement.
     *
     * @return the copper that was really received, zero when nothing was sold
     */
    long sellAtMarket(String enterpriseId, String settlementId, String resource, int quantity, long minTotalPrice);

    /**
     * Collects the tax of a settlement: the coins leave the purse of the residents and reach the
     * treasury of the nation.
     *
     * @return the copper that was really collected, zero when nothing was collected
     */
    long collectSettlementTax(String settlementId, long amount);

    /**
     * Sends the carrier of a construction site with the materials of the site.
     *
     * @return the identifier of the depot the goods have to reach, empty when the
     *         carrier could not be sent
     */
    String deliverConstructionMaterials(String siteId, String enterpriseId, String carrierId,
                                        Map<String, Integer> items);

    /**
     * The money of a bank: the reserve of the bank or a credit of an enterprise.
     *
     * @param action {@code deposit_reserve}, {@code withdraw_reserve}, {@code grant_loan} or
     *               {@code repay_loan}
     * @return the copper that really moved, zero when nothing moved
     */
    long bankOperation(String bankId, String accountId, String action, long amount, String enterpriseId);

    /**
     * Develops an enterprise: the coins leave the cash desk and the feature is granted.
     *
     * @return true when the enterprise really bought the development
     */
    boolean developEnterprise(String enterpriseId, String settlementId, String feature, long cost);
}
