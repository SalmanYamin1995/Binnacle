package dev.binnacle.dashboard;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;

/**
 * Turns the textures in your own Minecraft client jar into one PNG per item.
 * Used to refresh the bundled icons, or to make your own set for BINNACLE_ICONS.
 */
public final class IconExtractor {
    private static final int SIZE = 64;
    private static final int GRASS = 0x7cbd6b;
    private static final int FOLIAGE = 0x48b518;
    private static final int LEATHER = 0xa06540;

    private final ZipFile jar;

    private IconExtractor(ZipFile jar) {
        this.jar = jar;
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            System.err.println("Usage: IconExtractor <minecraft client jar> <output folder>");
            System.exit(1);
        }
        System.out.println("Wrote " + extract(Path.of(args[0]), Path.of(args[1])) + " icons to " + args[1]);
    }

    /** Returns how many icons were written. Items without a plain texture are skipped. */
    static int extract(Path clientJar, Path out) throws IOException {
        Files.createDirectories(out);
        int written = 0;
        try (ZipFile zip = new ZipFile(clientJar.toFile())) {
            ZipEntry font = zip.getEntry("assets/minecraft/textures/font/ascii.png");
            if (font != null) {
                try (var in = zip.getInputStream(font)) {
                    Files.write(out.resolve("_font.png"), in.readAllBytes());
                }
            }
            var extractor = new IconExtractor(zip);
            String prefix = "assets/minecraft/items/";
            for (ZipEntry entry : zip.stream().toList()) {
                String name = entry.getName();
                if (!name.startsWith(prefix) || !name.endsWith(".json")) continue;
                String id = name.substring(prefix.length(), name.length() - ".json".length());
                if (!id.matches("[a-z0-9_]+")) continue;
                BufferedImage icon = extractor.icon(id);
                if (icon != null) {
                    ImageIO.write(icon, "png", out.resolve(id + ".png").toFile());
                    written++;
                }
            }
        }
        return written;
    }

    private BufferedImage icon(String id) throws IOException {
        JsonObject definition = json("items/" + id + ".json");
        String model = definition == null ? null : firstModel(definition);
        // "special" items are 3D models in game; their base texture is only a particle, so skip them.
        if (model == null || definition.toString().contains("\"minecraft:special\"")) return null;

        Map<String, String> textures = new HashMap<>();
        boolean cube = false;
        for (int depth = 0; model != null && depth < 20; depth++) {
            String path = strip(model);
            cube |= path.equals("block/cube") || path.equals("block/leaves");
            JsonObject json = json("models/" + path + ".json");
            if (json == null) break;
            if (json.has("textures")) {
                for (var texture : json.getAsJsonObject("textures").entrySet()) {
                    JsonElement value = texture.getValue();
                    String sprite = value.isJsonObject()
                            ? value.getAsJsonObject().get("sprite").getAsString() : value.getAsString();
                    textures.putIfAbsent(texture.getKey(), sprite); // children override parents
                }
            }
            model = json.has("parent") ? json.get("parent").getAsString() : null;
        }

        int tint = tint(id, definition.toString());
        if (textures.containsKey("layer0")) return flat(textures, tint);
        if (cube || id.equals("grass_block")) return cube(id, textures, tint);
        BufferedImage face = first(textures, "cross", "texture", "front", "side", "all", "top", "particle");
        return face == null ? null : scale(tinted(face, tint));
    }

    private BufferedImage flat(Map<String, String> textures, int tint) throws IOException {
        BufferedImage icon = null;
        for (int layer = 0; layer < 5; layer++) {
            BufferedImage image = first(textures, "layer" + layer);
            if (image == null) break;
            if (icon == null) {
                icon = scale(tinted(image, tint));
            } else {
                Graphics2D g = icon.createGraphics();
                g.drawImage(scale(image), 0, 0, null);
                g.dispose();
            }
        }
        return icon;
    }

    private BufferedImage cube(String id, Map<String, String> textures, int tint) throws IOException {
        BufferedImage top = first(textures, "top", "up", "end", "all", "particle");
        BufferedImage left = first(textures, "front", "north", "side", "all", "particle");
        BufferedImage right = first(textures, "side", "east", "all", "particle");
        if (top == null || left == null || right == null) return null;
        top = tinted(top, tint);
        if (!id.equals("grass_block")) { // only the top of a grass block is tinted
            left = tinted(left, tint);
            right = tinted(right, tint);
        }
        BufferedImage icon = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = icon.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        // Each face is a parallelogram given by its origin, the end of its top edge and of its left edge.
        face(g, top, 4, 16, 32, 2, 32, 30);
        face(g, shade(left, 0.8), 4, 16, 32, 30, 4, 48);
        face(g, shade(right, 0.6), 32, 30, 60, 16, 32, 62);
        g.dispose();
        return icon;
    }

    private static void face(Graphics2D g, BufferedImage texture,
            int ox, int oy, int ux, int uy, int vx, int vy) {
        double w = texture.getWidth(), h = texture.getHeight();
        g.drawImage(texture, new AffineTransform(
                (ux - ox) / w, (uy - oy) / w, (vx - ox) / h, (vy - oy) / h, ox, oy), null);
    }

    private BufferedImage first(Map<String, String> textures, String... keys) throws IOException {
        for (String key : keys) {
            String value = textures.get(key);
            for (int hop = 0; value != null && value.startsWith("#") && hop < 10; hop++) {
                value = textures.get(value.substring(1));
            }
            if (value == null || value.startsWith("#")) continue;
            ZipEntry entry = jar.getEntry("assets/minecraft/textures/" + strip(value) + ".png");
            if (entry == null) continue;
            try (var in = jar.getInputStream(entry)) {
                BufferedImage image = ImageIO.read(in);
                if (image == null) continue;
                int side = Math.min(image.getWidth(), image.getHeight()); // first frame of animations
                BufferedImage copy = new BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = copy.createGraphics();
                g.drawImage(image, 0, 0, null);
                g.dispose();
                return copy;
            }
        }
        return null;
    }

    private JsonObject json(String path) throws IOException {
        ZipEntry entry = jar.getEntry("assets/minecraft/" + path);
        if (entry == null) return null;
        try (var reader = new InputStreamReader(jar.getInputStream(entry), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    // Item definitions nest their models inside conditions; take the first one listed.
    private static String firstModel(JsonElement element) {
        if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                String found = firstModel(child);
                if (found != null) return found;
            }
        } else if (element.isJsonObject()) {
            for (var child : element.getAsJsonObject().entrySet()) {
                JsonElement value = child.getValue();
                boolean named = child.getKey().equals("model") || child.getKey().equals("base");
                if (named && value.isJsonPrimitive()) return value.getAsString();
                String found = firstModel(value);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static int tint(String id, String definition) {
        if (definition.contains("minecraft:grass")) return GRASS;
        if (id.endsWith("leaves") || id.equals("vine")) {
            return definition.contains("tints") ? FOLIAGE : 0xffffff;
        }
        if (id.startsWith("leather_") && definition.contains("minecraft:dye")) return LEATHER;
        return 0xffffff;
    }

    private static BufferedImage tinted(BufferedImage source, int rgb) {
        return multiply(source, (rgb >> 16 & 255) / 255.0, (rgb >> 8 & 255) / 255.0, (rgb & 255) / 255.0);
    }

    private static BufferedImage shade(BufferedImage source, double light) {
        return multiply(source, light, light, light);
    }

    private static BufferedImage multiply(BufferedImage source, double r, double g, double b) {
        BufferedImage out = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < source.getWidth(); x++) {
            for (int y = 0; y < source.getHeight(); y++) {
                int argb = source.getRGB(x, y);
                out.setRGB(x, y, argb & 0xff000000
                        | (int) ((argb >> 16 & 255) * r) << 16
                        | (int) ((argb >> 8 & 255) * g) << 8
                        | (int) ((argb & 255) * b));
            }
        }
        return out;
    }

    private static BufferedImage scale(BufferedImage source) {
        BufferedImage out = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(source, 0, 0, SIZE, SIZE, null);
        g.dispose();
        return out;
    }

    private static String strip(String id) {
        return id.substring(id.indexOf(':') + 1);
    }
}
