package ru.projectkingdom.life;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.Containers;

/** A registered life-service workplace; supplies and coins stay physical. */
public final class KingdomLifeInstitutionBlock extends Block implements EntityBlock {
    private final KingdomLifeRegistry.Kind kind;
    public KingdomLifeInstitutionBlock(KingdomLifeRegistry.Kind kind) {
        super(BlockBehaviour.Properties.copy(Blocks.BARREL).mapColor(MapColor.WOOD).strength(3.0F).sound(SoundType.WOOD));
        this.kind = kind;
    }
    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new KingdomLifeInstitutionEntity(pos, state);
    }
    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide && placer instanceof ServerPlayer player
                && level.getBlockEntity(pos) instanceof KingdomLifeInstitutionEntity facility
                && !facility.register(player)) {
            player.sendSystemMessage(Component.literal("[Жизнь] Не удалось зарегистрировать учреждение. Проверьте лимит предприятий."));
            net.minecraft.world.Containers.dropItemStack(level, pos.getX()+.5, pos.getY()+.5, pos.getZ()+.5, new ItemStack(this));
            level.removeBlock(pos, false);
        }
    }
    @Override public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                           InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (!(player instanceof ServerPlayer actor)
                || !(level.getBlockEntity(pos) instanceof KingdomLifeInstitutionEntity facility)) return InteractionResult.PASS;
        ItemStack held = actor.getItemInHand(hand);
        if (!held.isEmpty() && facility.acceptPhysicalDonation(actor, held)) return InteractionResult.CONSUME;
        if (actor.isShiftKeyDown() && kind != KingdomLifeRegistry.Kind.TEMPLE) {
            LivingEntity patient = facility.nearestInjuredVillager(actor, 6);
            if (facility.owner() != null && facility.owner().equals(actor.getUUID()) && patient == null) {
                if (actor.getHealth() < actor.getMaxHealth()) facility.treat(actor, actor);
                else if (!facility.withdrawOwnerCash(actor)) actor.sendSystemMessage(Component.literal("[Лечебница] В кассе нет доступных монет для выдачи."));
            } else if (patient == null) actor.sendSystemMessage(Component.literal("[Лечебница] Рядом нет раненого жителя."));
            else facility.treat(actor, patient);
            return InteractionResult.CONSUME;
        }
        if (facility.canManage(actor) && !actor.isShiftKeyDown()) {
            actor.openMenu(new SimpleMenuProvider((id, inventory, user) -> ChestMenu.threeRows(id, inventory, facility),
                    Component.literal(switch (kind) {
                        case CLINIC -> "Лечебница — запас медикаментов";
                        case TEMPLE -> "Храм — ресурсы алтаря и пожертвования";
                        case MILITARY_HOSPITAL -> "Военный госпиталь — запас медикаментов";
                    })));
            return InteractionResult.CONSUME;
        }
        if (kind == KingdomLifeRegistry.Kind.TEMPLE) {
            actor.sendSystemMessage(Component.literal("[Храм] Пожертвуйте золотой слиток и слезу гаста, назначьте жреца, затем выполните /kingdom life resurrect <UUID>."));
            return InteractionResult.CONSUME;
        }
        facility.treat(actor, actor);
        return InteractionResult.CONSUME;
    }
    @Override public void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (!state.is(next.getBlock()) && level instanceof net.minecraft.server.level.ServerLevel server
                && level.getBlockEntity(pos) instanceof KingdomLifeInstitutionEntity facility) {
            Containers.dropContents(server, pos, facility);
            Containers.dropContents(server, pos, facility.cashbox());
        }
        super.onRemove(state, level, pos, next, moving);
    }
    @Override public java.util.List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        return java.util.List.of(new ItemStack(this));
    }
}
