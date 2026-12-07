package ru.projectkingdom.maritime;

import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import java.util.ArrayList;
import java.util.List;

/** Lossless physical inventory movement shared by port dispatch and arrival handling. */
public final class KingdomCargoTransfer {
    public record Transfer(int count, List<ItemStack> manifest) {
        public Transfer { manifest = manifest.stream().map(ItemStack::copy).toList(); }
    }
    private KingdomCargoTransfer() {}
    public static int moveAll(Container source, Container target) {
        return transferAll(source, target).count();
    }
    public static Transfer planAll(Container source, Container target) {
        if (source == null || target == null || source == target) return new Transfer(0, List.of());
        int movedTotal = 0;
        List<ItemStack> manifest = new ArrayList<>();
        List<ItemStack> targetPlan = new ArrayList<>(target.getContainerSize());
        for (int i = 0; i < target.getContainerSize(); i++) targetPlan.add(target.getItem(i).copy());
        for (int i = 0; i < source.getContainerSize(); i++) {
            ItemStack remaining = source.getItem(i).copy();
            if (remaining.isEmpty()) continue;
            for (int j = 0; j < targetPlan.size() && !remaining.isEmpty(); j++) {
                if (!target.canPlaceItem(j, remaining)) continue;
                ItemStack current = targetPlan.get(j);
                if (!current.isEmpty() && !ItemStack.isSameItemSameTags(current, remaining)) continue;
                int room = Math.min(target.getMaxStackSize(), remaining.getMaxStackSize()) - current.getCount();
                int moved = Math.min(Math.max(0, room), remaining.getCount());
                if (moved <= 0) continue;
                ItemStack updated = current.copy();
                if (updated.isEmpty()) updated = remaining.copyWithCount(moved); else updated.grow(moved);
                targetPlan.set(j, updated); remaining.shrink(moved); movedTotal += moved;
                manifest.add(source.getItem(i).copyWithCount(moved));
            }
        }
        return new Transfer(movedTotal, manifest);
    }
    public static Transfer transferAll(Container source, Container target) {
        if (source == null || target == null || source == target) return new Transfer(0, List.of());
        int movedTotal = 0;
        List<ItemStack> manifest = new ArrayList<>();
        for (int i = 0; i < source.getContainerSize(); i++) {
            ItemStack original = source.getItem(i);
            if (original.isEmpty()) continue;
            ItemStack remaining = original.copy();
            for (int j = 0; j < target.getContainerSize() && !remaining.isEmpty(); j++) {
                if (!target.canPlaceItem(j, remaining)) continue;
                ItemStack current = target.getItem(j);
                if (!current.isEmpty() && !ItemStack.isSameItemSameTags(current, remaining)) continue;
                int room = Math.min(target.getMaxStackSize(), remaining.getMaxStackSize()) - current.getCount();
                int moved = Math.min(Math.max(0, room), remaining.getCount());
                if (moved == 0) continue;
                ItemStack updated = current.copy();
                if (updated.isEmpty()) updated = remaining.copyWithCount(moved);
                else updated.grow(moved);
                target.setItem(j, updated);
                remaining.shrink(moved);
                movedTotal += moved;
                manifest.add(original.copyWithCount(moved));
            }
            int movedFromSlot = original.getCount() - remaining.getCount();
            if (movedFromSlot > 0) source.removeItem(i, movedFromSlot);
        }
        source.setChanged();
        target.setChanged();
        return new Transfer(movedTotal, manifest);
    }
    public static int moveManifest(Container source, Container target, List<ItemStack> manifest) {
        return transferManifest(source, target, manifest).count();
    }
    public static Transfer transferManifest(Container source, Container target, List<ItemStack> manifest) {
        if (source == null || target == null || manifest == null || source == target) return new Transfer(0, manifest == null ? List.of() : manifest);
        int movedTotal = 0;
        List<ItemStack> remainingManifest = new ArrayList<>();
        for (ItemStack entry : manifest) {
            int needed = entry.getCount();
            for (int i = 0; i < source.getContainerSize() && needed > 0; i++) {
                ItemStack original = source.getItem(i);
                if (original.isEmpty() || !ItemStack.isSameItemSameTags(original, entry)) continue;
                int available = Math.min(needed, original.getCount());
                ItemStack slice = original.copyWithCount(available);
                int moved = place(target, slice);
                if (moved > 0) {
                    source.removeItem(i, moved);
                    needed -= moved; movedTotal += moved;
                }
            }
            if (needed > 0) remainingManifest.add(entry.copyWithCount(needed));
        }
        source.setChanged(); target.setChanged();
        return new Transfer(movedTotal, remainingManifest);
    }
    private static int place(Container target, ItemStack stack) {
        int remaining = stack.getCount();
        for (int j = 0; j < target.getContainerSize() && remaining > 0; j++) {
            if (!target.canPlaceItem(j, stack)) continue;
            ItemStack current = target.getItem(j);
            if (!current.isEmpty() && !ItemStack.isSameItemSameTags(current, stack)) continue;
            int room = Math.min(target.getMaxStackSize(), stack.getMaxStackSize()) - current.getCount();
            int moved = Math.min(Math.max(0, room), remaining);
            if (moved == 0) continue;
            ItemStack updated = current.copy();
            if (updated.isEmpty()) updated = stack.copyWithCount(moved); else updated.grow(moved);
            target.setItem(j, updated); remaining -= moved;
        }
        return stack.getCount() - remaining;
    }
    public static boolean isEmpty(Container container) {
        for (int slot = 0; slot < container.getContainerSize(); slot++)
            if (!container.getItem(slot).isEmpty()) return false;
        return true;
    }
}
