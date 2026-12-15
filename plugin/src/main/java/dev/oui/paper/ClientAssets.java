package dev.oui.paper;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import java.util.zip.ZipFile;

/**
 * Textures from the official Minecraft client jar: the bitmap font and item icons, so the map
 * screens look like the game itself. The server has no textures, so the jar matching the server
 * version is fetched once from Mojang's download servers (the same files the launcher uses) and
 * cached in the plugin folder. Without it the screens still work, with a system font and plain
 * icon placeholders.
 */
final class ClientAssets {

    private static final String MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";

    private final Logger log;
    private volatile ZipFile jar;
    private final Map<String, BufferedImage> textures = new ConcurrentHashMap<>();
    private static final BufferedImage MISSING = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);

    ClientAssets(Logger log) {
        this.log = log;
    }

    boolean ready() { return jar != null; }

    /** Opens the cached jar, or downloads it first (blocking: call off the main thread). */
    void load(Path cacheDir, String version, boolean download) {
        try {
            Path file = cacheDir.resolve("client-" + version + ".jar");
            if (!Files.isRegularFile(file)) {
                if (!download) { log.info("no client jar cached for " + version + "; map screens use a system font"); return; }
                fetch(version, file);
            }
            jar = new ZipFile(file.toFile());
            textures.clear();
        } catch (IOException | RuntimeException e) {
            log.warning("cannot load client textures for " + version + " (" + e + "); map screens use a system font");
        }
    }

    private void fetch(String version, Path file) throws IOException {
        HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
        JsonObject manifest = json(http, MANIFEST);
        String url = null;
        for (JsonElement v : manifest.getAsJsonArray("versions")) {
            if (v.getAsJsonObject().get("id").getAsString().equals(version)) url = v.getAsJsonObject().get("url").getAsString();
        }
        if (url == null) throw new IOException("version " + version + " is not in Mojang's manifest");
        JsonObject client = json(http, url).getAsJsonObject("downloads").getAsJsonObject("client");
        log.info("downloading the Minecraft " + version + " client jar for fonts and item icons (" + client.get("size").getAsLong() / 1024 / 1024 + " MB, once)");
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".part");
        try {
            http.send(HttpRequest.newBuilder(URI.create(client.get("url").getAsString())).build(), HttpResponse.BodyHandlers.ofFile(tmp));
            String sha1 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(Files.readAllBytes(tmp)));
            if (!sha1.equals(client.get("sha1").getAsString())) throw new IOException("checksum mismatch");
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static JsonObject json(HttpClient http, String url) throws IOException {
        try {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) throw new IOException(r.statusCode() + " " + url);
            return JsonParser.parseString(r.body()).getAsJsonObject();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }

    /** A texture by resource path, e.g. "item/diamond" or "font/ascii"; null if missing. */
    BufferedImage texture(String path) {
        ZipFile z = jar;
        if (z == null) return null;
        BufferedImage img = textures.computeIfAbsent(path, p -> {
            try {
                var entry = z.getEntry("assets/minecraft/textures/" + p + ".png");
                if (entry == null) return MISSING;
                try (InputStream in = z.getInputStream(entry)) {
                    BufferedImage raw = ImageIO.read(in);
                    BufferedImage argb = new BufferedImage(raw.getWidth(), raw.getHeight(), BufferedImage.TYPE_INT_ARGB);
                    argb.getGraphics().drawImage(raw, 0, 0, null);
                    return argb;
                }
            } catch (IOException e) {
                return MISSING;
            }
        });
        return img == MISSING ? null : img;
    }

    /** A JSON file under assets/minecraft, e.g. "font/include/default.json"; null if missing. */
    JsonObject json(String path) {
        ZipFile z = jar;
        if (z == null) return null;
        try {
            var entry = z.getEntry("assets/minecraft/" + path);
            if (entry == null) return null;
            try (var r = new InputStreamReader(z.getInputStream(entry), StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(r).getAsJsonObject();
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * A 16x16 icon for an item id: the item texture, else a block face (for block items such as
     * oak_log whose inventory icon is a 3D model), else null. Animated textures use their first frame.
     */
    BufferedImage icon(String id) {
        String[] tries = {"item/" + id, "block/" + id, "block/" + id + "_side", "block/" + id + "_front", "block/" + id + "_top",
            "item/" + id + "_00", "block/" + id.replace("_block", ""), "block/" + id.replaceAll("s$", "")};
        for (String t : tries) {
            BufferedImage img = texture(t);
            if (img != null) return img.getHeight() > img.getWidth() ? img.getSubimage(0, 0, img.getWidth(), img.getWidth()) : img;
        }
        return null;
    }

    static JsonArray array(JsonObject o, String key) {
        return o != null && o.get(key) instanceof JsonArray a ? a : new JsonArray();
    }
}
