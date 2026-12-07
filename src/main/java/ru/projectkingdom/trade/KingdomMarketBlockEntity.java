package ru.projectkingdom.trade;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The anchor of a market on the map.
 *
 * <p>The block entity is a thin anchor: the owner, the price and the listing
 * live in {@link KingdomMarketData}, so that a restart never loses them. The
 * NBT of the block keeps the identity of the market and the last operation for
 * the operators who read the block directly.
 */
public final class KingdomMarketBlockEntity extends BlockEntity {
    private UUID marketId;
    private UUID owner;
    private long priceCopper = 1L;
    private String lastOperation = "";

    public KingdomMarketBlockEntity(BlockPos pos, BlockState state) {
        super(KingdomMarketRegistry.MARKET_ENTITY.get(), pos, state);
    }

    public void bind(UUID marketId, UUID owner) {
        if (owner == null) return;
        if (this.marketId == null) this.marketId = marketId;
        this.owner = owner;
        setChanged();
    }

    public UUID marketId() {
        return marketId;
    }

    public UUID owner() {
        return owner;
    }

    public long priceCopper() {
        return priceCopper;
    }

    public void priceCopper(long priceCopper) {
        if (priceCopper < 1L) return;
        this.priceCopper = priceCopper;
        setChanged();
    }

    public String lastOperation() {
        return lastOperation;
    }

    public void lastOperation(String lastOperation) {
        String bounded = lastOperation == null ? "" : lastOperation.substring(0, Math.min(256, lastOperation.length()));
        if (!bounded.equals(this.lastOperation)) {
            this.lastOperation = bounded;
            setChanged();
        }
    }

    @Override protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        if (marketId != null) tag.putUUID("Market", marketId);
        if (owner != null) tag.putUUID("Owner", owner);
        tag.putLong("Price", priceCopper);
        tag.putString("LastOperation", lastOperation);
    }

    @Override public void load(CompoundTag tag) {
        super.load(tag);
        marketId = tag.hasUUID("Market") ? tag.getUUID("Market") : null;
        owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
        priceCopper = Math.max(1L, tag.getLong("Price"));
        lastOperation = tag.getString("LastOperation");
    }
}
