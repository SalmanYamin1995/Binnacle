package dev.binnacle.dashboard;

import static org.junit.jupiter.api.Assertions.*;

import dev.binnacle.protocol.MapChunk;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MapStoreTest {
    @TempDir Path dir;

    static MapChunk chunk(int x, int z, int argb, String viewer) {
        int[] colors = new int[256];
        Arrays.fill(colors, argb);
        return new MapChunk("world", x, z, colors, List.of(viewer));
    }

    static int pixel(byte[] png, int x, int y) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(png)).getRGB(x, y);
    }

    @Test void viewersSeeOnlyWhatTheyHaveBeenNear() throws IOException {
        var map = new MapStore(dir);
        map.put(chunk(0, 0, 0xffff0000, "a"));
        map.put(chunk(1, 0, 0xff00ff00, "b"));
        assertEquals(0xffff0000, pixel(map.render("world", 0, 0, java.util.Set.of("a")), 0, 0));
        assertEquals(0, pixel(map.render("world", 0, 0, java.util.Set.of("a")), 16, 0) >>> 24);
        assertEquals(0xff00ff00, pixel(map.render("world", 0, 0, null), 16, 0));
    }

    @Test void negativeChunksLandInTheRightRegion() throws IOException {
        var map = new MapStore(dir);
        map.put(chunk(-1, -1, 0xff0000ff, "a"));
        assertEquals(0xff0000ff, pixel(map.render("world", -1, -1, java.util.Set.of("a")), 511, 511));
    }

    @Test void survivesRestartAndIgnoresHostileWorldNames() throws IOException {
        var map = new MapStore(dir.resolve("map"));
        map.put(chunk(0, 0, 0xffff0000, "a"));
        map.save();
        assertEquals(0xffff0000, pixel(new MapStore(dir.resolve("map")).render("world", 0, 0, java.util.Set.of("a")), 0, 0));
        assertNull(map.render("../..", 0, 0, null));
    }
}
