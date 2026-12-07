package ru.projectkingdom.network;

import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KingdomMcaEmploymentPacketsTest {
    @Test void companyChoicePreservesResidentAndCompanyIdentities() {
        var choice=new KingdomMcaEmploymentChoicesPacket(UUID.randomUUID(),"Житель",
            List.of(new KingdomMcaEmploymentChoicesPacket.Choice(UUID.randomUUID(),"Шахта", "miner")));
        var b=new FriendlyByteBuf(Unpooled.buffer());
        try {
            KingdomMcaEmploymentChoicesPacket.encode(choice,b);
            assertEquals(choice,KingdomMcaEmploymentChoicesPacket.decode(b));
        } finally {b.release();}
    }
    @Test void choiceDecoderRejectsUnboundedCompanyAllocation() {
        var b=new FriendlyByteBuf(Unpooled.buffer());
        try {
            b.writeUUID(UUID.randomUUID());b.writeUtf("Житель");b.writeVarInt(129);
            assertThrows(IllegalArgumentException.class,()->KingdomMcaEmploymentChoicesPacket.decode(b));
        } finally {b.release();}
    }
    @Test void hireCarriesCopperPerDayWithoutUnitConversion() {
        var request=new KingdomMcaHireResidentPacket(UUID.randomUUID(),UUID.randomUUID(),175);
        var b=new FriendlyByteBuf(Unpooled.buffer());
        try {
            KingdomMcaHireResidentPacket.encode(request,b);
            assertEquals(request,KingdomMcaHireResidentPacket.decode(b));
        } finally {b.release();}
    }
}
