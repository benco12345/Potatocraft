package potatocraft.net;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Packet ids. Normally the table built into the jar (Minecraft Java 26.x) is used.
 * A packets.json report you made yourself can optionally override it.
 */
public final class PacketIds {
    private final Map<String, Integer> byName = new HashMap<>();
    private final Map<String, String> byId = new HashMap<>();

    public static PacketIds loadBuiltin() throws IOException {
        java.io.InputStream in = PacketIds.class.getResourceAsStream("/potatocraft/packets.json");
        if (in == null) throw new IOException("Built-in packet table is missing from the jar");
        try (Reader r = new java.io.InputStreamReader(in, StandardCharsets.UTF_8)) {
            return parse(r);
        }
    }

    public static PacketIds load(Path file) throws IOException {
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return parse(r);
        }
    }

    private static PacketIds parse(Reader r) throws IOException {
        PacketIds ids = new PacketIds();
        JsonObject root = JsonParser.parseReader(r).getAsJsonObject();
        for (String phase : root.keySet()) {
            JsonObject dirs = root.getAsJsonObject(phase);
            for (String dir : dirs.keySet()) {
                JsonObject packets = dirs.getAsJsonObject(dir);
                for (Map.Entry<String, JsonElement> e : packets.entrySet()) {
                    String name = strip(e.getKey());
                    int id = e.getValue().getAsJsonObject().get("protocol_id").getAsInt();
                    String p = phase.toLowerCase();
                    String d = dir.toLowerCase();
                    ids.byName.put(p + "/" + d + "/" + name, id);
                    ids.byId.put(p + "/" + d + "/" + id, name);
                }
            }
        }
        if (ids.byName.isEmpty()) throw new IOException("packets.json has no packets");
        return ids;
    }

    private static String strip(String s) {
        return s.startsWith("minecraft:") ? s.substring(10) : s;
    }

    /** Returns the id, or -1 when this server version doesn't have that packet. */
    public int id(String phase, String dir, String name) {
        Integer i = byName.get(phase + "/" + dir + "/" + name);
        return i == null ? -1 : i;
    }

    public String name(String phase, String dir, int id) {
        String n = byId.get(phase + "/" + dir + "/" + id);
        return n == null ? "unknown_" + id : n;
    }
}
