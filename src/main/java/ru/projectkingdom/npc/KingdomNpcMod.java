package ru.projectkingdom.npc;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Item;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.InteractionResult;
import net.minecraft.core.BlockPos;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import ru.projectkingdom.core.KingdomBookGuardian;
import ru.projectkingdom.core.KingdomBookRegistry;
import ru.projectkingdom.economy.KingdomEconomyRegistry;
import ru.projectkingdom.enterprise.KingdomEnterpriseRegistry;
import ru.projectkingdom.enterprise.EnterpriseAccessService;
import ru.projectkingdom.network.KingdomNetwork;
import ru.projectkingdom.settlement.KingdomSettlementRegistry;
import ru.projectkingdom.administration.KingdomAdministrationRegistry;
import ru.projectkingdom.administration.AdministrativeAccessService;

import java.util.Locale;
import java.util.UUID;

@Mod(KingdomNpcMod.MOD_ID)
public final class KingdomNpcMod {
    public static final String MOD_ID = "kingdomnpc";
    private static final int TICKS_PER_DAY = 24000;
    private static final int MAX_NPCS = 50; // Alpha safeguard; not a population ceiling in final design.
    /** The working tools of TFC are not in the vanilla tool tags. */
    private static final TagKey<Item> TFC_PICKAXES = TagKey.create(Registries.ITEM,
        new ResourceLocation("tfc", "pickaxes"));
    private static final TagKey<Item> TFC_SHOVELS = TagKey.create(Registries.ITEM,
        new ResourceLocation("tfc", "shovels"));
    /**
     * The residents that are in the middle of a physical action.
     *
     * <p>The sweep of the physical work runs once per forty ticks, but a
     * resident that is already working continues on the next tick: the time
     * between two broken blocks is the time of the block, not the time of the
     * sweep.
     */
    private static final java.util.Set<UUID> ACTIVE_WORK = new java.util.HashSet<>();

    public KingdomNpcMod() {
        KingdomCurrency.register();
        KingdomManagedStorage.register();
        KingdomDemandBoardBlock.register();
        KingdomAvalonMintBlock.register();
        KingdomBookRegistry.register(FMLJavaModLoadingContext.get().getModEventBus());
        KingdomEconomyRegistry.register(FMLJavaModLoadingContext.get().getModEventBus());
        KingdomEnterpriseRegistry.register();
        KingdomConstructionRegistry.register();
        KingdomAdministrationRegistry.register();
        KingdomSettlementRegistry.register();
        ru.projectkingdom.housing.KingdomHousingRegistry.register();
        ru.projectkingdom.trade.KingdomMarketRegistry.register();
        ru.projectkingdom.maritime.KingdomPortRegistry.register();
        ru.projectkingdom.life.KingdomLifeRegistry.register();
        KingdomCreativeTabs.register(FMLJavaModLoadingContext.get().getModEventBus());
        ru.projectkingdom.npc.compat.KingdomMcaProfessions.register(FMLJavaModLoadingContext.get().getModEventBus());
        KingdomNetwork.register();
        new KingdomFemaleOutfitSync();
        MinecraftForge.EVENT_BUS.register(new KingdomBookGuardian());
        MinecraftForge.EVENT_BUS.register(new ru.projectkingdom.quest.AvalonStartService());
        // The peace rules of the city territory: no hostile spawns and no
        // attacks on players and peaceful residents inside a city.
        MinecraftForge.EVENT_BUS.register(new ru.projectkingdom.state.KingdomTerritoryEvents());
        // A sign in a plot opens the land desk of that plot.
        MinecraftForge.EVENT_BUS.register(new KingdomLandSignHandler());
        MinecraftForge.EVENT_BUS.register(this);
        MinecraftForge.EVENT_BUS.register(new ru.projectkingdom.maritime.KingdomMaritimeEvents());
        MinecraftForge.EVENT_BUS.register(new ru.projectkingdom.life.KingdomLifeService());
        MinecraftForge.EVENT_BUS.register(new ru.projectkingdom.life.KingdomLifeEvents());
    }

    /** Register rooms even if another mod's block-use handler canceled the click.
     * While the player has an explicit room-selection session the click belongs
     * to Kingdom, not to the block's inventory/UI. */
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST,
                    receiveCanceled=true)
    public void selectWarehouseCorners(PlayerInteractEvent.RightClickBlock event){
        // Forge can deliver both hands for one click; each survey needs two distinct clicks.
        if(event.getHand()!=net.minecraft.world.InteractionHand.MAIN_HAND
                ||!(event.getEntity() instanceof ServerPlayer player))return;
        var warehouse=ru.projectkingdom.administration.KingdomCentralWarehouseRooms.get(player.getServer());
        if(!warehouse.hasSession(player.getUUID()))return;
        if(!event.getItemStack().isEmpty()){
            // The user can switch away from an item without losing the first
            // corner. A wrong hand does not silently restart the whole survey.
            player.sendSystemMessage(Component.literal("[Центральный склад] Нужна пустая основная рука. Первая точка сохранена; выберите пустой слот и повторите ПКМ."));
        }else{
            var outcome=warehouse.select(player,event.getPos());
            String notice=ru.projectkingdom.administration.KingdomCentralWarehouseRooms.message(outcome);
            if(outcome!=ru.projectkingdom.administration.KingdomCentralWarehouseRooms.Result.CREATED
                    &&outcome!=ru.projectkingdom.administration.KingdomCentralWarehouseRooms.Result.FIRST_CORNER
                    &&warehouse.hasSession(player.getUUID()))
                notice+=" Первая точка сохранена; укажите вторую ещё раз.";
            player.sendSystemMessage(Component.literal("[Центральный склад] "+notice));
        }
        event.setCancellationResult(InteractionResult.SUCCESS);event.setCanceled(true);
    }

    /** Protected municipal bank vault: mark opposite corners with an empty-hand click. */
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public void selectBankVaultCorners(PlayerInteractEvent.RightClickBlock event){
        // Ignore the off-hand echo or the first corner is immediately reused as the second.
        if(event.getHand()!=net.minecraft.world.InteractionHand.MAIN_HAND
                ||!(event.getEntity() instanceof ServerPlayer player))return;
        var survey=ru.projectkingdom.administration.KingdomBankVaultRooms.get(player.getServer());
        if(!survey.hasSession(player.getUUID()))return;
        if(!event.getItemStack().isEmpty()){
            ru.projectkingdom.administration.KingdomBankVaultRooms.cancel(player.getUUID());
            player.sendSystemMessage(Component.literal("[Банк] Для разметки освободите руку, затем нажмите кнопку разметки заново."));
        }else{
            var result=survey.select(player,event.getPos());
            String notice=ru.projectkingdom.administration.KingdomBankVaultRooms.message(result);
            if(result!=ru.projectkingdom.administration.KingdomBankVaultRooms.Result.CREATED
                    &&result!=ru.projectkingdom.administration.KingdomBankVaultRooms.Result.EXPANDED
                    &&result!=ru.projectkingdom.administration.KingdomBankVaultRooms.Result.FIRST_CORNER
                    &&survey.hasSession(player.getUUID()))
                notice+=" Первая точка сохранена; укажите вторую ещё раз.";
            player.sendSystemMessage(Component.literal("[Банк] "+notice));
        }
        event.setCancellationResult(InteractionResult.SUCCESS);event.setCanceled(true);
    }
    /** Mine shaft footprint: two owned horizontal corners, server-authoritative. */
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST,receiveCanceled=true)
    public void selectMineShaft(PlayerInteractEvent.RightClickBlock event) {
        KingdomMineSelection.select(event);
    }

    /** Enterprise selection owns these two clicks, including canceled inventory clicks. */
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST, receiveCanceled=true)
    public void selectEnterpriseCorners(PlayerInteractEvent.RightClickBlock event){
        ru.projectkingdom.enterprise.EnterpriseBuildingSelection.select(event);
    }

    /** Room/building surveying is a private two-click server session. */
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public void selectRentalCorners(PlayerInteractEvent.RightClickBlock event) {
        ru.projectkingdom.property.KingdomRentalSelection.handle(event);
    }

    /** Blueprint copying: two right-clicked corners on an owned, loaded building. */
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public void chooseBlueprintCopyCorners(PlayerInteractEvent.RightClickBlock event) {
        KingdomStructureCopy.handle(event);
    }

    // Farmer field selection is bound to a specific owned farm and right-clicked soil.
    /** Capture only drops from Kingdom's explicitly permitted, synchronous TFC culling. */
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public void onOwnedLivestockDrops(net.minecraftforge.event.entity.living.LivingDropsEvent event){
        KingdomTfcButcheryWork.onRealDrops(event);
        KingdomProfessionWork.onRealDrops(event);
    }

    @SubscribeEvent public void chooseFarmCorner(PlayerInteractEvent.RightClickBlock event) {
        if(KingdomForestSelection.select(event))return;
        KingdomFarmSelection.select(event);
    }

    // One-click binding: after choosing a button in NPC menu, right-click a real chest.
    private static final Map<UUID, BindRequest> BINDING = new ConcurrentHashMap<>();
    private record BindRequest(int npcId, String role, String dimension) {}
    public static void beginBind(ServerPlayer p, int id, boolean source) {
        beginBindRole(p,id,source?"raw":"finished");
    }
    public static void beginBindRole(ServerPlayer p, int id, String role) {
        if (!role.equals("raw") && !role.equals("finished") && !role.equals("workstation")) return;
        BINDING.put(p.getUUID(), new BindRequest(id,role,p.level().dimension().location().toString()));
        p.sendSystemMessage(Component.literal("[Королевство] Нажми ПКМ по "+(role.equals("workstation")?"рабочей станции":"нужному складу")+" на своей территории."));
    }
    /** Shift + right click with a compass opens the entire kingdom UI without chat commands. */
    @SubscribeEvent public void openKingdomMenu(PlayerInteractEvent.RightClickItem event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (!player.isShiftKeyDown() || !event.getItemStack().is(Items.COMPASS)) return;
        KingdomMainMenu.open(player);
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
    }
    /**
     * Ancient-Warfare-style construction control:
     * drafting table/legacy lectern -> choose blueprint; crafted hammer ->
     * one fully verified and physically paid placement; blueprint -> preview.
     */
    @SubscribeEvent public void architectLectern(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player)
                || event.getHand() != net.minecraft.world.InteractionHand.MAIN_HAND) return;
        ServerLevel level = player.serverLevel();
        BlockPos marker = event.getPos();
        if (!KingdomConstructionMarkers.isMarker(level, marker)) return;

        var data = KingdomConstructionData.get(player.getServer());
        var project = data.atMarker(level.dimension().location().toString(),
            marker.getX(), marker.getY(), marker.getZ());
        ItemStack held = player.getItemInHand(event.getHand());
        // The construction enterprise core remains an enterprise first:
        // ordinary right-click opens its existing management UI. The menu's
        // Architect button launches the draft workflow using this core.
        if (level.getBlockState(marker).is(
                ru.projectkingdom.enterprise.KingdomEnterpriseRegistry.CONSTRUCTION.get())
                && !held.is(KingdomConstructionRegistry.BUILDERS_HAMMER.get())
                && !held.is(KingdomConstructionRegistry.BUILDING_BLUEPRINT.get()))
            return;
        // A block held in the hand is a normal placement attempt, not a menu click.
        if (BindingInteractionPolicy.allowsPlacement(event.getItemStack())) return;

        if (held.is(KingdomConstructionRegistry.BUILDERS_HAMMER.get())) {
            if (project == null) {
                player.sendSystemMessage(Component.literal("[Строительство] Выбери здание на чертёжном столе и создай проект."));
            } else if (!data.mayAssist(project.id(), player.getUUID())) {
                player.sendSystemMessage(Component.literal("[Строительство] Нет разрешения: попроси владельца пригласить тебя в строительную бригаду."));
            } else {
                var step = KingdomConstructionWork.placeNext(player.getServer(), level, project);
                var progress = data.progress(project.id());
                var design = KingdomConstructionPlans.resolve(player.getServer(),project.design());
                int total = design == null ? 0 : design.blocks().size();
                player.sendSystemMessage(Component.literal("[Строительство] " + step.result().message()
                    + " — " + progress + "/" + total
                    + (step.target() == null ? "" : " (" + step.target().toShortString() + ")")));
                if (step.result() == KingdomConstructionWork.Result.PLACED && !player.isCreative()) {
                    held.hurtAndBreak(1, player, broken -> broken.broadcastBreakEvent(event.getHand()));
                }
            }
        } else if (project != null
                && held.is(KingdomConstructionRegistry.BUILDING_BLUEPRINT.get())) {
            if (!data.mayAssist(project.id(), player.getUUID())) {
                player.sendSystemMessage(Component.literal("[Строительство] Чужой чертёж: приглашение строителя отсутствует."));
            } else {
                var step = KingdomConstructionWork.next(player.getServer(), project);
                int count = KingdomConstructionPreview.show(player, project);
                player.sendSystemMessage(Component.literal("[Чертёж] 3D-контур: "+count
                    +" недостроенных блоков (точки из частиц, до 144 за просмотр). "
                    + (step.target() == null ? step.result().message()
                        : "Следующий: "+step.material()+", "+step.target().toShortString())));
            }
        } else if (project != null) {
            if (data.mayAssist(project.id(), player.getUUID()))
                KingdomMainMenu.openSite(player, project.id());
            else
                player.sendSystemMessage(Component.literal("[Строительство] Чужая строительная площадка."));
        } else {
            KingdomMainMenu.openArchitect(player);
        }
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
    }
    @SubscribeEvent public void bankCounter(PlayerInteractEvent.RightClickBlock event) {
        if(!(event.getEntity() instanceof ServerPlayer player))return;
        if(BindingInteractionPolicy.allowsPlacement(event.getItemStack()))return;
        if(!KingdomBankData.get(player.getServer()).branch(player.serverLevel(),event.getPos()))return;
        KingdomMainMenu.openBank(player);
        event.setCancellationResult(InteractionResult.SUCCESS);event.setCanceled(true);
    }
    /** Registered warehouse counter: sneak-right-click opens the order desk instead of its inventory. */
    @SubscribeEvent public void warehouseCounter(PlayerInteractEvent.RightClickBlock event) {
        if(!(event.getEntity() instanceof ServerPlayer player) || !player.isShiftKeyDown())return;
        if(BindingInteractionPolicy.allowsPlacement(event.getItemStack()))return;
        if(!KingdomWarehouseMarket.get(player.getServer()).isDesk(player.serverLevel(),event.getPos()))return;
        KingdomMainMenu.openWarehouse(player);
        event.setCancellationResult(InteractionResult.SUCCESS);event.setCanceled(true);
    }
    /** Local trade is opened only from an existing BUY notice at a registered counter.
     * No polling, automatic chunk loads, or arbitrary-item test pricing.
     * A second, already loaded container directly beside the counter receives goods.
     */
    @SubscribeEvent public void simplePhysicalTrade(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !player.isShiftKeyDown()) return;
        if (BindingInteractionPolicy.allowsPlacement(event.getItemStack())) return;
        var level = player.serverLevel();
        var position = event.getPos();
        var enterprises = KingdomEnterpriseData.get(player.getServer());
        for (var firm : enterprises.all()) {
            var counter = enterprises.counter(firm.id());
            if (counter == null || !counter.dimension().equals(level.dimension().location().toString())
                    || !counter.pos().equals(position) || !enterprises.atCounter(player, firm.id())) continue;
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
            if (!(level.getBlockEntity(position) instanceof net.minecraft.world.Container cashbox)) return;
            // The trade block works only with the cash desk and the raw storage
            // bound to this enterprise. Any neighbouring container is not a store.
            var cashBinding=enterprises.storageBinding(firm.id(),
                    ru.projectkingdom.enterprise.EnterpriseBindingRole.CASHBOX);
            if(cashBinding!=null&&!cashBinding.pos().equals(position)){
                player.sendSystemMessage(Component.literal("[Торговля] Это не привязанная касса предприятия."));
                return;
            }
            var rawBinding=enterprises.storageBinding(firm.id(),
                    ru.projectkingdom.enterprise.EnterpriseBindingRole.RAW_STORAGE);
            net.minecraft.world.Container warehouse=null;
            if(rawBinding!=null&&rawBinding.dimension().equals(level.dimension().location().toString())){
                var rawPos=rawBinding.pos();
                if(level.hasChunkAt(rawPos)&&level.getBlockEntity(rawPos) instanceof net.minecraft.world.Container found
                        &&found!=cashbox)warehouse=found;
            }
            if (warehouse == null) {
                player.sendSystemMessage(Component.literal("[Торговля] Привяжите склад сырья предприятия в его меню."));
                return;
            }
            try {
                var path = player.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                        .resolve("data").resolve("kingdom_trade_notices.dat");
                var board = SharedTradeNoticeBoards.get(path);
                var notices = board.offers(firm.id(), SimpleTradeNoticeBoard.Side.BUY);
                if (notices.isEmpty()) {
                    player.sendSystemMessage(Component.literal("[Торговля] У предприятия нет заявок на покупку."));
                    return;
                }
                // Select only the item held by the player. The notice determines its ID and price.
                var heldId = net.minecraft.core.registries.BuiltInRegistries.ITEM
                        .getKey(player.getMainHandItem().getItem()).toString();
                var match = notices.stream().filter(n -> n.itemId().equals(heldId)).findFirst();
                if (match.isEmpty()) {
                    player.sendSystemMessage(Component.literal("[Торговля] В руке нет товара из заявок предприятия."));
                    return;
                }
                var boundWarehouse = warehouse;
                var boundCashbox = cashbox;
                boolean opened = KingdomSimpleTradeMenu.openForNotice(player, board, match.get().id(),
                        firm.id(), boundWarehouse, boundCashbox, KingdomCurrency.COPPER.get(),
                        () -> enterprises.atCounter(player, firm.id())
                                && level.getBlockEntity(position) == boundCashbox);
                if (!opened) player.sendSystemMessage(Component.literal("[Торговля] Заявка недоступна."));
            } catch (java.io.IOException | IllegalArgumentException e) {
                player.sendSystemMessage(Component.literal("[Торговля] Не удалось прочитать заявки."));
            }
            return;
        }
    }
    @SubscribeEvent public void onLogout(PlayerEvent.PlayerLoggedOutEvent e) { BINDING.remove(e.getEntity().getUUID());KingdomFarmSelection.cancel(e.getEntity().getUUID());KingdomMineSelection.cancel(e.getEntity().getUUID());ru.projectkingdom.property.KingdomRentalSelection.cancel(e.getEntity().getUUID());EnterpriseAccessService.cancel(e.getEntity().getUUID());ru.projectkingdom.enterprise.EnterpriseBuildingSelection.cancel(e.getEntity().getUUID());AdministrativeAccessService.cancel(e.getEntity().getUUID());ru.projectkingdom.administration.KingdomBankVaultRooms.cancel(e.getEntity().getUUID());ru.projectkingdom.administration.KingdomCentralWarehouseRooms.cancel(e.getEntity().getUUID());KingdomConstructionPreview.clear(e.getEntity().getUUID());KingdomArchitectSessions.cancel(e.getEntity().getUUID());KingdomArchitectCatalog.close(e.getEntity().getUUID());KingdomStructureCopy.cancel(e.getEntity().getUUID());KingdomAdminDashboardService.close(e.getEntity().getUUID()); }
    @SubscribeEvent public void bindAdministrativeTarget(PlayerInteractEvent.RightClickBlock event){
        if(!(event.getEntity() instanceof ServerPlayer player)||!AdministrativeAccessService.hasSession(player.getUUID()))return;
        if (BindingInteractionPolicy.allowsPlacement(event.getItemStack())) {
            AdministrativeAccessService.cancel(player.getUUID());
            player.sendSystemMessage(Component.literal("[Город] Привязка отменена: вы держите строительный блок. Освободите руку и начните заново."));
            return;
        }
        String role=AdministrativeAccessService.pendingRole(player.getUUID());
        var status=AdministrativeAccessService.complete(player,player.serverLevel(),event.getPos());
        player.sendSystemMessage(Component.literal("[Город] "+role+": "
                +AdministrativeAccessService.explanation(status)));
        event.setCancellationResult(InteractionResult.SUCCESS);event.setCanceled(true);
    }
    @SubscribeEvent public void bindEnterpriseContainer(PlayerInteractEvent.RightClickBlock event){
        if(!(event.getEntity() instanceof ServerPlayer player)||!EnterpriseAccessService.hasSession(player.getUUID()))return;
        if (BindingInteractionPolicy.allowsPlacement(event.getItemStack())) {
            EnterpriseAccessService.cancel(player.getUUID());
            player.sendSystemMessage(Component.literal("[Предприятие] Привязка отменена: у вас в руке блок. Уберите его и начните привязку заново."));
            return;
        }
        String role=EnterpriseAccessService.pendingRole(player.getUUID());
        var status=EnterpriseAccessService.complete(player,player.serverLevel(),event.getPos());
        player.sendSystemMessage(Component.literal("[Предприятие] "+role+": "
                +EnterpriseAccessService.explanation(status)));
        event.setCancellationResult(InteractionResult.SUCCESS);event.setCanceled(true);
    }
    @SubscribeEvent public void bindChest(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        BindRequest request=BINDING.get(p.getUUID());
        if(request==null)return;
        if (BindingInteractionPolicy.allowsPlacement(event.getItemStack())) {
            BINDING.remove(p.getUUID());
            return;
        }
        if (!request.dimension().equals(p.level().dimension().location().toString())) {
            BINDING.remove(p.getUUID());return;
        }
        KingdomNpcData db=KingdomNpcData.get(p.getServer());
        KingdomNpcData.Worker w=db.workers.get(request.npcId());
        if(w==null || !(p.hasPermissions(2)||p.getUUID().equals(w.employer))) {
            BINDING.remove(p.getUUID());p.sendSystemMessage(Component.literal("[Королевство] Нет прав на привязку."));return;
        }
        ServerLevel level=p.serverLevel(); BlockPos pos=event.getPos();
        if(!request.role().equals("workstation") && !NpcLogistics.isContainer(level,pos)){
            p.sendSystemMessage(Component.literal("[Королевство] Выбери настоящий контейнер."));return;
        }
        if(request.role().equals("workstation") && level.getBlockState(pos).isAir()){
            p.sendSystemMessage(Component.literal("[Королевство] Выбери блок оборудования."));return;
        }
        KingdomTerritories territories=KingdomTerritories.get(p.getServer());
        String role=request.role();
        if(!territories.register(level,pos,p.getUUID(),role)){
            p.sendSystemMessage(Component.literal("[Королевство] Склад не привязан: сначала зарегистрируй свой участок командой /knpc claim здесь. Чужие участки запрещены."));
            return;
        }
        if(role.equals("raw")) {w.hasSource=true;w.sourceX=pos.getX();w.sourceY=pos.getY();w.sourceZ=pos.getZ();}
        else if(role.equals("finished")) {w.hasDestination=true;w.destX=pos.getX();w.destY=pos.getY();w.destZ=pos.getZ();}
        else {w.hasWorkstation=true;w.workX=pos.getX();w.workY=pos.getY();w.workZ=pos.getZ();}
        db.setDirty();BINDING.remove(p.getUUID());
        p.sendSystemMessage(Component.literal("[Королевство] "+(role.equals("raw")?"Склад сырья":role.equals("finished")?"Склад продукции":"Рабочая станция")+" назначен(а): "+pos.toShortString()));
        event.setCancellationResult(InteractionResult.SUCCESS);event.setCanceled(true);
    }

    private static void reply(CommandSourceStack source, String message) {
        source.sendSuccess(() -> Component.literal("[Kingdom NPC] " + message), false);
    }

    private static KingdomNpcData.Worker find(CommandSourceStack source, int id) {
        return KingdomNpcData.get(source.getServer()).workers.get(id);
    }

    /** The requirements of a resident right now, with his world when it is loaded. */
    private static java.util.List<KingdomNpcRequest> requirements(CommandSourceStack source, KingdomNpcData.Worker w) {
        for(ServerLevel level:source.getServer().getAllLevels()){
            if(!w.dimension.equals(level.dimension().location().toString()))continue;
            var entity=level.getEntity(w.entityId);
            return KingdomNpcRequests.of(level,entity instanceof Villager v?v:null,w);
        }
        return KingdomNpcRequests.of(null,null,w);
    }

    /** Where the resident stands right now, "не загружен" when its chunk is not loaded. */
    private static String position(CommandSourceStack source, KingdomNpcData.Worker worker) {
        for (ServerLevel level : source.getServer().getAllLevels()) {
            if (!worker.dimension.equals(level.dimension().location().toString())) continue;
            var entity = level.getEntity(worker.entityId);
            if (entity == null) continue;
            var at = entity.blockPosition();
            return level.dimension().location().toString() + " " + at.getX() + ", " + at.getY() + ", " + at.getZ();
        }
        return "не загружен";
    }

    /** The place of a bound warehouse of the resident. */
    private static String warehouse(KingdomNpcData.Worker w, boolean bound, int x, int y, int z) {
        if (!bound) return "не назначен";
        return w.dimension + " " + x + ", " + y + ", " + z;
    }

    /**
     * Whether the item is the working tool of a profession.
     *
     * <p>Only the tool that the enterprise handed over is a working tool of
     * the enterprise: a spare axe of the enterprise in the work bag works as
     * well. The private axe of the resident stays his own thing and is never
     * taken away with the tool of the work.
     */
    private static boolean workingTool(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return KingdomResidentInventory.isEnterpriseTool(stack);
    }

    /**
     * Returns the tools of the enterprise to the raw storage of the enterprise.
     *
     * <p>The tools that do not fit stay in the world as real items: nothing
     * disappears when the operator takes the working tool away.
     *
     * @return the number of the tools that went back to the storage.
     */
    private static int returnTools(CommandSourceStack source, KingdomNpcData.Worker worker,
                                   java.util.List<ItemStack> tools) {
        if (tools == null || tools.isEmpty()) return 0;
        ServerLevel level = null;
        for (ServerLevel candidate : source.getServer().getAllLevels()) {
            if (!worker.dimension.equals(candidate.dimension().location().toString())) continue;
            level = candidate;
            break;
        }
        var raw = level == null ? null : KingdomWorkerWarehouse.raw(level, worker);
        int returned = 0;
        for (ItemStack stack : tools) {
            if (stack == null || stack.isEmpty()) continue;
            if (raw != null && raw.ok() && raw.container() != null) {
                int inserted = KingdomResidentInventory.insertCount(raw.container(), stack);
                if (inserted > 0) {
                    raw.container().setChanged();
                    returned += inserted;
                }
            }
            // What did not fit stays in the world as a real item.
            if (!stack.isEmpty()) worker.pendingMigration.add(stack.copy());
        }
        return returned;
    }

    private static ServerPlayer player(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        return source.getPlayerOrException();
    }

    private static boolean canEdit(CommandSourceStack source, KingdomNpcData.Worker worker) {
        return source.hasPermission(2) || (source.getEntity() instanceof ServerPlayer p && p.getUUID().equals(worker.employer));
    }

    @SubscribeEvent
    public void commands(RegisterCommandsEvent event) {
        KingdomExpansionCommands.register(event);
        ru.projectkingdom.state.KingdomStateCommands.register(event);
        ru.projectkingdom.life.KingdomLifeCommands.register(event.getDispatcher());
        ru.projectkingdom.quest.AvalonStartCommands.register(event.getDispatcher());
        registerCommands(event.getDispatcher());
    }

    /**
     * Builds the whole /knpc tree and registers it.
     *
     * <p>The method is static and takes the dispatcher so the tree can be built and
     * inspected in tests without a Forge mod context.
     */
    static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        var root = Commands.literal("knpc");
        root.then(Commands.literal("talk")
            .then(Commands.argument("id", IntegerArgumentType.integer(1))
            .then(Commands.argument("phrase", StringArgumentType.greedyString()).executes(ctx -> {
                ServerPlayer speaker=player(ctx.getSource());
                var worker=find(ctx.getSource(),IntegerArgumentType.getInteger(ctx,"id"));
                boolean ok=NpcDialogueService.respond(speaker,worker,StringArgumentType.getString(ctx,"phrase"));
                if(!ok)reply(ctx.getSource(),"NPC не найден, слишком далеко или реплика пуста.");
                return ok?1:0;
            }))));
        root.then(Commands.literal("village")
            .then(Commands.literal("audit").executes(ctx -> {
                if (!(ctx.getSource().getEntity() instanceof ServerPlayer p)) return 0;
                LivingVillageAudit.report(p);
                return 1;
            }))
            .then(Commands.literal("status").executes(ctx -> {
                if (!(ctx.getSource().getEntity() instanceof ServerPlayer p)) return 0;
                VillageStatus.report(p); return 1;
            }))
            .then(Commands.literal("activate").executes(ctx -> {
                if (!(ctx.getSource().getEntity() instanceof ServerPlayer p)) return 0;
                VillageWorkActivation.activate(p); return 1;
            })));
        // Physical warehouse counter: orders cannot be purchased remotely.
        root.then(Commands.literal("warehouse")
            .then(Commands.literal("register").executes(ctx -> {
                reply(ctx.getSource(),"Старые логистические стойки сохранены только для миграции. Установите блок городского рынка.");return 0;
            })));
        // Physical market: sellers register a chest, buyers inspect live stock and prices.
        root.then(Commands.literal("market")
            .then(Commands.literal("register").then(Commands.argument("price",IntegerArgumentType.integer(1,100000)).executes(ctx -> {
                ServerPlayer p=player(ctx.getSource());
                if(!KingdomMainMenu.isNearAdministrative(p,ru.projectkingdom.administration.AdministrativeKind.CITY_MARKET)){
                    reply(ctx.getSource(),"Торговый склад можно выставить только у активного городского рынка.");return 0;}
                BlockPos pos=p.blockPosition().below();
                boolean ok=KingdomWarehouseMarket.get(p.getServer()).register(p.serverLevel(),pos,p.getUUID(),IntegerArgumentType.getInteger(ctx,"price"));
                reply(ctx.getSource(),ok?"Торговый сундук зарегистрирован: "+pos.toShortString():"Встань на свой зарегистрированный сундук на своей территории.");
                return ok?1:0;
            })))
            .then(Commands.literal("remove").executes(ctx -> {
                ServerPlayer p=player(ctx.getSource());
                boolean ok=KingdomWarehouseMarket.get(p.getServer()).remove(p.serverLevel(),p.blockPosition().below(),p.getUUID());
                reply(ctx.getSource(),ok?"Торговый сундук снят с продажи.":"Нет твоего торгового сундука под ногами.");return ok?1:0;
            }))
            .then(Commands.literal("find")
                .then(Commands.argument("item",StringArgumentType.word())
                    .then(Commands.argument("count",IntegerArgumentType.integer(1,2304)).executes(ctx -> {
                        ServerPlayer p=player(ctx.getSource());
                        String item=StringArgumentType.getString(ctx,"item");
                        int count=IntegerArgumentType.getInteger(ctx,"count");
                        var marketTown=KingdomMainMenu.nearbyAdministrativeTown(p,ru.projectkingdom.administration.AdministrativeKind.CITY_MARKET);
                        if(marketTown==null){reply(ctx.getSource(),"Подойди к активному городскому рынку.");return 0;}
                        var quotes=KingdomWarehouseMarket.get(p.getServer()).cityMarketSearch(p.serverLevel(),marketTown,item,count);
                        if(quotes.isEmpty()) {reply(ctx.getSource(),"Нет загруженных складов с таким количеством товара.");return 0;}
                        for(int i=0;i<Math.min(8,quotes.size());i++) {
                            var q=quotes.get(i);
                            reply(ctx.getSource(),"#"+i+" | Продавец "+q.stall().owner()+" | "+q.stall().pos().toShortString()+" | остаток "+q.available()+" | цена за заказ "+q.totalCopper()+" медных");
                        }
                        return quotes.size();
                    })))));
        // Checkout requires proximity to a registered warehouse counter; quoteIndex is 0-based
        // from /knpc market find. This does not yet dispatch an NPC or settle the seller.
        root.then(Commands.literal("supply")
            .then(Commands.literal("order")
                .then(Commands.argument("item",StringArgumentType.word())
                    .then(Commands.argument("count",IntegerArgumentType.integer(1,2304))
                        .then(Commands.argument("quoteIndex",IntegerArgumentType.integer(0,100))
                            .executes(ctx -> {
                                ServerPlayer p=player(ctx.getSource());
                                String item=StringArgumentType.getString(ctx,"item");
                                int count=IntegerArgumentType.getInteger(ctx,"count");
                                int index=IntegerArgumentType.getInteger(ctx,"quoteIndex");
                                if(!KingdomMainMenu.isNearAdministrative(p,ru.projectkingdom.administration.AdministrativeKind.CITY_MARKET)){
                                    reply(ctx.getSource(),"Подойди к активному городскому рынку.");return 0;}
                                var order=KingdomWarehouseMarket.get(p.getServer()).checkout(
                                    p,item,count,index,p.blockPosition().below(),10);
                                reply(ctx.getSource(),order==null
                                    ?"Заказ не оформлен: проверь товар, остатки, свой сундук и наличные."
                                    :"Заказ "+order.id+" оплачен: "+order.goodsPrice+" за товар + "+order.deliveryFee
                                        +" за доставку. Средства зарезервированы; курьер пока не назначен.");
                                return order==null?0:1;
                            }))))));
        // Safe escrow operations: actual player wallets and proximity to physical trade point.
        root.then(Commands.literal("supply")
            .then(Commands.literal("refund").then(Commands.argument("id",StringArgumentType.word()).executes(ctx -> {
                ServerPlayer p=player(ctx.getSource());
                try {
                    var orders=KingdomSupplyOrders.get(p.getServer());
                    boolean ok=orders.refund(java.util.UUID.fromString(StringArgumentType.getString(ctx,"id")),p);
                    if(ok)p.getInventory().setChanged();
                    reply(ctx.getSource(),ok?"Наличные возвращены в кошелёк; заказ отменён.":"Возврат невозможен: заказ уже в работе, оплачен продавцу или кошелёк недоступен.");
                    return ok?1:0;
                } catch(IllegalArgumentException ex){reply(ctx.getSource(),"Неверный номер заказа.");return 0;}
            })))
            .then(Commands.literal("seller-collect").then(Commands.argument("id",StringArgumentType.word()).executes(ctx -> {
                ServerPlayer p=player(ctx.getSource());
                try {
                    var orders=KingdomSupplyOrders.get(p.getServer());
                    var o=orders.find(java.util.UUID.fromString(StringArgumentType.getString(ctx,"id")));
                    if(o==null || !o.dimension.equals(p.serverLevel().dimension().location().toString())
                            || p.distanceToSqr(o.source.getX()+0.5,o.source.getY()+0.5,o.source.getZ()+0.5)>64) {
                        reply(ctx.getSource(),"Продавец должен находиться рядом со своим торговым сундуком.");return 0;
                    }
                    boolean ok=orders.collectGoodsCash(o.id,p);
                    if(ok)p.getInventory().setChanged();
                    reply(ctx.getSource(),ok?"Оплата за товар выдана наличными. Товар теперь можно забирать.":"Получение оплаты недоступно или уже выполнено.");
                    return ok?1:0;
                }catch(IllegalArgumentException ex){reply(ctx.getSource(),"Неверный номер заказа.");return 0;}
            })))
            .then(Commands.literal("status").then(Commands.argument("id",StringArgumentType.word()).executes(ctx -> {
                ServerPlayer p=player(ctx.getSource());
                try {
                    var o=KingdomSupplyOrders.get(p.getServer()).find(java.util.UUID.fromString(StringArgumentType.getString(ctx,"id")));
                    if(o==null || (!o.buyer.equals(p.getUUID())&&!o.seller.equals(p.getUUID())))return 0;
                    reply(ctx.getSource(),"Заказ "+o.id+": "+o.state+"; забрано "+o.pickedUp+"/"+o.count+"; доставлено "+o.delivered+"; резерв товара "+o.goodsEscrow+"; доставки "+o.deliveryEscrow);
                    return 1;
                }catch(IllegalArgumentException ex){reply(ctx.getSource(),"Неверный номер заказа.");return 0;}
            }))));
        // Operator-only recovery: never invents missing items or money.
        root.then(Commands.literal("supply-recovery").requires(source -> source.hasPermission(2))
            .then(Commands.literal("inspect").then(Commands.argument("id",StringArgumentType.word()).executes(ctx -> {
                try {
                    var o=KingdomSupplyOrders.get(ctx.getSource().getServer()).find(UUID.fromString(StringArgumentType.getString(ctx,"id")));
                    if(o==null){reply(ctx.getSource(),"Заказ не найден.");return 0;}
                    reply(ctx.getSource(),"Заказ "+o.id+" ["+o.state+"] "+o.itemId+" x"+o.count
                        +"; продавец "+o.source+"; покупатель "+o.destination+"; измерение "+o.dimension
                        +"; курьер "+o.courier+"; получено "+o.pickedUp+"; доставлено "+o.delivered
                        +"; журнал "+o.pendingKind+" x"+o.pendingQuantity
                        +"; до операции "+o.pendingPickedBefore+"/"+o.pendingDeliveredBefore
                        +". Проверьте реальные сундуки, NPC и повозку перед восстановлением.");
                    return 1;
                }catch(IllegalArgumentException ex){reply(ctx.getSource(),"Неверный UUID.");return 0;}
            })))
            .then(Commands.literal("resolve").then(Commands.argument("id",StringArgumentType.word())
                .then(Commands.argument("kind",StringArgumentType.word())
                    .then(Commands.argument("actualDelta",IntegerArgumentType.integer(0,2304)).executes(ctx -> {
                        try {
                            var kind=KingdomSupplyOrders.TransferKind.valueOf(StringArgumentType.getString(ctx,"kind").toUpperCase(Locale.ROOT));
                            var orders=KingdomSupplyOrders.get(ctx.getSource().getServer());
                            UUID id=UUID.fromString(StringArgumentType.getString(ctx,"id"));
                            int delta=IntegerArgumentType.getInteger(ctx,"actualDelta");
                            boolean ok=orders.reconcile(id,kind,delta);
                            reply(ctx.getSource(),ok?"Журнал сверки закрыт. Физические предметы не изменены."
                                :"Отказ: неверные данные или счётчики. Ничего не изменено.");
                            return ok?1:0;
                        }catch(IllegalArgumentException ex){reply(ctx.getSource(),"Неверный UUID или тип PICKUP/DELIVERY.");return 0;}
                    }))))));
        // Admin diagnostics and operator-verified acknowledgement only. No replay, money minting,
        // inventory reconstruction, or automatic crash recovery.
        root.then(Commands.literal("economy-recovery").requires(source -> source.hasPermission(4))
            .then(Commands.literal("list").executes(ctx -> {
                var finance=KingdomEnterpriseData.get(ctx.getSource().getServer());
                int count=0;
                for(var trade:finance.trades())if(trade.state()!=KingdomEnterpriseData.TradeState.SETTLED){
                    reply(ctx.getSource(),"ТРЕБУЕТ СВЕРКИ: "+trade.id()+" покупатель "+trade.buyer()
                        +" продавец "+trade.seller()+" "+trade.count()+" шт.; цена "+trade.copper()+" мед.");
                    count++;
                }
                if(count==0)reply(ctx.getSource(),"Незакрытых сделок нет.");
                return count;
            }))
            .then(Commands.literal("inspect").then(Commands.argument("id",StringArgumentType.word()).executes(ctx -> {
                try {
                    UUID id=UUID.fromString(StringArgumentType.getString(ctx,"id"));
                    var result=KingdomEnterpriseData.get(ctx.getSource().getServer())
                            .assessTrade(ctx.getSource().getLevel(),id);
                    reply(ctx.getSource(),"Сверка "+id+": "+result
                            +". BEFORE — до сделки, AFTER — после, MIXED_OR_CHANGED — расхождение; "
                            +"LEGACY_UNVERIFIABLE — старый формат. Команда ничего не изменяет.");
                    return 1;
                }catch(IllegalArgumentException ex){reply(ctx.getSource(),"Неверный UUID.");return 0;}
            })))
            .then(Commands.literal("ack").then(Commands.argument("id",StringArgumentType.word()).executes(ctx -> {
                try {
                    UUID id=UUID.fromString(StringArgumentType.getString(ctx,"id"));
                    var finance=KingdomEnterpriseData.get(ctx.getSource().getServer());
                    var assessment=finance.assessTrade(ctx.getSource().getLevel(),id);
                    if(assessment!=TradeWriteAheadJournal.RecoveryAssessment.AFTER){
                        reply(ctx.getSource(),"Отказ: фактические деньги и товары не соответствуют состоянию "
                                +"после сделки ("+assessment+"). Нужна ручная проверка; ничего не изменено.");
                        return 0;
                    }
                    boolean ok=finance.acknowledgeVerified(ctx.getSource().getLevel(),id);
                    reply(ctx.getSource(),ok?"Сверка подтверждена администратором; предметы и деньги НЕ изменены."
                        :"Невозможно закрыть: ID неизвестен либо нет статуса NEEDS_RECONCILIATION.");
                    return ok?1:0;
                }catch(IllegalArgumentException ex){reply(ctx.getSource(),"Неверный UUID.");return 0;}
            }))));
        // Optional, read-only MineColonies discovery. Never modifies citizens or colony ownership.
        root.then(Commands.literal("colonies").executes(ctx -> {
            if (!(ctx.getSource().getEntity() instanceof ServerPlayer player)) {
                reply(ctx.getSource(), "Команда доступна только игроку."); return 0;
            }
            MineColoniesBridge.reportNearby(player);
            return 1;
        }));

        // A bank counter is a real lodestone registered at its physical location.
        // The whole branch is built before it is attached to /knpc. Brigadier turns a
        // builder into a command node at the moment of attachment, so a child added
        // to the builder after that moment would never reach the dispatcher.
        var bankCmd=Commands.literal("bank")
            .then(Commands.literal("register").executes(ctx -> {
                reply(ctx.getSource(),"Регистрация старых Lodestone-банков отключена. Установите блок банка; старые записи сохраняются для миграции.");return 0;
            }))
            .then(Commands.literal("stats").executes(ctx->{
                var server=ctx.getSource().getServer();
                // The report must show the real numbers, so the network is refreshed first.
                KingdomBankBridge.importLegacy(server);
                KingdomBankBridge.syncEnterprises(server);
                KingdomBankBridge.syncSovereign(server);
                var network=KingdomBankNetwork.get(server);
                var admin=ru.projectkingdom.administration.KingdomAdministrationData.get(server);
                long cities=0,deposits=0,treasuries=0,firms=0,firmCash=0;
                for(var town:KingdomCivicsData.get(server).towns()){
                    cities++;
                    deposits+=admin.bankReserve(town.id());
                    treasuries+=admin.treasuryReserve(town.id());
                }
                for(var firm:KingdomEnterpriseData.get(server).all()){firms++;firmCash+=firm.cash();}
                reply(ctx.getSource(),"Банковская сеть: банков "+network.banks().size()+", счетов "+network.accounts().size()
                    +", кредитов "+network.loans().size()+", физический резерв "+network.totalReserves()
                    +", обязательства клиентов "+network.totalClaims()+", непогашенные кредиты "
                    +network.totalOutstandingLoans()+".");
                reply(ctx.getSource(),"Города: "+cities+", вклады жителей "+deposits+", казна поселений "+treasuries
                    +". Предприятия: "+firms+", их кассы "+firmCash+". Казна Avalon: "
                    +KingdomBankBridge.sovereignReserve(server)+". Номиналы: "+KingdomBankNetwork.denominations()+".");
                return 1;
            }));
        root.then(bankCmd);
        root.then(Commands.literal("residents").requires(s -> s.hasPermission(2))
            .then(Commands.literal("audit").executes(ctx->{
                var player=ctx.getSource().getPlayerOrException();
                KingdomResidentSafety.audit(player,false);
                return 1;
            }))
            .then(Commands.literal("repair").executes(ctx->{
                var player=ctx.getSource().getPlayerOrException();
                KingdomResidentSafety.audit(player,true);
                return 1;
            })));
        // The schedule of the day, the skills and the career of every resident.
        // The release check of the mine: a real mine, a real resident, a real
        // depot and a real warehouse on the server itself.
        root.then(Commands.literal("rc-mine").requires(s -> s.hasPermission(2))
            .then(Commands.literal("start").executes(ctx -> {
                var src=ctx.getSource();
                String text=KingdomRcMineTest.start(src.getServer(),src.getEntity()==null
                    ? src.getServer().getSingleplayerProfile()==null
                        ? java.util.UUID.randomUUID()
                        : java.util.UUID.randomUUID()
                    : src.getEntity().getUUID());
                reply(src,text);
                return 1;
            }))
            .then(Commands.literal("report").executes(ctx -> {
                reply(ctx.getSource(),KingdomRcMineTest.report(ctx.getSource().getServer()));
                return 1;
            })));
        root.then(Commands.literal("schedule").executes(ctx -> {
            var server=ctx.getSource().getServer();
            var data=KingdomNpcData.get(server);
            var development=KingdomResidentDevelopment.get(server);
            for(var w:data.all()){
                var mode=KingdomResidentSchedule.modeOf(server,w.entityId,w);
                StringBuilder skills=new StringBuilder();
                development.skillsOf(w.entityId).forEach((name,skill)->
                    skills.append(name).append(' ').append(skill.level()).append("ур. "));
                StringBuilder career=new StringBuilder();
                for(var step:development.careerOf(w.entityId))career.append(step.job()).append(' ');
                StringBuilder tools=new StringBuilder();
                if(!w.fieldTool.isEmpty())tools.append(w.fieldTool.getHoverName().getString());
                for(var stack:w.fieldInventory)if(!stack.isEmpty())
                    tools.append(", ").append(stack.getHoverName().getString())
                        .append(" x").append(stack.getCount());
                // The real container of the resident, as the world sees it.
                StringBuilder real=new StringBuilder();
                StringBuilder nativeSchedule=new StringBuilder();
                for(ServerLevel level:server.getAllLevels()){
                    var entity=level.getEntity(w.entityId);
                    if(!(entity instanceof Villager resident))continue;
                    if (KingdomMcaAdapter.isResident(resident)) {
                        var snapshot = KingdomMcaSchedule.inspect(resident,resident.getBrain().getSchedule());
                        nativeSchedule.append(" | MCA график: ").append(snapshot.scheduledActivity())
                            .append(" / сейчас: ").append(snapshot.currentActivity())
                            .append(" / управление: ").append(snapshot.moveState()).append('/').append(snapshot.chore())
                            .append(" | отдых: ").append(KingdomResidentRestController.status(w.entityId))
                            .append(" / энергия: ").append(w.energy);
                    }
                    var personal=KingdomResidentInventory.personal(resident);
                    if(personal==null){real.append("нет контейнера");break;}
                    for(int i=0;i<personal.getContainerSize();i++){
                        var stack=personal.getItem(i);
                        if(stack.isEmpty())continue;
                        if(real.length()>0)real.append(", ");
                        real.append(stack.getHoverName().getString()).append(" x").append(stack.getCount());
                    }
                    if(real.length()==0)real.append("пусто");
                    break;
                }
                final String skillText=skills.toString();
                final String careerText=career.toString();
                final String toolText=tools.toString();
                final String realText=real.toString();
                ctx.getSource().sendSuccess(()->Component.literal("#"+w.id+" "+w.name
                    +" | "+KingdomResidentSchedule.describe(mode)
                    +" | профессия: "+(w.job==null||w.job.isBlank()?"—":w.job)
                    +" | навыки: "+(skillText.isEmpty()?"нет":skillText)
                    +" | карьера: "+(careerText.isEmpty()?"нет":careerText)
                    +" | сумка: "+(toolText.isEmpty()?"пусто":toolText)
                    +" | контейнер: "+(real.length()==0?"нет жителя":real.toString())
                    +" | состояние: "+w.mineStatus+nativeSchedule),false);
            }
            return 1;
        }));
        root.then(Commands.literal("spawn").requires(s -> s.hasPermission(2))
            .then(Commands.argument("job", StringArgumentType.word()).suggests((c,b) -> {
                for (String job : new String[]{"free", "farmer", "smith", "miner", "lumberjack", "merchant", "guard", "builder"}) b.suggest(job);
                return b.buildFuture();
            }).executes(ctx -> {
                CommandSourceStack src = ctx.getSource();
                String job;
                try { job = NpcEconomy.normalizeJob(StringArgumentType.getString(ctx, "job")); }
                catch (IllegalArgumentException ex) { reply(src, ex.getMessage()); return 0; }
                KingdomNpcData db = KingdomNpcData.get(src.getServer());
                if (db.workers.size() >= MAX_NPCS) { reply(src, "Alpha NPC limit reached: " + MAX_NPCS); return 0; }
                ServerLevel level = src.getLevel();
                Villager npc = createResident(level, false);
                if (npc == null) return 0;
                var pos = src.getPosition();
                npc.moveTo(pos.x, pos.y, pos.z, 0, 0);
                npc.setCustomName(Component.literal("Kingdom " + job));
                npc.setCustomNameVisible(true);
                npc.setPersistenceRequired();
                npc.setSilent(true);
                npc.setVillagerData(npc.getVillagerData().setProfession(profession(job)));
                if (!level.addFreshEntity(npc)) { reply(src, "Failed to spawn villager"); return 0; }
                var created = db.add(npc.getUUID(), "Kingdom " + job, level.dimension().location().toString(), level.getDayTime() / TICKS_PER_DAY);
                KingdomResidentSafety.recordSafe(created,npc.blockPosition(),db);
                KingdomResidentSafety.assignLocalCitizen(src.getServer(),level,npc,created,db);
                reply(src, "NPC #" + created.id + " created; job=" + job);
                return 1;
            })));
        // Creates a real persistent female NPC in one command (no cosmetic-only flag).
        root.then(Commands.literal("spawnfemale").requires(s -> s.hasPermission(2))
            .then(Commands.argument("job", StringArgumentType.word()).executes(ctx -> {
                var src = ctx.getSource();
                String job;
                try { job = NpcEconomy.normalizeJob(StringArgumentType.getString(ctx, "job")); }
                catch (IllegalArgumentException ex) { reply(src, ex.getMessage()); return 0; }
                var db = KingdomNpcData.get(src.getServer());
                if (db.workers.size() >= MAX_NPCS) { reply(src, "NPC limit reached: " + MAX_NPCS); return 0; }
                var level = src.getLevel();
                Villager npc = createResident(level, true);
                if (npc == null) return 0;
                var pos = src.getPosition();
                npc.moveTo(pos.x, pos.y, pos.z, 0, 0);
                npc.setCustomName(Component.literal("Kingdom " + job));
                npc.setCustomNameVisible(true);
                npc.setPersistenceRequired();
                npc.setSilent(true);
                npc.setVillagerData(npc.getVillagerData().setProfession(profession(job)));
                if (!level.addFreshEntity(npc)) return 0;
                var worker = db.add(npc.getUUID(), "Kingdom " + job,
                        level.dimension().location().toString(), level.getDayTime() / TICKS_PER_DAY);
                KingdomResidentSafety.recordSafe(worker,npc.blockPosition(),db);
                KingdomResidentSafety.assignLocalCitizen(src.getServer(),level,npc,worker,db);
                worker.gender = "female";
                worker.ageYears = 25;
                db.setDirty();
                KingdomFemaleOutfitSync.notifyChanged(src.getServer(), worker);
                reply(src, "Создана женщина NPC #"+worker.id+"; профессия="+job);
                return 1;
            })));
        root.then(Commands.literal("integrations").executes(ctx -> {
            reply(ctx.getSource(), KingdomNpcIntegrations.report()); return 1;
        }));
        root.then(Commands.literal("identity").then(Commands.argument("id",IntegerArgumentType.integer(1)).executes(ctx -> {
            var w=find(ctx.getSource(), IntegerArgumentType.getInteger(ctx,"id"));
            if (w==null) return 0;
            reply(ctx.getSource(), "#"+w.id+" gender="+w.gender+" age="+w.ageYears+" stage="+NpcIdentity.stage(w.ageYears)
                +" origin="+w.originMod+" workplace="+w.workplaceMod+":"+w.workplaceId);
            return 1;
        })));
        root.then(Commands.literal("gender").requires(src -> src.hasPermission(2))
            .then(Commands.argument("id",IntegerArgumentType.integer(1))
            .then(Commands.argument("value",StringArgumentType.word()).executes(ctx -> {
                var src=ctx.getSource(); var w=find(src,IntegerArgumentType.getInteger(ctx,"id"));
                if(w==null)return 0;
                try{w.gender=NpcIdentity.gender(StringArgumentType.getString(ctx,"value"));}
                catch(IllegalArgumentException ex){reply(src,ex.getMessage());return 0;}
                KingdomNpcData.get(src.getServer()).setDirty();
                KingdomFemaleOutfitSync.notifyChanged(src.getServer(),w);
                reply(src,"Пол NPC #"+w.id+": "+(w.gender.equals("female")?"женщина":w.gender.equals("male")?"мужчина":"не указан"));
                return 1;
            }))));
        root.then(Commands.literal("age").requires(src -> src.hasPermission(2))
            .then(Commands.argument("id",IntegerArgumentType.integer(1))
            .then(Commands.argument("years",IntegerArgumentType.integer(0,120)).executes(ctx -> {
                var src=ctx.getSource();var w=find(src,IntegerArgumentType.getInteger(ctx,"id"));if(w==null)return 0;
                if(w.employer!=null && IntegerArgumentType.getInteger(ctx,"years")<18){reply(src,"End employment before changing to minor");return 0;}
                w.ageYears=IntegerArgumentType.getInteger(ctx,"years");w.ageDaysAccumulated=0;
                w.ageAnchorDay=src.getServer().overworld().getDayTime()/TICKS_PER_DAY;
                KingdomNpcData.get(src.getServer()).setDirty();
                KingdomFemaleOutfitSync.notifyChanged(src.getServer(),w);
                reply(src,"Возраст NPC #"+w.id+" изменён: "+w.ageYears);return 1;
            }))));
        root.then(Commands.literal("workplace").requires(src -> src.hasPermission(2))
            .then(Commands.argument("id",IntegerArgumentType.integer(1))
            .then(Commands.argument("mod",StringArgumentType.word())
            .then(Commands.argument("location",StringArgumentType.word()).executes(ctx -> {
                var src=ctx.getSource();var w=find(src,IntegerArgumentType.getInteger(ctx,"id"));if(w==null)return 0;
                String mod=StringArgumentType.getString(ctx,"mod");
                if(!mod.equals("kingdomnpc") && !KingdomNpcIntegrations.installed(mod)){
                    reply(src,"Integration mod not installed: "+mod);return 0;
                }
                w.workplaceMod=mod; w.workplaceId=StringArgumentType.getString(ctx,"location");
                KingdomNpcData.get(src.getServer()).setDirty();reply(src,"Workplace reference stored (no external tasks executed)");return 1;
            })))));
        root.then(Commands.literal("order").then(Commands.argument("id", IntegerArgumentType.integer(1))
            .then(Commands.argument("task", StringArgumentType.word()).suggests((c,b) -> {
                for (String task: new String[]{"wander","stay","follow","work","home","haul"}) b.suggest(task);
                return b.buildFuture();
            }).executes(ctx -> {
                var src = ctx.getSource(); var w = find(src,IntegerArgumentType.getInteger(ctx,"id"));
                if (w==null || !canEdit(src,w)) { reply(src,"No permission or NPC missing"); return 0; }
                String order;
                try { order=NpcSimulation.normalizeOrder(StringArgumentType.getString(ctx,"task")); }
                catch (IllegalArgumentException e) { reply(src,e.getMessage()); return 0; }
                if (order.equals("work") && (w.employer==null || w.contractPaused)) {reply(src,"An active contract is required");return 0;}
                if (order.equals("haul") && (!w.hasSource || !w.hasDestination)) {reply(src,"Link source and destination chests first");return 0;}
                if (order.equals("home") && !w.hasHome) {reply(src,"Home not assigned");return 0;}
                w.order=order; KingdomNpcData.get(src.getServer()).setDirty();
                reply(src,"Order for #"+w.id+": "+order); return 1;
            }))));
        root.then(Commands.literal("sethome").then(Commands.argument("id", IntegerArgumentType.integer(1)).executes(ctx -> {
            var src=ctx.getSource(); var w=find(src,IntegerArgumentType.getInteger(ctx,"id"));
            if (w==null || !canEdit(src,w)) {reply(src,"No permission");return 0;}
            if (!w.dimension.equals(src.getLevel().dimension().location().toString())) {reply(src,"Wrong dimension");return 0;}
            if (!(src.getEntity() instanceof ServerPlayer player)) {reply(src,"A player must stand near the home bed");return 0;}
            var result=KingdomResidentHome.assign(player,w);
            reply(src,result.message());
            if (!result.assigned()) return 0;
            KingdomNpcData.get(src.getServer()).setDirty();return 1;
        })));
        root.then(Commands.literal("requires").then(Commands.argument("id",IntegerArgumentType.integer(1)).executes(ctx -> {
            var src=ctx.getSource();var w=find(src,IntegerArgumentType.getInteger(ctx,"id"));
            if(w==null){reply(src,"NPC not found");return 0;}
            StringBuilder sb=new StringBuilder();
            for(var request:requirements(src,w))
                sb.append(" | ").append(request.sign()).append(": ").append(request.title());
            reply(src,"Требования NPC #"+w.id+":"+(sb.length()==0?" нет":sb));
            return 1;
        })));
        root.then(Commands.literal("stock").then(Commands.argument("id",IntegerArgumentType.integer(1)).executes(ctx -> {
            var src=ctx.getSource();var w=find(src,IntegerArgumentType.getInteger(ctx,"id"));
            if (w==null){reply(src,"NPC not found");return 0;}
            reply(src,"#"+w.id+" virtual stock="+w.produced+", workdays="+w.workUnits+", XP="+w.skillXp
                +" | склад сырья: "+warehouse(w,w.hasSource,w.sourceX,w.sourceY,w.sourceZ)
                +" | склад продукции: "+warehouse(w,w.hasDestination,w.destX,w.destY,w.destZ)
                +" | станция: "+warehouse(w,w.hasWorkstation,w.workX,w.workY,w.workZ));
            return 1;
        })));
        root.then(Commands.literal("needs").then(Commands.argument("id", IntegerArgumentType.integer(1)).executes(ctx -> {
            var src=ctx.getSource();var w=find(src,IntegerArgumentType.getInteger(ctx,"id"));
            if(w==null){reply(src,"NPC not found");return 0;}
            reply(src,"#"+w.id+" hunger="+w.hunger+" energy="+w.energy+" morale="+w.morale+" safety="+w.safety
                +" housing="+w.hasHome+" settlement="+w.settlement+" family="+w.familyName
                +" | позиция: "+position(src,w));
            return 1;
        })));
        // The working tool of a worker is taken away by the operator only:
        // the worker must name the real reason of its stop, not an old status.
        root.then(Commands.literal("tool").requires(src -> src.hasPermission(2))
            .then(Commands.argument("id", IntegerArgumentType.integer(1))
            .then(Commands.literal("clear").executes(ctx -> {
                var src=ctx.getSource();var w=find(src,IntegerArgumentType.getInteger(ctx,"id"));
                if(w==null){reply(src,"NPC not found");return 0;}
                boolean had=!w.fieldTool.isEmpty();
                // The tools of the enterprise go back to the enterprise: they
                // are never destroyed. The private tools of the resident stay
                // with the resident.
                var tools=new java.util.ArrayList<ItemStack>();
                if(!w.fieldTool.isEmpty()){tools.add(w.fieldTool.copy());w.fieldTool=ItemStack.EMPTY;}
                w.fieldInventory.removeIf(stack->{
                    if(!workingTool(stack))return false;
                    tools.add(stack.copy());return true;
                });
                // The working tool lies in the bag of the resident: it goes
                // back to the warehouse of the enterprise from there too.
                for (net.minecraft.server.level.ServerLevel level : src.getServer().getAllLevels()) {
                    if (!(level.getEntity(w.entityId) instanceof net.minecraft.world.entity.npc.Villager resident))
                        continue;
                    tools.addAll(KingdomResidentInventory.takeEnterpriseTools(
                        KingdomResidentInventory.personal(resident)));
                    break;
                }
                int returned=returnTools(src,w,tools);
                KingdomNpcData.get(src.getServer()).setDirty();
                reply(src,"#"+w.id+" рабочий инструмент снят: "+(had?"был":"не было")
                    +" (на склад сырья: "+returned+")");
                return had?1:0;
            }))));
        root.then(Commands.literal("settlement").then(Commands.argument("id", IntegerArgumentType.integer(1))
            .then(Commands.argument("name", StringArgumentType.word()).executes(ctx -> {
                var src=ctx.getSource();var w=find(src,IntegerArgumentType.getInteger(ctx,"id"));
                if(w==null || !canEdit(src,w)){reply(src,"No permission");return 0;}
                w.settlement=StringArgumentType.getString(ctx,"name");
                KingdomNpcData.get(src.getServer()).setDirty();reply(src,"Settlement assigned: "+w.settlement);return 1;
            }))));
        root.then(Commands.literal("family").requires(src -> src.hasPermission(2))
            .then(Commands.argument("id", IntegerArgumentType.integer(1))
            .then(Commands.argument("surname", StringArgumentType.word()).executes(ctx -> {
                var src=ctx.getSource();var w=find(src,IntegerArgumentType.getInteger(ctx,"id"));
                if(w==null){reply(src,"NPC missing");return 0;}
                w.familyName=StringArgumentType.getString(ctx,"surname");
                KingdomNpcData.get(src.getServer()).setDirty();reply(src,"Family set: "+w.familyName);return 1;
            }))));
        root.then(Commands.literal("feed").then(Commands.argument("id",IntegerArgumentType.integer(1))
            .then(Commands.argument("amount",IntegerArgumentType.integer(1,5)).executes(ctx -> {
                var src=ctx.getSource();var p=player(src);var w=find(src,IntegerArgumentType.getInteger(ctx,"id"));
                if(w==null){reply(src,"NPC missing");return 0;}
                int amount=IntegerArgumentType.getInteger(ctx,"amount");
                var entity=p.serverLevel().getEntity(w.entityId);
                if(!(entity instanceof Villager npc)||!npc.isAlive()||npc.distanceToSqr(p)>64){reply(src,"Подойди к жителю.");return 0;}
                var held=p.getMainHandItem();
                if(held.getCount()<amount||KingdomNpcNutrition.inspect(held)==null){reply(src,"Держи в руке нужное количество пригодной еды.");return 0;}
                for(int n=0;n<amount;n++) {
                    var actual=held.split(1);
                    if(!KingdomNpcNutrition.eatPhysical(npc,w,actual)){
                        held.grow(actual.getCount());p.getInventory().setChanged();reply(src,"Житель пока не может принять эту еду.");return 0;
                    }
                }
                p.getInventory().setChanged();KingdomNpcData.get(src.getServer()).setDirty();
                reply(src,"Житель накормлен настоящей едой. Сытость: "+w.hunger+"/100.");return 1;
            }))));
        root.then(Commands.literal("list").executes(ctx -> {
            var src = ctx.getSource();
            var db = KingdomNpcData.get(src.getServer());
            reply(src, "NPC count=" + db.workers.size());
            for (var w : db.all()) reply(src, "#" + w.id + " " + w.name + " job=" + w.job + " employer=" + (w.employer == null ? "none" : w.employer) + " paused=" + w.contractPaused + " order=" + w.order);
            return 1;
        }));
        root.then(Commands.literal("info").then(Commands.argument("id", IntegerArgumentType.integer(1)).executes(ctx -> {
            var src = ctx.getSource(); var w = find(src, IntegerArgumentType.getInteger(ctx,"id"));
            if (w == null) {reply(src,"NPC not found");return 0;}
            reply(src, "#"+w.id+" gender="+w.gender+" age="+w.ageYears+" stage="+NpcIdentity.stage(w.ageYears)+" job="+w.job+" wage="+w.dailyWage+" copper/day; earned="+w.earned+"; missed="+w.unpaidDays+"; paused="+w.contractPaused+" order="+w.order);
            return 1;
        })));
        root.then(Commands.literal("hire").then(Commands.argument("id", IntegerArgumentType.integer(1)).executes(ctx -> {
            var src=ctx.getSource(); var p=player(src); var w=find(src,IntegerArgumentType.getInteger(ctx,"id"));
            if(w==null || w.employer!=null || !NpcIdentity.canHire(w.ageYears)) {reply(src,"NPC unavailable for hire (must be adult)");return 0;}
            var choices=KingdomLivingWorldService.workplaces(src.getServer(),p.getUUID());
            if(choices.size()!=1){reply(src,"Выбери предприятие: /knpc living workplaces, затем /knpc living hire <id> <uuid> <ставка/день>");return 0;}
            var result=KingdomLivingWorldService.hire(src.getServer(),p.getUUID(),choices.get(0).id(),w.entityId,w.dailyWage);
            reply(src,result.reason());return result.accepted()?1:0;
        })));
        root.then(Commands.literal("fire").then(Commands.argument("id", IntegerArgumentType.integer(1)).executes(ctx -> {
            var src=ctx.getSource();var w=find(src,IntegerArgumentType.getInteger(ctx,"id"));
            if(w==null||!canEdit(src,w)) {reply(src,"No permission or unknown NPC");return 0;}
            w.employer=null;w.job="free";w.order="wander";w.contractPaused=false;w.unpaidDays=0;
            KingdomNpcData.get(src.getServer()).setDirty();reply(src,"Contract ended for #"+w.id);return 1;
        })));
        root.then(Commands.literal("job").then(Commands.argument("id",IntegerArgumentType.integer(1))
            .then(Commands.argument("profession",StringArgumentType.word()).executes(ctx -> {
                var src=ctx.getSource();var w=find(src,IntegerArgumentType.getInteger(ctx,"id"));
                if(w==null||!canEdit(src,w)){reply(src,"No permission or unknown NPC");return 0;}
                String job;
                try {job=NpcEconomy.normalizeJob(StringArgumentType.getString(ctx,"profession"));}
                catch(IllegalArgumentException ex){reply(src,ex.getMessage());return 0;}
                w.job=job;KingdomNpcData.get(src.getServer()).setDirty();
                for (ServerLevel level : src.getServer().getAllLevels()) {
                    var e = level.getEntity(w.entityId);
                    if (e instanceof Villager v) v.setVillagerData(v.getVillagerData().setProfession(profession(job)));
                }
                reply(src,"#"+w.id+" profession set to "+job);return 1;
            }))));
        root.then(Commands.literal("wage").then(Commands.argument("id",IntegerArgumentType.integer(1))
            .then(Commands.argument("copper",IntegerArgumentType.integer(1,10000)).executes(ctx -> {
                var src=ctx.getSource();var w=find(src,IntegerArgumentType.getInteger(ctx,"id"));
                if(w==null||!canEdit(src,w)){reply(src,"No permission or unknown NPC");return 0;}
                w.dailyWage=IntegerArgumentType.getInteger(ctx,"copper");
                KingdomNpcData.get(src.getServer()).setDirty();reply(src,"Wage updated");return 1;
            }))));
        // Old NPC payroll reserve is deprecated. The automatic payroll debit was disabled;
        // no new wallet funds should be trapped inside its legacy account.
        root.then(Commands.literal("deposit").then(Commands.argument("copper",IntegerArgumentType.integer(1,2304)).executes(ctx -> {
            reply(ctx.getSource(),"Старый фонд зарплат закрыт для взносов. Используй кассу предприятия в меню.");
            return 0;
        })));
        // Recover only already backed legacy deposits, at a physical bank branch.
        root.then(Commands.literal("refund_legacy").then(Commands.argument("copper",IntegerArgumentType.integer(1,2304)).executes(ctx -> {
            var src=ctx.getSource();var p=player(src);int amount=IntegerArgumentType.getInteger(ctx,"copper");
            if(!KingdomBankData.get(src.getServer()).atBranch(p)){
                reply(src,"Для возврата подойди к банковской стойке.");return 0;
            }
            KingdomNpcData legacy=KingdomNpcData.get(src.getServer());
            long balance=legacy.balance(p.getUUID());
            if(balance<amount){
                reply(src,"Нет такого остатка старого фонда.");return 0;
            }
            if(!KingdomCurrency.credit(p,amount))return 0;
            legacy.accounts.put(p.getUUID(),balance-amount);
            legacy.setDirty();p.getInventory().setChanged();
            reply(src,"Возвращено "+amount+" медных из старого фонда; остаток "+(balance-amount));return 1;
        })));
        root.then(Commands.literal("balance").executes(ctx -> {
            var src=ctx.getSource();reply(src,"NPC payroll reserve="+KingdomNpcData.get(src.getServer()).balance(player(src).getUUID())+" copper");return 1;
        }));
        root.then(Commands.literal("claim").executes(ctx -> {
            var p=player(ctx.getSource());
            boolean ok=KingdomTerritories.get(p.getServer()).claim(p.serverLevel(),p.blockPosition(),p.getUUID());
            reply(ctx.getSource(),ok?"Участок (текущий чанк 16x16) закреплён за вами.":"Этот участок принадлежит другому владельцу.");
            return ok?1:0;
        }));
        root.then(Commands.literal("land").executes(ctx -> {
            var p=player(ctx.getSource());
            var owner=KingdomTerritories.get(p.getServer()).owner(p.serverLevel(),p.blockPosition());
            var civics=KingdomCivicsData.get(p.getServer());
            var plot=civics.plot(p.serverLevel(),p.blockPosition());
            var town=civics.townOf(p.getUUID());
            String legacy=owner==null?"нет":owner.equals(p.getUUID())?"твоя":"чужая";
            String city=plot==null?"не зарегистрирован":(town!=null && plot.town().equals(town.id())?town.name():"другой город")+" / зона "+(plot==null?"нет":plot.zone());
            reply(ctx.getSource(),"Чанк "+(p.blockPosition().getX()>>4)+","+(p.blockPosition().getZ()>>4)+"; старое владение: "+legacy+"; город: "+city);
            return 1;
        }));
        // ---- Project Kingdom unified material economy (MiniMax, task #01) ----
        // The mint is administered by the server administration. The command tree stays visible
        // to operators so that a refusal is explained, but every changing operation checks the
        // administration itself (OP level 4 and the enabled administrator mode).
        var mint=Commands.literal("mint").requires(source->source.hasPermission(2));
        mint.then(Commands.literal("bind").executes(ctx->{
            var p=player(ctx.getSource());
            if(!KingdomMintService.isServerAdmin(p)){
                reply(ctx.getSource(),"Настраивать монетный двор может только администрация сервера.");return 0;}
            var data=KingdomMintData.get(p.getServer());
            // The treasury and the source of the metal are two different chests:
            // the coins must never fall back into the chest of the raw metal.
            var hit=p.pick(5.0F,0.0F,false);
            if(!(hit instanceof net.minecraft.world.phys.BlockHitResult block)
                    ||KingdomContainerAccess.resolve(p.serverLevel(),block.getBlockPos())==null){
                reply(ctx.getSource(),"Посмотрите на сундук, который станет казной монетного двора.");return 0;}
            boolean ok=data.bindTreasury(p.serverLevel(),block.getBlockPos());
            if(ok)KingdomServerAdminData.get(p.getServer()).record(p.getUUID(),
                "mint bind treasury "+block.getBlockPos().toShortString());
            reply(ctx.getSource(),ok?("Казна монетного двора Avalon привязана к "+block.getBlockPos().toShortString()+".")
                :"Не удалось привязать казну монетного двора.");
            return ok?1:0;
        }));
        mint.then(Commands.literal("bind-source").executes(ctx->{
            var p=player(ctx.getSource());
            if(!KingdomMintService.isServerAdmin(p)){
                reply(ctx.getSource(),"Настраивать монетный двор может только администрация сервера.");return 0;}
            var data=KingdomMintData.get(p.getServer());
            var hit=p.pick(5.0F,0.0F,false);
            if(!(hit instanceof net.minecraft.world.phys.BlockHitResult block)
                    ||KingdomContainerAccess.resolve(p.serverLevel(),block.getBlockPos())==null){
                reply(ctx.getSource(),"Посмотрите на сундук со слитками TFC.");return 0;}
            boolean ok=data.bindSource(p.serverLevel(),block.getBlockPos());
            if(ok)KingdomServerAdminData.get(p.getServer()).record(p.getUUID(),
                "mint bind source "+block.getBlockPos().toShortString());
            reply(ctx.getSource(),ok?("Источник металла монетного двора привязан к "+block.getBlockPos().toShortString()+".")
                :"Не удалось привязать источник металла.");
            return ok?1:0;
        }));
        mint.then(Commands.literal("cap").then(Commands.argument("copper",IntegerArgumentType.integer(0))
            .executes(ctx->{
                var p=player(ctx.getSource());
                if(!KingdomMintService.isServerAdmin(p)){
                    reply(ctx.getSource(),"Настраивать монетный двор может только администрация сервера.");return 0;}
                var data=KingdomMintData.get(p.getServer());
                int copper=IntegerArgumentType.getInteger(ctx,"copper");
                boolean ok=data.setDailyCap(copper);
                if(ok)KingdomServerAdminData.get(p.getServer()).record(p.getUUID(),
                    "mint cap "+copper+" copper");
                reply(ctx.getSource(),ok?("Дневной лимит выпуска: "+copper+" медных.")
                    :"Недопустимый лимит выпуска.");
                return ok?1:0;
            })));
        mint.then(Commands.literal("recipe")
            .then(Commands.argument("metal",StringArgumentType.word())
            .then(Commands.argument("coins",IntegerArgumentType.integer(0))
            .executes(ctx->{
                var p=player(ctx.getSource());
                if(!KingdomMintService.isServerAdmin(p)){
                    reply(ctx.getSource(),"Настраивать монетный двор может только администрация сервера.");return 0;}
                var data=KingdomMintData.get(p.getServer());
                var metal=KingdomMintData.Metal.byId(StringArgumentType.getString(ctx,"metal"));
                int coins=IntegerArgumentType.getInteger(ctx,"coins");
                boolean ok=metal!=null&&data.setCoinsPerIngot(metal,coins);
                if(ok)KingdomServerAdminData.get(p.getServer()).record(p.getUUID(),
                    "mint recipe "+metal.id()+"="+coins);
                reply(ctx.getSource(),ok?("Слиток "+metal.id()+" чеканит "+coins+" монет.")
                    :"Неизвестный металл или недопустимое число монет.");
                return ok?1:0;
            }))));
        mint.then(Commands.literal("run").executes(ctx->{
            var p=player(ctx.getSource());
            var data=KingdomMintData.get(p.getServer());
            var source=KingdomMintService.targeted(p);
            if(source==null)source=KingdomContainerAccess.resolve(p.serverLevel(),p.blockPosition());
            var treasury=KingdomMintService.treasury(p);
            KingdomMintService.Status status=KingdomMintService.mint(p,source,treasury);
            reply(ctx.getSource(),KingdomMintService.message(status));
            return status==KingdomMintService.Status.MINTED?1:0;
        }));
        mint.then(Commands.literal("price")
            .then(Commands.argument("metal",StringArgumentType.word())
            .then(Commands.argument("copper",IntegerArgumentType.integer(0))
            .executes(ctx->{
                var p=player(ctx.getSource());
                if(!KingdomMintService.isServerAdmin(p)){
                    reply(ctx.getSource(),"Настраивать монетный двор может только администрация сервера.");return 0;}
                var data=KingdomMintData.get(p.getServer());
                var metal=KingdomMintData.Metal.byId(StringArgumentType.getString(ctx,"metal"));
                int copper=IntegerArgumentType.getInteger(ctx,"copper");
                boolean ok=metal!=null&&data.setPurchasePrice(metal,copper);
                if(ok)KingdomServerAdminData.get(p.getServer()).record(p.getUUID(),
                    "mint price "+metal.id()+"="+copper);
                reply(ctx.getSource(),ok?("Закупка слитка "+metal.id()+": "+copper+" медных. Ноль отключает закупку.")
                    :"Неизвестный металл или недопустимая цена.");
                return ok?1:0;
            }))));
        mint.then(Commands.literal("buy")
            .then(Commands.argument("metal",StringArgumentType.word())
            .then(Commands.argument("count",IntegerArgumentType.integer(1))
            .executes(ctx->{
                var p=player(ctx.getSource());
                var metal=KingdomMintData.Metal.byId(StringArgumentType.getString(ctx,"metal"));
                int count=IntegerArgumentType.getInteger(ctx,"count");
                var seller=KingdomMintService.targeted(p);
                var treasury=KingdomMintService.treasury(p);
                KingdomMintService.PurchaseStatus status=KingdomMintService.buy(p,seller,treasury,metal,count,"");
                reply(ctx.getSource(),KingdomMintService.message(status));
                return status==KingdomMintService.PurchaseStatus.BOUGHT?1:0;
            }))));
        mint.then(Commands.literal("stats").executes(ctx->{
            var data=KingdomMintData.get(ctx.getSource().getServer());
            reply(ctx.getSource(),"Монетный двор Avalon: лимит "+data.dailyCap()+" медных, сегодня выпущено "
                +data.mintedToday()+", всего "+data.totalMintedValue()+", слитков сожжено "
                +data.totalConsumedIngots()+". Закуплено слитков "+data.totalPurchasedIngots()
                +" на "+data.totalPurchasedCopper()+" медных. Номиналы: "+KingdomBankNetwork.denominations()+".");
            return 1;
        }));
        root.then(mint);

        var enterpriseCmd=Commands.literal("enterprise");
        enterpriseCmd.then(Commands.literal("tier").executes(ctx->{
            var p=player(ctx.getSource());
            var firm=KingdomEnterpriseData.get(p.getServer()).owned(p.getUUID());
            if(firm==null){reply(ctx.getSource(),"У вас нет предприятия.");return 0;}
            var data=KingdomEnterpriseTierData.get(p.getServer());
            var tier=data.tierOf(firm.id());
            var limits=data.limitsOf(firm.id());
            var next=tier.next();
            var need=next==null?null:data.requirementsFor(next);
            reply(ctx.getSource(),"Уровень "+tier.roman()+" ("+tier.title()+"): рабочих мест "+limits.workplaces()
                +", радиус зоны "+limits.workZoneRadius()+", склад "+limits.warehouseSlots()
                +", оборудование "+limits.equipmentSlots()+", торговых блоков "+limits.tradeBlockSlots()
                +(next==null?". Следующего уровня нет."
                    :". Следующий уровень "+next.roman()+" требует настоящее здание площадью "
                    +need.interiorArea()+" блоков, оборудования "+need.equipment()
                    +" и контейнеров "+need.containers()+"."));
            return 1;
        }));
        enterpriseCmd.then(Commands.literal("upgrade").executes(ctx->{
            var p=player(ctx.getSource());
            var firm=KingdomEnterpriseData.get(p.getServer()).owned(p.getUUID());
            if(firm==null){reply(ctx.getSource(),"У вас нет предприятия.");return 0;}
            var status=KingdomEnterpriseTierData.get(p.getServer()).upgrade(p.getServer(),firm.id(),p.getUUID());
            reply(ctx.getSource(),KingdomEnterpriseTierData.message(status));
            return status==KingdomEnterpriseTierData.UpgradeStatus.GRANTED?1:0;
        }));
        enterpriseCmd.then(Commands.literal("manager")
            .then(Commands.argument("manager",net.minecraft.commands.arguments.EntityArgument.entities())
            .executes(ctx->{
                var p=player(ctx.getSource());
                var firm=KingdomEnterpriseData.get(p.getServer()).owned(p.getUUID());
                if(firm==null){reply(ctx.getSource(),"У вас нет предприятия.");return 0;}
                var target=net.minecraft.commands.arguments.EntityArgument.getEntity(ctx,"manager");
                var managers=KingdomEnterpriseManagerData.get(p.getServer());
                boolean ok=managers.appointNpc(p.getServer(),p.getUUID(),firm.id(),target.getUUID(),
                    target.getDisplayName().getString());
                reply(ctx.getSource(),ok?("Управляющий назначен: "+target.getDisplayName()
                    +(target instanceof ServerPlayer?".":" (житель)."))
                    :"Назначить управляющего может только владелец предприятия.");
                return ok?1:0;
            })));
        enterpriseCmd.then(Commands.literal("manager")
            .executes(ctx->{
                var p=player(ctx.getSource());
                var firm=KingdomEnterpriseData.get(p.getServer()).owned(p.getUUID());
                if(firm==null){reply(ctx.getSource(),"У вас нет предприятия.");return 0;}
                var managers=KingdomEnterpriseManagerData.get(p.getServer());
                var current=managers.managerOf(firm.id());
                if(current==null){reply(ctx.getSource(),"Управляющий не назначен.");return 0;}
                reply(ctx.getSource(),"Управляющий: "+(managers.managerName(firm.id()).isEmpty()?current.toString()
                    :managers.managerName(firm.id()))
                    +(managers.managerIsNpc(p.getServer(),firm.id())?" (житель).":"."));
                return 1;
            }));
        root.then(enterpriseCmd);

        KingdomLivingWorldCommands.register(root);
        dispatcher.register(root);
    }

    /** Text fallback for voice: only explicit "Имя, фраза" / "#id фраза" is intercepted. */
    @SubscribeEvent
    public void addressedChat(ServerChatEvent event) {
        var server=event.getPlayer().getServer();
        boolean handled=server.isSameThread()
                ? NpcDialogueService.respondAddressed(event.getPlayer(),event.getRawText())
                : server.submit(() -> NpcDialogueService.respondAddressed(
                        event.getPlayer(),event.getRawText())).join();
        if (handled)
            event.setCanceled(true);
    }

    @SubscribeEvent
    public void voiceLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if(event.getEntity() instanceof ServerPlayer player)
            ru.projectkingdom.network.NpcVoiceRequestPacket.forget(player.getUUID());
    }

    /** Vanilla villager remains interactive; avoid opening its trade UI for tracked workers. */
    @SubscribeEvent
    public void interact(PlayerInteractEvent.EntityInteract event) {
        if (event.getHand() != net.minecraft.world.InteractionHand.MAIN_HAND) return;
        if (!(event.getTarget() instanceof Villager npc) || !(event.getEntity() instanceof ServerPlayer p)) return;
        var db=KingdomNpcData.get(p.getServer());
        KingdomNpcData.Worker found=db.findByEntity(npc.getUUID());
        // The villagers of MCA are registered by their appearance, never by the
        // hand of the player: the opening of an interface never registers a
        // resident. An ordinary villager is still enrolled on Shift + right click.
        if (found == null && p.isShiftKeyDown() && !KingdomMcaAdapter.isResident(npc)) {
            if (db.workers.size() >= MAX_NPCS) {
                p.sendSystemMessage(Component.literal("[Королевство] Достигнут тестовый лимит NPC: " + MAX_NPCS));
                event.setCancellationResult(InteractionResult.SUCCESS);
                event.setCanceled(true);
                return;
            }
            String name = npc.hasCustomName() ? npc.getCustomName().getString() : "Житель Королевства";
            found = db.add(npc.getUUID(), name, p.level().dimension().location().toString(),
                    p.serverLevel().getDayTime() / TICKS_PER_DAY);
            npc.setPersistenceRequired();
            KingdomResidentSafety.recordSafe(found,npc.blockPosition(),db);
            KingdomResidentSafety.assignLocalCitizen(p.getServer(),p.serverLevel(),npc,found,db);
            npc.setCustomName(Component.literal(name + " #" + found.id));
            npc.setCustomNameVisible(true);
            p.sendSystemMessage(Component.literal("[Королевство] Житель принят в систему, №" + found.id));
        }
        if(found==null)return;
        // The requirements of the resident: a worker whose work is blocked must
        // show his need, and the owner must see it with one click.
        boolean blocked=KingdomNpcRequests.blocking(
                KingdomNpcRequests.of(p.serverLevel(),npc,found))!=null;
        // Plain interaction belongs to MCA; Kingdom management remains Shift+right-click/book.
        if(KingdomMcaAdapter.isResident(npc) && !p.isShiftKeyDown() && !blocked)return;
        npc.setSilent(true);
        ru.projectkingdom.npc.voice.NpcApproachSpeech.greetOnInteraction(p, found);
        // Freeze immediately, not after the next simulation update.
        npc.getNavigation().stop();
        npc.setNoAi(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
        if(blocked){openNpcNeedsMenu(p,found.id);return;}
        openNpcMenu(p,found.id);

    }

    /** Register the existing native entity, never create a second villager. */
    public static KingdomNpcData.Worker enrollResident(ServerPlayer player,Villager npc) {
        if(player==null||npc==null||!npc.isAlive()||npc.level()!=player.level()
                ||npc.distanceToSqr(player)>64||!player.hasLineOfSight(npc))return null;
        var db=KingdomNpcData.get(player.getServer());
        for(var worker:db.all())if(worker.entityId.equals(npc.getUUID()))return worker;
        if(db.workers.size()>=MAX_NPCS)return null;
        var worker=db.add(npc.getUUID(),npc.getName().getString(),player.level().dimension().location().toString(),
                player.serverLevel().getDayTime()/TICKS_PER_DAY);
        worker.originMod=KingdomMcaAdapter.isResident(npc)?"mca":"minecraft";
        worker.ageYears=npc.isBaby()?10:25;
        npc.setPersistenceRequired();
        KingdomResidentSafety.recordSafe(worker,npc.blockPosition(),db);
        KingdomResidentSafety.assignLocalCitizen(player.getServer(),player.serverLevel(),npc,worker,db);
        db.setDirty();return worker;
    }

    public static void openNpcMenu(ServerPlayer player, int npcId) {
        openNpcMenu(player,npcId,false);
    }

    public static void openNpcManagement(ServerPlayer player, int npcId) {
        openNpcMenu(player,npcId,true);
    }

    /** The window of the requirements of a resident. */
    public static void openNpcNeedsMenu(ServerPlayer player, int npcId) {
        player.openMenu(new SimpleMenuProvider(
            (windowId, inventory, user) -> new KingdomNpcNeedsMenu(
                    windowId, inventory, player, npcId),
            Component.literal("Требования жителя №" + npcId)));
    }

    private static void openNpcMenu(ServerPlayer player, int npcId, boolean management) {
        player.openMenu(new SimpleMenuProvider(
            (windowId, inventory, user) -> new KingdomNpcMenu(
                    windowId, inventory, player, npcId, management),
            Component.literal("Житель Королевства №" + npcId)));
    }

    private static VillagerProfession profession(String job) {
        return ru.projectkingdom.npc.compat.KingdomMcaEmployment.profession(job);
    }

    /** A real death or explicit removal retires the identity. Unloading a chunk does not. */
    @SubscribeEvent
    public void kingdomNpcDeath(net.minecraftforge.event.entity.living.LivingDeathEvent event){
        if(event.getEntity() instanceof Villager villager
                &&villager.level() instanceof ServerLevel level) {
            KingdomOwnedWorkCargo.onDeath(level,villager);
            KingdomResidentSafety.retire(level,villager);
        }
    }
    @SubscribeEvent
    public void kingdomNpcRemoved(net.minecraftforge.event.entity.EntityLeaveLevelEvent event){
        if(!(event.getEntity() instanceof Villager villager)
                ||!(event.getLevel() instanceof ServerLevel level))return;
        KingdomMcaShiftArbiter.release(villager);
        KingdomResidentRestController.forget(villager.getUUID());
        KingdomResidentAttendance.get(level.getServer()).forget(villager.getUUID());
        KingdomActionEngine.forget(villager.getUUID());
        var reason=villager.getRemovalReason();
        if(reason==net.minecraft.world.entity.Entity.RemovalReason.KILLED
                ||reason==net.minecraft.world.entity.Entity.RemovalReason.DISCARDED)
            KingdomResidentSafety.retire(level,villager);
    }

    /**
     * The appearance of a villager of MCA registers him in the Kingdom.
     *
     * <p>The identity of the entity is the identity of the resident: a villager
     * that is loaded again is never a second resident, and a resident that
     * walks into another chunk is never lost. The storage of the entities of
     * a chunk reports the villagers of the chunk that were loaded from the
     * disk, so the residents of an old world are registered as well.
     */
    @SubscribeEvent
    public void kingdomMcaResidentAppeared(net.minecraftforge.event.entity.EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        if (!(event.getEntity() instanceof Villager villager)) return;
        ru.projectkingdom.npc.compat.KingdomMcaResidents.register(level.getServer(), level, villager);
    }

    /**
     * Gives the navigation of every resident to exactly one owner.
     *
     * <p>While the Kingdom shift of a resident runs, the resident belongs to
     * the Kingdom. Outside the shift the ordinary life of MCA takes the
     * resident back: the schedule, the memories and the default activity come
     * back untouched.
     *
     * <p>The arbitration runs on every tick, not only on the tick of the
     * profession: the brain of MCA ticks every tick and would take the
     * resident away between two work ticks.
     */
    public static void arbitrateResidentNavigation(net.minecraft.server.MinecraftServer server) {
        if (!KingdomMcaAdapter.available()) return;
        var residents = KingdomNpcData.get(server);
        for (var worker : residents.all()) {
            for (ServerLevel level : server.getAllLevels()) {
                if (!worker.dimension.equals(level.dimension().location().toString())) continue;
                var entity = level.getEntity(worker.entityId);
                if (!(entity instanceof Villager resident) || !resident.isAlive()
                        || !KingdomMcaAdapter.isResident(resident)) continue;
                ru.projectkingdom.npc.compat.KingdomMcaEmployment.synchronize(resident,worker);
                var fullness=ru.projectkingdom.npc.compat.KingdomTownsteadNutrition.hunger(resident);
                if(fullness.isPresent() && worker.hunger!=fullness.getAsInt()) {
                    worker.hunger=fullness.getAsInt();residents.setDirty();
                }
                var nativeState = KingdomMcaSchedule.inspect(resident, resident.getBrain().getSchedule());
                if (KingdomResidentRestController.refresh(server, level, resident, worker,
                        nativeState.controlsAvailable() && !nativeState.manualOverride()
                            && nativeState.scheduledActivity() == net.minecraft.world.entity.schedule.Activity.REST))
                    residents.setDirty();
                var mode = KingdomResidentSchedule.modeOf(server, worker.entityId, worker);
                boolean shift = mode == KingdomResidentSchedule.Mode.EVACUATING
                    || KingdomResidentSchedule.working(mode)
                    && (KingdomNpcDuty.mayExecute(worker.job, worker.order,
                        worker.autonomousIntent, KingdomNpcWorkday.employed(server, worker))
                        || "courier".equals(worker.order) || "haul".equals(worker.order)
                        || worker.employer == null && "farmer".equals(worker.job)
                            && KingdomNpcDuty.autonomousOrder(worker.order));
                if (shift) {
                    KingdomMcaShiftArbiter.hold(resident);
                    // The shift of the Kingdom takes the resident from his bed:
                    // his private sleep ends when the paid work begins.
                    if (resident.isSleeping()) resident.stopSleeping();
                    if("miner".equals(worker.job))KingdomActionEngine.maintainClimb(resident);
                    if (mode == KingdomResidentSchedule.Mode.EVACUATING) {
                        KingdomResidentRestController.evacuate(level, resident);
                        // A finished/blocked exit becomes native REST in this same
                        // tick; there must never be a lingering rest movement lease.
                        if (!KingdomResidentRestController.evacuating(resident.getUUID())) {
                            KingdomMcaShiftArbiter.release(resident);
                            KingdomActionEngine.forget(resident.getUUID());
                            KingdomResidentRestController.requestNativeRest(resident, worker);
                        }
                    }
                } else {
                    if (KingdomMcaShiftArbiter.onShift(resident.getUUID())) resident.getNavigation().stop();
                    KingdomMcaShiftArbiter.release(resident);
                    KingdomActionEngine.forget(resident.getUUID());
                    if (mode == KingdomResidentSchedule.Mode.KINGDOM_REST)
                        KingdomResidentRestController.requestNativeRest(resident, worker);
                }
                break;
            }
        }
    }

    @SubscribeEvent
    public void releaseResidentLeases(net.minecraftforge.event.server.ServerStoppingEvent event) {
        for (var level : event.getServer().getAllLevels())
            for (var entity : level.getAllEntities())
                if (entity instanceof Villager resident) KingdomMcaShiftArbiter.release(resident);
        KingdomResidentRestController.forgetAll();
        KingdomMcaShiftArbiter.forgetAll();
        KingdomActionEngine.forgetAll();
    }

    /**
     * Creates the resident of the Kingdom.
     *
     * <p>When Minecraft Comes Alive is installed the resident is a real MCA
     * villager: it keeps its own personality, family, brain and inventory. The
     * vanilla villager stays the fallback, so the Kingdom works without MCA.
     */
    private static Villager createResident(ServerLevel level, boolean female) {
        Villager mca = KingdomMcaAdapter.create(level, female);
        if (mca != null) return mca;
        return EntityType.VILLAGER.create(level);
    }

    /**
     * The physical work of one resident.
     *
     * <p>The sweep carries the slow parts of the life of the resident, the
     * fast pass only continues the physical action that is already running.
     *
     * @return true when the resident was engaged in a physical action.
     */
    private static boolean physicalWork(net.minecraft.server.MinecraftServer server,
            ServerLevel level,Villager resident,KingdomNpcData.Worker w,boolean sweep) {
        // The inventory window owns the real slots of the resident while it is
        // open: the physical work waits.
        if(KingdomNpcBagMenu.isOpen(w.entityId))return false;
        // The physical container of the resident is the only place where the
        // belongings live. The working view of the Kingdom is filled from it
        // before the work and written back into it afterwards.
        boolean bound=false;
        try {
        try {
        bound=KingdomResidentInventory.bind(w,resident);
        if(w.inventoryRecoveryRequired || w.physicalBag && !bound) return false;
        boolean executed=false;
        if(sweep) {
            // Food is a REAL owned item: a hungry self-employed owner can
            // collect it even when its daily goal is EAT, not WORK.
            executed |= KingdomNpcFoodRoutine.tick(level,resident,w);
        }
        // The physical adapters are shared by the workday scheduler.
        // Every physical profession observes the same shift authority.
        if (KingdomResidentSchedule.mayProduce(server,w)
                && KingdomNpcNutrition.permittedWorkTick(w,server.getTickCount())
                && ((w.employer == null && KingdomNpcFarmOwner.ownedFarm(server,w)==null)
                    || KingdomNpcDuty.mayExecute(w.job,w.order,
                        w.autonomousIntent,KingdomNpcWorkday.employed(server,w)))) {
            int previousXp=w.skillXp;
            String skillName=KingdomLivingWorldService.skill(w.job);
            var development=KingdomResidentDevelopment.get(server);
            int priorSkill=development.skillsOf(w.entityId).getOrDefault(skillName,
                new KingdomResidentDevelopment.Skill(skillName,0,0)).xp();
            executed |= ("geologist".equals(w.job)
                    ? KingdomGeologistWork.tick(level,resident,w)
                    : "lumberjack".equals(w.job)
                        ? KingdomTfcForestry.tick(level,resident,w)
                        : NpcFieldWork.tick(level,resident,w))
                | KingdomNpcWorkshop.tick(level,resident,w)
                | KingdomTfcSmithWork.tick(level,resident,w)
                | KingdomTfcQuernWork.tick(level,resident,w)
                | KingdomTfcLoomWork.tick(level,resident,w)
                | KingdomTfcTanneryWork.tick(level,resident,w)
                | KingdomTfcPotWork.tick(level,resident,w)
                | KingdomTfcGrillWork.tick(level,resident,w)
                | KingdomLivestockWork.tick(level,resident,w)
                | KingdomProfessionWork.tick(level,resident,w);
            if(w.skillXp>previousXp && development.skillsOf(w.entityId).getOrDefault(skillName,
                    new KingdomResidentDevelopment.Skill(skillName,0,0)).xp()==priorSkill)
                development.award(w.entityId,skillName,Math.min(10,w.skillXp-previousXp));
            // The resident works: it continues on the next tick.
            return true;
        }
        return executed;
        } finally {
            try {
                // The belongings of the resident go back into the real
                // container; what does not fit stays in the world.
                if(bound)KingdomResidentInventory.flush(level,resident,w);
            } finally {
                // Ownership can change during a partial migration even if
                // a container rejected a later write. Persist its checkpoint.
                KingdomNpcData.get(server).setDirty();
            }
        }
        } catch (RuntimeException error) {
            org.slf4j.LoggerFactory.getLogger(KingdomNpcMod.class)
                .error("Kingdom: physical work failed for resident {}", w.entityId, error);
            return false;
        }
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var server = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;
        KingdomMinerVisuals.expire(server);
        // One resettlement system: the Kingdom owns the arrivals, the arrivals
        // of MCA at the inns are closed once per server.
        ru.projectkingdom.npc.compat.KingdomMcaImmigration.applyOnce();
        // One settlement: the Kingdom owns the name, the population, the
        // capacity and the borders, MCA draws them on its blueprint.
        ru.projectkingdom.npc.compat.KingdomMcaUnification.tick(server);
        // The residents of MCA that were loaded with their chunk are
        // registered once more: a resident is never lost and never twice.
        if (server.getTickCount() % 200 == 0)
            ru.projectkingdom.npc.compat.KingdomMcaResidents.sweep(server);
        KingdomResidentAutonomy.tick(server);
        // A resident without a home takes a free place of a house of his
        // settlement, otherwise he asks the tavern of the settlement.
        ru.projectkingdom.housing.KingdomHousingAutonomy.tick(server);
        // Payroll debt is accrued and collected by the worker at the treasury, never auto-paid.
        // Physical AI decisions are refreshed each tick, independently of the economy.
        // Vanilla villager goals otherwise re-start navigation immediately after STOP.
        controlLoadedResidents(server);
        arbitrateResidentNavigation(server);
        // The release check of the mine watches the world while it runs.
        KingdomRcMineTest.tick(server);
        if (server.getTickCount() % 10 == 0) KingdomNpcBuilder.tick(server);
        // The builder is production: during the rest of the resident the
        // construction of the enterprise waits for the working time.
        if (server.getTickCount() % 80 == 0) KingdomNpcNeedsBroadcast.tick(server);
        if (server.getTickCount() % 200 == 0)
            ru.projectkingdom.settlement.KingdomTavernImmigration.tick(server);
        if (server.getTickCount() % 1200 == 0)
            ru.projectkingdom.settlement.KingdomTavernMeals.tick(server);
        // Revoke expired land access even when nobody opens the map or visits a bank.
        if (server.getTickCount() % 1200 == 0) {
            KingdomCivicsData.get(server).expireDueLeases(System.currentTimeMillis());
            // The states inherit the old kingdoms and the cities get their
            // permanent settlement identifier. The migration runs once.
            ru.projectkingdom.state.KingdomStateMaintenance.migrate(server);
            ru.projectkingdom.state.KingdomStateMaintenance.service(server);
        }
        // The bank network takes over the claims of the old city bank and mirrors
        // the enterprises and the mint of Avalon. The move is idempotent.
        if (server.getTickCount() % 200 == 0) {
            KingdomBankBridge.importLegacy(server);
            KingdomBankBridge.syncEnterprises(server);
            KingdomBankBridge.syncSovereign(server);
        }
        if (server.getTickCount() % 100 == 0) KingdomCourierDispatch.tick(server);
        // Two municipal warehouses per minute at most; scans only already-loaded
        // physical containers and records informational seasonal shortages.
        if (server.getTickCount() % 1200 == 0)
            KingdomMunicipalFoodReserves.get(server).tick(server);
        if (server.getTickCount() % 20 == 0) {
            KingdomNpcData current=KingdomNpcData.get(server);
            for (var w : current.all()) if ("bake".equals(w.order)) {w.order="stay";current.setDirty();}
            boolean moved=false;
            for (var w : current.all()) {
                if(!"haul".equals(w.order) || !KingdomResidentSchedule.mayProduce(server,w)) continue;
                for(ServerLevel level:server.getAllLevels()) {
                    if(!level.dimension().location().toString().equals(w.dimension))continue;
                    var ent=level.getEntity(w.entityId);
                    if(ent instanceof Villager npc && npc.isAlive()) {
                        // The transport of goods is production: it waits for
                        // the working time of the resident.
                        if(!KingdomResidentSchedule.working(server,w))continue;
                        ItemStack before=w.cargo.copy();long delivered=w.deliveredItems;long baked=w.bakedBread;
                        NpcLogistics.tick(level,npc,w);
                        if(!ItemStack.matches(before,w.cargo)||delivered!=w.deliveredItems||baked!=w.bakedBread)moved=true;
                    }
                }
            }
            for (var w : current.all()) {
                if(!"courier".equals(w.order) || !KingdomResidentSchedule.mayProduce(server,w))continue;
                for(ServerLevel level:server.getAllLevels()) {
                    if(!level.dimension().location().toString().equals(w.dimension))continue;
                    var ent=level.getEntity(w.entityId);
                    if(ent instanceof Villager npc && npc.isAlive()) {
                        // The courier carries the orders of the town: it waits
                        // for the working time of the resident.
                        if(!KingdomResidentSchedule.working(server,w))continue;
                        moved |= KingdomCourierService.tick(level,npc,w);
                    }
                }
            }
            // Workers travel to the warehouse and request live quotes, without remote payments.
            for (var w:current.all()) {
                if(!"smith".equals(w.job) || !KingdomResidentSchedule.mayProduce(server,w)
                        || KingdomNpcWorkshopData.get(server).plan(w.entityId)!=null)continue;
                for(ServerLevel level:server.getAllLevels()) {
                    if(!w.dimension.equals(level.dimension().location().toString()))continue;
                    var entity=level.getEntity(w.entityId);
                    if(entity instanceof Villager npc && npc.isAlive()) {
                        // The supply of the smith is production and it touches
                        // the belongings of the resident: the real container is
                        // bound before the change and written back after it.
                        if(!KingdomResidentSchedule.working(server,w))continue;
                        boolean bound=KingdomResidentInventory.bind(w,npc);
                        moved |= KingdomNpcSupply.tick(level,npc,w);
                        if(bound)KingdomResidentInventory.flush(level,npc,w);
                    }
                }
            }
            if(moved)current.setDirty();
        }
        // Bounded physical work; each resident checks the nearby loaded area once per 40 ticks.
        if(server.getTickCount() % 10 == 0) {
            KingdomNpcData jobs=KingdomNpcData.get(server);
            boolean executed=false;
            java.util.Set<UUID> engagedBefore=new java.util.HashSet<>(ACTIVE_WORK);
            ACTIVE_WORK.clear();
            for(var w:jobs.all()) for(ServerLevel level:server.getAllLevels()) {
                if(!w.dimension.equals(level.dimension().location().toString()))continue;
                var entity=level.getEntity(w.entityId);
                if(entity instanceof Villager resident && resident.isAlive()) {
                    boolean onDuty=KingdomResidentSchedule.mayProduce(server,w);
                    KingdomResidentAttendance.get(server).observe(w.entityId,level.getGameTime(),onDuty);
                    // A resident in the middle of a physical action continues
                    // on every tick; a new action starts when its cadence is due.
                    boolean engaged=engagedBefore.contains(w.entityId);
                    if(!engaged&&!"miner".equals(w.job)&&!"lumberjack".equals(w.job)
                            &&server.getTickCount()%KingdomLivingWorldService.workInterval(server,w)!=0)continue;
                    if(server.getTickCount()%1200==0)KingdomMcaSettlementBridge.synchronize(server,resident,w);
                    if(physicalWork(server,level,resident,w,true)) {
                        executed=true;
                        // The resident continues on the next tick: the gap
                        // between two broken blocks is not a whole sweep.
                        ACTIVE_WORK.add(w.entityId);
                    } else {
                        ACTIVE_WORK.remove(w.entityId);
                    }
                }
            }
            if(executed)jobs.setDirty();
        } else if(!ACTIVE_WORK.isEmpty()) {
            // The residents in the middle of a physical action continue at
            // once: the sweep only finds them, it does not pace them.
            KingdomNpcData jobs=KingdomNpcData.get(server);
            for(var w:jobs.all()) {
                if(!ACTIVE_WORK.contains(w.entityId))continue;
                for(ServerLevel level:server.getAllLevels()) {
                    if(!w.dimension.equals(level.dimension().location().toString()))continue;
                    var entity=level.getEntity(w.entityId);
                    if(entity instanceof Villager resident && resident.isAlive()) {
                        if(physicalWork(server,level,resident,w,false)) {
                            ACTIVE_WORK.add(w.entityId);
                        } else {
                            // The physical action is over: the resident waits
                            // for the next cadence of its profession.
                            ACTIVE_WORK.remove(w.entityId);
                        }
                    } else {
                        ACTIVE_WORK.remove(w.entityId);
                    }
                    break;
                }
            }
        }
        if (server.getTickCount() % 200 != 0) return;
        KingdomNpcData db = KingdomNpcData.get(server);
        long day = server.overworld().getDayTime() / TICKS_PER_DAY;
        boolean changed = false;
        // Economy v2: preserve existing wages as debts, never pay from legacy virtual accounts.
        // Contract sync consumes no cash and reuses the NPC registry as the identity source.
        KingdomEnterprisePayrollData.get(server).syncNpc(server,db);
        // Loaded-only resident decisions run through the bounded autonomy cursor above.
        // Also assess known residents: tax accrual must not depend only on opening a menu.
        var towns=KingdomCivicsData.get(server);
        var taxes=KingdomTaxData.get(server);
        for(UUID resident:towns.residents()){
            var citizenTown=towns.townOf(resident);
            if(citizenTown!=null)taxes.assess(server,resident,citizenTown.id());
        }
        for (var w : db.all()) {
            // One workday scheduler for every profession, never a smith-only route.
            // Assignment and contract are validated against actual registered state.
            boolean activeContract = KingdomNpcWorkday.employed(server, w);
            boolean assignment = false;
            for (ServerLevel workLevel : server.getAllLevels()) {
                if (workLevel.dimension().location().toString().equals(w.dimension)) {
                    assignment = KingdomNpcWorkday.hasAssignment(server, workLevel, w);
                    break;
                }
            }
            boolean daytime = KingdomResidentSchedule.working(
                KingdomResidentSchedule.modeOf(server,w.entityId,w));
            var goal = KingdomNpcGoalSelector.choose(new KingdomNpcGoalSelector.Context(
                w.employer != null || KingdomNpcFarmOwner.ownedFarm(server,w)!=null,
                activeContract, assignment,
                daytime, w.hasHome, w.hunger, w.energy));
            var intent = switch (goal) {
                case EAT -> NpcAutonomyPlanner.Intention.EAT;
                case REST -> NpcAutonomyPlanner.Intention.REST;
                case RETURN_HOME -> NpcAutonomyPlanner.Intention.SEEK_SHELTER;
                case WORK -> KingdomNpcDuty.hasPhysicalExecutor(w.job)
                    ? NpcAutonomyPlanner.Intention.CONTINUE_ASSIGNED_JOB
                    : NpcAutonomyPlanner.Intention.ON_DUTY;
                case IDLE -> w.employer == null
                    ? NpcAutonomyPlanner.Intention.FIND_WORK
                    : (!activeContract || !assignment)
                        ? NpcAutonomyPlanner.Intention.REPORT_BLOCKED
                        : NpcAutonomyPlanner.Intention.IDLE;
            };
            if (w.safety < 25) intent = NpcAutonomyPlanner.Intention.SEEK_SHELTER;
            if (w.engineAssigned && (intent == NpcAutonomyPlanner.Intention.FIND_WORK
                    || intent == NpcAutonomyPlanner.Intention.REPORT_BLOCKED
                    || intent == NpcAutonomyPlanner.Intention.IDLE)) {
                // The Kingdom Engine owns the work of this resident: the planner
                // of the mod does not take the job away from the engine. The
                // needs of the body still win, they are no plan of the engine.
                intent = NpcAutonomyPlanner.Intention.CONTINUE_ASSIGNED_JOB;
            }
            if (!w.autonomousIntent.equals(intent.name())) {
                w.autonomousIntent = intent.name();
                changed = true;
            }
            if (NpcIdentity.advance(w,day)) changed=true;
            long lifeDays = NpcSimulation.elapsed(day,w.lastLifeDay);
            if(lifeDays>0){
                boolean nativeHunger=false;
                for(var hungerLevel:server.getAllLevels())
                    if(hungerLevel.getEntity(w.entityId) instanceof Villager hungerNpc
                        && ru.projectkingdom.npc.compat.KingdomTownsteadNutrition.hunger(hungerNpc).isPresent())nativeHunger=true;
                if(!nativeHunger)w.hunger=NpcLife.stepHunger(w.hunger,lifeDays);
                boolean working=KingdomNpcWorkday.expendsEnergy(w.order,goal);
                boolean mcaResident = false;
                for (var lifeLevel : server.getAllLevels()) {
                    var lifeEntity = lifeLevel.getEntity(w.entityId);
                    if (lifeEntity instanceof Villager villager && KingdomMcaAdapter.isResident(villager))
                        mcaResident = true;
                }
                // MCA gains energy only from observed native rest, never from owning a home.
                if (working || !mcaResident)
                    w.energy=NpcLife.stepEnergy(w.energy,lifeDays,working,w.hasHome);
                w.morale=NpcLife.stepMorale(w.morale,w.hunger,w.energy,w.safety,!w.contractPaused,lifeDays);
                KingdomNpcNutrition.age(w,lifeDays);
                w.lastLifeDay=day;changed=true;
            }
            long days = NpcSimulation.elapsed(day, w.lastWorkedDay);
            if (days > 0) {
                // Background work only with paid contract; explicitly virtual stock in alpha.
                if ("work".equals(w.order) && w.employer!=null && NpcLife.ableToWork(w.ageYears,w.hunger,w.energy,w.contractPaused)) {
                    // Real production only: no fake goods, XP or material yield without a valid station recipe.
                    // The TFC/Create production adapters must explicitly confirm completion before crediting output.
                }
                w.lastWorkedDay=day; changed=true;
            }
        }
        if(changed)db.setDirty();
    }
    /** Suspended workers visit a real, loaded company till to collect owed wages.
     * No remote payout, teleportation or inventory fabrication. */
    private static boolean seekBackpay(net.minecraft.server.MinecraftServer server,
            ServerLevel level,Villager npc,KingdomNpcData.Worker worker){
        if(!worker.contractPaused)return false;
        var firms=KingdomEnterpriseData.get(server);
        for(var debt:KingdomEnterprisePayrollData.get(server).all()){
            if(!worker.entityId.equals(debt.worker())||debt.owed()<1)continue;
            var firm=firms.find(debt.enterprise());
            var core=firms.core(debt.enterprise());
            if(firm==null||core==null||!core.active()
                    ||!core.dimension().equals(worker.dimension)
                    ||firm.cash()<=0)continue;
            BlockPos dest=BlockPos.of(core.packedPos());
            if(!level.hasChunkAt(dest))continue;
            if(npc.distanceToSqr(dest.getX()+0.5,dest.getY()+0.5,dest.getZ()+0.5)>9)
                npc.getNavigation().moveTo(dest.getX()+0.5,dest.getY(),dest.getZ()+0.5,0.8);
            return true;
        }
        return false;
    }

    /** Server-authoritative movement controller; never modifies non-Kingdom villagers. */
    private static void controlLoadedResidents(net.minecraft.server.MinecraftServer server) {
        KingdomNpcData db = KingdomNpcData.get(server);
        boolean pathUpdate = server.getTickCount() % 10 == 0;
        for (var w : db.all()) {
            for (ServerLevel level : server.getAllLevels()) {
                if (!level.dimension().location().toString().equals(w.dimension)) continue;
                var entity = level.getEntity(w.entityId);
                if (!(entity instanceof Villager npc) || !npc.isAlive()) continue;
                if (KingdomResidentSchedule.threatened(npc)) {
                    if (npc.isNoAi()) npc.setNoAi(false);
                    KingdomMcaShiftArbiter.release(npc);
                    KingdomActionEngine.forget(npc.getUUID());
                    continue;
                }
                boolean talking = false;
                for (ServerPlayer other : level.players()) {
                    if (other.containerMenu instanceof KingdomNpcMenu menu
                        && menu.isForNpc(w.id) && other.distanceToSqr(npc) <= 64) {
                        talking = true;
                        break;
                    }
                }
                var mode=KingdomResidentSchedule.modeOf(server,w.entityId,w);
                if (KingdomMcaAdapter.isResident(npc)
                        && mode == KingdomResidentSchedule.Mode.EVACUATING) {
                    if (npc.isNoAi()) npc.setNoAi(false);
                    continue;
                }
                if (KingdomMcaAdapter.isResident(npc)
                        && (mode == KingdomResidentSchedule.Mode.EMERGENCY
                            || !KingdomResidentSchedule.working(mode) && !talking)) {
                    if (npc.isNoAi()) npc.setNoAi(false);
                    continue;
                }
                // Native MCA life/rest owns movement outside the Kingdom lease.
                if(KingdomResidentSafety.confine(server,level,npc,w,db))continue;
                boolean stay = "stay".equals(w.order);
                if (stay || talking) {
                    if (!npc.isNoAi()) npc.setNoAi(true);
                    npc.getNavigation().stop();
                    var velocity = npc.getDeltaMovement();
                    npc.setDeltaMovement(0, velocity.y, 0);
                    npc.hurtMarked = true;
                } else {
                    // Restore vanilla goals, trading, wandering etc. after dialogue/STOP.
                    if (npc.isNoAi()) npc.setNoAi(false);
                    if (!pathUpdate) continue;
                    if (seekBackpay(server,level,npc,w)) continue;
                    if ("haul".equals(w.order)) {
                        // Hauling path is managed by NpcLogistics (every second).
                    } else if ("home".equals(w.order) && w.hasHome) {
                        if (npc.distanceToSqr(w.homeX + 0.5, w.homeY, w.homeZ + 0.5) > 4)
                            npc.getNavigation().moveTo(w.homeX + 0.5, w.homeY, w.homeZ + 0.5, 0.8);
                        else npc.getNavigation().stop();
                    } else if (KingdomNpcDuty.autonomousOrder(w.order)) {
                        // Shared Millenaire-style route for every job.
                        // Real profession handlers take over close to the work site.
                        boolean needsHome = "SEEK_SHELTER".equals(w.autonomousIntent)
                            || "REST".equals(w.autonomousIntent)
                            || ("EAT".equals(w.autonomousIntent)
                                && KingdomNpcFarmOwner.ownedFarm(server,w)==null
                                && !KingdomMunicipalCanteen.walkingForMeal(server,w));
                        if (needsHome && w.hasHome) {
                            BlockPos home = new BlockPos(w.homeX, w.homeY, w.homeZ);
                            if (level.hasChunkAt(home)) {
                                if (npc.distanceToSqr(w.homeX + 0.5, w.homeY, w.homeZ + 0.5) > 4)
                                    npc.getNavigation().moveTo(w.homeX + 0.5, w.homeY, w.homeZ + 0.5, 0.8);
                                else npc.getNavigation().stop();
                            }
                        } else if ((w.employer != null
                                || KingdomNpcFarmOwner.ownedFarm(server,w)!=null) && !w.contractPaused
                                && ("CONTINUE_ASSIGNED_JOB".equals(w.autonomousIntent)
                                    || "ON_DUTY".equals(w.autonomousIntent))) {
                            BlockPos site = KingdomNpcWorkday.site(server, level, w);
                            if (site != null) {
                                var kind = KingdomNpcDuty.kind(w.job);
                                if (kind == KingdomNpcDuty.Kind.SERVICE) {
                                    // A service professional owns the exact place of his
                                    // work: the guard holds the post, the merchant stands
                                    // at the market, the keeper of the warehouse stands
                                    // at his chest. The route may bring him to the
                                    // enterprise, but it must never cancel the movement
                                    // of the profession itself.
                                    if (npc.distanceToSqr(site.getX() + 0.5, site.getY(),
                                            site.getZ() + 0.5) > 16.0 * 16.0)
                                        npc.getNavigation().moveTo(site.getX() + 0.5,
                                            site.getY(), site.getZ() + 0.5, 0.8);
                                } else {
                                    // Builders, gatherers and workshops already have local movement.
                                    double handoff = switch (kind) {
                                        case CONSTRUCTION -> 48.0 * 48.0;
                                        // Workshop can visit its payroll counter up to 32 blocks
                                        // from the station; do not fight its own pathfinding.
                                        case WORKSHOP -> 40.0 * 40.0;
                                        // Farmer decides which of multiple assigned plots needs attention.
                                        // Generic commute must not override crop/warehouse navigation.
                                        case FIELD -> ("lumberjack".equals(w.job) || "miner".equals(w.job))
                                            ? Double.MAX_VALUE // Local forest/mine executor owns travel and depot routes.
                                            : ("farmer".equals(w.job) || "breeder".equals(w.job))
                                                ? 40.0 * 40.0 : 10.0 * 10.0;
                                        case DELIVERY -> 10.0 * 10.0;
                                        default -> 4.0;
                                    };
                                    if (npc.distanceToSqr(site.getX() + 0.5, site.getY(),
                                            site.getZ() + 0.5) > handoff)
                                        npc.getNavigation().moveTo(site.getX() + 0.5,
                                            site.getY(), site.getZ() + 0.5, 0.8);
                                }
                            }
                        }
                    } else if ("follow".equals(w.order) && w.employer != null) {
                        ServerPlayer owner = server.getPlayerList().getPlayer(w.employer);
                        if (owner != null && owner.level() == level && npc.distanceToSqr(owner) > 9)
                            npc.getNavigation().moveTo(owner, 0.9);
                        else npc.getNavigation().stop();
                    }
                }
            }
        }
    }

}
