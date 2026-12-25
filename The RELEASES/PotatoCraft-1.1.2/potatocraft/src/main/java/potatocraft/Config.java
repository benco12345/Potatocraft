package potatocraft;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/** Settings saved in potatocraft.properties next to where the game is started. */
public final class Config {
    private static Path file;

    /**
     * potatocraft.properties lives in the PotatoCraft folder: next to the jar, or in the project
     * folder when the jar is still in target/ after "mvn package".
     */
    public static synchronized Path file() {
        if (file != null) return file;
        Path dir = Paths.get("").toAbsolutePath();
        try {
            Path loc = Paths.get(Config.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (Files.isRegularFile(loc)) {
                dir = loc.getParent();
                if (dir.getFileName() != null && dir.getFileName().toString().equals("target")
                        && dir.getParent() != null && Files.exists(dir.getParent().resolve("pom.xml"))) {
                    dir = dir.getParent();
                }
            }
        } catch (Exception ignored) {
        }
        file = dir.resolve("potatocraft.properties");
        return file;
    }

    public String host = "localhost";
    public int port = 25565;
    public String username = "Player";
    public String reports = "";
    public int renderDistance = 6;
    public float chunksPerTick = 6f;
    public float sensitivity = 0.15f;
    public float fov = 70f;
    public int protocol = 777; // Minecraft Java Edition 26.3
    /** Download other players' skins from Mojang's skin server (textures.minecraft.net only). */
    public boolean downloadSkins = true;
    /** 0 = automatic, 1 small, 2 normal, 3 large. */
    public int guiScale = 0;
    public boolean vsync = true;
    /** Frame cap when VSync is off; 0 = unlimited. */
    public int maxFps = 60;
    public boolean fog = true;
    public boolean showInfo = true;
    /** Block textures on (Minecraft look) or flat colours (fastest). */
    public boolean textures = true;
    /** 0 = off (fastest), 1 = fast (real light, no soft shadows), 2 = smooth (Minecraft-like). */
    public int lighting = 2;
    public boolean clouds = true;
    /** Server resource packs: 0 = say yes (not downloaded, avoids kicks), 1 = decline. */
    public int resourcePacks = 0;
    /** Not saved: set by --server and --name on the command line to join straight away. */
    public transient boolean autoJoin;
    /** Saved servers: {name, address}. */
    public java.util.List<String[]> servers = new java.util.ArrayList<>(java.util.List.of(new String[][]{{"My server", "localhost"}}));
    /** Key bindings (GLFW key codes), indexed by the constants in potatocraft.ui.Keys. */
    public int[] keys = potatocraft.ui.Keys.defaults();

    public static Config load() {
        Config c = new Config();
        if (!Files.exists(file())) return c;
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(file(), StandardCharsets.UTF_8)) {
            p.load(r);
        } catch (IOException e) {
            return c;
        }
        c.host = p.getProperty("host", c.host);
        c.port = intOr(p.getProperty("port"), c.port);
        c.username = p.getProperty("username", c.username);
        c.reports = p.getProperty("reports", c.reports);
        c.renderDistance = intOr(p.getProperty("renderDistance"), c.renderDistance);
        c.chunksPerTick = floatOr(p.getProperty("chunksPerTick"), c.chunksPerTick);
        c.sensitivity = floatOr(p.getProperty("mouseSensitivity"), c.sensitivity);
        c.fov = floatOr(p.getProperty("fov"), c.fov);
        c.protocol = intOr(p.getProperty("protocol"), c.protocol);
        c.downloadSkins = !"false".equalsIgnoreCase(p.getProperty("downloadSkins", "true").trim());
        c.guiScale = Math.max(0, Math.min(3, intOr(p.getProperty("guiScale"), c.guiScale)));
        c.vsync = !"false".equalsIgnoreCase(p.getProperty("vsync", "true").trim());
        c.maxFps = Math.max(0, intOr(p.getProperty("maxFps"), c.maxFps));
        c.fog = !"false".equalsIgnoreCase(p.getProperty("fog", "true").trim());
        c.showInfo = !"false".equalsIgnoreCase(p.getProperty("showInfo", "true").trim());
        c.textures = !"false".equalsIgnoreCase(p.getProperty("textures", "true").trim());
        c.lighting = Math.max(0, Math.min(2, intOr(p.getProperty("lighting"), c.lighting)));
        c.clouds = !"false".equalsIgnoreCase(p.getProperty("clouds", "true").trim());
        c.resourcePacks = Math.max(0, Math.min(1, intOr(p.getProperty("resourcePacks"), c.resourcePacks)));
        int count = intOr(p.getProperty("servers.count"), -1);
        if (count >= 0) {
            c.servers.clear();
            for (int i = 0; i < count; i++) {
                String name = p.getProperty("server." + i + ".name"), addr = p.getProperty("server." + i + ".address");
                if (addr != null && !addr.isBlank()) c.servers.add(new String[]{name == null || name.isBlank() ? addr : name, addr});
            }
        }
        for (int i = 0; i < potatocraft.ui.Keys.count(); i++) {
            c.keys[i] = intOr(p.getProperty("key." + potatocraft.ui.Keys.ID[i]), c.keys[i]);
        }
        return c;
    }

    public void save() {
        Properties p = new Properties();
        p.setProperty("host", host);
        p.setProperty("port", Integer.toString(port));
        p.setProperty("username", username);
        p.setProperty("reports", reports);
        p.setProperty("renderDistance", Integer.toString(renderDistance));
        p.setProperty("chunksPerTick", Float.toString(chunksPerTick));
        p.setProperty("mouseSensitivity", Float.toString(sensitivity));
        p.setProperty("fov", Float.toString(fov));
        p.setProperty("protocol", Integer.toString(protocol));
        p.setProperty("downloadSkins", Boolean.toString(downloadSkins));
        p.setProperty("guiScale", Integer.toString(guiScale));
        p.setProperty("vsync", Boolean.toString(vsync));
        p.setProperty("maxFps", Integer.toString(maxFps));
        p.setProperty("fog", Boolean.toString(fog));
        p.setProperty("showInfo", Boolean.toString(showInfo));
        p.setProperty("textures", Boolean.toString(textures));
        p.setProperty("lighting", Integer.toString(lighting));
        p.setProperty("clouds", Boolean.toString(clouds));
        p.setProperty("resourcePacks", Integer.toString(resourcePacks));
        p.setProperty("servers.count", Integer.toString(servers.size()));
        for (int i = 0; i < servers.size(); i++) {
            p.setProperty("server." + i + ".name", servers.get(i)[0]);
            p.setProperty("server." + i + ".address", servers.get(i)[1]);
        }
        for (int i = 0; i < potatocraft.ui.Keys.count(); i++) {
            p.setProperty("key." + potatocraft.ui.Keys.ID[i], Integer.toString(keys[i])); // GLFW key code
        }
        try (Writer w = Files.newBufferedWriter(file(), StandardCharsets.UTF_8)) {
            p.store(w, "PotatoCraft " + Game.VERSION + " settings");
        } catch (IOException e) {
            System.err.println("Could not save settings to " + file() + ": " + e.getMessage());
        }
    }

    /** Accepts "host" or "host:port" from the address box or the command line. */
    public void setAddress(String addr) {
        addr = addr.trim();
        int colon = addr.lastIndexOf(':');
        if (colon > 0 && addr.indexOf(':') == colon) {
            host = addr.substring(0, colon);
            port = intOr(addr.substring(colon + 1), 25565);
        } else if (!addr.isEmpty()) {
            host = addr;
            port = 25565;
        }
    }

    /** Optional folder with your own packets.json / blocks.json. Returns null when not set. */
    public Path reportsDir() {
        if (reports == null || reports.isBlank()) return null;
        Path p = Paths.get(reports.trim());
        if (Files.exists(p.resolve("packets.json"))) return p;
        Path nested = p.resolve("generated").resolve("reports");
        if (Files.exists(nested.resolve("packets.json"))) return nested;
        return p;
    }

    static int intOr(String s, int d) {
        try { return s == null ? d : Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return d; }
    }

    static float floatOr(String s, float d) {
        try { return s == null ? d : Float.parseFloat(s.trim()); } catch (NumberFormatException e) { return d; }
    }
}
