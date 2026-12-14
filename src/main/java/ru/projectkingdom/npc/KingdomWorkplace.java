package ru.projectkingdom.npc;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The building of an enterprise: its work slots, its storages and its level.
 *
 * <p>The building is the place where the worker is hired: the enterprise does
 * not hire into the void, it fills the free work slot of its own building.
 * The building decides how many workers it may hold, which profession fits
 * which slot and whether a worker may be released.
 *
 * <p>The rules are plain data and do not touch the world: the same building
 * can be built from the save file, shown in a menu and checked by a test.
 */
public final class KingdomWorkplace {
    private KingdomWorkplace() {}

    /** One work slot of a building. */
    public record Slot(int index, String profession, UUID worker, String workerName) {
        /** Whether the slot is free. */
        public boolean free() {
            return worker == null;
        }
    }

    /** The building of an enterprise. */
    public record Building(UUID enterprise, String kind, UUID owner, int level, List<Slot> slots) {
        public Building {
            slots = List.copyOf(slots);
        }

        /** The free work slots of the building. */
        public List<Slot> freeSlots() {
            var free = new ArrayList<Slot>();
            for (Slot slot : slots) if (slot.free()) free.add(slot);
            return free;
        }

        /** The workers of the building. */
        public List<Slot> workers() {
            var hired = new ArrayList<Slot>();
            for (Slot slot : slots) if (!slot.free()) hired.add(slot);
            return hired;
        }

        /** Whether the building holds as many workers as it may. */
        public boolean full() {
            return freeSlots().isEmpty();
        }

        /** The slot of a worker of the building, null when he is not hired here. */
        public Slot slotOf(UUID worker) {
            if (worker == null) return null;
            for (Slot slot : slots) if (worker.equals(slot.worker())) return slot;
            return null;
        }

        /** The quality of the work of the building: the level raises it. */
        public double quality() {
            return 1.0 + Math.max(0, level) * 0.05;
        }
    }

    /** The result of an assignment: the new building and the reason. */
    public record Assignment(boolean ok, Building building, String reason) {
        public static Assignment refused(String reason) {
            return new Assignment(false, null, reason);
        }
    }

    /**
     * Hires a worker into a free slot of the building.
     *
     * <p>The building checks everything itself: the owner, the profession of
     * the slot and the free place. The caller is not trusted: a menu, a
     * command and a packet all go through the same rules.
     *
     * @param building the building of the enterprise.
     * @param worker the worker that is hired.
     * @param workerName the real name of the worker.
     * @param employer the owner of the enterprise that hires him.
     * @param profession the profession of the worker.
     * @return the new building or the reason of the refusal.
     */
    public static Assignment hire(Building building, UUID worker, String workerName,
                                   UUID employer, String profession) {
        if (building == null) return Assignment.refused("У предприятия нет здания");
        if (worker == null) return Assignment.refused("Работник не выбран");
        if (building.owner() != null && employer != null && !building.owner().equals(employer))
            return Assignment.refused("Здание принадлежит другому предприятию");
        if (!KingdomProfessionRegistry.known(profession))
            return Assignment.refused("Неизвестная профессия: " + profession);
        Slot taken = building.slotOf(worker);
        if (taken != null) {
            // The worker is hired here already: his name and his slot are
            // refreshed, and nobody is hired twice.
            var slots = new ArrayList<>(building.slots());
            slots.set(taken.index(), new Slot(taken.index(), taken.profession(), worker, workerName));
            return new Assignment(true, new Building(building.enterprise(), building.kind(),
                building.owner(), building.level(), slots), "Работник уже нанят в этом здании");
        }
        for (Slot slot : building.slots()) {
            if (!slot.free()) continue;
            if (!slot.profession().isBlank() && !slot.profession().equals(profession))
                continue;
            var slots = new ArrayList<>(building.slots());
            slots.set(slot.index(), new Slot(slot.index(), profession, worker, workerName));
            return new Assignment(true, new Building(building.enterprise(), building.kind(),
                building.owner(), building.level(), slots), "Работник нанят");
        }
        if (building.full()) return Assignment.refused("В здании нет свободных рабочих мест");
        return Assignment.refused("В здании нет подходящей профессии");
    }

    /**
     * Releases a worker of the building.
     *
     * @param building the building of the enterprise.
     * @param worker the worker that is released.
     * @return the new building or the reason of the refusal.
     */
    public static Assignment release(Building building, UUID worker) {
        if (building == null) return Assignment.refused("У предприятия нет здания");
        Slot taken = building.slotOf(worker);
        if (taken == null) return Assignment.refused("Работник не нанят в этом здании");
        var slots = new ArrayList<>(building.slots());
        slots.set(taken.index(), new Slot(taken.index(), taken.profession(), null, null));
        return new Assignment(true, new Building(building.enterprise(), building.kind(),
            building.owner(), building.level(), slots), "Работник снят с работы");
    }

    /**
     * The building of an enterprise for a list of workers.
     *
     * <p>The building is built from the real contracts of the enterprise: the
     * number of the slots is the number of the workers that the enterprise
     * may hold, and every hired worker takes the slot of his profession.
     *
     * @param enterprise the enterprise of the building.
     * @param kind the kind of the enterprise.
     * @param owner the owner of the enterprise.
     * @param level the level of the building.
     * @param profession the profession of the building.
     * @param workers the workers that are hired, in the order of their hire.
     */
    public static Building building(UUID enterprise, String kind, UUID owner, int level,
                                     String profession, List<Hired> workers) {
        int capacity = Math.max(1, workers == null ? 1 : workers.size());
        var slots = new ArrayList<Slot>();
        for (int index = 0; index < capacity; index++) {
            Hired hired = workers == null || index >= workers.size() ? null : workers.get(index);
            slots.add(new Slot(index, profession, hired == null ? null : hired.worker(),
                hired == null ? null : hired.name()));
        }
        return new Building(enterprise, kind, owner, level, slots);
    }

    /** One hired worker of a building. */
    public record Hired(UUID worker, String name) {}
}
