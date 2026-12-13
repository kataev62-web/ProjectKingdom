package ru.projectkingdom.npc;

/** Action ids fit the signed byte used by the vanilla menu button packet.
 * Distinct pages of one NPC cannot reinterpret a delayed click as e.g. dismissal. */
public enum WorkPage {
    DIALOGUE("Разговор"), MANAGEMENT("Управление жителем"),
    PROFESSIONS("Профессии"), PROFESSIONS_MORE("Профессии"),
    LIFE("Потребности"), SHIFT("Смена"), SUPPLY("Снабжение"),
    CAREER("Договор"), PRODUCTION("Задание"),
    ROSTER("Сотрудники и заявки"), FIELDS("Поля и семена"),
    FOREST("Лесные участки"), RANCH("Загоны и уход");

    public static final String TAG="KingdomWorkPage";
    public static final String PREFIX="kingdomnpc.window.";
    public final String title;
    WorkPage(String title){this.title=title;}
    public boolean resident(){return ordinal()>=LIFE.ordinal() && ordinal()<=PRODUCTION.ordinal();}
    public boolean trade(){return this==PROFESSIONS || this==PROFESSIONS_MORE;}
    public static WorkPage read(String value){
        for(var page:values())if(page.name().equals(value))return page;
        return null;
    }

    public int command(int slot,int button){
        if(slot<0||slot>=27||button<0||button>1)return -1;
        if(button==1)return this==MANAGEMENT?switch(slot){
            case 9 -> 27; case 15 -> 28; case 18 -> 29; default -> -1;
        }:-1;
        if(resident()){
            if(slot>=1&&slot<=5)return 97+slot;
            if(slot==22||slot==26)return slot==22?103:104;
        }
        return switch(this){
            case MANAGEMENT -> switch(slot){case 4,10,12,15 -> -1;default -> slot;};
            case DIALOGUE -> switch(slot){case 0,1,2,3,5,6,9,18,22,26 -> 30+slot;default -> -1;};
            case PROFESSIONS, PROFESSIONS_MORE -> {
                if(slot==18||slot==25||slot==26)yield slot==26?57:slot==18?58:59;
                yield slot<18?(this==PROFESSIONS?60:78)+slot:-1;
            }
            case LIFE -> slot==17?105:-1;
            case SHIFT -> slot>=11&&slot<=15?106+slot-11:slot==17?111:-1;
            case SUPPLY -> slot>=9&&slot<=13?112+slot-9:-1;
            case CAREER -> slot==9?117:slot==11?118:-1;
            case PRODUCTION -> switch(slot){case 19 -> 119;case 20 -> 120;case 23 -> 121;case 24 -> 122;default -> -1;};
            case ROSTER -> slot<18||slot==18||slot==22||slot==25||slot==26?slot:-1;
            case FIELDS -> slot<8||slot>=17&&slot<=23||slot==26?slot:-1;
            case FOREST -> slot<8||slot>=18&&slot<=24||slot==26?slot:-1;
            case RANCH -> slot<4||slot==10||slot>=18&&slot<=21||slot==23||slot==26?slot:-1;
        };
    }

    public boolean confirm(int slot,int button){
        if(button!=0)return false;
        return switch(this){
            case MANAGEMENT -> slot==0||slot==11||slot==13||slot==19||slot==25||slot==26;
            case CAREER -> slot==11;
            case PROFESSIONS,PROFESSIONS_MORE -> slot<18;
            case FOREST,FIELDS -> slot==21;
            case RANCH -> slot==20||slot==21;
            default -> false;
        };
    }
}
