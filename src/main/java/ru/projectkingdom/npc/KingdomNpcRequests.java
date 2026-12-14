package ru.projectkingdom.npc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import ru.projectkingdom.enterprise.EnterpriseBindingRole;

/**
 * The requirements of a resident: the one place that knows what he needs.
 *
 * <p>The resolver asks the world and returns the requirements in the order of
 * their importance. The cause comes first and its consequences do not follow:
 * a resident without access to the storage has one requirement about the
 * access, not three requirements about the tool, the material and the place.
 *
 * <p>The same list feeds the sign above the resident, the window of the
 * requirements and the state of the work cycle, so the resident never shows
 * one thing and asks for another.
 *
 * <p>This is the port of the resolver of the requests of MineColonies: the
 * request has a priority, a resolver behind it and one root cause. The code is
 * our own.
 */
public final class KingdomNpcRequests {
    private KingdomNpcRequests() {}

    /** The requirement that stops the work, null when the work may go on. */
    public static KingdomNpcRequest blocking(List<KingdomNpcRequest> requests) {
        if (requests == null) return null;
        for (KingdomNpcRequest request : requests) if (request.blocking()) return request;
        return null;
    }

    /** The sign above the resident, empty when nothing stops the work. */
    public static String sign(List<KingdomNpcRequest> requests) {
        KingdomNpcRequest blocker = blocking(requests);
        return blocker == null ? "" : blocker.sign();
    }

    /**
     * The requirements of a resident right now.
     *
     * @param level the world of the resident, null when he is not loaded.
     * @param npc the resident himself, may be null.
     * @param worker the record of the resident.
     * @return the requirements in the order of their importance.
     */
    public static List<KingdomNpcRequest> of(ServerLevel level, Villager npc,
                                              KingdomNpcData.Worker worker) {
        if (worker == null) return List.of();
        var out = new ArrayList<KingdomNpcRequest>();
        contract(worker, out);
        if (level != null && worker.dimension.equals(level.dimension().location().toString())) {
            storages(level, worker, out);
            tool(level, worker, out);
            site(level, worker, out);
        }
        life(worker, out);
        stop(level, npc, worker, out);
        out.sort(Comparator.comparingInt(KingdomNpcRequest::priority));
        return List.copyOf(out);
    }

    /** The contract and the order of the resident: without them there is no work. */
    private static void contract(KingdomNpcData.Worker worker, List<KingdomNpcRequest> out) {
        if (worker.employer == null) {
            out.add(new KingdomNpcRequest(KingdomNpcRequest.Kind.HIRE, 0, "РАБОТА",
                    "Житель не нанят",
                    "Наймите жителя и настройте профессию: откроется управление жителем.",
                    ItemStack.EMPTY, 0, true, KingdomNpcRequest.Action.OPEN_MANAGEMENT,
                    KingdomNpcRequest.Storage.NONE));
            return;
        }
        if (worker.contractPaused) {
            out.add(new KingdomNpcRequest(KingdomNpcRequest.Kind.CONTRACT, 0, "ДОЛГ",
                    "Зарплата не выплачена",
                    "Долг предприятия останавливает работу: выплатите зарплату в управлении жителем.",
                    ItemStack.EMPTY, 0, true, KingdomNpcRequest.Action.OPEN_MANAGEMENT,
                    KingdomNpcRequest.Storage.NONE));
        }
        if (!KingdomNpcDuty.autonomousOrder(worker.order)) {
            out.add(new KingdomNpcRequest(KingdomNpcRequest.Kind.ORDER, 1, "ПРИКАЗ",
                    "Приказ не автономный (" + worker.order + ")",
                    "Выберите приказ «Работать» в управлении жителем.",
                    ItemStack.EMPTY, 0, true, KingdomNpcRequest.Action.OPEN_MANAGEMENT,
                    KingdomNpcRequest.Storage.NONE));
        }
    }

    /** The storages of the enterprise: the access and the place of the products. */
    private static void storages(ServerLevel level, KingdomNpcData.Worker worker,
                                  List<KingdomNpcRequest> out) {
        var raw = KingdomWorkerWarehouse.raw(level, worker);
        if (!raw.ok()) out.add(storage(raw.problem(), KingdomNpcRequest.Storage.RAW, raw.pos()));
        var finished = KingdomWorkerWarehouse.finished(level, worker);
        if (!finished.ok())
            out.add(storage(finished.problem(), KingdomNpcRequest.Storage.FINISHED, finished.pos()));
    }

    /**
     * The requirement of a storage.
     *
     * <p>The title of the requirement is the message of the refusal itself, so
     * the resident and the owner read the same words.
     */
    static KingdomNpcRequest storage(KingdomWorkerWarehouse.Problem problem,
                                     KingdomNpcRequest.Storage storage, BlockPos pos) {
        String title = KingdomWorkerWarehouse.message(problem);
        String place = pos == null ? "" : " | склад: " + pos.getX() + "," + pos.getY() + "," + pos.getZ();
        return switch (problem) {
            case NO_ACCESS -> new KingdomNpcRequest(KingdomNpcRequest.Kind.ACCESS, 2, "ДОСТУП",
                    title, "Выдайте права на этот сундук на своей территории." + place,
                    ItemStack.EMPTY, 0, true, KingdomNpcRequest.Action.NONE, storage);
            case NO_MATERIALS -> new KingdomNpcRequest(KingdomNpcRequest.Kind.MATERIAL, 4, "МАТЕРИАЛ",
                    title, "Положите нужный материал на склад сырья предприятия." + place,
                    ItemStack.EMPTY, 0, true, KingdomNpcRequest.Action.PUT_TO_STORAGE, storage);
            case NO_ROOM -> new KingdomNpcRequest(KingdomNpcRequest.Kind.PRODUCT_SPACE, 4, "МЕСТО",
                    title, "Освободите место в сундуке продукции: работник сам туда принесёт товар." + place,
                    ItemStack.EMPTY, 0, true, KingdomNpcRequest.Action.NONE, storage);
            case NO_PATH -> new KingdomNpcRequest(KingdomNpcRequest.Kind.PATH, 2, "ПУТЬ",
                    title, "Сделайте дорогу к складу доступной для жителя." + place,
                    ItemStack.EMPTY, 0, true, KingdomNpcRequest.Action.NONE, storage);
            default -> new KingdomNpcRequest(KingdomNpcRequest.Kind.STORAGE, 2, "СКЛАД",
                    title, "Назначьте склад предприятия в управлении жителем." + place,
                    ItemStack.EMPTY, 0, true, KingdomNpcRequest.Action.OPEN_MANAGEMENT, storage);
        };
    }

    /** The tool of the work: the resident takes it himself from the storage. */
    private static void tool(ServerLevel level, KingdomNpcData.Worker worker,
                             List<KingdomNpcRequest> out) {
        String job = worker.job == null ? "" : worker.job;
        var raw = KingdomWorkerWarehouse.raw(level, worker);
        // Without a usable storage the tool cannot be taken: the storage is the
        // root cause and the tool is only its consequence.
        if (!raw.ok()) return;
        if ("lumberjack".equals(job)) {
            if (hasAxe(worker, raw.container())) return;
            out.add(new KingdomNpcRequest(KingdomNpcRequest.Kind.TOOL, 3, "ТОПОР",
                    "Нужен топор TFC (axes_that_log)",
                    "Положите топор TFC на склад сырья предприятия: работник возьмёт его сам.",
                    new ItemStack(Items.IRON_AXE), 1, true, KingdomNpcRequest.Action.GIVE_ITEM,
                    KingdomNpcRequest.Storage.RAW));
            return;
        }
        if ("miner".equals(job)) {
            if (hasMineTool(worker, raw.container())) return;
            out.add(new KingdomNpcRequest(KingdomNpcRequest.Kind.TOOL, 3, "КИРКА",
                    "Нужна кирка или лопата TFC",
                    "Положите кирку или лопату на склад сырья предприятия: работник возьмёт её сам.",
                    new ItemStack(Items.IRON_PICKAXE), 1, true, KingdomNpcRequest.Action.GIVE_ITEM,
                    KingdomNpcRequest.Storage.RAW));
        }
    }

    /** Whether the resident has an axe of TFC: in his hands, in his bag or on the storage. */
    private static boolean hasAxe(KingdomNpcData.Worker worker, net.minecraft.world.Container storage) {
        if (KingdomTfcForestry.usableAxe(worker.fieldTool)) return true;
        for (ItemStack stack : worker.fieldInventory)
            if (KingdomTfcForestry.usableAxe(stack)) return true;
        if (storage == null) return false;
        for (int slot = 0; slot < storage.getContainerSize(); slot++)
            if (KingdomTfcForestry.usableAxe(storage.getItem(slot))) return true;
        return false;
    }

    /** Whether the resident has the tool of the mine: in his hands, in his bag or on the storage. */
    private static boolean hasMineTool(KingdomNpcData.Worker worker, net.minecraft.world.Container storage) {
        if (mineTool(worker.fieldTool)) return true;
        for (ItemStack stack : worker.fieldInventory)
            if (mineTool(stack)) return true;
        if (storage == null) return false;
        for (int slot = 0; slot < storage.getContainerSize(); slot++)
            if (mineTool(storage.getItem(slot))) return true;
        return false;
    }

    private static boolean mineTool(ItemStack stack) {
        return KingdomMineTools.matches(stack, KingdomMineTools.Tool.PICKAXE)
                || KingdomMineTools.matches(stack, KingdomMineTools.Tool.SHOVEL);
    }

    /** The place of the work: the mine, the forest or the workstation. */
    private static void site(ServerLevel level, KingdomNpcData.Worker worker,
                             List<KingdomNpcRequest> out) {
        String job = worker.job == null ? "" : worker.job;
        if ("miner".equals(job)) {
            var mine = KingdomMineSite.inspect(level.getServer(), level, worker);
            if (!mine.ready())
                out.add(new KingdomNpcRequest(KingdomNpcRequest.Kind.MINE, 5, "ШАХТА",
                        "Шахта: " + mine.reason(),
                        "Настройте шахту предприятия: ствол, уровень и направление.",
                        ItemStack.EMPTY, 0, true, KingdomNpcRequest.Action.OPEN_MANAGEMENT,
                        KingdomNpcRequest.Storage.NONE));
            return;
        }
        if ("lumberjack".equals(job)) {
            UUID firm = enterprise(worker);
            if (firm == null) return;
            var areas = KingdomForestData.get(level.getServer()).of(firm);
            if (areas.isEmpty()) {
                out.add(new KingdomNpcRequest(KingdomNpcRequest.Kind.FOREST, 5, "ЛЕС",
                        "Лесохозяйство не выделено",
                        "Выделите лесной участок предприятию и включите его.",
                        ItemStack.EMPTY, 0, true, KingdomNpcRequest.Action.OPEN_MANAGEMENT,
                        KingdomNpcRequest.Storage.NONE));
                return;
            }
            var active = areas.stream()
                    .filter(area -> area.enabled() && area.dimension().equals(worker.dimension))
                    .findFirst();
            if (active.isEmpty()) {
                out.add(new KingdomNpcRequest(KingdomNpcRequest.Kind.FOREST, 5, "ЛЕС",
                        "Лесной участок отключён",
                        "Включите лесной участок предприятия в его настройках.",
                        ItemStack.EMPTY, 0, true, KingdomNpcRequest.Action.OPEN_MANAGEMENT,
                        KingdomNpcRequest.Storage.NONE));
                return;
            }
            if (!KingdomTfcForestry.validSapling(active.get().sapling()))
                out.add(new KingdomNpcRequest(KingdomNpcRequest.Kind.FOREST, 5, "ПОРОДА",
                        "Не выбрана порода дерева TFC",
                        "Выберите породу дерева TFC в настройках лесного участка.",
                        new ItemStack(Items.OAK_SAPLING), 1, true,
                        KingdomNpcRequest.Action.OPEN_MANAGEMENT, KingdomNpcRequest.Storage.NONE));
            return;
        }
        if ("smith".equals(job) && !KingdomTfcSmithWork.isForge(level, worker))
            out.add(new KingdomNpcRequest(KingdomNpcRequest.Kind.WORKSTATION, 5, "ГОРН",
                    "Нужен настоящий горн TFC",
                    "Назначьте горн TFC рабочим блоком кузнеца.",
                    new ItemStack(Items.ANVIL), 1, true, KingdomNpcRequest.Action.OPEN_MANAGEMENT,
                    KingdomNpcRequest.Storage.NONE));
    }

    /**
     * The stop of the profession itself.
     *
     * <p>The diagnostics of the resident already name the cause of the stop;
     * the sign above the resident and the window of the requirements must name
     * the same cause. The personal needs of the resident are not a stop of the
     * work: the food and the rest have their own requirements.
     */
    private static void stop(ServerLevel level, Villager npc, KingdomNpcData.Worker worker,
                             List<KingdomNpcRequest> out) {
        if (level == null || npc == null) return;
        var status = KingdomNpcWorkDiagnostics.forWorker(level, npc, worker);
        if (!status.warning() || personalOnly(status.message())) return;
        // One cause is one requirement: the requirement of the resolver that
        // names the same cause stays the only one.
        if (covered(out, status.message())) return;
        out.add(new KingdomNpcRequest(KingdomNpcRequest.Kind.WORK, 6, "РАБОТА",
                status.message(), "Работа остановлена: причина названа выше.",
                ItemStack.EMPTY, 0, true, KingdomNpcRequest.Action.NONE,
                KingdomNpcRequest.Storage.NONE));
    }

    /**
     * Whether the message of the diagnostics already names a requirement.
     *
     * @param requests the requirements that are already known.
     * @param message the message of the diagnostics.
     * @return true when a requirement of the list names the same cause.
     */
    static boolean covered(List<KingdomNpcRequest> requests, String message) {
        if (requests == null || message == null) return false;
        String lower = message.toLowerCase(java.util.Locale.ROOT);
        for (KingdomNpcRequest request : requests) {
            if (request.title().isBlank()) continue;
            if (lower.contains(request.title().toLowerCase(java.util.Locale.ROOT))) return true;
        }
        return false;
    }

    /**
     * Whether the message of the diagnostics talks only about the life of the
     * resident and not about his work.
     */
    static boolean personalOnly(String message) {
        if (message == null) return true;
        return "Нужна защита".equals(message)
                || "Нужна еда".equals(message)
                || "Нужен отдых".equals(message);
    }

    /** The life of the resident: the food and the rest come before the work. */
    private static void life(KingdomNpcData.Worker worker, List<KingdomNpcRequest> out) {
        if (worker.hunger < 30)
            out.add(new KingdomNpcRequest(KingdomNpcRequest.Kind.FOOD, 7, "ЕДА",
                    "Нужна еда",
                    "Дайте жителю настоящую еду TFC из своего инвентаря: он накормится сам.",
                    new ItemStack(Items.BREAD), 1, false, KingdomNpcRequest.Action.FEED,
                    KingdomNpcRequest.Storage.NONE));
        if (worker.energy < 25)
            out.add(new KingdomNpcRequest(KingdomNpcRequest.Kind.REST, 8, "ОТДЫХ",
                    "Нужен отдых",
                    "Житель отдохнёт сам: работа продолжится после отдыха.",
                    ItemStack.EMPTY, 0, false, KingdomNpcRequest.Action.NONE,
                    KingdomNpcRequest.Storage.NONE));
    }

    /** The enterprise of the resident, null when he belongs to no one. */
    private static UUID enterprise(KingdomNpcData.Worker worker) {
        if (worker.workplaceId == null || worker.workplaceId.isBlank()) return null;
        try {
            return UUID.fromString(worker.workplaceId.trim());
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    /** The role of the storage, for the window of the requirements. */
    static EnterpriseBindingRole role(KingdomNpcRequest.Storage storage) {
        return storage == KingdomNpcRequest.Storage.FINISHED
                ? EnterpriseBindingRole.FINISHED_STORAGE : EnterpriseBindingRole.RAW_STORAGE;
    }
}
