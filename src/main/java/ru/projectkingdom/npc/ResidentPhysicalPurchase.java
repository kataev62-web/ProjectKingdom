package ru.projectkingdom.npc;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Server-thread exchange of actual stacks. The caller proves distinct backing inventories.
 * Planning never mutates inventories; a durable quarantine must precede commit.
 */
final class ResidentPhysicalPurchase {
    private ResidentPhysicalPurchase() {}

    static Plan prepare(List<ItemStack> purse, Container seller, Container bag,
            Predicate<ItemStack> goods, int amount, long price, ToLongFunction<ItemStack> value) {
        if (purse == null || seller == null || bag == null || seller == bag
                || amount < 1 || amount > 2304 || price < 1 || price > 1_000_000) return null;
        var beforePurse = copy(purse);
        var beforeSeller = snapshot(seller);
        var beforeBag = snapshot(bag);
        var nextPurse = copy(beforePurse);
        var nextSeller = copy(beforeSeller);
        var nextBag = copy(beforeBag);
        long[] available = new long[3];
        long[] denominations = {10_000, 100, 1};
        for (var stack : nextPurse) if (!stack.isEmpty())
            for (int k = 0; k < 3; k++) if (value.applyAsLong(stack) == denominations[k])
                available[k] += stack.getCount();
        long[] selected = null;
        for (long gold = Math.min(available[0], price / 10_000); gold >= 0; gold--) {
            long rest = price - gold * 10_000;
            long silver = Math.min(available[1], rest / 100);
            long copper = rest - silver * 100;
            if (copper <= available[2]) { selected = new long[]{gold, silver, copper}; break; }
        }
        if (selected == null) return null;
        // Remove goods in the planned seller image before inserting the exact selected coins.
        int remaining = amount;
        for (int slot = 0; slot < nextSeller.size() && remaining > 0; slot++) {
            var stack = nextSeller.get(slot);
            if (stack.isEmpty() || !goods.test(stack) || !seller.canTakeItem(bag, slot, stack)) continue;
            int count = Math.min(remaining, stack.getCount());
            var moved = stack.copy(); moved.setCount(count);
            if (!insert(bag, nextBag, moved)) return null;
            stack.shrink(count); remaining -= count;
        }
        if (remaining != 0) return null;
        for (int k = 0; k < 3; k++) {
            long need = selected[k];
            for (var stack : nextPurse) {
                if (need == 0) break;
                if (stack.isEmpty() || value.applyAsLong(stack) != denominations[k]) continue;
                int count = (int)Math.min(need, stack.getCount());
                var moved = stack.copy(); moved.setCount(count);
                if (!insert(seller, nextSeller, moved)) return null;
                stack.shrink(count); need -= count;
            }
            if (need != 0) return null;
        }
        return new Plan(purse, seller, bag, beforePurse, beforeSeller, beforeBag,
                nextPurse, nextSeller, nextBag);
    }

    /**
     * The wage of a resident from the till of the enterprise.
     *
     * <p>The till pays the exact amount and keeps the change: a till that holds
     * only big coins breaks one of them into small coins for the wage. The
     * total value of the world never changes and the real coins keep their
     * marks.
     *
     * @param coins the real coin items in the order gold, silver, copper.
     */
    static Plan cashWage(List<ItemStack> purse, Container cashbox, long amount,
            ToLongFunction<ItemStack> value, Item[] coins) {
        if (amount < 1 || amount > 10_000 || purse.size() > 36) return null;
        if (coins == null || coins.length < 3) return null;
        var beforePurse = copy(purse);
        for (var stack : beforePurse) if (!stack.isEmpty() && value.applyAsLong(stack) <= 0) return null;
        var beforeCash = snapshot(cashbox);
        var nextCash = copy(beforeCash);
        var nextPurse = copy(beforePurse);
        while (nextPurse.size() < 36) nextPurse.add(ItemStack.EMPTY);
        var capacity = new net.minecraft.world.SimpleContainer(36);
        long[] denominations = {10_000, 100, 1};
        long[] available = new long[3];
        for (var stack : nextCash) for (int k=0;k<3;k++)
            if (!stack.isEmpty() && value.applyAsLong(stack)==denominations[k]) available[k]+=stack.getCount();
        // What the resident receives: the biggest coins of the till that fit.
        long rest=amount;
        long gold=Math.min(available[0],rest/denominations[0]);rest-=gold*denominations[0];
        long silver=Math.min(available[1],rest/denominations[1]);rest-=silver*denominations[1];
        long copper=Math.min(available[2],rest);rest-=copper;
        // The rest is paid in small coins: the till breaks one bigger coin and
        // keeps the change of the broken coin.
        long brokenSilver=0,brokenGold=0,change=0;
        if(rest>0) {
            brokenSilver=Math.min(available[1]-silver,(rest+denominations[1]-1)/denominations[1]);
            if(brokenSilver>0) change=brokenSilver*denominations[1]-rest;
            else {
                brokenGold=Math.min(available[0]-gold,(rest+denominations[0]-1)/denominations[0]);
                if(brokenGold<=0)return null;
                change=brokenGold*denominations[0]-rest;
            }
        }
        // The whole coins of the wage move as they are: their marks stay with them.
        for(int k=0;k<3;k++) {
            long count=k==0?gold:k==1?silver:copper;
            if(count<=0)continue;
            var taken=takeCoins(nextCash,cashbox,capacity,k,count,value,denominations);
            if(taken==null)return null;
            for(var stack:taken)if(!insert(capacity,nextPurse,stack))return null;
        }
        // The broken coin of the till pays the rest in small coins.
        if(rest>0) {
            var broken=brokenSilver>0
                ?takeCoins(nextCash,cashbox,capacity,1,brokenSilver,value,denominations)
                :takeCoins(nextCash,cashbox,capacity,0,brokenGold,value,denominations);
            if(broken==null||broken.isEmpty())return null;
            var mark=broken.get(0).getTag();
            if(!insertAmount(capacity,nextPurse,rest,coins,mark))return null;
            if(!insertAmount(cashbox,nextCash,change,coins,mark))return null;
        }
        nextPurse.removeIf(ItemStack::isEmpty);
        var unused=new net.minecraft.world.SimpleContainer(0);
        return new Plan(purse,cashbox,unused,beforePurse,beforeCash,List.of(),nextPurse,nextCash,List.of());
    }

    /**
     * Removes the real coins of one denomination from a till.
     *
     * @return the actual stacks that leave the till, null when the till does
     *         not hold enough coins of this denomination.
     */
    private static List<ItemStack> takeCoins(List<ItemStack> till, Container cashbox, Container capacity,
            int kind, long count, ToLongFunction<ItemStack> value, long[] denominations) {
        List<ItemStack> taken=new ArrayList<>();
        for(int i=0;i<till.size()&&count>0;i++) {
            var stack=till.get(i);
            if(stack.isEmpty()||value.applyAsLong(stack)!=denominations[kind])continue;
            if(!cashbox.canTakeItem(capacity,i,stack))return null;
            int n=(int)Math.min(count,stack.getCount());
            var moved=stack.copy();moved.setCount(n);
            taken.add(moved);
            stack.shrink(n);count-=n;
        }
        return count==0?taken:null;
    }

    /**
     * Puts an amount of copper units into a list of slots as real coins.
     *
     * <p>The biggest coins come first, so that the change of a till needs as
     * few slots as possible.
     */
    private static boolean insertAmount(Container target,List<ItemStack> slots,long amount,
            Item[] coins,CompoundTag mark) {
        if(amount<=0)return true;
        long gold=amount/10_000,rest=amount%10_000;
        long silver=rest/100,copper=rest%100;
        if(gold>0&&!insert(target,slots,coinStack(coins[0],gold,mark)))return false;
        if(silver>0&&!insert(target,slots,coinStack(coins[1],silver,mark)))return false;
        if(copper>0&&!insert(target,slots,coinStack(coins[2],copper,mark)))return false;
        return true;
    }

    /** A real coin stack that keeps the marks of the coin it comes from. */
    private static ItemStack coinStack(Item coin,long count,CompoundTag mark) {
        var stack=new ItemStack(coin);
        stack.setCount((int)Math.max(1,Math.min(count,Integer.MAX_VALUE)));
        if(mark!=null)stack.setTag(mark.copy());
        return stack;
    }

    record WagePlan(Plan plan, long paid) {}
    static WagePlan wage(List<ItemStack> purse, Container payer, long due,
            Predicate<ItemStack> copper, ToLongFunction<ItemStack> value) {
        if (due <= 0 || purse.size() > 36) return null;
        for (var stack : purse) if (!stack.isEmpty() && value.applyAsLong(stack) <= 0) return null;
        var beforePurse = copy(purse);
        var beforePayer = snapshot(payer);
        var nextPayer = copy(beforePayer);
        var nextPurse = copy(beforePurse);
        while (nextPurse.size() < 36) nextPurse.add(ItemStack.EMPTY);
        var capacity = new net.minecraft.world.SimpleContainer(36);
        long remaining = Math.min(64, due);
        for (var stack : nextPayer) {
            if (remaining == 0) break;
            if (stack.isEmpty() || !copper.test(stack)) continue;
            int n = (int)Math.min(remaining, stack.getCount());
            var moved = stack.copy(); moved.setCount(n);
            if (!insert(capacity, nextPurse, moved)) return null;
            stack.shrink(n); remaining -= n;
        }
        long paid = Math.min(64, due) - remaining;
        if (paid == 0) return null;
        nextPurse.removeIf(ItemStack::isEmpty);
        var unused = new net.minecraft.world.SimpleContainer(0);
        return new WagePlan(new Plan(purse, payer, unused, beforePurse, beforePayer, List.of(),
                nextPurse, nextPayer, List.of()), paid);
    }

    static Plan inheritance(List<ItemStack> extra, Container donor, Container heir) {
        if (donor == null || heir == null || donor == heir) return null;
        var beforeExtra = copy(extra);
        var beforeDonor = snapshot(donor);
        var beforeHeir = snapshot(heir);
        var nextHeir = copy(beforeHeir);
        for (var stack : beforeDonor) if (!stack.isEmpty() && !insert(heir, nextHeir, stack)) return null;
        for (var stack : beforeExtra) if (!stack.isEmpty() && !insert(heir, nextHeir, stack)) return null;
        var empty = new ArrayList<ItemStack>();
        for (int i = 0; i < beforeDonor.size(); i++) empty.add(ItemStack.EMPTY);
        return new Plan(extra, donor, heir, beforeExtra, beforeDonor, beforeHeir,
                List.of(), empty, nextHeir);
    }

    private static boolean insert(Container target, List<ItemStack> slots, ItemStack incoming) {
        int remaining = incoming.getCount();
        for (int pass = 0; pass < 2; pass++) for (int i = 0; i < slots.size() && remaining > 0; i++) {
            ItemStack old = slots.get(i);
            if (pass == 0 ? old.isEmpty() || !ItemStack.isSameItemSameTags(old, incoming) : !old.isEmpty()) continue;
            int limit = Math.min(target.getMaxStackSize(), incoming.getMaxStackSize());
            int count = Math.min(remaining, limit - old.getCount());
            if (count <= 0) continue;
            ItemStack next = incoming.copy(); next.setCount(old.getCount() + count);
            if (!target.canPlaceItem(i, next)) continue;
            slots.set(i, next); remaining -= count;
        }
        return remaining == 0;
    }

    static List<ItemStack> copy(List<ItemStack> stacks) {
        var result = new ArrayList<ItemStack>();
        for (var stack : stacks) result.add(stack.copy());
        return result;
    }
    static List<ItemStack> snapshot(Container container) {
        var result = new ArrayList<ItemStack>();
        for (int i = 0; i < container.getContainerSize(); i++) result.add(container.getItem(i).copy());
        return result;
    }
    static boolean matches(List<ItemStack> a, List<ItemStack> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!ItemStack.matches(a.get(i), b.get(i))) return false;
        return true;
    }
    private static void write(Container container, List<ItemStack> slots) {
        for (int i = 0; i < slots.size(); i++)
            if (!ItemStack.matches(container.getItem(i), slots.get(i))) container.setItem(i, slots.get(i).copy());
        container.setChanged();
        if (!matches(snapshot(container), slots)) throw new IllegalStateException("Physical purchase write refused");
    }
    static final class Plan {
        private final List<ItemStack> purse;
        private final Container seller, bag;
        private final List<ItemStack> beforePurse, beforeSeller, beforeBag, nextPurse, nextSeller, nextBag;
        private boolean attempted;
        Plan(List<ItemStack> purse, Container seller, Container bag,
                List<ItemStack> beforePurse, List<ItemStack> beforeSeller, List<ItemStack> beforeBag,
                List<ItemStack> nextPurse, List<ItemStack> nextSeller, List<ItemStack> nextBag) {
            this.purse=purse; this.seller=seller; this.bag=bag;
            this.beforePurse=beforePurse; this.beforeSeller=beforeSeller; this.beforeBag=beforeBag;
            this.nextPurse=nextPurse; this.nextSeller=nextSeller; this.nextBag=nextBag;
        }
        CompoundTag evidence() {
            CompoundTag result = new CompoundTag();
            result.put("BeforePurse", tags(beforePurse)); result.put("BeforeSeller", tags(beforeSeller));
            result.put("BeforeBag", tags(beforeBag)); result.put("AfterPurse", tags(nextPurse));
            result.put("AfterSeller", tags(nextSeller)); result.put("AfterBag", tags(nextBag));
            return result;
        }
        private static ListTag tags(List<ItemStack> stacks) {
            ListTag result = new ListTag();
            for (var stack : stacks) result.add(stack.save(new CompoundTag()));
            return result;
        }
        boolean commit() {
            if (attempted) return false;
            attempted = true;
            if (!matches(purse, beforePurse) || !matches(snapshot(seller), beforeSeller)
                    || !matches(snapshot(bag), beforeBag)) return false;
            try {
                write(seller, nextSeller); write(bag, nextBag);
                purse.clear(); purse.addAll(copy(nextPurse));
                if (!matches(snapshot(seller), nextSeller) || !matches(snapshot(bag), nextBag)
                        || !matches(purse, nextPurse)) throw new IllegalStateException("Physical purchase changed during commit");
                return true;
            } catch (RuntimeException failure) {
                // Attempt every restoration even when an earlier container refuses it.
                try { write(seller, beforeSeller); } catch (RuntimeException rollback) { failure.addSuppressed(rollback); }
                try { write(bag, beforeBag); } catch (RuntimeException rollback) { failure.addSuppressed(rollback); }
                purse.clear(); purse.addAll(copy(beforePurse));
                if (!matches(snapshot(seller), beforeSeller) || !matches(snapshot(bag), beforeBag)
                        || !matches(purse, beforePurse)) throw new IllegalStateException("Purchase requires reconciliation", failure);
                return false;
            }
        }
    }
}
