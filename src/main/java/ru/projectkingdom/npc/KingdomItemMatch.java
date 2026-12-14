package ru.projectkingdom.npc;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;

/**
 * The comparison of the items of the resident.
 *
 * <p>The bookkeeping of Kingdom is not a part of the item: the mark of the
 * enterprise says who owns the tool, but two axes of the enterprise are the
 * same axe and they may lie in one stack. The vanilla comparison of the game
 * does not know the mark of Kingdom and takes a marked tool for another item;
 * the tags of the other mods stay significant: the heat and the wear of a tool
 * of TFC are real.
 *
 * <p>This is the port of the capability-aware comparison of the addon
 * MineColonies × TFC: a mark that the mod adds itself must not break the
 * comparison of the items.
 */
public final class KingdomItemMatch {
    private KingdomItemMatch() {}

    /**
     * Whether the two stacks hold the same item.
     *
     * <p>The mark of the enterprise is ignored, the other tags are not. The
     * number of the stack is not a part of the item: a stack of one wheat and
     * a stack of thirty two wheat are the same wheat.
     *
     * @param left the first stack.
     * @param right the second stack.
     * @return true when both stacks hold the same item.
     */
    public static boolean same(ItemStack left, ItemStack right) {
        if (left == null || right == null) return false;
        if (left.isEmpty() || right.isEmpty()) return left.isEmpty() && right.isEmpty();
        if (left.getItem() != right.getItem()) return false;
        return tags(left).equals(tags(right));
    }

    /**
     * The tags of the item without the bookkeeping of Kingdom.
     *
     * @param stack the stack that is read.
     * @return the own tags of the item.
     */
    private static CompoundTag tags(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag == null) return new CompoundTag();
        CompoundTag copy = tag.copy();
        copy.remove(KingdomResidentInventory.ENTERPRISE_TOOL_TAG);
        return copy;
    }
}
