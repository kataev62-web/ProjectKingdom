package ru.projectkingdom.npc;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Server-authoritative UI backed by the vanilla three-row chest menu. No client-side menu registration required. */
public final class KingdomNpcMenu extends KingdomWorkMenu {
    private enum Page { DIALOGUE, MANAGEMENT, PROFESSIONS, LIFE, SHIFT, SUPPLY, CAREER, PRODUCTION }
    private int professionPage, routePage;
    private final SimpleContainer display;
    private final int npcId;
    private final ServerPlayer viewer;
    private Page page = Page.DIALOGUE;

    public KingdomNpcMenu(int containerId, Inventory inventory, ServerPlayer viewer, int npcId) {
        this(containerId, inventory, viewer, npcId, false);
    }

    public KingdomNpcMenu(int containerId, Inventory inventory, ServerPlayer viewer, int npcId, boolean management) {
        this(containerId, inventory, viewer, npcId, new SimpleContainer(27),
                management ? Page.MANAGEMENT : Page.DIALOGUE);
    }

    private KingdomNpcMenu(int containerId, Inventory inventory, ServerPlayer viewer, int npcId,
                           SimpleContainer contents, Page initialPage) {
        super(MenuType.GENERIC_9x3, containerId, inventory, contents, 3);
        this.display = contents;
        this.npcId = npcId;
        this.viewer = viewer;
        this.page = initialPage;
        redraw();
    }

    private static String profession(String job) {
        return KingdomProfessionRegistry.title(job);
    }

    private static String order(String command) {
        return switch (command) {
            case "follow" -> "Следовать";
            case "stay" -> "Стоять";
            case "work" -> "Работать";
            case "home" -> "Домой";
            case "haul" -> "Перевозить грузы";
            case "bake" -> "Старая пекарня отключена";
            default -> "Свободно гулять";
        };
    }

    private void icon(int slot, Item item, String title) {
        if (slot < 0 || slot >= 27) return;
        ItemStack stack = new ItemStack(item);
        stack.setHoverName(Component.literal(KingdomResidentNeedsView.tooltip(title)));
        stack.getOrCreateTag().putString(WorkPage.TAG,workPage().name());
        display.setItem(slot, stack);
    }

    private KingdomNpcData.Worker worker() {
        return KingdomNpcData.get(viewer.getServer()).workers.get(npcId);
    }

    public boolean isForNpc(int id) { return id == npcId; }

    private boolean nearby(KingdomNpcData.Worker w) {
        if (w == null || !viewer.level().dimension().location().toString().equals(w.dimension)) return false;
        if (!(viewer.level() instanceof ServerLevel level)) return false;
        var entity = level.getEntity(w.entityId);
        return entity != null && entity.isAlive() && viewer.distanceToSqr(entity) <= 64;
    }

    private boolean controls(KingdomNpcData.Worker w) {
        return viewer.hasPermissions(2) || viewer.getUUID().equals(w.employer);
    }

    private void info(String message) {
        viewer.sendSystemMessage(Component.literal("[Королевство] " + message));
    }

    private void redraw() {
        KingdomNpcData.Worker w = worker();
        display.clearContent();
        if (w == null) return;
        if(page==Page.DIALOGUE)redrawDialogue(w);
        else if(page==Page.PROFESSIONS)redrawProfessions(w);
        else if(page==Page.MANAGEMENT)redrawManagement(w);
        else if(controls(w))redrawResident(w);
        broadcastChanges();
    }

    private void redrawDialogue(KingdomNpcData.Worker w) {
        NpcSocialMemory memory=w.social(viewer.getUUID());
        icon(4, Items.PLAYER_HEAD, w.name + " | " + profession(w.job) + " | " + gender(w.gender));
        icon(0, Items.SUNFLOWER, "Поприветствовать");
        icon(1, Items.NAME_TAG, "Спросить: кто ты?");
        icon(2, Items.BREAD, "Спросить о нуждах");
        icon(3, Items.IRON_PICKAXE, "Спросить о работе");
        icon(5, Items.WRITABLE_BOOK, "Спросить о задании");
        icon(6, Items.EMERALD, "Поговорить о торговле");
        icon(7, Items.HEART_OF_THE_SEA, "Отношения: " + memory.label()
                + " | репутация " + memory.reputation());
        icon(8, Items.PAPER, "Можно написать рядом в чат: «"+w.name+", как дела?»");
        var career=KingdomNpcCareerPolicy.inspect(w,
                KingdomEnterpriseData.get(viewer.getServer()));
        icon(9,career.path()==KingdomNpcCareerPolicy.Path.ENTREPRENEUR
                ?Items.EMERALD:Items.IRON_INGOT,
                "Жизненная цель: "+career.path().title()+" | "+career.stage().title());
        icon(18, Items.BREAD, "Предложить помощь: передать 1 настоящий хлеб");
        icon(22, Items.COMMAND_BLOCK, "Управление NPC: договор, работа, склады и приказы");
        icon(26, Items.BARRIER, "Закончить разговор");
    }

    private void redrawManagement(KingdomNpcData.Worker w) {
        boolean owned = controls(w);
        icon(4, Items.PLAYER_HEAD, "NPC №" + w.id + " | " + w.name);
        icon(0, Items.RED_BED, homeText(w));
        icon(1, Items.CRAFTING_TABLE, professionText(w));
        icon(2, Items.OAK_DOOR, "Назад к разговору");
        icon(3, Items.LIME_DYE, "НАСТРОИТЬ ПРОФЕССИЮ И ЗАПУСТИТЬ: автоматически выбрать своё предприятие, два склада и рабочий станок");
        icon(6, Items.HOPPER, "РУЧНАЯ НАСТРОЙКА: указать склад сырья (обычно находится автоматически)");
        icon(7, Items.CHEST, "РУЧНАЯ НАСТРОЙКА: указать склад продукции (обычно находится автоматически)");
        icon(8, Items.MINECART, "ПЕРЕВОЗИТЬ ПРЕДМЕТЫ МЕЖДУ СКЛАДАМИ");
        icon(5, Items.ANVIL, "РУЧНАЯ НАСТРОЙКА: выбрать станок (только если автоматический поиск не подошёл)");
        var workshop=KingdomNpcWorkshopData.get(viewer.getServer());
        var plan=workshop.plan(w.entityId);
        boolean tfcQuern = viewer.level().dimension().location().toString().equals(w.dimension)
            && KingdomTfcQuernWork.isQuern(viewer.serverLevel(), w);
        boolean tfcGrill = viewer.level().dimension().location().toString().equals(w.dimension)
            && KingdomTfcGrillWork.isGrill(viewer.serverLevel(), w);
        boolean tfcPot = viewer.level().dimension().location().toString().equals(w.dimension)
            && KingdomTfcPotWork.isPot(viewer.serverLevel(),w);
        boolean tfcLoom = viewer.level().dimension().location().toString().equals(w.dimension)
            && KingdomTfcLoomWork.isLoom(viewer.serverLevel(),w);
        boolean tfcTannery = viewer.level().dimension().location().toString().equals(w.dimension)
            && KingdomTfcTanneryWork.isBarrel(viewer.serverLevel(),w);
        icon(9, "smith".equals(w.job)?Items.ANVIL:tfcTannery ? Items.BARREL : tfcLoom ? Items.LOOM : tfcQuern ? Items.STONE : tfcGrill ? Items.CAMPFIRE :
            tfcPot ? Items.CAULDRON : Items.CRAFTING_TABLE, tfcTannery
            ? "TFC КОЖЕВЕННАЯ БОЧКА: известковая вода, промывка и таннин, настоящие выдержки по времени. Заполни жидкостью заранее"
            : tfcLoom
            ? "TFC ТКАЦКИЙ СТАНОК: настоящие нити и шерсть со склада, пошаговое ткачество TFC, готовая ткань на складе"
            : tfcQuern
            ? "TFC ЖЕРНОВ: реальный помол по рецептам TFC с настоящим ручным камнем"
            : tfcGrill ? "TFC ГРИЛЬ: жарка еды по настоящим рецептам TFC с расходом топлива"
            : tfcPot ? "TFC КОТЁЛ: обычная варка, супы и варенье. В сырьевом складе нужны еда, топливо, вода в настоящей ёмкости и миски или банки"
            : "smith".equals(w.job)
                ? "КУЗНЕЦ TFC: ЛКМ выбрать изделие. Рецепт: "+(w.smithRecipeId.isBlank()?"не выбран":w.smithRecipeId)
            : plan==null
                ? "РЕЦЕПТ (ЛКМ): выложи ингредиенты в первых 9 ячейках сырьевого склада"
                : "РЕЦЕПТ "+plan.output()+" | ЛКМ: записать заново | ПКМ: цена "+plan.salePrice()+" мед./шт.");
        icon(10, Items.WRITABLE_BOOK, contractText(w));
        icon(11, Items.CLOCK, "Возраст: " + w.ageYears + " лет | Пол: " + gender(w.gender)
            + (viewer.hasPermissions(2) ? " | ЛКМ: изменить пол" : ""));
        icon(12, Items.BREAD, needsText(w));
        icon(13, KingdomCurrency.COPPER.get(), wageText(w));
        icon(14, Items.BOOK, (owned?"Карточка жителя | Потребности, смена, снабжение и договор | ":"")+"Приказ: " + order(w.order));
        icon(15, Items.CHEST, "План: " + NpcAutonomyPlanner.description(
            safeIntent(w.autonomousIntent)) + (plan==null?"":" | ПКМ: остатки "+plan.low()+"–"+plan.high()));
        icon(16, Items.BARREL, enterpriseText(w));
        icon(17, Items.CHEST, workInventoryText(w));
        icon(18, Items.BREAD, "ЛКМ: дать свежую еду TFC из руки | ПКМ работодателя: "
            + (w.rationsEnabled?"отключить":"включить")+" питание со склада");
        icon(19, hireItem(w, owned), hireText(w, owned));
        if (owned) {
            icon(20, Items.LEAD, "СЛЕДОВАТЬ за мной");
            icon(21, Items.BARRIER, "СТОЯТЬ на месте");
            icon(22, Items.IRON_PICKAXE, "РАБОТАТЬ: автоматически настроить и начать; при ошибке покажет причину");
            icon(23, Items.OAK_DOOR, "ВЕРНУТЬСЯ ДОМОЙ");
            icon(24, Items.SUNFLOWER, scheduleText(viewer.getServer(), w));
            icon(25, Items.GOLD_NUGGET, "+1 к дневной зарплате");
        }
        icon(26, Items.EMERALD, financesText(w));
    }

    /** The housing of the resident: the bed and the personal chest. */
    private String homeText(KingdomNpcData.Worker w) {
        var binding = KingdomResidentHomeStorage.get(viewer.getServer()).binding(w.entityId);
        String bed = "кровать не закреплена";
        String chest = "личный сундук не закреплён";
        if (binding != null) {
            bed = "кровать: " + binding.bed().getX() + "," + binding.bed().getY() + "," + binding.bed().getZ();
            chest = "личный сундук: " + binding.chest().getX() + "," + binding.chest().getY() + "," + binding.chest().getZ();
        }
        return "ЖИЛЬЁ И ЛИЧНЫЙ СУНДУК | НАЗНАЧИТЬ ДОМ: здесь, где стоишь | "
                + (w.hasHome ? "дом: " + w.homeX + "," + w.homeY + "," + w.homeZ : "дом не назначен")
                + " | " + bed + " | " + chest;
    }

    /** The profession of the resident and the abilities that it has learned. */
    private String professionText(KingdomNpcData.Worker w) {
        StringBuilder skills = new StringBuilder();
        KingdomResidentDevelopment.get(viewer.getServer()).skillsOf(w.entityId).forEach((name, skill) ->
                skills.append(name).append(" ").append(skill.level()).append("ур. "));
        String kind = KingdomNpcDuty.hasPhysicalExecutor(w.job)
                ? "физическая работа" : "производство пока не подключено";
        return "ПРОФЕССИЯ И СПОСОБНОСТИ | ВЫБРАТЬ ПРОФЕССИЮ: один клик по нужной работе | Профессия: "
                + profession(w.job) + " | Работа: " + kind + " | Способности: "
                + (skills.length() == 0 ? "нет" : skills);
    }

    /** The labour contract of the resident and the real debt of the enterprise. */
    private String contractText(KingdomNpcData.Worker w) {
        if (w.employer == null) return "ТРУДОВОЙ ДОГОВОР | договора нет | житель сам ищет вакансию";
        String firm = "предприятие не определено";
        String state = "запись договора не найдена";
        try {
            var id = java.util.UUID.fromString(w.workplaceId);
            var found = KingdomEnterpriseData.get(viewer.getServer()).find(id);
            if (found != null) firm = found.name();
            var contract = KingdomEnterprisePayrollData.get(viewer.getServer()).contract(id, w.entityId);
            if (contract != null)
                state = (contract.active() ? "договор активен" : "договор не активен")
                        + " | ставка: " + contract.dailyCopper() + " мед./сутки | долг: " + contract.owed();
        } catch (IllegalArgumentException ignored) { }
        return "ТРУДОВОЙ ДОГОВОР | работодатель назначен | Предприятие: " + firm + " | " + state
                + (w.contractPaused ? " | ДОГОВОР ПРИОСТАНОВЛЕН" : "") + " | приказ: " + order(w.order);
    }

    /** The needs of the resident: hunger, thirst, energy, morale and safety. */
    private String needsText(KingdomNpcData.Worker w) {
        return "ПОТРЕБНОСТИ | " + KingdomResidentNeedsView.summary(w).replace('\n', '|');
    }

    /** The wage of the resident and the real debt of the enterprise. */
    private String wageText(KingdomNpcData.Worker w) {
        long owed = KingdomEnterprisePayrollData.get(viewer.getServer()).totalDue(viewer.getServer(), w.entityId);
        return "ЗАРПЛАТА | ВЫПЛАТИТЬ ЗАРПЛАТУ (ЛКМ, из личных медных монет, до 64 за нажатие) | Ставка: "
                + w.dailyWage + " мед./сутки | Долг предприятия: " + owed + " | У NPC в кошельке: " + purse(w);
    }

    /** The enterprise of the resident and its real storages. */
    private String enterpriseText(KingdomNpcData.Worker w) {
        String firm = "предприятие не определено";
        try {
            var id = java.util.UUID.fromString(w.workplaceId);
            var found = KingdomEnterpriseData.get(viewer.getServer()).find(id);
            if (found != null) firm = found.name();
        } catch (IllegalArgumentException ignored) { }
        String raw = w.hasSource ? "сырьё: " + w.sourceX + "," + w.sourceY + "," + w.sourceZ
                : "склад сырья не назначен";
        String done = w.hasDestination ? "продукция: " + w.destX + "," + w.destY + "," + w.destZ
                : "склад продукции не назначен";
        String mine = "";
        if ("miner".equals(w.job)) {
            String mineChoice = "не настроена";
            try {
                var mineId = java.util.UUID.fromString(w.workplaceId);
                var firms = KingdomEnterpriseData.get(viewer.getServer());
                if (firms.kind(mineId) == ru.projectkingdom.enterprise.EnterpriseKind.MINE)
                    mineChoice = KingdomMineSettings.get(viewer.getServer()).start(mineId).label();
            } catch (IllegalArgumentException ignored) { }
            String areaLabel = "не выделена";
            try {
                var mineId = java.util.UUID.fromString(w.workplaceId);
                var shaft = KingdomMineSettings.get(viewer.getServer()).shaft(mineId);
                if (shaft != null) areaLabel = shaft.width() + "×" + shaft.length();
            } catch (IllegalArgumentException ignored) { }
            mine = " | Шахта: " + mineChoice + " | Ствол: " + areaLabel + " | " + w.mineStatus;
        }
        return "ПРЕДПРИЯТИЕ И СКЛАДЫ | " + firm + " | " + raw + " | " + done + mine;
    }

    /** The working inventory of the resident: the tool, the cargo and the bag. */
    private String workInventoryText(KingdomNpcData.Worker w) {
        String tool = w.fieldTool.isEmpty() ? "инструмента нет"
                : w.fieldTool.getHoverName().getString() + " x" + w.fieldTool.getCount();
        String cargo = w.cargo.isEmpty() ? "пусто"
                : w.cargo.getHoverName().getString() + " x" + w.cargo.getCount();
        int bag = w.fieldInventory.stream().mapToInt(ItemStack::getCount).sum();
        return "РАБОЧИЙ ИНВЕНТАРЬ | ОТКРЫТЬ ИНВЕНТАРЬ NPC: положить лопату, кирку и другие настоящие предметы | Инструмент: "
                + tool + " | Груз предприятия: " + cargo + " | В сумке: " + bag + " | Добыто: " + w.fieldHarvested
                + " | Доставлено: " + w.deliveredItems;
    }

    /** The money of the resident: the purse, the savings and the reserve. */
    private String financesText(KingdomNpcData.Worker w) {
        long savings = KingdomNpcCareerPolicy.physicalSavings(w);
        long reserve = KingdomNpcData.get(viewer.getServer()).balance(viewer.getUUID());
        return "ФИНАНСЫ И КОШЕЛЁК | ВНЕСТИ 1 МЕДНУЮ В РЕЗЕРВ ЗАРПЛАТ (ЛКМ) | Кошелёк NPC: " + purse(w)
                + " мед. | Сбережения: " + savings + " | Резерв владельца: " + reserve
                + " | Ставка: " + w.dailyWage + " мед./сутки";
    }

    /** The real coins of the wage purse of the resident. */
    private long purse(KingdomNpcData.Worker w) {
        return w.wagePurse.stream().mapToLong(stack -> KingdomCurrency.value(stack) * stack.getCount()).sum();
    }

    /** The button of the contract is always visible; only the employer may use it. */
    private Item hireItem(KingdomNpcData.Worker w, boolean owned) {
        if (w.employer == null && w.ageYears >= 18) return Items.LIME_DYE;
        if (owned && w.employer != null) return Items.RED_DYE;
        return Items.BARRIER;
    }

    private String hireText(KingdomNpcData.Worker w, boolean owned) {
        if (w.employer == null) {
            if (w.ageYears < 18) return "ЖИТЕЛЬ НЕСОВЕРШЕННОЛЕТНИЙ: работать нельзя";
            return "НАНЯТЬ И НАСТРОИТЬ ПРОФЕССИЮ: один клик";
        }
        if (owned) return "УВОЛИТЬ жителя";
        return "УВОЛИТЬ жителя: доступно только работодателю";
    }

    /**
     * The schedule of the day, the skills and the career of the resident.
     *
     * <p>The operator sees at once who owns the resident at this moment and
     * what it has achieved so far.
     */
    private String scheduleText(net.minecraft.server.MinecraftServer server,
            KingdomNpcData.Worker w) {
        var mode=KingdomResidentSchedule.modeOf(server,w.entityId,w);
        var development=KingdomResidentDevelopment.get(server);
        StringBuilder career=new StringBuilder();
        for(var step:development.careerOf(w.entityId))
            career.append(step.job()).append(" ");
        StringBuilder goals=new StringBuilder();
        for(var goal:development.goalsOf(w.entityId))
            goals.append(goal.kind()).append(":").append(goal.target()).append(" ");
        return "СВОБОДНАЯ ЖИЗНЬ (ЛКМ) | Расписание: "+KingdomResidentSchedule.describe(mode)
            +" | 06:00-08:00 MCA, 08:00-12:00 работа, 12:00-13:00 отдых,"
            +" 13:00-18:00 работа, 18:00-06:00 MCA"
            +" | Карьера: "+(career.length()==0?"нет":career)
            +" | Цели: "+(goals.length()==0?"нет":goals);
    }

    /** All 26 trades on one page; the last slot returns to management. */
    private void redrawResident(KingdomNpcData.Worker w) {
        icon(0, Items.PLAYER_HEAD, w.name + " | " + profession(w.job) + " | Возраст: " + w.ageYears
                + (w.familyName.isBlank() ? "" : " | Семья: " + w.familyName));
        icon(1, Items.BREAD, "Потребности");
        icon(2, Items.CLOCK, "Смена и работа");
        icon(3, Items.CHEST, "Снабжение и запросы");
        icon(4, Items.WRITABLE_BOOK, "Договор и развитие");
        icon(5, Items.CRAFTING_TABLE, "Задание | "+ResidentWorkPages.section(w.job));
        icon(22, Items.SPYGLASS, "Обновить сведения");
        icon(26, Items.OAK_DOOR, "Назад к управлению");
        if(page==Page.PRODUCTION){redrawProduction(w);return;}
        if (page == Page.LIFE) {
            Item[] symbols = {Items.BREAD, Items.WATER_BUCKET, Items.RED_BED, Items.SUNFLOWER,
                    Items.SHIELD, Items.APPLE};
            var needs = KingdomResidentNeedsView.lines(w);
            int[] values={w.hunger,w.thirst,w.energy,w.morale,w.safety,KingdomNpcNutrition.quality(w)};
            for (int i=0; i<Math.min(needs.size(),symbols.length); i++){
                icon(9+i,symbols[i],needs.get(i));
                display.getItem(9+i).getOrCreateTag().putInt("KingdomNeed",values[i]);
            }
            icon(15,Items.WHEAT,"Рацион TFC | Злаки: "+w.dietGrain+" | Фрукты: "+w.dietFruit
                    +" | Овощи: "+w.dietVegetables+" | Белок: "+w.dietProtein+" | Молочное: "+w.dietDairy);
            icon(16,Items.OAK_DOOR,homeText(w).replace("НАЗНАЧИТЬ ДОМ: здесь, где стоишь | ",""));
            icon(17,Items.COOKED_BEEF,"Передать еду из руки | Пайки предприятия: "
                    +(w.rationsEnabled?"включены":"выключены"));
        } else if (page == Page.CAREER) {
            icon(9,Items.BOOK,professionText(w));
            icon(10,Items.PAPER,contractText(w));
            icon(11,Items.GOLD_NUGGET,wageText(w));
            icon(12,Items.EMERALD,"Кошелёк: "+purse(w)+" мед.");
            icon(13,Items.CRAFTING_TABLE,"Предприятие | "+ResidentWorkPages.section(w.job));
            icon(14,Items.CLOCK,scheduleText(viewer.getServer(),w).replace(" (ЛКМ)",""));
        } else {
            var level=viewer.serverLevel();
            if (level.getEntity(w.entityId) instanceof net.minecraft.world.entity.npc.Villager resident) {
                var state=KingdomNpcWorkDiagnostics.forWorker(level,resident,w);
                icon(8,state.warning()?Items.RED_DYE:Items.LIME_DYE,state.message());
            }
            if (page == Page.SHIFT) {
                icon(9,Items.PAPER,ResidentWorkPages.section(w.job)+" | "+profession(w.job)
                        +" | Приказ: "+order(w.order)+" | "+NpcAutonomyPlanner.description(safeIntent(w.autonomousIntent)));
                icon(10,Items.CLOCK,"Расписание | "+KingdomResidentSchedule.describe(
                        KingdomResidentSchedule.modeOf(viewer.getServer(),w.entityId,w)));
                icon(11,Items.LIME_DYE,"Настроить и запустить работу");
                icon(12,Items.RED_DYE,"Стоять");
                icon(13,Items.RED_BED,"Вернуться домой");
                icon(14,Items.SUNFLOWER,"Свободное расписание");
                icon(15,Items.LEAD,"Следовать за мной");
                if ("miner".equals(w.job)) icon(16,Items.IRON_PICKAXE,w.mineStatus+" | Добыто: "+w.fieldHarvested);
                if (KingdomNpcDuty.kind(w.job)==KingdomNpcDuty.Kind.WORKSHOP)
                    icon(17,Items.CRAFTING_TABLE,"Настроить рецепт");
            } else {
                String request=ResidentWorkPages.supply(w.supplyStatus);
                if(!"IDLE".equals(w.supplyStatus) && !w.supplyItem.isBlank()){
                    request+=" | "+stockName(w.supplyItem)+" × "+w.supplyCount;
                }
                icon(15,Items.WRITABLE_BOOK,"Заявка | "+request);
                depot(9,w,true);
                depot(10,w,false);
                icon(11,Items.BARREL,workInventoryText(w));
                icon(12,Items.CRAFTING_TABLE,"Выбрать станок | "+(w.hasWorkstation?
                        w.workX+", "+w.workY+", "+w.workZ:"не назначен"));
                icon(13,Items.MINECART,"Перевозить между складами");
                icon(14,Items.PAPER,"Доставлено: "+w.deliveredItems+" | Добыто: "+w.fieldHarvested);
            }
        }
    }

    private static String stockName(String value) {
        if(value==null || value.isBlank())return "не назначено";
        var id=net.minecraft.resources.ResourceLocation.tryParse(value);
        return id==null?value:net.minecraft.core.registries.BuiltInRegistries.ITEM
                .getOptional(id).map(item->item.getDescription().getString()).orElse(value);
    }

    private java.util.UUID workplace(KingdomNpcData.Worker w){
        var server=viewer.getServer();
        if(w.workplaceId==null || w.workplaceId.isBlank())return null;
        java.util.UUID id;
        try{id=java.util.UUID.fromString(w.workplaceId);}
        catch(IllegalArgumentException ex){return null;}
        var contract=KingdomEnterprisePayrollData.get(server).contract(id,w.entityId);
        return contract!=null && contract.active() && KingdomEnterpriseData.get(server)
                .mayManage(viewer.getUUID(),id)?id:null;
    }

    private void redrawProduction(KingdomNpcData.Worker w){
        var server=viewer.getServer();
        var firm=workplace(w);
        icon(9,Items.BOOK,profession(w.job)+" | Выполнено действий: "+w.workUnits+" | Опыт: "+w.skillXp);
        if(firm==null){
            icon(10,Items.PAPER,"Нет доступного предприятия по договору");
            return;
        }
        int slot=10;
        if("farmer".equals(w.job)){
            for(var field:KingdomFarmFieldData.get(server).of(firm)){
                icon(slot++,Items.WHEAT,(field.enabled()?"Посев":"Приостановлено")+" | "+stockName(field.seedId())
                        +" | Площадь: "+field.area()+" | "+field.centerCrop().toShortString());
            }
            icon(19,Items.WHEAT_SEEDS,"Поля и семена | Настройка рядом с блоком фермы");
        }else if("breeder".equals(w.job)){
            for(var pen:KingdomRanchPenData.get(server).of(firm)){
                var policy=KingdomRanchPolicyData.get(server).policy(pen.id());
                var status=KingdomLivestockWork.inspect(viewer.serverLevel(),pen);
                String summary=!status.areaLoaded()?"Не все чанки загружены":
                        !status.tfcAvailable()?"Нет данных TFC":
                        "Животных: "+status.animals()+" | Голодных: "+status.hungry()
                        +" | Шерсть: "+status.woolReady()+" | Молоко: "+status.milkReady()
                        +" | Яйца в гнёздах: "+status.edibleEggs();
                icon(slot,Items.OAK_FENCE,"Загон "+(slot-9)+(pen.enabled()?" • работает":" • пауза")
                        +" | "+summary+" | Автокормление: "+(policy.autoFeed()?"да":"нет")
                        +" | Сбор яиц: "+(policy.collectEggs()?"да":"нет"));
                slot++;
            }
            icon(19,Items.WHEAT,"Уход и загоны | Настройка рядом с блоком фермы");
        }else if("lumberjack".equals(w.job)){
            for(var area:KingdomForestData.get(server).of(firm)){
                icon(slot++,Items.OAK_SAPLING,(area.enabled()?"Лесосека":"Приостановлено")+" | "+stockName(area.sapling())
                        +" | Запас: "+area.minLogs()+"–"+area.maxLogs()+" | Посадка: "+(area.replant()?"да":"нет"));
            }
            icon(19,Items.OAK_LOG,"Участки и посадка | Настройка рядом с блоком лесопилки");
        }else if("miner".equals(w.job)||"geologist".equals(w.job)){
            var mine=KingdomMineSettings.get(server);
            icon(10,Items.IRON_PICKAXE,w.mineStatus+" | Слой: "+mine.shaftLayer(firm)
                    +" | Этажей по плану: "+mine.levels(firm)+" | Тоннелей: "+mine.tunnels(firm).size());
            var routes=mine.tunnels(firm);
            routePage=Math.max(0,Math.min(routePage,(routes.size()-1)/7));
            if(routePage>0)icon(23,Items.ARROW,"Предыдущие тоннели");
            if((routePage+1)*7<routes.size())icon(24,Items.ARROW,"Следующие тоннели");
            for(int i=routePage*7;i<Math.min(routes.size(),(routePage+1)*7);i++){
                var route=routes.get(i);
                icon(++slot,Items.RAIL,"Этаж "+route.floor()+" | "+route.heading().label()+" | "
                        +route.width()+" × "+route.height()+" | Пройдено: "+mine.tunnelDistance(firm,route.id())+"/"+route.length());
            }
            icon(19,Items.MAP,"Все маршруты и выбор этажа — в чертеже шахты на предприятии");
        }else if(KingdomNpcDuty.kind(w.job)==KingdomNpcDuty.Kind.WORKSHOP){
            var workshop=KingdomNpcWorkshopData.get(server);
            var plan=workshop.plan(w.entityId);
            if(plan!=null && firm.equals(plan.enterprise())){
                var stage=workshop.progress(w.entityId);
                icon(10,Items.CRAFTING_TABLE,stockName(plan.output())+" | Остатки: "+plan.low()+"–"+plan.high()
                        +" | Цена: "+plan.salePrice()+" мед. | "+(stage!=null && stage.running()?"В работе":"Ожидание"));
                for(int i=0;i<9;i++){
                    var ingredient=plan.grid().get(i);
                    if(!ingredient.isBlank())icon(11+i,Items.PAPER,"Ячейка "+(i+1)+" | "+stockName(ingredient));
                }
            }else icon(10,Items.ANVIL,"smith".equals(w.job)?"Ковка | "+stockName(w.smithRecipeId):"Нет плана верстака");
            icon(20,Items.CRAFTING_TABLE,"Настроить рецепт");
        }else{
            icon(10,Items.MINECART,"Доставлено: "+w.deliveredItems+" | "+ResidentWorkPages.supply(w.supplyStatus));
            for(var cargo:w.enterpriseCargo){
                if(slot>=19)break;
                icon(++slot,Items.CHEST,stockName(cargo.itemId())+" × "+cargo.count());
            }
        }
    }

    private void openPlots(KingdomNpcData.Worker w){
        var firm=workplace(w);
        if(firm==null)return;
        var core=KingdomEnterpriseData.get(viewer.getServer()).core(firm);
        if(core==null||!core.active()||!core.dimension().equals(w.dimension))return;
        var pos=net.minecraft.core.BlockPos.of(core.packedPos());
        var level=viewer.serverLevel();
        if(pos.distSqr(viewer.blockPosition())>64 || !level.hasChunkAt(pos)
                || !(level.getBlockEntity(pos) instanceof ru.projectkingdom.enterprise.EnterpriseCoreBlockEntity block)
                || !firm.equals(block.enterpriseId())){
            info("Для настройки подойди к блоку предприятия.");
            return;
        }
        if("farmer".equals(w.job))KingdomFarmFieldsMenu.open(viewer,firm,pos);
        if("breeder".equals(w.job))KingdomRanchPenMenu.open(viewer,firm,pos);
        if("lumberjack".equals(w.job))KingdomForestMenu.open(viewer,firm,pos);
    }

    private void depot(int slot, KingdomNpcData.Worker w, boolean raw) {
        var level=viewer.serverLevel();
        var pos=raw ? new net.minecraft.core.BlockPos(w.sourceX,w.sourceY,w.sourceZ)
                : new net.minecraft.core.BlockPos(w.destX,w.destY,w.destZ);
        String label=(raw?"Сырьё":"Продукция")+" | ЛКМ: привязать склад | ";
        String status;
        if (!(raw?w.hasSource:w.hasDestination)) status="Не назначен";
        else if (!level.hasChunkAt(pos)) status="Чанк не загружен";
        else if (w.employer==null || !KingdomTerritories.get(viewer.getServer()).usable(
                level,pos,w.employer,raw?"raw":"finished")) status="Проверь владельца и роль";
        else {
            var box=KingdomContainerAccess.resolve(level,pos);
            if (box==null) status="Хранилище недоступно";
            else {
                int occupied=0, picks=0, shovels=0, axes=0;
                for(int i=0;i<box.getContainerSize();i++) {
                    var stack=box.getItem(i);
                    if(stack.isEmpty()) continue;
                    occupied++;
                    if(!raw || !box.canTakeItem(box,i,stack)) continue;
                    if(KingdomMineTools.matches(stack,KingdomMineTools.Tool.PICKAXE)) picks+=stack.getCount();
                    if(KingdomMineTools.matches(stack,KingdomMineTools.Tool.SHOVEL)) shovels+=stack.getCount();
                    if(KingdomTfcForestry.usableAxe(stack)) axes+=stack.getCount();
                }
                status="Занято: "+occupied+"/"+box.getContainerSize();
                if(raw && "miner".equals(w.job)) status+=" | Для выдачи: кирок "+picks+", лопат "+shovels;
                if(raw && "lumberjack".equals(w.job)) status+=" | Для выдачи: топоров "+axes;
            }
        }
        icon(slot,raw?Items.HOPPER:Items.CHEST,label+status+
                ((raw?w.hasSource:w.hasDestination)?" | "+pos.toShortString():""));
    }

    private void redrawProfessions(KingdomNpcData.Worker w) {
        var trades=KingdomProfessionRegistry.all();
        if(professionPage>0)icon(18,Items.ARROW,"Предыдущая страница");
        if(professionPage<ResidentWorkPages.last(trades.size()))icon(25,Items.ARROW,"Следующая страница");
        icon(22,Items.BOOK,"Профессии | Страница "+(professionPage+1)+" из "+(ResidentWorkPages.last(trades.size())+1));
        for(int i=0;i<ResidentWorkPages.SIZE;i++){
            int index=ResidentWorkPages.index(professionPage,i,trades.size());
            if(index<0)break;
            var job=trades.get(index);
            boolean real=KingdomNpcDuty.hasPhysicalExecutor(job.id());
            Item item=switch(KingdomNpcDuty.kind(job.id())){
                case FIELD -> Items.IRON_AXE;
                case WORKSHOP -> Items.CRAFTING_TABLE;
                case CONSTRUCTION -> Items.BRICKS;
                case DELIVERY -> Items.MINECART;
                case SERVICE -> Items.EMERALD;
                default -> Items.PAPER;
            };
            icon(i,item,(w.job.equals(job.id())?"[ВЫБРАНА] ":"")
                +job.title()+" | "+ResidentWorkPages.section(job.id())+(real?" | физическая работа":" | производство пока не подключено"));
        }
        icon(26,Items.OAK_DOOR,"НАЗАД к управлению NPC");
    }

    private static NpcAutonomyPlanner.Intention safeIntent(String value) {
        try {return NpcAutonomyPlanner.Intention.valueOf(value);}
        catch(IllegalArgumentException e) {return NpcAutonomyPlanner.Intention.IDLE;}
    }
    private static String gender(String gender) {
        return switch (gender) {
            case "male" -> "мужской";
            case "female" -> "женский";
            default -> "не указан";
        };
    }

    private boolean consume(Item item) {
        if (viewer.getInventory().countItem(item) < 1) return false;
        for (int i = 0; i < viewer.getInventory().getContainerSize(); i++) {
            ItemStack stack = viewer.getInventory().getItem(i);
            if (stack.is(item)) {
                stack.shrink(1);
                viewer.getInventory().setChanged();
                return true;
            }
        }
        return false;
    }

    @Override
    public void clicked(int slotId, int button, ClickType type, Player player) {
        // Never let players take the icons; all mutations are validated server-side.
        if (viewer.level().isClientSide || player != viewer) return;
        if (slotId < 0 || slotId >= 27 || type != ClickType.PICKUP
                || (button != 0 && !(button==1 && (slotId==9||slotId==15||slotId==16||slotId==18)))) return;
        KingdomNpcData db = KingdomNpcData.get(viewer.getServer());
        KingdomNpcData.Worker w = worker();
        if (!nearby(w)) { viewer.closeContainer(); return; }
        if(page==Page.PROFESSIONS){
            if(slotId==26){page=Page.MANAGEMENT;}
            else if(slotId==18 && professionPage>0)professionPage--;
            else if(slotId==25 && professionPage<ResidentWorkPages.last(KingdomProfessionRegistry.all().size()))professionPage++;
            else {
                int index=ResidentWorkPages.index(professionPage,slotId,KingdomProfessionRegistry.all().size());
                if(index<0)return;
                if(w.employer!=null&&!controls(w)){
                    info("Менять профессию нанятого жителя может только работодатель.");
                }else if(w.ageYears<18){
                    info("Профессию можно назначить взрослому NPC.");
                }else{
                    String selected=KingdomProfessionRegistry.all().get(index).id();
                    w.job=selected;
                    db.setDirty();
                    page=Page.MANAGEMENT;
                    if(w.employer!=null && controls(w)
                        &&KingdomNpcDuty.hasPhysicalExecutor(selected))
                        info(KingdomNpcQuickSetup.configure(viewer,w).message());
                    else if(!KingdomNpcDuty.hasPhysicalExecutor(selected))
                        info("Профессия выбрана, но её физическая работа ещё не подключена.");
                    else info("Профессия выбрана: "+profession(selected)
                        +". Нажми «Нанять и настроить профессию».");
                }
            }
            if(viewer.containerMenu==this)redraw();
            return;
        }
        if(page==Page.DIALOGUE){
            switch(slotId){
                case 0 -> NpcDialogueService.respond(viewer,w,"Привет");
                case 1 -> NpcDialogueService.respond(viewer,w,"Кто ты?");
                case 2 -> NpcDialogueService.respond(viewer,w,"Как дела?");
                case 3 -> NpcDialogueService.respond(viewer,w,"Как работа?");
                case 5 -> NpcDialogueService.respond(viewer,w,"Чем тебе помочь?");
                case 6 -> NpcDialogueService.respond(viewer,w,"Покажи товары");
                case 7 -> NpcDialogueService.respond(viewer,w,"Какие у нас отношения?");
                case 9 -> {
                    var career=KingdomNpcCareerPolicy.inspect(w,
                            KingdomEnterpriseData.get(viewer.getServer()));
                    info(career.path().title()+". "+career.stage().title()
                        +". Личные реальные сбережения: "+career.physicalSavings()
                        +" медных. Ориентир накопления: "+career.initialGoal()
                        +". Переход к своему делу возможен только после настоящей оплаты аренды.");
                }
                case 18 -> NpcDialogueService.respond(viewer,w,"Вот хлеб");
                case 22 -> page=Page.MANAGEMENT;
                case 26 -> {viewer.closeContainer();return;}
                default -> { }
            }
            if(viewer.containerMenu==this)redraw();
            return;
        }
        boolean owner = controls(w);
        if(page!=Page.MANAGEMENT) {
            if(!owner){viewer.closeContainer();return;}
            if(button!=0)return;
            Page next=switch(slotId){
                case 1 -> Page.LIFE;
                case 2 -> Page.SHIFT;
                case 3 -> Page.SUPPLY;
                case 4 -> Page.CAREER;
                case 5 -> Page.PRODUCTION;
                case 26 -> Page.MANAGEMENT;
                default -> null;
            };
            if(next!=null){page=next;redraw();return;}
            if(page==Page.PRODUCTION && (slotId==23||slotId==24)){
                if(!display.getItem(slotId).isEmpty()){
                    routePage+=slotId==23?-1:1;
                    redraw();
                }
                return;
            }
            if(page==Page.PRODUCTION && slotId==19){openPlots(w);return;}
            // Route to existing validated handlers, never trust an action ID from a client.
            slotId=switch(page){
                case PRODUCTION -> slotId==20 && KingdomNpcDuty.kind(w.job)==KingdomNpcDuty.Kind.WORKSHOP && workplace(w)!=null?9:-1;
                case LIFE -> slotId==17?18:-1;
                case CAREER -> slotId==9?1:slotId==11?13:-1;
                case SHIFT -> switch(slotId){
                    case 11 -> 22; case 12 -> 21; case 13 -> 23; case 14 -> 24; case 15 -> 20;
                    case 17 -> KingdomNpcDuty.kind(w.job)==KingdomNpcDuty.Kind.WORKSHOP?9:-1;
                    default -> -1;
                };
                case SUPPLY -> switch(slotId){
                    case 9 -> 6; case 10 -> 7; case 11 -> 17; case 12 -> 5; case 13 -> 8;
                    default -> -1;
                };
                default -> -1;
            };
            if(slotId<0){redraw();return;}
        }
        boolean changed = false;
        switch (slotId) {
            case 14 -> {if(owner)page=Page.LIFE;}
            case 17 -> {
                if(!owner || w.employer==null) {
                    info("Открыть инвентарь может работодатель NPC.");
                    break;
                }
                if(!KingdomNpcBagMenu.open(viewer,w))
                    info("Инвентарь NPC занят, недоступен или NPC слишком далеко.");
                else return;
            }
            case 13 -> {
                if(!owner || w.employer==null || !viewer.getUUID().equals(w.employer)) {
                    info("Выплатить зарплату может только настоящий работодатель.");
                    break;
                }
                var payment=KingdomEnterprisePayrollData.get(viewer.getServer())
                    .payNpcLooseCopper(viewer,w);
                info(payment.message());
                changed=payment.paid()>0;
            }
            case 16 -> {
                if ("miner".equals(w.job))
                    info("Шахта: начало, уровни, направление и выделение ствола настраиваются через блок предприятия «Шахта».");
                else info("Предприятие и склады жителя. Сырьё и готовая продукция предприятия принадлежат ему, а не личному имуществу жителя.");
            }
            case 11 -> {
                if (!viewer.hasPermissions(2)) {
                    info("Изменение пола доступно только администратору.");
                    break;
                }
                w.gender = NpcIdentity.nextGender(w.gender);
                info("Пол NPC №" + w.id + ": " + gender(w.gender) + ". Данные сохранены.");
                changed = true;
                db.setDirty();
                KingdomFemaleOutfitSync.notifyChanged(viewer.getServer(), w);
            }
            case 2 -> page=Page.DIALOGUE;
            case 9 -> {
                if(!owner){info("Нужны права работодателя.");break;}
                if("smith".equals(w.job)){
                    info(KingdomTfcSmithWork.cycleRecipe(viewer,w));
                    break;
                }
                if(viewer.level().dimension().location().toString().equals(w.dimension)
                    &&KingdomTfcTanneryWork.isBarrel(viewer.serverLevel(),w)){
                    info("Кожевник TFC: установи настоящую бочку TFC на своей земле, заранее налей нужную жидкость (известковая вода / чистая вода / таннин), назначь сырьевой и готовый склады и договор на кожевенную мастерскую. NPC запечатает бочку, дождётся реального рецепта и заберёт предмет. Очистку размоченных шкур ножом пока выполняй вручную.");
                    break;
                }
                if(viewer.level().dimension().location().toString().equals(w.dimension)
                        && KingdomTfcLoomWork.isLoom(viewer.serverLevel(),w)){
                    info("Ткач TFC: поставь настоящий ткацкий станок на территории ткацкой мастерской, назначь его рабочим блоком NPC; нужен сырьевой склад с настоящей пряжей TFC, склад готовой ткани, действующий договор и приказ работать. NPC выполнит шаги штатного рецепта TFC.");
                    break;
                }
                if(viewer.level().dimension().location().toString().equals(w.dimension)
                        && KingdomTfcQuernWork.isQuern(viewer.serverLevel(),w)){
                    info("Жернов TFC работает без ручного рецепта. Нужны ручной камень, сырьевой и готовый склады, приказ работать.");
                    break;
                }
                if(viewer.level().dimension().location().toString().equals(w.dimension)
                        && KingdomTfcGrillWork.isGrill(viewer.serverLevel(),w)){
                    info("Гриль TFC готовит реальные продукты без ручного рецепта. Положи в сырьевой склад мясо или другую еду и топливо; нужны оба склада, приказ работать и действующая пекарня.");
                    break;
                }
                if(viewer.level().dimension().location().toString().equals(w.dimension)
                        && KingdomTfcPotWork.isPot(viewer.serverLevel(),w)){
                    info("Котёл TFC: назначь рабочий блок, сырьевой и готовый склады. Для воды нужен настоящий сосуд с жидкостью, для супа — миски TFC, для варенья — банки с крышками. NPC тратит продукты, топливо и посуду, варит по рецептам TFC и переносит порции в готовый склад.");
                    break;
                }
                if(button==1){
                    var registry=KingdomNpcWorkshopData.get(viewer.getServer());
                    var plan=registry.plan(w.entityId);
                    if(plan!=null && viewer.getUUID().equals(w.employer)){
                        registry.rotatePrice(w.entityId);
                        var current=registry.plan(w.entityId);
                        KingdomEnterpriseData.get(viewer.getServer()).publishWorkshop(
                            viewer.getServer(),w.entityId,current.enterprise(),current.salePrice());
                        info("Цена продажи: "+current.salePrice()+" мед./шт.");
                    }else info("Сначала запиши рецепт.");
                }else info(KingdomNpcWorkshop.configure(viewer,w));
            }
            case 15 -> {
                if(button==1 && owner && viewer.getUUID().equals(w.employer)){
                    var registry=KingdomNpcWorkshopData.get(viewer.getServer());
                    if(registry.rotateStock(w.entityId)){
                        var plan=registry.plan(w.entityId);
                        info("Новые пороги запаса: "+plan.low()+"–"+plan.high());
                    }else info("Сначала запиши рецепт в слот 9.");
                }
            }
            case 5 -> {
                if (!owner || w.employer == null) {info("Назначить станцию может только работодатель.");break;}
                KingdomNpcMod.beginBindRole(viewer,npcId,"workstation");
                viewer.closeContainer();return;
            }
            case 3 -> {
                var result=KingdomNpcQuickSetup.configure(viewer,w);
                info(result.message());
                changed=true;
            }
            case 6, 7 -> {
                if (!owner || w.employer == null) {info("Сначала найми жителя.");break;}
                KingdomNpcMod.beginBind(viewer, npcId,slotId==6);
                viewer.closeContainer();
                return;
            }
            case 8 -> {
                if (!owner || w.employer == null) {info("Сначала найми жителя.");break;}
                if (!w.hasSource || !w.hasDestination) {info("Сначала назначь склад сырья и склад продукции на своей территории.");break;}
                if (w.contractPaused) {info("Трудовой договор приостановлен — пополни счёт.");break;}
                w.order="haul";info("Начата настоящая перевозка предметов. Отслеживай прогресс в меню.");changed=true;
            }
            case 0 -> {
                if (!owner) { info("Назначить дом может работодатель."); break; }
                var result = KingdomResidentHome.assign(viewer, w);
                info(result.message());
                changed = result.assigned();
            }
            case 1 -> {
                if(w.employer!=null&&!owner){
                    info("Сменить профессию может работодатель.");break;
                }
                professionPage=0;page=Page.PROFESSIONS;
            }
            case 19 -> {
                if (w.employer == null && w.ageYears >= 18) {
                    var result=KingdomNpcQuickSetup.configure(viewer,w);
                    info(result.message());
                    changed=true;
                } else if (owner && w.employer != null) {
                    var jobs=KingdomEnterprisePayrollData.get(viewer.getServer());
                    for(var contract:new java.util.ArrayList<>(jobs.all()))
                        if(contract.worker().equals(w.entityId)&&contract.active())
                            jobs.dismiss(viewer.getServer(),viewer.getUUID(),contract.enterprise(),w.entityId);
                    w.employer = null;
                    w.rationsEnabled=false;
                    w.order = "wander";
                    w.contractPaused = false;
                    w.unpaidDays = 0;
                    info("Трудовой договор расторгнут.");
                    changed = true;
                }
            }
            case 18 -> {
                if(button==1){
                    if(!owner||w.employer==null){
                        info("Питание со склада включает только работодатель.");
                    }else{
                        w.rationsEnabled=!w.rationsEnabled;
                        info(w.rationsEnabled?"Выдача свежего питания из назначенного склада включена."
                            :"Автоматическая выдача питания отключена.");
                        changed=true;
                    }
                    break;
                }
                ItemStack held=viewer.getMainHandItem();
                var meal=KingdomNpcNutrition.inspect(held);
                if(meal!=null){
                    held.shrink(1);
                    viewer.getInventory().setChanged();
                    KingdomNpcNutrition.eat(w,meal);
                    info("Житель съел настоящую еду. "+KingdomNpcNutrition.summary(w));
                    changed=true;
                }else if(!net.minecraftforge.fml.ModList.get().isLoaded("tfc")
                        && consume(Items.BREAD)){
                    w.hunger=NpcLife.feed(w.hunger,1);changed=true;
                    info("Житель накормлен хлебом.");
                }else info("Держи в основной руке свежую съедобную еду TFC.");
            }
            case 26 -> {
                if (db.balance(viewer.getUUID())<Long.MAX_VALUE && KingdomCurrency.debit(viewer,1)) {
                    db.deposit(viewer.getUUID(),1);
                    viewer.getInventory().setChanged();
                    info("В резерв зарплат внесена 1 медная монета из кошелька.");
                } else info("В кошельке недостаточно медных монет.");
            }
            case 20,21,22,23,24 -> {
                if (!owner) {info("Сначала найми жителя.");break;}
                String next = switch (slotId) {
                    case 20 -> "follow";
                    case 21 -> "stay";
                    case 22 -> "work";
                    case 23 -> "home";
                    default -> "wander";
                };
                if(next.equals("work")){
                    var result=KingdomNpcQuickSetup.configure(viewer,w);
                    info(result.message());
                    changed=true;
                    break;
                }
                if (next.equals("home") && !w.hasHome) {
                    info("Дом ещё не назначен (для администратора: /knpc sethome " + npcId + ").");break;
                }
                w.order = next;
                info("Новый приказ: " + order(next));
                changed = true;
            }
            case 25 -> {
                if (owner && w.dailyWage < 64) {
                    w.dailyWage++;
                    info("Зарплата: " + w.dailyWage + " мед./день");
                    changed = true;
                }
            }
            default -> { }
        }
        if (changed) db.setDirty();
        redraw();
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {return ItemStack.EMPTY;}
    @Override public boolean stillValid(Player player) {return player == viewer && nearby(worker());}

    @Override protected WorkPage workPage(){
        if(page==Page.PROFESSIONS && professionPage>0)return WorkPage.PROFESSIONS_MORE;
        return WorkPage.valueOf(page.name());
    }
}
