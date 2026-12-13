package ru.projectkingdom.npc;

/** Slots 18..26 always belong to navigation, including on the last page. */
final class ResidentWorkPages {
    private ResidentWorkPages() {}
    static final int SIZE = 18;

    static int index(int page, int slot, int count) {
        if (page < 0 || slot < 0 || slot >= SIZE || page > last(count)) return -1;
        int index = page * SIZE + slot;
        return index < count ? index : -1;
    }

    static int last(int count) {
        return count <= 0 ? 0 : (count - 1) / SIZE;
    }

    static String supply(String status) {
        return switch(status) {
            case "IDLE" -> "Нет активной заявки";
            case "OUT_OF_STOCK" -> "Товар закончился";
            case "FETCHING_CASH" -> "Идёт за деньгами";
            case "CARRYING_CASH_TO_WAREHOUSE", "WALKING_TO_WAREHOUSE" -> "Идёт на склад";
            case "NO_WAREHOUSE" -> "Склад недоступен";
            case "WAITING_DELIVERY" -> "Ожидает доставку";
            case "CASH_DENOMINATIONS_MISSING" -> "Нет нужных номиналов";
            case "INSUFFICIENT_CASH" -> "Недостаточно денег в кассе";
            case "RETURNING_UNUSED_CASH" -> "Возвращает остаток денег";
            case "RETURNING_TO_WORK" -> "Возвращается на работу";
            default -> "Уточняется состояние заявки";
        };
    }

    static String section(String job) {
        return switch (job) {
            case "miner", "geologist" -> "Шахта и разведка";
            case "lumberjack", "charcoal_burner" -> "Лес и уголь";
            case "farmer", "breeder", "hunter", "fisher" -> "Поля и промыслы";
            case "baker", "cook", "butcher", "innkeeper" -> "Питание";
            case "smith", "smelter", "potter", "weaver", "tanner" -> "Мастерская";
            case "builder", "carpenter", "mason" -> "Строительство";
            case "merchant", "warehouse", "courier" -> "Торговля и доставка";
            case "guard", "medic", "priest" -> "Служба";
            default -> "Свободный житель";
        };
    }
}
