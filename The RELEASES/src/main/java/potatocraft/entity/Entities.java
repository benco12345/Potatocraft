package potatocraft.entity;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Other players in the world. The network thread writes, the render thread reads.
 * Only players are tracked (type id 159 in 26.3) to keep things light.
 */
public final class Entities {
    public static final int PLAYER_TYPE_26_3 = 159;

    /** Tab-list info: name and skin for each player UUID. */
    public static final class Profile {
        public final String name;
        public final String skinUrl; // null when the server sent no skin
        public final boolean slim;
        Profile(String name, String skinUrl, boolean slim) { this.name = name; this.skinUrl = skinUrl; this.slim = slim; }
    }

    public static final class Player {
        public final int id;
        public final UUID uuid;
        // where the server says the player is
        public volatile double x, y, z;
        public volatile float yaw, pitch, headYaw;
        // smoothed values used for drawing (render thread only)
        public double rx, ry, rz, ryaw, rhead;
        public boolean placed;
        public float walkPhase, walkAmount;

        Player(int id, UUID uuid, double x, double y, double z, float yaw, float pitch, float headYaw) {
            this.id = id;
            this.uuid = uuid;
            this.x = x; this.y = y; this.z = z;
            this.yaw = yaw; this.pitch = pitch; this.headYaw = headYaw;
        }
    }

    public final Map<Integer, Player> players = new ConcurrentHashMap<>();
    public final Map<UUID, Profile> profiles = new ConcurrentHashMap<>();

    public void add(int id, UUID uuid, double x, double y, double z, float yaw, float pitch, float headYaw) {
        players.put(id, new Player(id, uuid, x, y, z, yaw, pitch, headYaw));
    }

    public void remove(int id) { players.remove(id); }

    public Player get(int id) { return players.get(id); }

    public void clear() { players.clear(); }

    public void clearAll() { players.clear(); profiles.clear(); }

    /** Called with a player's "textures" property (base64 JSON from Mojang). */
    public void setProfile(UUID uuid, String name, String texturesBase64) {
        String url = null;
        boolean slim = false;
        if (texturesBase64 != null) {
            try {
                String json = new String(Base64.getDecoder().decode(texturesBase64), StandardCharsets.UTF_8);
                com.google.gson.JsonObject root = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
                com.google.gson.JsonObject skin = root.getAsJsonObject("textures").getAsJsonObject("SKIN");
                if (skin != null) {
                    url = skin.get("url").getAsString();
                    if (skin.has("metadata")) {
                        com.google.gson.JsonObject md = skin.getAsJsonObject("metadata");
                        slim = md.has("model") && "slim".equals(md.get("model").getAsString());
                    }
                }
            } catch (Exception ignored) {
                url = null;
            }
        }
        profiles.put(uuid, new Profile(name, url, slim));
    }

    public Profile profile(UUID uuid) { return profiles.get(uuid); }

    public void removeProfile(UUID uuid) { profiles.remove(uuid); }
}
