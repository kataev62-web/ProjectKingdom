package ru.projectkingdom.validation;

import java.util.UUID;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.util.FakePlayerFactory;
import ru.projectkingdom.enterprise.*;
import ru.projectkingdom.npc.*;

/** Physical payment of an explicit pre-existing one-copper debt, not a production simulation. */
public final class PayrollRuntimeProbe {
    public static void run(ServerLevel level,KingdomNpcData.Worker worker,UUID owner) throws Exception {
        var firms=KingdomEnterpriseData.get(level.getServer());
        var firm=firms.create(owner,"Physical salary fixture",EnterpriseKind.MINE);
        require(firm!=null,"salary fixture enterprise");
        BlockPos core=new BlockPos(13,200,10),cash=new BlockPos(10,200,12);
        require(KingdomTerritories.get(level.getServer()).claim(level,core,owner),"salary fixture owned chunk");
        level.setBlock(core.below(),Blocks.STONE.defaultBlockState(),3);
        level.setBlock(cash.below(),Blocks.STONE.defaultBlockState(),3);
        level.setBlock(core,BuiltInRegistries.BLOCK.get(new ResourceLocation("kingdomnpc:mine_core")).defaultBlockState(),3);
        level.setBlock(cash,Blocks.CHEST.defaultBlockState(),3);
        ((EnterpriseCoreBlockEntity)level.getBlockEntity(core)).bind(firm.id(),owner,EnterpriseKind.MINE);
        firms.activateCore(owner,firm.id(),EnterpriseKind.MINE,level.dimension().location().toString(),core.asLong());
        require(firms.core(firm.id())!=null&&firms.core(firm.id()).active(),"salary active core");
        require(firms.bindStorage(owner,firm.id(),EnterpriseBindingRole.CASHBOX,level.dimension().location().toString(),cash),"salary physical cashbox binding");
        var actor=FakePlayerFactory.get(level,new GameProfile(owner,"SalaryFixtureOwner"));
        actor.setPos(12.5,200,12.5);
        actor.getInventory().add(new ItemStack(KingdomCurrency.COPPER.get(),12));
        require(firms.depositAtCore(actor,firm.id(),12),"12 actual coins deposited through production service");
        var cashbox=(net.minecraft.world.Container)level.getBlockEntity(cash);
        require(KingdomPhysicalCash.value(cashbox)==12 && firms.find(firm.id()).cash()==12,"funded physical reserve matches ledger");
        // A lawful old debt is the fixture input. Accrual itself has independent attendance/NBT tests.
        var root=new CompoundTag();var jobs=new ListTag();var job=new CompoundTag();
        job.putUUID("Firm",firm.id());job.putUUID("Worker",worker.entityId);job.putLong("Rate",24);
        job.putLong("Owed",1);job.putBoolean("Active",true);jobs.add(job);root.put("Jobs",jobs);
        var loader=KingdomEnterprisePayrollData.class.getDeclaredMethod("load",CompoundTag.class);loader.setAccessible(true);
        var payroll=(KingdomEnterprisePayrollData)loader.invoke(null,root);
        require(payroll.claimNpc(level.getServer(),worker),"NPC physically visits cashbox and receives existing debt");
        long purse=worker.wagePurse.stream().mapToLong(KingdomCurrency::value).sum();
        require(purse==1 && KingdomPhysicalCash.value(cashbox)==11 && firms.find(firm.id()).cash()==11,"12 coins conserved: cashbox11 purse1");
        require(payroll.contract(firm.id(),worker.entityId).owed()==0 && !payroll.claimNpc(level.getServer(),worker),"same debt cannot be paid twice");
        System.out.println("[NPC-RUNTIME] PASS physical salary: funded cashbox12 -> cashbox11 + NPC purse1; repeat rejected");
    }
    private static void require(boolean value,String reason){if(!value)throw new AssertionError(reason);}
}
