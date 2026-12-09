package ru.projectkingdom.life;

import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import ru.projectkingdom.npc.KingdomBankBridge;
import ru.projectkingdom.npc.KingdomBankData;
import ru.projectkingdom.npc.KingdomBankNetwork;
import ru.projectkingdom.npc.KingdomCivicsData;
import ru.projectkingdom.npc.KingdomEnterpriseData;
import ru.projectkingdom.property.KingdomRentalsData;

/** Player death, spirit return, and resumable estate succession. */
public final class KingdomLifeService {
    private static final int NATURAL_LIFESPAN_YEARS = 100;

    @SubscribeEvent
    public void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        var level = player.serverLevel();
        long now = player.getServer().overworld().getGameTime();
        KingdomLifeData.get(player.getServer()).recordDeath(player.getUUID(),
                level.dimension().location().toString(), player.blockPosition().asLong(), now, false);
    }

    @SubscribeEvent
    public void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.getServer() == null) return;
        var person = KingdomLifeData.get(player.getServer()).find(player.getUUID());
        if (person == null || person.state() != KingdomLifeData.State.GHOST) return;
        player.setGameMode(GameType.SPECTATOR);
        player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                "[Жизнь] Вы стали призраком. Доступны храм, путь через мир духов и заранее выбранный наследник. /kingdom life"));
    }

    @SubscribeEvent
    public void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.getServer() == null) return;
        var data = KingdomLifeData.get(player.getServer());
        var person = data.person(player.getUUID(), player.getServer().overworld().getGameTime());
        if (person.state() == KingdomLifeData.State.GHOST || person.state() == KingdomLifeData.State.SPIRIT
                || person.state() == KingdomLifeData.State.ARCHIVED) player.setGameMode(GameType.SPECTATOR);
    }

    @SubscribeEvent
    public void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)
                || player.getServer() == null || player.tickCount % 200 != 0) return;
        tick(player.getServer(), player);
    }

    private static void tick(MinecraftServer server, ServerPlayer player) {
        long now = server.overworld().getGameTime();
        KingdomLifeData data = KingdomLifeData.get(server);
        var person = data.person(player.getUUID(), now);
        if (person.state() == KingdomLifeData.State.GHOST && person.battleDeath()
                && data.battleComplete(person.officialBattleId())) {
            if (data.revive(player.getUUID(), now)) {
                player.setGameMode(GameType.SURVIVAL);
                player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                        "[Военный госпиталь] Официальное сражение завершено. Вы вернулись в игру; имущество осталось на поле боя."));
            }
            return;
        }
        if (person.state() == KingdomLifeData.State.GHOST || person.state() == KingdomLifeData.State.ARCHIVED) {
            if (player.gameMode.getGameModeForPlayer() != GameType.SPECTATOR) player.setGameMode(GameType.SPECTATOR);
            return;
        }
        if (person.state() == KingdomLifeData.State.SPIRIT) {
            if (data.canReturn(player.getUUID(), now)) {
                if (data.revive(player.getUUID(), now)) {
                    player.setGameMode(GameType.SURVIVAL);
                    returnToDeathSite(server, player, person.deathDimension(), person.deathPos());
                    player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                            "[Мир духов] Вы вернулись к прежнему телу. Подберите оставленное имущество."));
                }
            }
            return;
        }
        if (data.age(player.getUUID(), now) >= NATURAL_LIFESPAN_YEARS) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Жизнь] Настал срок естественного ухода."));
            player.kill();
        }
    }

    public static boolean inheritEstate(MinecraftServer server, UUID deceased, UUID heir) {
        if (server == null || !KingdomLifeData.get(server).canClaim(deceased, heir)) return false;
        var firms = KingdomEnterpriseData.get(server);
        var bank = KingdomBankNetwork.get(server);
        var legacyBank = KingdomBankData.get(server);
        if (!firms.canInheritOwnership(deceased, heir)
                || !bank.canInheritPersonalAccount(deceased, heir)
                || !legacyBank.canInheritLegacyAccounts(deceased, heir)) return false;
        // Every operation is idempotent (the deceased ceases to own the transferred record).
        if (!bank.inheritPersonalAccount(deceased, heir)
                || !legacyBank.inheritLegacyAccounts(deceased, heir)
                || !firms.inheritOwnership(deceased, heir)) return false;
        KingdomCivicsData.get(server).inheritPersonalProperty(deceased, heir);
        KingdomRentalsData.get(server).inheritOwnership(deceased, heir);
        KingdomBankBridge.syncEnterprises(server);
        boolean claimed=KingdomLifeData.get(server).markEstateClaimed(deceased, heir);
        if(claimed)ru.projectkingdom.quest.AvalonQuestHooks.recordVerified(server,heir,ru.projectkingdom.quest.AvalonQuestHooks.Fact.ESTATE_INHERITED);
        return claimed;
    }

    public static boolean resurrectAtTemple(ServerPlayer payer, UUID deceased) {
        if (payer == null || deceased == null || payer.getServer() == null) return false;
        ServerPlayer target = payer.getServer().getPlayerList().getPlayer(deceased);
        if (target == null) { payer.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Храм] Призрак должен быть в сети у храма.")); return false; }
        var data = KingdomLifeData.get(payer.getServer());
        var person = data.find(deceased);
        if (person == null || person.state() != KingdomLifeData.State.GHOST) {
            payer.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Храм] Этот персонаж не ожидает воскрешения.")); return false;
        }
        if (person.battleDeath() && !data.battleComplete(person.officialBattleId())) {
            payer.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Военный госпиталь] Сражение ещё не завершено. Возвращение откроется после закрытия боевого сеанса.")); return false;
        }
        var level = payer.serverLevel();
        if (target.serverLevel() != level || payer.distanceToSqr(target) > 144) {
            payer.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Храм] Подойдите к призраку в том же измерении.")); return false;
        }
        var pos = payer.blockPosition();
        for (int x=-6;x<=6;x++) for (int y=-4;y<=4;y++) for (int z=-6;z<=6;z++) {
            var at = pos.offset(x,y,z);
            if (!level.hasChunkAt(at) || !(level.getBlockEntity(at) instanceof KingdomLifeInstitutionEntity temple)
                    || temple.kind() != KingdomLifeRegistry.Kind.TEMPLE) continue;
            if (!temple.performRitual(payer)) return false;
            if (!data.revive(deceased, payer.getServer().overworld().getGameTime())) return false;
            target.setGameMode(GameType.SURVIVAL);
            target.teleportTo(level, at.getX()+.5, at.getY()+1, at.getZ()+.5, target.getYRot(), target.getXRot());
            target.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Храм] Ритуал завершён. Вы вернулись в мир; подберите потерянные при смерти предметы."));
            payer.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Храм] Воскрешение оплачено настоящими монетами и алтарными ресурсами."));
            return true;
        }
        payer.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Храм] Рядом нет зарегистрированного храма с рабочим жрецом."));
        return false;
    }

    private static void returnToDeathSite(MinecraftServer server, ServerPlayer player, String dimension, long packedPos) {
        try {
            var resource = new net.minecraft.resources.ResourceLocation(dimension);
            for (var level : server.getAllLevels()) {
                if (!level.dimension().location().equals(resource)) continue;
                var pos = net.minecraft.core.BlockPos.of(packedPos);
                if (level.hasChunkAt(pos)) player.teleportTo(level, pos.getX()+.5, pos.getY(), pos.getZ()+.5,
                        player.getYRot(), player.getXRot());
                return;
            }
        } catch (RuntimeException ignored) { }
    }
}
