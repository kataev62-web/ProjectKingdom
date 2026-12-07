package ru.projectkingdom.quest;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import ru.projectkingdom.administration.AdministrativeKind;
import ru.projectkingdom.enterprise.*;
import ru.projectkingdom.npc.*;
import ru.projectkingdom.settlement.*;
import static ru.projectkingdom.quest.AvalonQuestHooks.Fact.*;

/** Player-only onboarding; MCA continues to own character creation and family. */
public final class AvalonStartService {
    public static final String PREFIX="[Авалон] ";
    public static boolean live(ServerPlayer p){return p!=null&&p.getServer()!=null&&p.getServer().isSameThread()&&p.isAlive()&&!p.isSpectator()&&!p.isCreative();}
    public static void tell(ServerPlayer p,String s){p.sendSystemMessage(Component.literal(PREFIX+s));}
    public static ServerLevel level(MinecraftServer s,String dim){for(var l:s.getAllLevels())if(l.dimension().location().toString().equals(dim))return l;return null;}
    public static boolean near(ServerPlayer p,AvalonStartData.Point at,double range){
        return at!=null&&p.serverLevel().dimension().location().toString().equals(at.dimension())&&at.block().distSqr(p.blockPosition())<=range*range;
    }
    public static boolean safeSpawn(ServerLevel level,BlockPos p){
        return level!=null&&p.getY()>level.getMinBuildHeight()&&p.getY()<level.getMaxBuildHeight()-2&&level.getWorldBorder().isWithinBounds(p)
                &&level.hasChunkAt(p)&&level.getBlockState(p).getCollisionShape(level,p).isEmpty()
                &&level.getBlockState(p.above()).getCollisionShape(level,p.above()).isEmpty()
                &&level.getFluidState(p).isEmpty()&&level.getFluidState(p.above()).isEmpty()
                &&level.getBlockState(p.below()).isFaceSturdy(level,p.below(),net.minecraft.core.Direction.UP);
    }
    @SubscribeEvent public void login(PlayerEvent.PlayerLoggedInEvent e){
        if(!(e.getEntity() instanceof ServerPlayer p)||p.getServer()==null)return;
        var data=AvalonStartData.get(p.getServer());
        if(!data.firstSeen(p.getUUID()))return;
        // Do not relocate characters from an existing world when this module is installed.
        if(p.getStats().getValue(Stats.CUSTOM.get(Stats.PLAY_TIME))>0||p.isSpectator()||p.isCreative())return;
        var spawn=data.spawn();
        if(spawn!=null){
            var level=level(p.getServer(),spawn.dimension());
            if(level!=null){level.getChunk(spawn.block());if(safeSpawn(level,spawn.block())){
                var pos=spawn.block();p.teleportTo(level,pos.getX()+.5,pos.getY(),pos.getZ()+.5,p.getYRot(),p.getXRot());
            }else tell(p,"Стартовая точка заблокирована; использовано обычное появление.");}
        }
        // No starter money is ever granted. Existing purses/inventories are not rewritten.
        tell(p,"Создайте персонажа в обычном меню MCA. Найдите таверну Авалона и откройте книгу Kingdom → Задания.");
    }
    public static EnterpriseCoreBlockEntity tavern(MinecraftServer s){
        UUID id=AvalonStartData.get(s).tavern();if(id==null)return null;
        var firms=KingdomEnterpriseData.get(s);var firm=firms.find(id);var ref=firms.core(id);
        if(firm==null||ref==null||!ref.active()||ref.kind()!=EnterpriseKind.TAVERN||!firm.owner().equals(ref.owner()))return null;
        var level=level(s,ref.dimension());if(level==null)return null;var pos=BlockPos.of(ref.packedPos());
        if(!level.hasChunkAt(pos)||!(level.getBlockEntity(pos) instanceof EnterpriseCoreBlockEntity block)||!block.bound()
                ||!id.equals(block.enterpriseId())||block.kind()!=EnterpriseKind.TAVERN||!firm.owner().equals(block.owner()))return null;
        var town=KingdomCivicsData.get(s).townAt(level,pos);
        return town!=null&&firm.owner().equals(KingdomCivicsData.get(s).plotOwner(ref.dimension(),pos.getX()>>4,pos.getZ()>>4))?block:null;
    }
    public static UUID town(MinecraftServer s){
        var id=AvalonStartData.get(s).tavern();if(id==null)return null;
        var firms=KingdomEnterpriseData.get(s);var ref=firms.core(id);if(ref==null||!ref.active()||ref.kind()!=EnterpriseKind.TAVERN)return null;
        var pos=BlockPos.of(ref.packedPos());var plot=KingdomCivicsData.get(s).plot(ref.dimension(),pos.getX()>>4,pos.getZ()>>4);
        return plot==null?null:plot.town();
    }
    public static boolean atTavern(ServerPlayer p){
        var t=tavern(p.getServer());return t!=null&&t.getLevel()==p.serverLevel()&&t.getBlockPos().distSqr(p.blockPosition())<=64;
    }
    public static String register(ServerPlayer p){
        if(!live(p)||!atTavern(p))return "Подойдите к зарегистрированной стойке Авалона.";
        var data=AvalonStartData.get(p.getServer());data.register(p.getUUID());AvalonQuestHooks.recordVerified(p,TAVERN_VISIT);
        return "Вы зарегистрированы в таверне. Выберите еду, ночлег или доску вакансий.";
    }
    public static boolean isWater(ItemStack stack){
        if(stack.isEmpty())return false;
        if(stack.is(Items.POTION))return PotionUtils.getPotion(stack)==Potions.WATER;
        var fluid=net.minecraftforge.fluids.FluidUtil.getFluidContained(stack);
        if(fluid.isEmpty()||fluid.get().getAmount()<250)return false;
        var id=BuiltInRegistries.FLUID.getKey(fluid.get().getFluid()).toString();
        // Only actual fresh water, never salt water, alcohol or an empty vessel.
        return id.equals("minecraft:water")||id.equals("tfc:fresh_water");
    }
    public static String meal(ServerPlayer p){
        var d=AvalonStartData.get(p.getServer());
        if(!live(p)||!atTavern(p)||!d.registered(p.getUUID()))return "Сначала зарегистрируйтесь у стойки.";
        if(!d.meals()||d.fed(p.getUUID()))return "Бесплатная стартовая порция недоступна или уже получена.";
        var portion=KingdomTavernProvisions.choose(p.serverLevel(),d.tavern());
        if(portion==null)return "В кладовой нет свежей пищи.";
        var box=portion.container();int water=-1;
        for(int i=0;i<box.getContainerSize();i++)if(i!=portion.slot()&&isWater(box.getItem(i))&&box.canTakeItem(box,i,box.getItem(i))){water=i;break;}
        if(water<0)return "В кладовой нет питьевой воды в бутылке или сосуде.";
        var inv=p.getInventory();int a=-1,b=-1;
        for(int i=0;i<36;i++)if(inv.getItem(i).isEmpty()){if(a<0)a=i;else{b=i;break;}}
        if(b<0)return "Освободите два места в инвентаре.";
        ItemStack drink=box.getItem(water).copyWithCount(1);
        ItemStack waterBefore=box.getItem(water).copy();
        ItemStack removed=box.removeItem(water,1);
        if(removed.getCount()!=1||!ItemStack.isSameItemSameTags(removed,drink)){box.setItem(water,waterBefore);box.setChanged();return "Кладовая недоступна.";}
        if(!KingdomTavernProvisions.consume(portion)){box.setItem(water,waterBefore);box.setChanged();return "Порция уже недоступна.";}
        inv.setItem(a,portion.item());inv.setItem(b,removed);inv.setChanged();box.setChanged();
        if(!d.markFed(p.getUUID()))throw new IllegalStateException("Starter meal claim changed on server thread");
        AvalonQuestHooks.recordVerified(p,TAVERN_MEAL);
        return "Хлеб и вода (свежая порция и питьевой сосуд) получены из кладовой. Повторная выдача невозможна.";
    }
    public static boolean guestBed(MinecraftServer s,AvalonStartData.Point point){
        if(point==null)return false;
        var tavern=tavern(s);var level=level(s,point.dimension());var pos=point.block();
        if(tavern==null||level!=tavern.getLevel()||!level.hasChunkAt(pos)||tavern.getBlockPos().distSqr(pos)>64
                ||!KingdomTavernImmigration.isSleepingPlace(level.getBlockState(pos)))return false;
        var civic=KingdomCivicsData.get(s);
        if(!tavern.owner().equals(civic.plotOwner(point.dimension(),pos.getX()>>4,pos.getZ()>>4))
                ||civic.leaseContract(point.dimension(),pos.getX()>>4,pos.getZ()>>4)!=null
                ||ru.projectkingdom.property.KingdomRentalsData.get(s).atRoom(point.dimension(),pos)!=null)return false;
        boolean roof=false;for(int i=2;i<=4;i++)if(!level.getBlockState(pos.above(i)).isAir()){roof=true;break;}
        return roof;
    }
    public static String rest(ServerPlayer p){
        var d=AvalonStartData.get(p.getServer());
        if(!live(p)||!atTavern(p)||!d.registered(p.getUUID())||!d.lodging()||d.rested(p.getUUID()))return "Ночлег недоступен или уже получен.";
        var bed=d.bed();if(!guestBed(p.getServer(),bed)||!near(p,bed,3))return "Подойдите к свободной гостевой кровати: "+(bed==null?"не назначена":bed.block().toShortString())+".";
        var state=p.serverLevel().getBlockState(bed.block());
        for(var property:state.getProperties())if(property.getName().equals("occupied")&&Boolean.TRUE.equals(state.getValue(property)))return "Кровать занята.";
        p.closeContainer();
        var result=p.startSleepInBed(bed.block());
        if(result.right().isEmpty()||!p.isSleeping())return "Сейчас нельзя спать: ночь, безопасность и свободная кровать обязательны.";
        if(d.markRested(p.getUUID()))AvalonQuestHooks.recordVerified(p,TAVERN_BED);
        return "Ночлег предоставлен в настоящей кровати.";
    }
    public static void administrativeVisit(ServerPlayer p,UUID town,AdministrativeKind kind){
        if(!Objects.equals(town,town(p.getServer())))return;
        AvalonStartData.Visit v=switch(kind){case TOWN_HALL->AvalonStartData.Visit.HALL;case BANK->AvalonStartData.Visit.BANK;case CITY_MARKET->AvalonStartData.Visit.MARKET;default->null;};
        if(v!=null&&AvalonStartData.get(p.getServer()).visit(p.getUUID(),v))AvalonQuestHooks.recordVerified(p,AVALON_TOUR);
    }
    public static boolean available(MinecraftServer s,AvalonStartData.Vacancy job){
        var firms=KingdomEnterpriseData.get(s);var firm=firms.find(job.enterprise());var core=firms.core(job.enterprise());
        return firm!=null&&core!=null&&core.active()&&firm.owner().equals(job.owner())&&firm.cash()>=job.copper()
                &&BuiltInRegistries.ITEM.containsKey(new net.minecraft.resources.ResourceLocation(job.item()));
    }
    public static String accept(ServerPlayer p,UUID id){
        var d=AvalonStartData.get(p.getServer());var job=d.vacancy(id);
        if(!live(p)||!atTavern(p)||job==null||!available(p.getServer(),job)||!d.accept(p.getUUID(),id))
            return "Вакансия недоступна, уже взята или требуется регистрация в таверне.";
        AvalonQuestHooks.recordVerified(p,EMPLOYED);
        return "Подряд заключён. Доставьте указанное количество в кассу предприятия, затем получите оплату.";
    }
    @SubscribeEvent public void logout(PlayerEvent.PlayerLoggedOutEvent e){
        if(e.getEntity() instanceof ServerPlayer p&&p.getServer()!=null)AvalonSeaData.get(p.getServer()).sample(p.getUUID(),null,null);
    }
    @SubscribeEvent public void tick(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END||!(e.player instanceof ServerPlayer p)||!live(p))return;
        if(p.tickCount%20==0)AvalonSeaDelivery.tick(p);
        if(p.tickCount%100!=0)return;
        var d=AvalonStartData.get(p.getServer());
        // An actual MCA partner with a matching UUID is evidence; no client report or name matching.
        if(!AvalonQuestHooks.has(p,FAMILY_ESTABLISHED))for(var npc:p.serverLevel().getEntitiesOfClass(Villager.class,p.getBoundingBox().inflate(16),KingdomMcaAdapter::isResident)){
            try{var rel=npc.getClass().getMethod("getRelationships").invoke(npc);
                if(rel!=null&&rel.getClass().getMethod("getPartnerUUID").invoke(rel) instanceof Optional<?> partner
                        &&partner.filter(p.getUUID()::equals).isPresent()){AvalonQuestHooks.recordVerified(p,FAMILY_ESTABLISHED);break;}
            }catch(ReflectiveOperationException|RuntimeException ignored){}
        }
        var soldier=ru.projectkingdom.state.KingdomStateOperations.get(p.getServer()).soldier(p.getUUID());
        if(soldier!=null&&!soldier.prisoner()&&!soldier.lost()){
            AvalonQuestHooks.recordVerified(p,MILITARY_ENLISTED);
            var route=d.patrol();int next=d.patrolProgress(p.getUUID());
            if(route.size()==3&&next<3&&near(p,route.get(next),3)&&d.checkpoint(p.getUUID(),route.get(next)))
                AvalonQuestHooks.recordVerified(p,PATROL_ACCEPTED);
        }
    }
}
