package ru.projectkingdom.core;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraftforge.network.NetworkHooks;

public final class KingdomBookItem extends Item {
    public KingdomBookItem(Properties properties) { super(properties); }

    @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide && player instanceof ServerPlayer serverPlayer) {
            KingdomBookGuardian.bind(stack, serverPlayer.getUUID());
            BookModel.Finance finance = Stage1FinanceAdapter.snapshot(serverPlayer);
            var identity = IdentitySavedData.get(serverPlayer.getServer()).registry().session(serverPlayer.getUUID());
            String dynasty = identity.map(i -> "Род: " + i.dynastyId().value()).orElse("Данные рода недоступны");
            var civics = ru.projectkingdom.npc.KingdomCivicsData.get(serverPlayer.getServer());
            var town = civics.townOf(serverPlayer.getUUID());
            var nation = civics.nationOf(serverPlayer.getUUID());
            String townName = limit(town == null ? "Нет гражданства" : town.name());
            String nationName = limit(nation == null ? "Нет гражданства" : nation.name());
            boolean mayor = town != null && serverPlayer.getUUID().equals(town.mayor());
            boolean ruler = nation != null && serverPlayer.getUUID().equals(nation.ruler());
            String role = ruler && mayor ? "Правитель, глава поселения" : ruler ? "Правитель"
                    : mayor ? "Глава поселения" : town != null ? "Житель" : "Нет должности";
            // The journal of Avalon is real: it is read from the server state of the player.
            var journal = ru.projectkingdom.quest.AvalonQuestHooks.snapshot(serverPlayer);
            List<KingdomBookMenu.QuestLine> quests = new java.util.ArrayList<>(journal.size());
            for (var entry : journal) {
                quests.add(new KingdomBookMenu.QuestLine(entry.quest().title(),
                        entry.quest().objective(), entry.status().ordinal(), ru.projectkingdom.quest.AvalonQuestCatalog.hint(entry.quest().id())));
            }
            MenuProvider provider = new SimpleMenuProvider(
                    (containerId, inventory, ignored) -> new KingdomBookMenu(containerId, inventory,
                            finance.bankBalance(), finance.totalCapital(), dynasty, townName, nationName, role, quests),
                    Component.translatable("screen.kingdomnpc.player_book"));
            NetworkHooks.openScreen(serverPlayer, provider, buffer -> {
                buffer.writeLong(finance.bankBalance());
                buffer.writeLong(finance.totalCapital());
                buffer.writeUtf(dynasty, 128);
                buffer.writeUtf(townName, 128);
                buffer.writeUtf(nationName, 128);
                buffer.writeUtf(role, 128);
                buffer.writeInt(quests.size());
                for (var line : quests) {
                    buffer.writeByte(line.status());
                    buffer.writeUtf(line.title(), 64);
                    buffer.writeUtf(line.objective(), 96);
                    buffer.writeUtf(line.hint(),128);
                }
            });
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    private static String limit(String text) {
        return text.length() <= 128 ? text : text.substring(0, 127) + "…";
    }

    @Override public boolean isFoil(ItemStack stack) { return true; }
}
