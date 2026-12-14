package ru.projectkingdom.npc;

import net.minecraft.world.item.ItemStack;

/**
 * One requirement of a resident: what he needs and how the owner can help him.
 *
 * <p>The requirement is plain data: the kind of the need, its priority, the
 * short sign above the resident, the Russian text and the action that closes
 * the need. One requirement feeds the sign above the resident, the window of
 * the requirements and the state of the work cycle, so the resident never
 * shows one thing and asks for another.
 *
 * <p>This is the port of the request of a building of MineColonies: a request
 * with a priority and a resolver behind it. The code is our own.
 *
 * @param kind the kind of the requirement.
 * @param priority the order of the requirement, the smaller the more important.
 * @param sign the short word above the resident, empty when there is no sign.
 * @param title the short Russian title of the requirement.
 * @param detail what exactly the resident needs and how it can be closed.
 * @param item the item of the requirement, empty when it is not about an item.
 * @param count the number of the items of the requirement.
 * @param blocking whether the requirement stops the work of the resident.
 * @param action what the owner can do to close the requirement.
 * @param storage the storage that the requirement is about.
 */
public record KingdomNpcRequest(
        Kind kind,
        int priority,
        String sign,
        String title,
        String detail,
        ItemStack item,
        int count,
        boolean blocking,
        Action action,
        Storage storage) {

    /** The kinds of the requirement of a resident. */
    public enum Kind {
        /** The resident has no employer at all. */
        HIRE,
        /** The debt of the enterprise stops the work. */
        CONTRACT,
        /** The order of the resident is not the working one. */
        ORDER,
        /** The owner has no rights to the storage of the enterprise. */
        ACCESS,
        /** The storage of the enterprise is not bound or not loaded. */
        STORAGE,
        /** The resident needs the tool of his work. */
        TOOL,
        /** The resident needs the material of his work. */
        MATERIAL,
        /** The storage of the products has no free place. */
        PRODUCT_SPACE,
        /** The resident cannot reach the storage. */
        PATH,
        /** The mine of the enterprise is not ready. */
        MINE,
        /** The forest of the enterprise is not ready. */
        FOREST,
        /** The workstation of the profession is missing. */
        WORKSTATION,
        /** The resident is hungry. */
        FOOD,
        /** The resident is tired. */
        REST,
        /** The work of the profession itself is stopped. */
        WORK
    }

    /** What the owner can do to close the requirement. */
    public enum Action {
        /** Nothing can be done from the window. */
        NONE,
        /** The owner gives the item to the resident. */
        GIVE_ITEM,
        /** The owner puts the item into the storage of the enterprise. */
        PUT_TO_STORAGE,
        /** The owner feeds the resident. */
        FEED,
        /** The owner opens the management of the resident. */
        OPEN_MANAGEMENT
    }

    /** The storage that the requirement is about. */
    public enum Storage {
        NONE, RAW, FINISHED
    }

    public KingdomNpcRequest {
        sign = sign == null ? "" : sign;
        title = title == null ? "" : title;
        detail = detail == null ? "" : detail;
        item = item == null ? ItemStack.EMPTY : item;
        count = Math.max(0, count);
    }

    /** Whether the requirement stops the work of the resident. */
    public boolean stops() {
        return blocking;
    }

    /** Whether the sign of the requirement must be shown above the resident. */
    public boolean signable() {
        return blocking && !sign.isBlank();
    }
}
