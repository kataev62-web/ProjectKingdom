package ru.projectkingdom.npc;

import net.minecraft.nbt.CompoundTag;

/**
 * One real good of the enterprise that the resident carries.
 *
 * <p>The record is part of the save file of the resident: the goods of the
 * employer stay the goods of the employer after the restart of the server, so
 * an interrupted delivery never hands over the belongings of the resident and
 * never loses the goods of the enterprise either.</p>
 *
 * @param itemId the identifier of the real good
 * @param count the number of the goods that really left the enterprise
 */
public record KingdomNpcCargo(String itemId, int count) {

    public KingdomNpcCargo {
        if (itemId == null || itemId.isBlank() || count <= 0) {
            throw new IllegalArgumentException("A cargo needs a real good and a real count");
        }
    }

    /** Writes the good into the save file of the resident. */
    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Item", itemId);
        tag.putInt("Count", count);
        return tag;
    }

    /**
     * Reads one good out of the save file of the resident.
     *
     * @return the good, or null when the record is empty or broken
     */
    public static KingdomNpcCargo load(CompoundTag tag) {
        String item = tag.getString("Item");
        int count = tag.getInt("Count");
        if (item.isBlank() || count <= 0) {
            return null;
        }
        return new KingdomNpcCargo(item, count);
    }
}
