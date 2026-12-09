package ru.projectkingdom.engine;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import ru.projectkingdom.npc.KingdomNpcMod;

/**
 * Connects the mod with the Kingdom Engine.
 *
 * <p>The bridge is optional: when the configuration is disabled or the engine process is not
 * running, the mod behaves exactly as before. The engine never blocks the server: every call is
 * asynchronous and the answers are applied on a later tick.</p>
 */
@Mod.EventBusSubscriber(modid = KingdomNpcMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class KingdomEngineIntegration {

    private static volatile KingdomEngineBridge bridge;
    private static volatile KingdomEngineConfig config = KingdomEngineConfig.defaults();
    private static volatile String lastError = "";

    private KingdomEngineIntegration() {
    }

    /** Starts the bridge when the server starts. */
    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        config = KingdomEngineConfig.load(server.getServerDirectory().toPath().resolve("config"));
        if (!config.enabled()) {
            bridge = null;
            lastError = "";
            return;
        }
        try {
            KingdomEngineTransport transport =
                    new KingdomEngineGrpcTransport(config.host(), config.port(), config.requestTimeoutMillis());
            KingdomEngineMinecraftWorld world = new KingdomEngineMinecraftWorld(server);
            // The journal of the executed plans survives the restart of the
            // server: a plan is never executed twice.
            KingdomEnginePlanJournal journal = KingdomEnginePlanJournal.get(server);
            // The deliveries that wait for the real handover of the goods also
            // survive the restart: the goods stay on their way.
            KingdomEngineDeliveryJournal deliveries = KingdomEngineDeliveryJournal.get(server);
            KingdomEngineExecutor executor = new KingdomEngineExecutor(world, world, deliveries);
            bridge = new KingdomEngineBridge(config, transport,
                    tick -> KingdomEngineObservations.collect(server, tick), executor, journal, deliveries, world);
            lastError = "";
        } catch (RuntimeException error) {
            bridge = null;
            lastError = error.getMessage() == null ? error.toString() : error.getMessage();
        }
    }

    /** Stops the bridge when the server stops. */
    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        KingdomEngineBridge current = bridge;
        bridge = null;
        if (current != null) {
            current.shutdown();
        }
    }

    /** Feeds the engine with the observations of the world and applies its plans. */
    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        KingdomEngineBridge current = bridge;
        if (current == null) {
            return;
        }
        MinecraftServer server = event.getServer();
        current.tick(server.getTickCount());
    }

    /** Registers the diagnostic commands of the bridge. */
    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        register(event.getDispatcher());
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("engine")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("status")
                        .executes(context -> {
                            context.getSource().sendSuccess(() -> Component.literal(describe()), false);
                            return 1;
                        }))
                .then(Commands.literal("info")
                        .executes(context -> {
                            context.getSource().sendSuccess(() -> Component.literal(describe()), false);
                            return 1;
                        })));
    }

    /** Human readable state of the bridge. */
    public static String describe() {
        KingdomEngineBridge current = bridge;
        if (current == null) {
            return "Kingdom Engine: не подключён" + (lastError.isEmpty() ? "" : " (" + lastError + ")");
        }
        KingdomEngineStatus status = current.status();
        return "Kingdom Engine: " + status + ", тик движка " + status.engineTick()
                + (status.lastError().isEmpty() ? "" : " | " + status.lastError());
    }

    /** Live status of the bridge, empty when the engine is not connected. */
    public static KingdomEngineStatus status() {
        KingdomEngineBridge current = bridge;
        return current == null ? null : current.status();
    }
}
