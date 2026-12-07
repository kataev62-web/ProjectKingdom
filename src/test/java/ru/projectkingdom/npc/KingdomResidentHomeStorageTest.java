package ru.projectkingdom.npc;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class KingdomResidentHomeStorageTest {
    @org.junit.jupiter.api.BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();net.minecraft.server.Bootstrap.bootStrap();
    }
    @Test void failedMealRestoresExactPhysicalStackAndSuccessfulMealRemovesExactlyOne() {
        var chest=new net.minecraft.world.SimpleContainer(1);
        var stack=new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.APPLE,3);
        stack.getOrCreateTag().putString("custody","resident");chest.setItem(0,stack.copy());
        assertFalse(KingdomResidentHomeStorage.consumeOne(chest,0,item->false));
        assertTrue(net.minecraft.world.item.ItemStack.matches(stack,chest.getItem(0)));
        assertTrue(KingdomResidentHomeStorage.consumeOne(chest,0,item->item.getCount()==1));
        assertEquals(2,chest.getItem(0).getCount());
        assertEquals("resident",chest.getItem(0).getTag().getString("custody"));
    }
    private static KingdomResidentHomeStorage.Binding binding(UUID npc,BlockPos chest) {
        return new KingdomResidentHomeStorage.Binding(npc,UUID.randomUUID(),"minecraft:overworld",BlockPos.ZERO,chest);
    }
    @Test void nbtRoundTripKeepsOwnerResidentBedAndChest() {
        var data=new KingdomResidentHomeStorage();var b=binding(UUID.randomUUID(),new BlockPos(2,0,0));
        assertTrue(data.bind(b));
        assertEquals(b,KingdomResidentHomeStorage.load(data.save(new CompoundTag())).binding(b.resident()));
    }
    @Test void differentResidentCannotStealChestAndRejectedUpdateKeepsPreviousBinding() {
        var data=new KingdomResidentHomeStorage();var a=binding(UUID.randomUUID(),new BlockPos(2,0,0));
        var b=binding(UUID.randomUUID(),new BlockPos(3,0,0));
        assertTrue(data.bind(a));assertTrue(data.bind(b));
        assertFalse(data.bind(new KingdomResidentHomeStorage.Binding(b.resident(),b.employer(),b.dimension(),b.bed(),a.chest())));
        assertEquals(b,data.binding(b.resident()));
    }
    @Test void malformedOldSaveDoesNotCreateInventedCoordinatesOrOwner() {
        var root=new CompoundTag();var rows=new ListTag();var bad=new CompoundTag();UUID id=UUID.randomUUID();
        bad.putUUID("Resident",id);bad.putString("Dimension","minecraft:overworld");rows.add(bad);root.put("Bindings",rows);
        assertNull(KingdomResidentHomeStorage.load(root).binding(id));
        assertFalse(new KingdomResidentHomeStorage().bind(binding(id,new BlockPos(9,0,0))));
    }
    @Test void enterpriseRolesAreNeverPersonalStorage() {
        assertFalse(KingdomResidentHomeStorage.enterpriseRole("не назначено"));
        for(String role:new String[]{"raw","finished","cashbox","managed","warehouse"})
            assertTrue(KingdomResidentHomeStorage.enterpriseRole(role));
    }
}
