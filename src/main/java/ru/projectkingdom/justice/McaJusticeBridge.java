package ru.projectkingdom.justice;

import java.lang.reflect.Proxy;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import ru.projectkingdom.npc.KingdomCurrency;
import ru.projectkingdom.npc.KingdomCivicsData;
import ru.projectkingdom.npc.KingdomNpcMod;
import com.mojang.logging.LogUtils;

/** Optional, version-checked MCA APIs. MCA owns its cases, custody and reputation. */
@Mod.EventBusSubscriber(modid=KingdomNpcMod.MOD_ID,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class McaJusticeBridge {
    private static final String CRIME="dev.otectus.mcacrime.api.McaCrimeApi";
    private static final String REP="dev.otectus.mcareputation.api.McaReputationApi";
    private static final ResourceLocation CURRENCY=new ResourceLocation("kingdomnpc","copper");
    private static Class<?> crime, reputation;
    private McaJusticeBridge(){}
    @SubscribeEvent public static void setup(FMLCommonSetupEvent event){event.enqueueWork(McaJusticeBridge::initialize);}
    private static void initialize(){
        if(ModList.get().isLoaded("mcacrime"))try{
            Class<?> api=Class.forName(CRIME);
            if(!Integer.valueOf(2).equals(api.getMethod("getApiVersion").invoke(null)))throw new IllegalStateException("MCA Crime API version");
            Class<?> type=Class.forName("dev.otectus.mcacrime.economy.Currency");
            Object currency=Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},(proxy,method,args)->{
                return switch(method.getName()){
                    case "id" -> CURRENCY;
                    case "format" -> Component.literal(args[0]+" мед.");
                    case "balance" -> KingdomCurrency.balance((ServerPlayer)args[0]);
                    case "debit" -> {
                        ServerPlayer p=(ServerPlayer)args[0];long amount=Math.min(1_000_000L,Math.min((long)args[1],KingdomCurrency.balance(p)));
                        yield amount>0&&KingdomCurrency.debit(p,amount)?amount:0L;
                    }
                    case "tryCharge" -> {
                        long amount=(long)args[1];yield amount<=0||KingdomCurrency.debit((ServerPlayer)args[0],amount);
                    }
                    case "credit" -> {
                        long amount=(long)args[1];if(amount>0&&!KingdomCurrency.credit((ServerPlayer)args[0],amount))throw new IllegalStateException("Kingdom wallet unavailable");yield null;
                    }
                    case "tryCredit" -> (long)args[1]<=0||KingdomCurrency.credit((ServerPlayer)args[0],(long)args[1]);
                    case "creditBounded" -> {
                        long amount=(long)args[1];yield amount<=0||KingdomCurrency.credit((ServerPlayer)args[0],amount)?0L:amount;
                    }
                    // Coins are represented by physical purse contents; do not mint loose payout stacks.
                    case "hasItemForm" -> false;
                    case "toStacks" -> List.of();
                    case "stacksNeeded" -> Long.MAX_VALUE;
                    case "itemForm" -> Optional.empty();
                    case "toString" -> CURRENCY.toString();
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy==args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                };
            });
            api.getMethod("registerCurrency",type).invoke(null,currency);
            listen("CrimeCommittedEvent",McaJusticeBridge::committed);
            crime=api;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError failure){LogUtils.getLogger().warn("Kingdom Justice: MCA Crime integration unavailable",failure);}
        if(ModList.get().isLoaded("mcareputation"))try{
            Class<?> api=Class.forName(REP);
            if(!Integer.valueOf(1).equals(api.getMethod("getApiVersion").invoke(null)))throw new IllegalStateException("MCA Reputation API version");
            reputation=api;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError failure){LogUtils.getLogger().warn("Kingdom Justice: MCA Reputation integration unavailable",failure);}
    }
    @SuppressWarnings("unchecked") private static <T extends Event> void listen(String name,Consumer<Event> consumer)throws ReflectiveOperationException {
        Class<T> cls=(Class<T>)Class.forName("dev.otectus.mcacrime.api.event."+name).asSubclass(Event.class);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL,false,cls,consumer::accept);
    }
    private static Object call(Object object,String method)throws ReflectiveOperationException{
        return object.getClass().getMethod(method).invoke(object);
    }
    private static void committed(Event event){
        try{
            ServerPlayer player=(ServerPlayer)call(event,"getPlayer");
            UUID id=(UUID)call(event,"getRecordId");
            Optional<?> view=(Optional<?>)call(event,"getRecordView");
            if(view.isEmpty())return;
            // The immutable crime is linked once, not copied as a second punishable Kingdom case.
            var target=(UUID)call(event,"getVictim");
            var victim=target==null?null:player.serverLevel().getEntity(target);
            var where=victim==null?player.blockPosition():victim.blockPosition();
            var town=KingdomCivicsData.get(player.getServer()).townAt(player.serverLevel(),where);
            if(town!=null)JusticeEvidenceData.get(player.getServer()).link(town.id(),id,player.getUUID(),
                    String.valueOf(call(event,"getCrimeType")));
        }catch(ReflectiveOperationException|RuntimeException failure){LogUtils.getLogger().warn("Kingdom Justice: MCA event unavailable",failure);}
    }
    public static boolean installed(){return ModList.get().isLoaded("mcacrime");}
    public static String status(ServerPlayer player){
        if(crime==null)return installed()?"MCA Crime: API недоступен":"MCA Crime не установлен";
        try{
            Optional<?> snap=(Optional<?>)crime.getMethod("snapshot",ServerPlayer.class).invoke(null,player);
            if(snap.isEmpty())return "MCA Crime: нет данных";
            Object s=snap.get();
            return "Карма: "+call(s,"karma")+" | Розыск: "+(Boolean.TRUE.equals(call(s,"wanted"))?"да":"нет")+" | Штраф: "+call(s,"outstandingFineTotal");
        }catch(ReflectiveOperationException|RuntimeException failure){return "MCA Crime: данные недоступны";}
    }
    public static boolean custody(ServerPlayer player){
        if(!installed())return false;
        if(crime==null)return true; // fail closed; do not add another custody system
        try{
            Optional<?> snap=(Optional<?>)crime.getMethod("snapshot",ServerPlayer.class).invoke(null,player);
            return snap.isEmpty()||Boolean.TRUE.equals(call(snap.get(),"jailed"))||Boolean.TRUE.equals(call(snap.get(),"captive"));
        }catch(ReflectiveOperationException|RuntimeException failure){return true;}
    }
    public static String reputation(ServerPlayer player){
        if(reputation==null)return "MCA Reputation: данные недоступны";
        try{
            var community=(Optional<?>)reputation.getMethod("resolveCommunity",net.minecraft.server.level.ServerLevel.class,net.minecraft.core.BlockPos.class,int.class)
                    .invoke(null,player.serverLevel(),player.blockPosition(),32);
            if(community.isEmpty())return "Репутация: община MCA не найдена";
            Object key=community.get();
            var score=(OptionalInt)reputation.getMethod("getScore",MinecraftServer.class,UUID.class,key.getClass()).invoke(null,player.getServer(),player.getUUID(),key);
            return score.isPresent()?"Репутация MCA: "+score.getAsInt():"Репутация MCA: нет записи";
        }catch(ReflectiveOperationException|RuntimeException failure){return "Репутация MCA: данные недоступны";}
    }
    public static String record(MinecraftServer server,UUID id){
        if(crime==null)return "MCA: реестр недоступен";
        try{
            Optional<?> result=(Optional<?>)crime.getMethod("record",MinecraftServer.class,UUID.class).invoke(null,server,id);
            if(result.isEmpty())return "MCA: запись недоступна";
            Object r=result.get();
            return "MCA: "+call(r,"crimeType")+"; статус "+call(r,"resolution")+"; свидетели "+call(r,"witnessIds")+"; штраф "+call(r,"fineAmount");
        }catch(ReflectiveOperationException|RuntimeException failure){return "MCA: запись недоступна";}
    }
}
