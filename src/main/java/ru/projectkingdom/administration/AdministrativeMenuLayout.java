package ru.projectkingdom.administration;

import java.util.ArrayList;
import java.util.List;

public final class AdministrativeMenuLayout {
    public static final int WIDTH=340,HEIGHT=220;
    public enum Tab {INFO,CITIZENS,OFFICES,SERVICES,FINANCE,LEASE,STORAGE,FOOD,TRADE,LAND,CASES,CELLS,GUARDS,LOG,SETTINGS}
    public record Rect(int x,int y,int width,int height){public int right(){return x+width;}public int bottom(){return y+height;}}
    private AdministrativeMenuLayout(){}
    /**
     * Tabs of a service. The rank decides where the bank, the treasury and the
     * central warehouse live: a hamlet keeps them inside the town hall, a grown
     * settlement moves them into separate buildings.
     */
    public static List<Tab> tabs(AdministrativeKind kind){return tabs(kind,0);}
    public static List<Tab> tabs(AdministrativeKind kind,int rankIndex){
        if(kind==null)return List.of(Tab.INFO);
        return switch(kind){
            case TOWN_HALL->rankIndex<=0
                ?List.of(Tab.INFO,Tab.CITIZENS,Tab.OFFICES,Tab.SERVICES,Tab.FOOD,Tab.LOG,Tab.SETTINGS)
                :List.of(Tab.INFO,Tab.CITIZENS,Tab.OFFICES,Tab.FOOD,Tab.LOG,Tab.SETTINGS);
            case TREASURY->List.of(Tab.INFO,Tab.FINANCE,Tab.LEASE,Tab.LOG);
            case BANK->List.of(Tab.INFO,Tab.FINANCE,Tab.LEASE,Tab.FOOD,Tab.LOG);
            case CENTRAL_WAREHOUSE->List.of(Tab.INFO,Tab.STORAGE,Tab.FOOD,Tab.LOG,Tab.SETTINGS);
            case CITY_MARKET->List.of(Tab.INFO,Tab.TRADE,Tab.FINANCE,Tab.LOG,Tab.SETTINGS);
            case LAND_OFFICE->List.of(Tab.INFO,Tab.LAND,Tab.LOG,Tab.SETTINGS);
            case COURT->List.of(Tab.INFO,Tab.CASES,Tab.LOG,Tab.SETTINGS);
            case PRISON->List.of(Tab.INFO,Tab.CELLS,Tab.LOG,Tab.SETTINGS);
            case GUARD_ADMINISTRATION->List.of(Tab.INFO,Tab.GUARDS,Tab.CASES,Tab.LOG,Tab.SETTINGS);
        };
    }
    public static List<Rect> tabRects(AdministrativeKind kind){return tabRects(tabs(kind));}
    public static List<Rect> tabRects(List<Tab> tabs){
        ArrayList<Rect> result=new ArrayList<>();
        for(int i=0;i<tabs.size();i++)result.add(new Rect(4,16+i*29,27,24));
        return List.copyOf(result);
    }
    public static Rect content(){return new Rect(42,12,288,198);}
}
