package ru.projectkingdom.life;

import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Small server-side adapter for future official-war/Recruits/Siegeworks integrations. */
public final class KingdomLifeApi {
    private KingdomLifeApi() {}
    /** Call only after an authoritative battle system confirms participation. */
    public static boolean registerOfficialBattleParticipant(ServerPlayer player, String battleId) {
        return player != null && player.getServer() != null
                && KingdomLifeData.get(player.getServer()).beginOfficialBattle(player.getUUID(), battleId);
    }
    /** Call when the authoritative battle system closes the battle session. */
    public static void completeOfficialBattle(MinecraftServer server, String battleId) {
        if (server != null) KingdomLifeData.get(server).completeOfficialBattle(battleId);
    }
}
