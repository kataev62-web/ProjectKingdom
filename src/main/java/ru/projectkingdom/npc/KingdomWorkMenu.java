package ru.projectkingdom.npc;

import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;

/** The real inventory remains a separate menu. The client can only invoke a displayed action. */
public abstract class KingdomWorkMenu extends ChestMenu {
    protected KingdomWorkMenu(MenuType<?> type,int id,Inventory inventory,Container icons,int rows){
        super(type,id,inventory,icons,rows);
    }

    static Component windowTitle(WorkPage page,String fallback){
        return Component.translatableWithFallback(WorkPage.PREFIX+page.name(),fallback);
    }

    protected abstract WorkPage workPage();

    @Override public final boolean clickMenuButton(Player player,int action){
        if(action<0 || action>127 || player.containerMenu!=this || !stillValid(player))return false;
        var page=workPage();
        for(int slot=0;slot<27;slot++){
            if(!getSlot(slot).hasItem())continue;
            for(int button=0;button<=1;button++){
                if(page.command(slot,button)!=action)continue;
                clicked(slot,button,ClickType.PICKUP,player);
                return true;
            }
        }
        return false;
    }
}
