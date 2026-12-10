package ru.projectkingdom.economy;

import static org.junit.jupiter.api.Assertions.*;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

final class EconomyResourceTest {
    @Test void fourOriginalItemTexturesArePackagedAtSixteenPixels() throws Exception {
        for (String id : new String[]{"copper_coin", "silver_coin", "gold_coin", "wallet"}) {
            String path = "/assets/kingdomnpc/textures/item/" + id + ".png";
            try (InputStream stream = getClass().getResourceAsStream(path)) {
                assertNotNull(stream, path);
                BufferedImage image = ImageIO.read(stream);
                assertEquals(16, image.getWidth(), path);
                assertEquals(16, image.getHeight(), path);
            }
            String model = resource("/assets/kingdomnpc/models/item/" + id + ".json");
            assertTrue(model.contains("kingdomnpc:item/" + id), id + " must use its own texture");
        }
    }

    @Test void readableFontIsScopedAndLicensed() throws Exception {
        String font = resource("/assets/kingdomnpc/font/readable.json");
        assertTrue(font.contains("\"file\": \"kingdomnpc:dejavu_sans.ttf\""),
                "the ttf provider resolves the file as <namespace>:font/<path>");
        assertFalse(font.contains("kingdomnpc:font/"),
                "the font file must not be addressed with the font directory twice");
        assertNotNull(getClass().getResourceAsStream("/assets/kingdomnpc/font/dejavu_sans.ttf"));
        assertNotNull(getClass().getResourceAsStream("/licenses/DejaVu-Fonts-LICENSE.txt"));
        assertTrue(Files.notExists(Path.of("src/main/resources/assets/minecraft/font/default.json")),
                "the mod must not replace Minecraft's global default font");
    }

    @Test void readableComponentsUseMinecraftFallbackFontForCyrillic() {
        var defaultFont=new net.minecraft.resources.ResourceLocation("minecraft","default");
        assertEquals(defaultFont,ru.projectkingdom.core.KingdomFonts.readable("Пекарня").getStyle().getFont(),
                "Project Kingdom must not force the client-rejected custom font");
        assertEquals(defaultFont,ru.projectkingdom.core.KingdomFonts.readable(
                net.minecraft.network.chat.Component.literal("Книга игрока")).getStyle().getFont());
    }

    private String resource(String path) throws Exception {
        try (InputStream stream = getClass().getResourceAsStream(path)) {
            assertNotNull(stream, path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
