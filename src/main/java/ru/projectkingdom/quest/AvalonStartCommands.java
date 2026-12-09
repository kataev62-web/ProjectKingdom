package ru.projectkingdom.quest;

import java.util.UUID;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.*;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import ru.projectkingdom.enterprise.*;
import ru.projectkingdom.npc.KingdomEnterpriseData;

/** OP-only live-world setup; ordinary guests only use the tavern/book menus. */
public final class AvalonStartCommands {
    private AvalonStartCommands(){}
    private static int reply(CommandSourceStack s,boolean ok,String message){s.sendSuccess(()->Component.literal(message),false);return ok?1:0;}
    private static AvalonStartData.Point point(ServerPlayer p,BlockPos pos){return new AvalonStartData.Point(p.serverLevel().dimension().location().toString(),pos.asLong());}
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher){
        var root=Commands.literal("avalon").requires(s->s.hasPermission(2));
        root.then(Commands.literal("spawn").executes(c->{
            var p=c.getSource().getPlayerOrException();var pos=p.blockPosition();
            if(!AvalonStartService.safeSpawn(p.serverLevel(),pos))return reply(c.getSource(),false,"Нужна безопасная свободная стартовая точка на твёрдом полу.");
            AvalonStartData.get(p.getServer()).spawn(point(p,pos));return reply(c.getSource(),true,"Старт Авалона: "+pos.toShortString());
        }));
        root.then(Commands.literal("tavern").executes(c->{
            var p=c.getSource().getPlayerOrException();
            if(!(p.pick(8,0,false) instanceof BlockHitResult hit)||!(p.serverLevel().getBlockEntity(hit.getBlockPos()) instanceof EnterpriseCoreBlockEntity core)
                    ||!core.bound()||core.kind()!=EnterpriseKind.TAVERN)return reply(c.getSource(),false,"Посмотрите на зарегистрированную стойку таверны.");
            var firms=KingdomEnterpriseData.get(p.getServer());var ref=firms.core(core.enterpriseId());
            if(ref==null||!ref.active()||ref.kind()!=EnterpriseKind.TAVERN||!ref.owner().equals(core.owner())
                    ||!ref.dimension().equals(p.serverLevel().dimension().location().toString())||ref.packedPos()!=core.getBlockPos().asLong())
                return reply(c.getSource(),false,"Недействующая таверна.");
            var civics=ru.projectkingdom.npc.KingdomCivicsData.get(p.getServer());
            if(civics.townAt(p.serverLevel(),core.getBlockPos())==null||!core.owner().equals(civics.plotOwner(ref.dimension(),core.getBlockPos().getX()>>4,core.getBlockPos().getZ()>>4)))
                return reply(c.getSource(),false,"Таверна должна быть на собственной земле в городе.");
            AvalonStartData.get(p.getServer()).tavern(core.enterpriseId());return reply(c.getSource(),true,"Стартовая таверна зарегистрирована: "+core.enterpriseId());
        }));
        root.then(Commands.literal("bed").executes(c->{
            var p=c.getSource().getPlayerOrException();
            if(!(p.pick(8,0,false) instanceof BlockHitResult hit))return 0;
            var at=point(p,hit.getBlockPos());
            if(!AvalonStartService.guestBed(p.getServer(),at))return reply(c.getSource(),false,"Укажите головную часть свободной кровати под крышей, вне сдаваемых комнат, до 8 блоков от стойки.");
            AvalonStartData.get(p.getServer()).bed(at);return reply(c.getSource(),true,"Гостевая кровать: "+at.block().toShortString());
        }));
        root.then(Commands.literal("assistance").then(Commands.argument("meal",BoolArgumentType.bool()).then(Commands.argument("bed",BoolArgumentType.bool()).executes(c->{
            AvalonStartData.get(c.getSource().getServer()).assistance(BoolArgumentType.getBool(c,"meal"),BoolArgumentType.getBool(c,"bed"));return reply(c.getSource(),true,"Настройки помощи применены; уже полученные порции и ночлег не сброшены.");
        }))));
        root.then(Commands.literal("vacancies").executes(c->{
            var s=c.getSource().getServer();for(var job:AvalonStartData.get(s).vacancies())reply(c.getSource(),true,job.id()+" | "+job.item()+" × "+job.quantity()+" | "+job.copper()+" мед. | "+job.enterprise());
            return 1;
        }));
        root.then(Commands.literal("vacancy").then(Commands.argument("enterprise",UuidArgument.uuid()).then(Commands.argument("item",ResourceLocationArgument.id())
                .then(Commands.argument("quantity",IntegerArgumentType.integer(1,64)).then(Commands.argument("copper",IntegerArgumentType.integer(1,10000))
                .then(Commands.argument("profession",StringArgumentType.word()).suggests((c,b)->{
                    for(var work:AvalonStartData.Work.values())b.suggest(work.name().toLowerCase(java.util.Locale.ROOT));return b.buildFuture();
                }).executes(c->{
            var s=c.getSource().getServer();var id=UuidArgument.getUuid(c,"enterprise");var firms=KingdomEnterpriseData.get(s);
            var firm=firms.find(id);var core=firms.core(id);var resource=ResourceLocationArgument.getId(c,"item");
            if(firm==null||core==null||!core.active()||resource==null||!net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(resource)
                    ||net.minecraft.core.registries.BuiltInRegistries.ITEM.get(resource)==net.minecraft.world.item.Items.AIR
                    ||ru.projectkingdom.npc.KingdomCurrency.value(new net.minecraft.world.item.ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(resource)))>0)
                return reply(c.getSource(),false,"Нужны действующее предприятие и реальный товар (не монеты).");
            AvalonStartData.Work work;
            try{work=AvalonStartData.Work.valueOf(StringArgumentType.getString(c,"profession").toUpperCase(java.util.Locale.ROOT));}catch(IllegalArgumentException e){return reply(c.getSource(),false,"Неизвестная профессия.");}
            var job=new AvalonStartData.Vacancy(UUID.randomUUID(),id,firm.owner(),resource.toString(),IntegerArgumentType.getInteger(c,"quantity"),IntegerArgumentType.getInteger(c,"copper"),work);
            return reply(c.getSource(),AvalonStartData.get(s).post(job),"Вакансия: "+job.id()+"; оплата только из настоящей кассы.");
        })))))));
        root.then(Commands.literal("remove").then(Commands.argument("vacancy",UuidArgument.uuid()).executes(c->reply(c.getSource(),AvalonStartData.get(c.getSource().getServer()).remove(UuidArgument.getUuid(c,"vacancy")),"Удаление вакансии."))));
        var patrol=Commands.literal("patrol");
        patrol.then(Commands.literal("clear").executes(c->{AvalonStartData.get(c.getSource().getServer()).clearPatrol();return reply(c.getSource(),true,"Маршрут сброшен.");}));
        patrol.then(Commands.literal("add").executes(c->{var p=c.getSource().getPlayerOrException();var data=AvalonStartData.get(p.getServer());var pos=point(p,p.blockPosition());
            if(data.patrol().stream().anyMatch(at->!at.dimension().equals(pos.dimension())||at.block().distSqr(pos.block())<256))return reply(c.getSource(),false,"Точки должны быть в одном измерении на расстоянии не менее 16 блоков.");
            return reply(c.getSource(),data.addPatrol(pos),"Точка дозора "+data.patrol().size()+"/3: "+pos.block().toShortString());
        }));root.then(patrol);
        root.then(Commands.literal("sea").then(Commands.argument("source",UuidArgument.uuid())
                .then(Commands.argument("destination",UuidArgument.uuid()).then(Commands.argument("item",ResourceLocationArgument.id())
                .then(Commands.argument("count",IntegerArgumentType.integer(1,64)).then(Commands.argument("fee",IntegerArgumentType.integer(1,10000)).executes(c->{
            var server=c.getSource().getServer();var firms=KingdomEnterpriseData.get(server);
            var source=UuidArgument.getUuid(c,"source");var dest=UuidArgument.getUuid(c,"destination");var firm=firms.find(source);
            var item=ResourceLocationArgument.getId(c,"item");var registry=net.minecraft.core.registries.BuiltInRegistries.ITEM;
            if(firm==null||source.equals(dest)||!registry.containsKey(item)||registry.get(item)==net.minecraft.world.item.Items.AIR
                ||ru.projectkingdom.npc.KingdomCurrency.value(new net.minecraft.world.item.ItemStack(registry.get(item)))>0)return reply(c.getSource(),false,"Неверный товар или отправитель.");
            var route=new AvalonSeaData.Route(source,dest,firm.owner(),item.toString(),IntegerArgumentType.getInteger(c,"count"),IntegerArgumentType.getInteger(c,"fee"));
            if(!ru.projectkingdom.npc.AvalonSeaDelivery.validRoute(firms,route))return reply(c.getSource(),false,"Нужны два действующих прибрежных предприятия одного владельца в одном измерении на расстоянии не менее 64 блоков.");
            AvalonSeaData.get(server).configure(route);return reply(c.getSource(),true,"Морской маршрут зарегистрирован; действующие накладные сохранены.");
        })))))));
        root.then(Commands.literal("status").executes(c->{var d=AvalonStartData.get(c.getSource().getServer());return reply(c.getSource(),true,
                "Старт "+d.spawn()+" | таверна "+d.tavern()+" | кровать "+d.bed()+" | вакансии "+d.vacancies().size()+" | еда "+d.meals()+" | ночлег "+d.lodging()+" | дозор "+d.patrol().size()+"/3");}));
        dispatcher.register(Commands.literal("kingdom").then(root));
    }
}
