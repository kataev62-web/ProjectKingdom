package ru.projectkingdom.npc;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import ru.projectkingdom.trade.KingdomMarketData;
import ru.projectkingdom.trade.KingdomMarketService;

/**
 * The merchant of the enterprise.
 *
 * <p>He buys real goods at a real market with the real coins of his own wage
 * purse and carries them to the real warehouse of his employer. The price,
 * the coins and the goods are the ones of the market itself; the merchant
 * never mints money and never invents stock.
 */
public final class KingdomMerchantWork {
    private KingdomMerchantWork() {}
    private static final double REACH = 2.5;
    private static final int LOT = 1;

    public static boolean tick(ServerLevel level, Villager npc, KingdomNpcData.Worker w) {
        if (!KingdomProfessionWork.engaged(level, w, null)) return false;
        Container destination = KingdomProfessionWork.destination(level, w);
        if (destination == null) return false;
        // 1: the goods that were bought reach the real warehouse of the employer.
        // The tools of the merchant stay with him and never block his work.
        if (KingdomProfessionWork.hasDeliverable(w)) {
            BlockPos dest = new BlockPos(w.destX, w.destY, w.destZ);
            BlockPos stand = KingdomProfessionWork.approach(level, dest);
            if (npc.distanceToSqr(dest.getX() + 0.5, dest.getY(), dest.getZ() + 0.5) > REACH * REACH) {
                npc.getNavigation().moveTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5, 0.8);
                return false;
            }
            return KingdomProfessionWork.deliver(level, npc, w, destination, KingdomProfessionWork::tool);
        }
        // 2: the real market of the same world is visited.
        KingdomMarketData.Market market = market(level, w);
        if (market == null) return false;
        if (npc.distanceToSqr(market.pos.getX() + 0.5, market.pos.getY() + 0.5,
                market.pos.getZ() + 0.5) > REACH * REACH) {
            // The market block is solid: the merchant stands beside it.
            BlockPos stand = KingdomProfessionWork.approach(level, market.pos);
            npc.getNavigation().moveTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5, 0.8);
            return false;
        }
        // 3: a listed good is bought with the real coins of the wage purse.
        String item = affordable(level, w, market);
        if (item == null) return false;
        boolean bought = KingdomMarketService.buyForNpc(level.getServer(), level, npc, w, market, item, LOT);
        if (bought) {
            // The goods of the market are the cargo of the merchant: only they
            // reach the finished warehouse of his employer.
            KingdomProfessionWork.markCargo(w, item, LOT);
        }
        return bought;
    }

    /** The nearest real market of the own dimension. */
    private static KingdomMarketData.Market market(ServerLevel level, KingdomNpcData.Worker w) {
        KingdomMarketData.Market best = null;
        double distance = Double.MAX_VALUE;
        for (KingdomMarketData.Market candidate : KingdomMarketData.get(level.getServer()).all()) {
            if (!candidate.dimension.equals(w.dimension)) continue;
            double current = candidate.pos.distSqr(new BlockPos(w.sourceX, w.sourceY, w.sourceZ));
            if (current < distance) { distance = current; best = candidate; }
        }
        return best;
    }

    /** The listed good that the real purse of the resident can really pay for. */
    private static String affordable(ServerLevel level, KingdomNpcData.Worker w,
                                     KingdomMarketData.Market market) {
        if (market.priceCopper <= 0) return null;
        long savings = KingdomNpcCareerPolicy.physicalSavings(w);
        if (savings < market.priceCopper) return null;
        for (var entry : market.goods.entrySet()) {
            String itemId = entry.getKey();
            if (itemId == null || itemId.isBlank() || entry.getValue() <= 0) continue;
            if (market.listed(itemId) <= 0) continue;
            return itemId;
        }
        return null;
    }
}
