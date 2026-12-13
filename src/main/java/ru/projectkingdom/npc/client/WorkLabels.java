package ru.projectkingdom.npc.client;

import ru.projectkingdom.npc.WorkPage;

final class WorkLabels {
    private WorkLabels(){}
    private static final String[] MANAGEMENT={
        "Назначить дом","Профессия","К разговору","Автонастройка","Житель","Станок",
        "Склад сырья","Склад продукции","Перевозка","Рецепт","Договор","Возраст и пол",
        "Потребности","Зарплата","Карточка жителя","План и запас","Предприятие","Инвентарь",
        "Еда и пайки","Наём","Следовать","Стоять","Работать","Домой","Расписание",
        "Повысить ставку","Резерв зарплат"};
    static String label(WorkPage page,int slot,String text){
        String first=text.split("[|\\n]",2)[0].strip();
        if(page==WorkPage.MANAGEMENT){
            if(slot==19&&text.startsWith("УВОЛИТЬ"))return "Увольнение";
            return MANAGEMENT[slot];
        }
        if(page.resident() && slot==22)return "Обновить";
        if(page.resident() && slot==26)return "К управлению";
        if(page.trade() && slot<18)return first;
        if(page==WorkPage.ROSTER && slot<18)return first;
        return switch(page){
            case DIALOGUE -> switch(slot){
                case 7 -> "Отношения";case 9 -> "Цель жителя";case 18 -> "Передать хлеб";
                case 22 -> "Управление";case 26 -> "Закрыть";default -> first;
            };
            case SHIFT -> switch(slot){
                case 11 -> "Начать работу";case 16 -> "Ход проходки";default -> first;
            };
            case CAREER -> switch(slot){
                case 9 -> "Навыки";case 10 -> "Договор";case 11 -> "Зарплата";
                case 12 -> "Кошелёк";case 14 -> "Распорядок";default -> first;
            };
            case SUPPLY -> switch(slot){
                case 9 -> "Склад сырья";case 10 -> "Склад продукции";case 11 -> "Сумка жителя";
                case 12 -> "Станок";case 13 -> "Перевозка";case 14 -> "Итоги работы";default -> first;
            };
            case FIELDS -> switch(slot){
                case 9 -> "Сводка";case 17 -> "Загоны";case 18 -> "Семена из руки";
                case 19 -> "Новое поле";case 20 -> "Работа / пауза";case 21 -> "Удалить поле";
                case 22 -> "Климат и почва";case 23 -> "Сменить культуру";default -> first;
            };
            case FOREST -> switch(slot){
                case 9 -> "Сводка";case 17 -> "Условия рубки";case 18 -> "Новая делянка";
                case 19 -> "Саженец из руки";case 20 -> "Работа / пауза";case 21 -> "Удалить план";
                case 22 -> "Норма древесины";case 23 -> "Посадка";case 24 -> "Сменить породу";default -> first;
            };
            case RANCH -> switch(slot){
                case 9 -> "Поголовье";case 10 -> "Кормление";case 18 -> "Новый загон";
                case 19 -> "Работа / пауза";case 20 -> "Удалить план";case 21 -> "Плановый забой";
                case 22 -> "Уход";case 23 -> "Сбор яиц";case 24 -> "Молоко";default -> first;
            };
            default -> first;
        };
    }

    static String action(WorkPage p,int s,int button,String text){
        if(button==1)return switch(s){case 9 -> "Цена";case 15 -> "Запас";default -> "Пайки";};
        if(p==WorkPage.MANAGEMENT)return switch(s){
            case 0 -> "Назначить дом";case 1,2,14,17 -> "Открыть";case 3,22 -> "Запустить";
            case 5,6,7 -> "Привязать";case 8 -> "Перевозить";case 9 -> "Рецепт";
            case 11 -> "Изменить пол";case 13 -> "Выплатить";case 16 -> "Подробнее";
            case 18 -> "Дать еду";case 19 -> text.startsWith("УВОЛИТЬ")?"Уволить":"Нанять";
            case 25 -> "Повысить";case 26 -> "Внести 1 мед.";default -> "Отдать приказ";
        };
        if(p.trade()&&s<18)return "Назначить";
        if(p==WorkPage.CAREER && s==11)return "Выплатить";
        if(p==WorkPage.LIFE&&s==17)return "Дать еду";
        if(p==WorkPage.SUPPLY && (s==9||s==10||s==12))return "Привязать";
        if(s==26)return p.resident()||p.trade()?"Назад":"Закрыть";
        if((p==WorkPage.ROSTER||p.resident())&&s==22)return "Обновить";
        if((p==WorkPage.ROSTER||p.trade())&&(s==18||s==25))return s==18?"Назад":"Далее";
        if(p==WorkPage.ROSTER||p==WorkPage.CAREER||p==WorkPage.PRODUCTION)return "Открыть";
        if((p==WorkPage.FIELDS||p==WorkPage.FOREST||p==WorkPage.RANCH)&&s<8)return "Выбрать";
        return "Выполнить";
    }
}
