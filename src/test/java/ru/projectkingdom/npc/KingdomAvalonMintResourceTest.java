package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * The mint of Avalon is a real block of the world (task #09, §3).
 *
 * <p>The block, its item, its model and its name must exist, otherwise the server
 * starts with a missing texture and the administration cannot place the mint.
 */
final class KingdomAvalonMintResourceTest {

    @org.junit.jupiter.api.BeforeAll
    static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private String resource(String path) throws Exception {
        try (InputStream stream = getClass().getResourceAsStream(path)) {
            assertNotNull(stream, path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test void theMintBlockHasItsModelAndState() throws Exception {
        String state = resource("/assets/kingdomnpc/blockstates/avalon_mint.json");
        assertTrue(state.contains("kingdomnpc:block/avalon_mint"),
                "the blockstate of the mint must point at its own model");
        String model = resource("/assets/kingdomnpc/models/block/avalon_mint.json");
        assertTrue(model.contains("\"parent\""), "the model of the mint needs a parent");
        assertTrue(model.contains("minecraft:block/"), "the model of the mint needs a texture");
    }

    @Test void theMintBlockHasAName() throws Exception {
        String russian = resource("/assets/kingdomnpc/lang/ru_ru.json");
        assertTrue(russian.contains("block.kingdomnpc.avalon_mint"),
                "the mint needs a Russian name");
        String english = resource("/assets/kingdomnpc/lang/en_us.json");
        assertTrue(english.contains("block.kingdomnpc.avalon_mint"),
                "the mint needs an English name");
    }

    @Test void theMintIsRegisteredAsABlock() {
        assertNotNull(KingdomAvalonMintBlock.MINT, "блок монетного двора не зарегистрирован");
        assertNotNull(KingdomAvalonMintBlock.MINT_ITEM, "предмет монетного двора не зарегистрирован");
        assertEquals("kingdomnpc:avalon_mint", KingdomAvalonMintBlock.MINT.getId().toString(),
                "блок монетного двора должен лежать в реестре мода");
    }
}
