package potatocraft.render;

import org.lwjgl.BufferUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.*;

import static org.lwjgl.opengl.GL11.*;

/**
 * Downloads player skins in the background and turns them into OpenGL textures.
 * For safety it only ever downloads from Mojang's skin server (textures.minecraft.net);
 * any other address the server sends is ignored, and the player gets the default look.
 */
public final class SkinManager {
    private static final String ALLOWED_HOST = "textures.minecraft.net";

    private static final class Loaded {
        final String url;
        final ByteBuffer rgba;
        final int w, h;
        Loaded(String url, ByteBuffer rgba, int w, int h) { this.url = url; this.rgba = rgba; this.w = w; this.h = h; }
    }

    /** Texture id per URL: 0 = loading, -1 = failed / not allowed. */
    private final Map<String, Integer> textures = new ConcurrentHashMap<>();
    private final Map<String, Integer> heights = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<Loaded> ready = new ConcurrentLinkedQueue<>();
    private final ExecutorService pool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "skins");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private volatile boolean enabled;

    public SkinManager(boolean enabled) { this.enabled = enabled; }

    /** Turning downloads off hides skins straight away; turning them on loads them again. */
    public void setEnabled(boolean on) {
        enabled = on;
        if (on) textures.values().removeIf(v -> v != null && v < 0);
    }

    /** Returns a GL texture id, or 0 when there is no skin (yet). Call on the render thread. */
    public int texture(String url) {
        if (!enabled || url == null) return 0;
        Integer t = textures.get(url);
        if (t == null) {
            textures.put(url, 0);
            request(url);
            return 0;
        }
        return Math.max(t, 0);
    }

    /** 64 for modern skins, 32 for old 64x32 ones. */
    public int heightOf(String url) {
        Integer h = heights.get(url);
        return h == null ? 64 : h;
    }

    private void request(String url) {
        String https;
        try {
            URI u = URI.create(url);
            if (!ALLOWED_HOST.equalsIgnoreCase(u.getHost())) { textures.put(url, -1); return; }
            https = "https://" + ALLOWED_HOST + u.getRawPath();
        } catch (Exception e) {
            textures.put(url, -1);
            return;
        }
        pool.execute(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(https).openConnection();
                c.setConnectTimeout(5000);
                c.setReadTimeout(5000);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("User-Agent", "PotatoCraft");
                if (c.getResponseCode() != 200 || c.getContentLengthLong() > 200_000) throw new Exception("HTTP " + c.getResponseCode());
                BufferedImage img;
                try (InputStream in = c.getInputStream()) { img = ImageIO.read(in); }
                if (img == null || img.getWidth() != 64 || (img.getHeight() != 64 && img.getHeight() != 32)) throw new Exception("not a skin");
                int w = img.getWidth(), h = img.getHeight();
                ByteBuffer buf = BufferUtils.createByteBuffer(w * h * 4);
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        int argb = img.getRGB(x, y);
                        buf.put((byte) (argb >> 16)).put((byte) (argb >> 8)).put((byte) argb).put((byte) (argb >>> 24));
                    }
                }
                buf.flip();
                ready.add(new Loaded(url, buf, w, h));
            } catch (Exception e) {
                textures.put(url, -1);
                System.err.println("[skins] could not load skin: " + e.getMessage());
            }
        });
    }

    /** Uploads downloaded skins. Call on the render thread. */
    public void upload() {
        Loaded l;
        while ((l = ready.poll()) != null) {
            int id = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, id);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, l.w, l.h, 0, GL_RGBA, GL_UNSIGNED_BYTE, l.rgba);
            glBindTexture(GL_TEXTURE_2D, 0);
            heights.put(l.url, l.h);
            textures.put(l.url, id);
        }
    }

    public void shutdown() { pool.shutdownNow(); }
}
