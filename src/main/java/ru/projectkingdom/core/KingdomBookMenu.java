package ru.projectkingdom.core;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

public final class KingdomBookMenu extends AbstractContainerMenu {
    /** One line of the journal of Avalon as it is shown in the book. */
    public record QuestLine(String title, String objective, int status, String hint) {
        public QuestLine(String title,String objective,int status){this(title,objective,status,"");}
        public QuestLine {
            title = title == null ? "" : title;
            objective = objective == null ? "" : objective;
            hint = hint == null ? "" : hint;
            status = Math.max(0, Math.min(2, status));
        }
        public boolean completed() { return status == 2; }
        public boolean locked() { return status == 0; }
    }

    private final long bankBalance;
    private final long totalCapital;
    private final String dynasty, town, nation, civicRole;
    private final List<QuestLine> quests;

    public KingdomBookMenu(int containerId, Inventory inventory, FriendlyByteBuf buffer) {
        this(containerId, inventory, Math.max(0, buffer.readLong()), Math.max(0, buffer.readLong()),
                buffer.readUtf(128), buffer.readUtf(128), buffer.readUtf(128), buffer.readUtf(128),
                readQuests(buffer));
    }

    /** Reads the journal of the quests from the server packet. */
    private static List<QuestLine> readQuests(FriendlyByteBuf buffer) {
        int count = Math.max(0, Math.min(64, buffer.readInt()));
        List<QuestLine> lines = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            int status = buffer.readByte();
            lines.add(new QuestLine(buffer.readUtf(64), buffer.readUtf(96), status, buffer.readUtf(128)));
        }
        return List.copyOf(lines);
    }

    public KingdomBookMenu(int containerId, Inventory inventory, long bankBalance, long totalCapital) {
        this(containerId, inventory, bankBalance, totalCapital, "Нет данных", "Нет данных", "Нет данных", "Нет данных");
    }

    public KingdomBookMenu(int containerId, Inventory inventory, long bankBalance, long totalCapital,
                           String dynasty, String town, String nation, String civicRole) {
        this(containerId, inventory, bankBalance, totalCapital, dynasty, town, nation, civicRole, List.of());
    }

    public KingdomBookMenu(int containerId, Inventory inventory, long bankBalance, long totalCapital,
                           String dynasty, String town, String nation, String civicRole,
                           List<QuestLine> quests) {
        super(KingdomBookRegistry.PLAYER_BOOK_MENU.get(), containerId);
        this.dynasty = dynasty;
        this.town = town;
        this.nation = nation;
        this.civicRole = civicRole;
        this.bankBalance = Math.max(0, bankBalance);
        this.totalCapital = Math.max(this.bankBalance, totalCapital);
        this.quests = quests == null ? List.of() : List.copyOf(quests);
    }

    public String dynasty() { return dynasty; }
    public String town() { return town; }
    public String nation() { return nation; }
    public String civicRole() { return civicRole; }
    public long bankBalance() { return bankBalance; }
    public long totalCapital() { return totalCapital; }
    /** The journal of Avalon as it was sent by the server. */
    public List<QuestLine> quests() { return quests; }
    /** How many quests of the journal are already done. */
    public int completedQuests() {
        int done = 0;
        for (QuestLine line : quests) if (line.completed()) done++;
        return done;
    }

    @Override public ItemStack quickMoveStack(Player player, int slot) { return ItemStack.EMPTY; }
    @Override public boolean stillValid(Player player) { return true; }
}
