package dev.binnacle.dashboard;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IconExtractorTest {
    @TempDir Path dir;

    static byte[] png(int w, int h, int argb) throws IOException {
        var image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < w; x++) for (int y = 0; y < h; y++) image.setRGB(x, y, y < w ? argb : 0xff0000ff);
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    static void put(ZipOutputStream zip, String name, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry("assets/minecraft/" + name));
        zip.write(data);
    }

    static void item(ZipOutputStream zip, String id, String model) throws IOException {
        put(zip, "items/" + id + ".json",
                ("{\"model\":{\"type\":\"minecraft:model\",\"model\":\"minecraft:" + model + "\"}}").getBytes());
    }

    Path extract() throws IOException {
        Path jar = dir.resolve("client.jar");
        try (var zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            item(zip, "gem", "item/gem");
            put(zip, "models/item/gem.json", "{\"textures\":{\"layer0\":\"minecraft:item/gem\"}}".getBytes());
            put(zip, "textures/item/gem.png", png(16, 32, 0xff00ff00)); // animated: two frames
            item(zip, "cube", "block/cube_thing");
            put(zip, "models/block/cube.json", "{}".getBytes());
            put(zip, "models/block/cube_thing.json",
                    "{\"parent\":\"block/cube\",\"textures\":{\"all\":\"block/thing\",\"up\":\"#all\"}}".getBytes());
            put(zip, "textures/block/thing.png", png(16, 16, 0xffff0000));
            item(zip, "broken", "item/nothing");
            put(zip, "items/shield.json",
                    "{\"model\":{\"type\":\"minecraft:special\",\"base\":\"minecraft:item/gem\"}}".getBytes());
        }
        Path out = dir.resolve("icons");
        assertEquals(2, IconExtractor.extract(jar, out));
        return out;
    }

    @Test void flatItemUsesTheFirstAnimationFrame() throws IOException {
        var icon = ImageIO.read(extract().resolve("gem.png").toFile());
        assertEquals(64, icon.getHeight());
        assertEquals(0xff00ff00, icon.getRGB(32, 60));
    }

    @Test void cubeIsDrawnIsometricallyWithShadedSides() throws IOException {
        var icon = ImageIO.read(extract().resolve("cube.png").toFile());
        assertEquals(0, icon.getRGB(1, 1) >>> 24);       // corner is empty
        assertEquals(0xffff0000, icon.getRGB(32, 16));   // top at full brightness
        assertTrue((icon.getRGB(18, 40) >> 16 & 255) < 255);
        assertTrue((icon.getRGB(46, 40) >> 16 & 255) < (icon.getRGB(18, 40) >> 16 & 255));
    }

    @Test void unresolvableItemsAreSkipped() throws IOException {
        var out = extract();
        assertFalse(Files.exists(out.resolve("broken.png")));
        assertFalse(Files.exists(out.resolve("shield.png"))); // drawn as a 3D model in game
    }
}
