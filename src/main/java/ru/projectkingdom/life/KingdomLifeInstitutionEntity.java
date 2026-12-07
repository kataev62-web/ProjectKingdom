package ru.projectkingdom.life;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import ru.projectkingdom.enterprise.EnterpriseBindingRole;
import ru.projectkingdom.enterprise.EnterpriseKind;
import ru.projectkingdom.npc.KingdomCurrency;
import ru.projectkingdom.npc.KingdomEnterpriseData;
import ru.projectkingdom.npc.KingdomPhysicalCash;

/** Physical supplies, medicine cashbox, enterprise and staff identity for one institution. */
public final class KingdomLifeInstitutionEntity extends BlockEntity implements Container {
    public static final long TREATMENT_COPPER = 100;
    private final NonNullList<ItemStack> supplies = NonNullList.withSize(27, ItemStack.EMPTY);
    private final SimpleContainer cashbox = new SimpleContainer(9) {
        @Override public boolean canPlaceItem(int slot, ItemStack stack) {
            return stack.is(KingdomCurrency.COPPER.get()) || stack.is(KingdomCurrency.SILVER.get()) || stack.is(KingdomCurrency.GOLD.get());
        }
        @Override public void setChanged() { super.setChanged(); KingdomLifeInstitutionEntity.this.setChanged(); }
    };
    private UUID owner;
    private UUID enterprise;
    private UUID staff;
    private String name = "Учреждение";

    public KingdomLifeInstitutionEntity(BlockPos pos, BlockState state) {
        super(KingdomLifeRegistry.ENTITY.get(), pos, state);
        name = switch (kind()) {
            case CLINIC -> "Лечебница";
            case TEMPLE -> "Храм";
            case MILITARY_HOSPITAL -> "Военный госпиталь";
        };
    }
    public KingdomLifeRegistry.Kind kind() {
        if (getBlockState().is(KingdomLifeRegistry.TEMPLE.get())) return KingdomLifeRegistry.Kind.TEMPLE;
        if (getBlockState().is(KingdomLifeRegistry.MILITARY_HOSPITAL.get())) return KingdomLifeRegistry.Kind.MILITARY_HOSPITAL;
        return KingdomLifeRegistry.Kind.CLINIC;
    }
    private EnterpriseKind enterpriseKind() {
        return switch (kind()) {
            case CLINIC -> EnterpriseKind.CLINIC;
            case TEMPLE -> EnterpriseKind.TEMPLE;
            case MILITARY_HOSPITAL -> EnterpriseKind.MILITARY_HOSPITAL;
        };
    }
    /** The enterprise ledger remains authoritative after a legal inheritance transfer. */
    public UUID owner() {
        if (enterprise != null && level instanceof net.minecraft.server.level.ServerLevel serverLevel) {
            var firm = KingdomEnterpriseData.get(serverLevel.getServer()).find(enterprise);
            if (firm != null) return firm.owner();
        }
        return owner;
    }
    public UUID enterprise() { return enterprise; }
    public UUID staff() { return staff; }
    public Container cashbox() { return cashbox; }
    public boolean register(ServerPlayer player) {
        if (player == null || owner != null || level == null || level.isClientSide) return false;
        owner = player.getUUID();
        var firm = KingdomEnterpriseData.get(player.getServer()).create(owner, name, enterpriseKind());
        if (firm == null) { owner = null; return false; }
        enterprise = firm.id();
        KingdomEnterpriseData.get(player.getServer()).bindStorage(owner, enterprise, EnterpriseBindingRole.RAW_STORAGE,
                level.dimension().location().toString(), worldPosition);
        setChanged(); return true;
    }
    public boolean canManage(Player player) { return player != null && owner() != null && owner().equals(player.getUUID()); }
    public boolean acceptPhysicalDonation(ServerPlayer donor, ItemStack held) {
        if (held.isEmpty()) return false;
        if (cashbox.canPlaceItem(0, held)) {
            ItemStack remainder = held.copy();
            for (int slot = 0; slot < cashbox.getContainerSize() && !remainder.isEmpty(); slot++) {
                ItemStack current = cashbox.getItem(slot);
                if (!current.isEmpty() && !ItemStack.isSameItemSameTags(current, remainder)) continue;
                int room = cashbox.getMaxStackSize() - current.getCount();
                int moved = Math.min(Math.max(0, room), remainder.getCount());
                if (moved <= 0) continue;
                if (current.isEmpty()) cashbox.setItem(slot, remainder.copyWithCount(moved));
                else { current.grow(moved); cashbox.setChanged(); }
                remainder.shrink(moved);
            }
            held.setCount(remainder.getCount()); donor.getInventory().setChanged(); return true;
        }
        boolean supply = kind() == KingdomLifeRegistry.Kind.TEMPLE
                ? held.is(net.minecraft.world.item.Items.GOLD_INGOT) || held.is(net.minecraft.world.item.Items.GHAST_TEAR)
                : KingdomLifeMedical.isMedicine(held);
        if (!supply) return false;
        ItemStack remainder = insertSupply(held.copy());
        held.setCount(remainder.getCount()); donor.getInventory().setChanged(); setChanged();
        donor.sendSystemMessage(Component.literal(kind() == KingdomLifeRegistry.Kind.TEMPLE
                ? "[Храм] Настоящее приношение принято в запас алтаря."
                : "[Лечебница] Медикаменты приняты в лечебный запас."));
        return true;
    }
    private ItemStack insertSupply(ItemStack offered) {
        ItemStack remainder = offered.copy();
        for (int slot = 0; slot < supplies.size() && !remainder.isEmpty(); slot++) {
            ItemStack current = supplies.get(slot);
            if (!current.isEmpty() && !ItemStack.isSameItemSameTags(current, remainder)) continue;
            int limit = Math.min(getMaxStackSize(), remainder.getMaxStackSize());
            int room = current.isEmpty() ? limit : limit - current.getCount();
            int moved = Math.min(Math.max(0, room), remainder.getCount());
            if (moved <= 0) continue;
            if (current.isEmpty()) supplies.set(slot, remainder.copyWithCount(moved));
            else current.grow(moved);
            remainder.shrink(moved);
        }
        setChanged();
        return remainder;
    }
    public boolean treat(ServerPlayer payer, LivingEntity patient) {
        if (payer == null || patient == null || patient.level() != level || patient.distanceToSqr(worldPosition.getX()+.5,
                worldPosition.getY()+.5, worldPosition.getZ()+.5) > 144) return false;
        if (!staffPresent()) {
            payer.sendSystemMessage(Component.literal("[Лечебница] Нужен назначенный и присутствующий лекарь.")); return false;
        }
        int medicineSlot = -1;
        for (int slot = 0; slot < supplies.size(); slot++) if (KingdomLifeMedical.isMedicine(supplies.get(slot))) { medicineSlot = slot; break; }
        if (medicineSlot < 0) { payer.sendSystemMessage(Component.literal("[Лечебница] Нет настоящих бинтов или лекарства в запасе.")); return false; }
        if (!KingdomLifeMedical.canTreat(patient, supplies.get(medicineSlot))) {
            payer.sendSystemMessage(Component.literal("[Лечебница] Лечение не требуется.")); return false;
        }
        if (!KingdomPhysicalCash.deposit(payer, cashbox, TREATMENT_COPPER)) {
            payer.sendSystemMessage(Component.literal("[Лечебница] Нужны 100 медных монет в денежном мешке и место в кассе.")); return false;
        }
        ItemStack medicine = supplies.get(medicineSlot);
        // All treatment preconditions are checked before payment. The operation below
        // consumes one real item and applies the effect on the server in one tick.
        if (!KingdomLifeMedical.treat(patient, medicine)) {
            // This branch is only reachable if another event changed the patient
            // between validation and application; return the exact physical coins.
            KingdomPhysicalCash.withdraw(payer, cashbox, TREATMENT_COPPER);
            return false;
        }
        medicine.shrink(1); setChanged();
        if (staff != null) {
            var attendance = ru.projectkingdom.npc.KingdomResidentAttendance.get(level.getServer());
            attendance.recordCompletedWork(staff, 20);
            ru.projectkingdom.npc.KingdomEnterprisePayrollData.get(level.getServer()).accrue(level.getServer(), enterprise, staff);
        }
        payer.sendSystemMessage(Component.literal("[Лечебница] Лечение проведено. Списаны 100 медных монет и один настоящий медицинский предмет."));
        return true;
    }
    public boolean performRitual(ServerPlayer payer) {
        if (payer == null || kind() != KingdomLifeRegistry.Kind.TEMPLE || !staffPresent()) return false;
        int ingot = find(net.minecraft.world.item.Items.GOLD_INGOT), tear = find(net.minecraft.world.item.Items.GHAST_TEAR);
        if (ingot < 0 || tear < 0) {
            payer.sendSystemMessage(Component.literal("[Храм] Для ритуала нужны настоящий золотой слиток и слеза гаста в запасе алтаря.")); return false;
        }
        if (!KingdomPhysicalCash.deposit(payer, cashbox, 1_000)) {
            payer.sendSystemMessage(Component.literal("[Храм] Ритуал стоит 10 серебряных монет; проверьте кошелёк и кассу.")); return false;
        }
        supplies.get(ingot).shrink(1); supplies.get(tear).shrink(1); setChanged();
        ru.projectkingdom.npc.KingdomResidentAttendance.get(level.getServer()).recordCompletedWork(staff, 40);
        ru.projectkingdom.npc.KingdomEnterprisePayrollData.get(level.getServer()).accrue(level.getServer(), enterprise, staff);
        return true;
    }
    private int find(net.minecraft.world.item.Item item) {
        for (int i=0;i<supplies.size();i++) if (supplies.get(i).is(item)) return i;
        return -1;
    }
    public LivingEntity nearestInjuredVillager(ServerPlayer player, int radius) {
        return level.getEntitiesOfClass(Villager.class, new net.minecraft.world.phys.AABB(worldPosition).inflate(radius),
                villager -> villager.isAlive() && villager.getHealth() < villager.getMaxHealth())
                .stream().min(java.util.Comparator.comparingDouble(v -> v.distanceToSqr(player))).orElse(null);
    }
    public boolean withdrawOwnerCash(ServerPlayer player) {
        if (!canManage(player)) return false;
        long balance = KingdomPhysicalCash.value(cashbox);
        if (balance <= 0 || !KingdomPhysicalCash.withdraw(player, cashbox, Math.min(1_000_000L, balance))) return false;
        setChanged(); return true;
    }
    public boolean staffPresent() {
        if (staff == null || !(level instanceof net.minecraft.server.level.ServerLevel server)) return false;
        var entity = server.getEntity(staff);
        return entity instanceof Villager villager && villager.isAlive() && villager.distanceToSqr(
                worldPosition.getX()+.5, worldPosition.getY()+.5, worldPosition.getZ()+.5) <= 144;
    }
    /** A doctor or priest is a real enterprise employee; wage accounting remains Kingdom's payroll. */
    public boolean hireStaff(ServerPlayer owner, Villager villager, long dailyCopper) {
        if (!canManage(owner) || enterprise == null || villager == null || !villager.isAlive()
                || villager.level() != level || villager.distanceToSqr(owner) > 64 || staff != null) return false;
        if (!ru.projectkingdom.npc.KingdomEnterprisePayrollData.get(owner.getServer())
                .hire(owner.getServer(), owner.getUUID(), enterprise, villager.getUUID(), dailyCopper)) return false;
        staff = villager.getUUID(); setChanged(); return true;
    }
    @Override public int getContainerSize() { return supplies.size(); }
    @Override public boolean isEmpty() { return supplies.stream().allMatch(ItemStack::isEmpty); }
    @Override public ItemStack getItem(int slot) { return slot >= 0 && slot < supplies.size() ? supplies.get(slot) : ItemStack.EMPTY; }
    @Override public ItemStack removeItem(int slot, int amount) {
        if (level == null || slot < 0 || slot >= supplies.size()) return ItemStack.EMPTY;
        ItemStack result = ContainerHelper.removeItem(supplies, slot, amount); if (!result.isEmpty()) setChanged(); return result;
    }
    @Override public ItemStack removeItemNoUpdate(int slot) { return slot >= 0 && slot < supplies.size() ? ContainerHelper.takeItem(supplies, slot) : ItemStack.EMPTY; }
    @Override public void setItem(int slot, ItemStack stack) {
        if (slot < 0 || slot >= supplies.size()) return;
        supplies.set(slot, stack.copy()); setChanged();
    }
    @Override public boolean stillValid(Player player) {
        return level != null && canManage(player) && level.getBlockEntity(worldPosition) == this
                && player.distanceToSqr(worldPosition.getX()+.5, worldPosition.getY()+.5, worldPosition.getZ()+.5) <= 64;
    }
    @Override public void clearContent() { for (int i=0;i<supplies.size();i++) supplies.set(i,ItemStack.EMPTY); setChanged(); }
    @Override protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        if (owner != null) tag.putUUID("Owner", owner);
        if (enterprise != null) tag.putUUID("Enterprise", enterprise);
        if (staff != null) tag.putUUID("Staff", staff);
        tag.putString("Name", name); ContainerHelper.saveAllItems(tag, supplies);
        net.minecraft.nbt.ListTag coins = new net.minecraft.nbt.ListTag();
        for (int slot=0;slot<cashbox.getContainerSize();slot++) if (!cashbox.getItem(slot).isEmpty()) {
            CompoundTag row=new CompoundTag();row.putInt("Slot",slot);row.put("Item",cashbox.getItem(slot).save(new CompoundTag()));coins.add(row);
        }
        tag.put("Cashbox",coins);
    }
    @Override public void load(CompoundTag tag) {
        super.load(tag); owner=tag.hasUUID("Owner")?tag.getUUID("Owner"):null;
        enterprise=tag.hasUUID("Enterprise")?tag.getUUID("Enterprise"):null;
        staff=tag.hasUUID("Staff")?tag.getUUID("Staff"):null;
        if(tag.contains("Name"))name=tag.getString("Name"); ContainerHelper.loadAllItems(tag,supplies);
        net.minecraft.nbt.ListTag coins=tag.getList("Cashbox",net.minecraft.nbt.Tag.TAG_COMPOUND);
        for(int i=0;i<coins.size();i++){
            CompoundTag row=coins.getCompound(i);int slot=row.getInt("Slot");
            if(slot<0||slot>=cashbox.getContainerSize()||!row.contains("Item",net.minecraft.nbt.Tag.TAG_COMPOUND))continue;
            ItemStack stack=ItemStack.of(row.getCompound("Item"));if(cashbox.canPlaceItem(slot,stack))cashbox.setItem(slot,stack);
        }
    }
}
