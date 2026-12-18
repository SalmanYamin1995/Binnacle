package dev.binnacle.dashboard;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import dev.binnacle.protocol.MapChunk;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;

/** Terrain as 512x512 region images (one pixel per block), plus which players have been near each chunk. */
public final class MapStore {
    private static final int REGION = 512;

    private final Path dir;
    private final Gson gson = new Gson();
    private final Map<String, BufferedImage> regions = new HashMap<>(); // "world/x.z"
    private final Set<String> dirty = new HashSet<>();
    private final Map<String, Set<String>> seen = new HashMap<>();      // "uuid/world" -> "cx.cz"
    private boolean seenDirty;

    public MapStore(Path dir) {
        this.dir = dir;
        Path file = dir.resolve("seen.json");
        if (!Files.exists(file)) return;
        try {
            Map<String, Set<String>> saved = gson.fromJson(Files.readString(file),
                    new TypeToken<Map<String, Set<String>>>() {}.getType());
            if (saved != null) seen.putAll(saved);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public synchronized void put(MapChunk chunk) {
        String world = safe(chunk.world());
        String key = world + "/" + Math.floorDiv(chunk.x(), 32) + "." + Math.floorDiv(chunk.z(), 32);
        BufferedImage image = region(key);
        if (image == null) {
            image = new BufferedImage(REGION, REGION, BufferedImage.TYPE_INT_ARGB);
            regions.put(key, image);
        }
        image.setRGB(Math.floorMod(chunk.x(), 32) * 16, Math.floorMod(chunk.z(), 32) * 16, 16, 16,
                chunk.colors(), 0, 16);
        dirty.add(key);
        for (String viewer : chunk.viewers()) {
            seenDirty |= seen.computeIfAbsent(viewer + "/" + world, k -> new HashSet<>())
                    .add(chunk.x() + "." + chunk.z());
        }
    }

    /** A region as PNG, limited to what any of viewers has been near (null means everything), or null if empty. */
    public synchronized byte[] render(String worldName, int rx, int rz, Set<String> viewers) {
        String world = safe(worldName);
        BufferedImage image = region(world + "/" + rx + "." + rz);
        if (image == null) return null;
        if (viewers != null) {
            Set<String> chunks = new HashSet<>();
            for (String viewer : viewers) chunks.addAll(seen.getOrDefault(viewer + "/" + world, Set.of()));
            BufferedImage part = new BufferedImage(REGION, REGION, BufferedImage.TYPE_INT_ARGB);
            boolean any = false;
            int[] pixels = new int[256];
            for (int x = 0; x < 32; x++) {
                for (int z = 0; z < 32; z++) {
                    if (!chunks.contains((rx * 32 + x) + "." + (rz * 32 + z))) continue;
                    image.getRGB(x * 16, z * 16, 16, 16, pixels, 0, 16);
                    part.setRGB(x * 16, z * 16, 16, 16, pixels, 0, 16);
                    any = true;
                }
            }
            if (!any) return null;
            image = part;
        }
        return png(image);
    }

    public synchronized void save() {
        for (String key : dirty) {
            Files2.replace(dir.resolve(key + ".png"), png(regions.get(key)));
        }
        dirty.clear();
        if (seenDirty) {
            Files2.replace(dir.resolve("seen.json"), gson.toJson(seen).getBytes(StandardCharsets.UTF_8));
            seenDirty = false;
        }
    }

    private BufferedImage region(String key) {
        BufferedImage image = regions.get(key);
        Path file = dir.resolve(key + ".png");
        if (image != null || !Files.isRegularFile(file)) return image;
        try {
            BufferedImage read = ImageIO.read(file.toFile());
            if (read == null) return null;
            image = new BufferedImage(REGION, REGION, BufferedImage.TYPE_INT_ARGB);
            image.createGraphics().drawImage(read, 0, 0, null);
            regions.put(key, image);
            return image;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // World names become folder names.
    private static String safe(String world) {
        return world.replaceAll("[^A-Za-z0-9_-]", "_");
    }

    private static byte[] png(BufferedImage image) {
        try {
            var out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
