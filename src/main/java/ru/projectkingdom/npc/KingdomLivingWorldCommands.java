package ru.projectkingdom.npc;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.*;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import java.util.UUID;

/** Temporary command clients for the same owner-checked operations exposed to Nika's UI. */
public final class KingdomLivingWorldCommands {
    private KingdomLivingWorldCommands() {}
    public static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        var living=Commands.literal("living");
        living.then(Commands.literal("workplaces").executes(c->{
            var player=c.getSource().getPlayerOrException();
            for(var firm:KingdomLivingWorldService.workplaces(player.getServer(),player.getUUID()))
                say(c.getSource(),firm.id()+" | "+firm.name()+" | "+firm.profession());
            say(c.getSource(),"Ставки действующего API: монеты/день. Почасовые выплаты пока не поддержаны финансовым API.");return 1;
        }));
        living.then(Commands.literal("hire").then(Commands.argument("resident",IntegerArgumentType.integer(1))
            .then(Commands.argument("enterprise",StringArgumentType.word()).then(Commands.argument("daily",LongArgumentType.longArg(1,10000))
            .executes(c->{var src=c.getSource();var player=src.getPlayerOrException();
                var worker=KingdomNpcData.get(src.getServer()).workers.get(IntegerArgumentType.getInteger(c,"resident"));
                UUID firm=uuid(StringArgumentType.getString(c,"enterprise"));
                if(worker==null||firm==null)return fail(src,"Неверный житель или предприятие");
                var result=KingdomLivingWorldService.hire(src.getServer(),player.getUUID(),firm,worker.entityId,LongArgumentType.getLong(c,"daily"));
                say(src,result.reason());return result.accepted()?1:0;
            })))));
        living.then(Commands.literal("profile").then(Commands.argument("resident",IntegerArgumentType.integer(1)).executes(c->{
            var src=c.getSource();var w=KingdomNpcData.get(src.getServer()).workers.get(IntegerArgumentType.getInteger(c,"resident"));
            if(w==null)return fail(src,"Житель не найден");
            say(src,"#"+w.id+" "+w.job+" | способность="+KingdomLivingWorldService.aptitude(w.entityId,w.job)
                +" | навыки="+KingdomResidentDevelopment.get(src.getServer()).skillsOf(w.entityId)
                +" | наблюдалось рабочих тиков="+KingdomResidentAttendance.get(src.getServer()).ticks(w.entityId)
                +" | договор="+w.dailyWage+"/день | история="+KingdomResidentDevelopment.get(src.getServer()).careerOf(w.entityId));return 1;
        })));
        living.then(Commands.literal("manager").then(Commands.argument("enterprise",StringArgumentType.word())
            .then(Commands.argument("budget",LongArgumentType.longArg(1)).then(Commands.argument("wage",LongArgumentType.longArg(1,10000))
            .then(Commands.argument("headcount",IntegerArgumentType.integer(1,128)).executes(c->{
                var src=c.getSource();var player=src.getPlayerOrException();UUID id=uuid(StringArgumentType.getString(c,"enterprise"));
                boolean ok=id!=null&&KingdomEnterpriseManagerBehavior.authorize(src.getServer(),player.getUUID(),id,
                    LongArgumentType.getLong(c,"budget"),LongArgumentType.getLong(c,"wage"),IntegerArgumentType.getInteger(c,"headcount"));
                say(src,ok?"Полномочия управляющего сохранены":"Нет прав, управляющего или допустимого бюджета");return ok?1:0;
            }))))));
        living.then(Commands.literal("floors").then(Commands.argument("enterprise",StringArgumentType.word())
            .then(Commands.argument("count",IntegerArgumentType.integer(1,32)).executes(c->{
                var src=c.getSource();UUID id=mine(src,StringArgumentType.getString(c,"enterprise"));if(id==null)return 0;
                int tier=KingdomEnterpriseTierData.get(src.getServer()).tierOf(id).ordinal()+1;
                var settings=KingdomMineSettings.get(src.getServer());int count=IntegerArgumentType.getInteger(c,"count");
                boolean ok=settings.started(id)?settings.expandLevels(id,count,tier):settings.chooseLevels(id,count,tier);
                say(src,ok?"Этажи сохранены":"Недопустимый уровень или уменьшение действующей шахты");return ok?1:0;
            }))));
        living.then(Commands.literal("tunnel").then(Commands.argument("enterprise",StringArgumentType.word())
            .then(Commands.argument("origin",BlockPosArgument.blockPos()).then(Commands.argument("heading",StringArgumentType.word())
            .then(Commands.argument("floor",IntegerArgumentType.integer(0,31)).then(Commands.argument("width",IntegerArgumentType.integer(3,9))
            .then(Commands.argument("height",IntegerArgumentType.integer(3,9)).then(Commands.argument("length",IntegerArgumentType.integer(1,64))
            .executes(c->{var src=c.getSource();UUID id=mine(src,StringArgumentType.getString(c,"enterprise"));if(id==null)return 0;
                KingdomMineSettings.Heading heading;
                try{heading=KingdomMineSettings.Heading.valueOf(StringArgumentType.getString(c,"heading").toUpperCase(java.util.Locale.ROOT));}
                catch(IllegalArgumentException invalid){return fail(src,"Направление NORTH/EAST/SOUTH/WEST");}
                var origin=BlockPosArgument.getLoadedBlockPos(c,"origin");var level=src.getLevel();
                var firm=KingdomEnterpriseData.get(src.getServer()).find(id);
                if(!level.getBlockState(origin).isAir()||!level.getBlockState(origin.above()).isAir()
                    ||!level.getBlockState(origin.below()).isFaceSturdy(level,origin.below(),net.minecraft.core.Direction.UP))
                    return fail(src,"Начало должно находиться в существующем доступном проходе");
                var route=new KingdomMineSettings.Tunnel(UUID.randomUUID(),origin,IntegerArgumentType.getInteger(c,"floor"),heading,
                    IntegerArgumentType.getInteger(c,"width"),IntegerArgumentType.getInteger(c,"height"),IntegerArgumentType.getInteger(c,"length"));
                var settings=KingdomMineSettings.get(src.getServer());var shaft=settings.shaft(id);
                if(shaft==null||origin.getY()!=shaft.surfaceY()-(route.floor()+1)*5)
                    return fail(src,"Этаж должен соответствовать глубине зарегистрированного ствола");
                var end=origin.relative(heading.direction(),route.length());int r=route.width();
                for(int x=(Math.min(origin.getX(),end.getX())-r)>>4;x<=(Math.max(origin.getX(),end.getX())+r)>>4;x++)
                    for(int z=(Math.min(origin.getZ(),end.getZ())-r)>>4;z<=(Math.max(origin.getZ(),end.getZ())+r)>>4;z++) {
                        var at=new net.minecraft.core.BlockPos(x*16,origin.getY(),z*16);
                        if(!level.hasChunk(x,z)||!firm.owner().equals(KingdomTerritories.get(src.getServer()).owner(level,at)))
                            return fail(src,"Проходка ограничена загруженной землёй владельца");
                    }
                int tier=KingdomEnterpriseTierData.get(src.getServer()).tierOf(id).ordinal()+1;
                boolean ok=settings.addTunnel(id,route,tier);say(src,ok?"Тоннель добавлен: "+route.id():"Лимит маршрутов или этажа");return ok?1:0;
            })))))))));
        living.then(Commands.literal("survey").then(Commands.argument("enterprise",StringArgumentType.word())
            .then(Commands.argument("rock",BlockPosArgument.blockPos()).then(Commands.argument("approach",BlockPosArgument.blockPos())
            .then(Commands.argument("floor",IntegerArgumentType.integer(0,31)).executes(c->{
                var src=c.getSource();UUID id=mine(src,StringArgumentType.getString(c,"enterprise"));if(id==null)return 0;
                var rock=BlockPosArgument.getLoadedBlockPos(c,"rock");var approach=BlockPosArgument.getLoadedBlockPos(c,"approach");
                var firm=KingdomEnterpriseData.get(src.getServer()).find(id);
                if(!firm.owner().equals(KingdomTerritories.get(src.getServer()).owner(src.getLevel(),rock)))return fail(src,"Порода на чужой земле");
                boolean ok=KingdomGeologistSurveys.get(src.getServer()).request(id,new KingdomGeologistSurveys.Request(
                    src.getLevel().dimension().location().toString(),rock,approach,IntegerArgumentType.getInteger(c,"floor")));
                say(src,ok?"Заказ геологу сохранён; положите настоящую геологическую кирку TFC в сумку NPC":"Недопустимая проба");return ok?1:0;
            }))))));
        root.then(living);
    }
    private static UUID uuid(String text){try{return UUID.fromString(text);}catch(IllegalArgumentException bad){return null;}}
    private static UUID mine(CommandSourceStack src,String text) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        UUID id=uuid(text);var player=src.getPlayerOrException();var firms=KingdomEnterpriseData.get(src.getServer());
        if(id==null||firms.find(id)==null||!firms.mayManage(player.getUUID(),id)
            ||firms.kind(id)!=ru.projectkingdom.enterprise.EnterpriseKind.MINE||firms.core(id)==null
            ||!src.getLevel().dimension().location().toString().equals(firms.core(id).dimension())) {say(src,"Нет прав на шахту в этом измерении");return null;}
        return id;
    }
    private static void say(CommandSourceStack src,String message){src.sendSuccess(()->Component.literal("[Королевство] "+message),false);}
    private static int fail(CommandSourceStack src,String message){say(src,message);return 0;}
}
