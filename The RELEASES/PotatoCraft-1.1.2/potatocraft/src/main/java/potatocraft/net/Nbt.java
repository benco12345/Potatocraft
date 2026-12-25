package potatocraft.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Minimal network NBT reader plus a text-component flattener for chat and kick messages. */
public final class Nbt {
    private Nbt() { }

    /** Reads "anonymous" network NBT: a type byte with no root name. Returns null for TAG_End. */
    public static Object readAnonymous(Buf b) {
        int type = b.u8();
        if (type == 0) return null;
        return readPayload(b, type, 0);
    }

    private static String readModifiedUtf(Buf b) {
        int len = b.i16() & 0xFFFF;
        return new String(b.bytes(len), StandardCharsets.UTF_8);
    }

    private static Object readPayload(Buf b, int type, int depth) {
        if (depth > 64) throw new RuntimeException("NBT too deep");
        switch (type) {
            case 1: return b.i8();
            case 2: return b.i16();
            case 3: return b.i32();
            case 4: return b.i64();
            case 5: return b.f32();
            case 6: return b.f64();
            case 7: { int n = b.i32(); b.skip(n); return new byte[0]; }
            case 8: return readModifiedUtf(b);
            case 9: {
                int t = b.u8();
                int n = b.i32();
                List<Object> list = new ArrayList<>(Math.max(0, Math.min(n, 1024)));
                for (int i = 0; i < n; i++) list.add(readPayload(b, t, depth + 1));
                return list;
            }
            case 10: {
                Map<String, Object> m = new LinkedHashMap<>();
                while (true) {
                    int t = b.u8();
                    if (t == 0) break;
                    String key = readModifiedUtf(b);
                    m.put(key, readPayload(b, t, depth + 1));
                }
                return m;
            }
            case 11: { int n = b.i32(); b.skip(n * 4); return new int[0]; }
            case 12: { int n = b.i32(); b.skip(n * 8); return new long[0]; }
            default: throw new RuntimeException("Unknown NBT tag " + type);
        }
    }

    private static final Map<String, String> TRANSLATIONS = new HashMap<>();
    static {
        TRANSLATIONS.put("chat.type.text", "<%s> %s");
        TRANSLATIONS.put("chat.type.announcement", "[%s] %s");
        TRANSLATIONS.put("chat.type.emote", "* %s %s");
        TRANSLATIONS.put("chat.type.admin", "[%s: %s]");
        TRANSLATIONS.put("multiplayer.player.joined", "%s joined the game");
        TRANSLATIONS.put("multiplayer.player.left", "%s left the game");
        TRANSLATIONS.put("multiplayer.disconnect.kicked", "Kicked by an operator");
        TRANSLATIONS.put("multiplayer.disconnect.server_shutdown", "Server closed");
        TRANSLATIONS.put("multiplayer.disconnect.duplicate_login", "You logged in from another location");
        TRANSLATIONS.put("multiplayer.disconnect.not_whitelisted", "You are not white-listed on this server!");
        TRANSLATIONS.put("multiplayer.disconnect.outdated_client", "Incompatible client! Please use %s");
        TRANSLATIONS.put("multiplayer.disconnect.outdated_server", "Incompatible client! Please use %s");
        TRANSLATIONS.put("multiplayer.disconnect.flying", "Flying is not enabled on this server");
        TRANSLATIONS.put("multiplayer.disconnect.invalid_player_movement", "Invalid move player packet received");
        TRANSLATIONS.put("multiplayer.disconnect.idling", "You have been idle for too long!");
        TRANSLATIONS.put("disconnect.timeout", "Timed out");
        TRANSLATIONS.put("commands.gamemode.success.self", "Set own game mode to %s");
        TRANSLATIONS.put("gameMode.creative", "Creative Mode");
        TRANSLATIONS.put("gameMode.survival", "Survival Mode");
        TRANSLATIONS.put("gameMode.adventure", "Adventure Mode");
        TRANSLATIONS.put("gameMode.spectator", "Spectator Mode");
        TRANSLATIONS.put("command.unknown.command", "Unknown or incomplete command");
        TRANSLATIONS.put("commands.time.set", "Set the time to %s");
        TRANSLATIONS.put("commands.give.success.single", "Gave %s %s to %s");
        TRANSLATIONS.put("commands.teleport.success.location.single", "Teleported %s to %s, %s, %s");
    }

    /** Turns an NBT text component (string, list or compound) into plain text. */
    @SuppressWarnings("unchecked")
    public static String text(Object c) {
        if (c == null) return "";
        if (c instanceof String) return (String) c;
        if (c instanceof List) {
            StringBuilder sb = new StringBuilder();
            for (Object o : (List<Object>) c) sb.append(text(o));
            return sb.toString();
        }
        if (c instanceof Map) {
            Map<String, Object> m = (Map<String, Object>) c;
            StringBuilder sb = new StringBuilder();
            if (m.containsKey("text")) sb.append(String.valueOf(m.get("text")));
            else if (m.containsKey("")) sb.append(String.valueOf(m.get("")));
            else if (m.containsKey("translate")) {
                String key = String.valueOf(m.get("translate"));
                List<String> args = new ArrayList<>();
                Object with = m.get("with");
                if (with instanceof List) for (Object o : (List<Object>) with) args.add(text(o));
                sb.append(translate(key, args, m.get("fallback")));
            } else if (m.containsKey("selector")) sb.append(String.valueOf(m.get("selector")));
            else if (m.containsKey("keybind")) sb.append(String.valueOf(m.get("keybind")));
            Object extra = m.get("extra");
            if (extra instanceof List) for (Object o : (List<Object>) extra) sb.append(text(o));
            return sb.toString();
        }
        if (c instanceof Number || c instanceof Boolean) return String.valueOf(c);
        return "";
    }

    private static String translate(String key, List<String> args, Object fallback) {
        String fmt = TRANSLATIONS.get(key);
        if (fmt == null && fallback instanceof String) fmt = (String) fallback;
        if (fmt == null) return args.isEmpty() ? key : key + " " + String.join(" ", args);
        return applyFormat(fmt, args);
    }

    /** Fills "%s" and "%1$s" placeholders. */
    private static String applyFormat(String fmt, List<String> args) {
        StringBuilder sb = new StringBuilder();
        int argi = 0;
        for (int i = 0; i < fmt.length(); i++) {
            char ch = fmt.charAt(i);
            if (ch == '%' && i + 1 < fmt.length()) {
                char nx = fmt.charAt(i + 1);
                if (nx == 's') { sb.append(argi < args.size() ? args.get(argi) : ""); argi++; i++; continue; }
                if (Character.isDigit(nx) && i + 3 < fmt.length() && fmt.charAt(i + 2) == '$') {
                    int idx = nx - '1';
                    sb.append(idx >= 0 && idx < args.size() ? args.get(idx) : "");
                    i += 3;
                    continue;
                }
                if (nx == '%') { sb.append('%'); i++; continue; }
            }
            sb.append(ch);
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ colours

    private static final String[] COLOR_NAMES = {"black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple",
            "gold", "gray", "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white"};

    /** Style codes for one component, given its parent's style (both as legacy "§" code strings). */
    @SuppressWarnings("unchecked")
    private static String style(Map<String, Object> m, String parent) {
        String color = null;
        StringBuilder fmt = new StringBuilder();
        // inherit the parent's colour and formats
        for (int i = 0; i + 1 < parent.length(); i++) {
            if (parent.charAt(i) != '\u00a7') continue;
            char c = parent.charAt(i + 1);
            if (c == '#') { color = parent.substring(i, Math.min(parent.length(), i + 8)); i += 7; }
            else if ("0123456789abcdef".indexOf(c) >= 0) color = "\u00a7" + c;
            else if ("klmno".indexOf(c) >= 0) fmt.append('\u00a7').append(c);
        }
        Object col = m.get("color");
        if (col instanceof String) {
            String s = (String) col;
            if (s.startsWith("#") && s.length() == 7) color = "\u00a7" + s.toUpperCase();
            else {
                for (int i = 0; i < COLOR_NAMES.length; i++) if (COLOR_NAMES[i].equals(s)) color = "\u00a7" + "0123456789abcdef".charAt(i);
            }
        }
        String[][] flags = {{"bold", "l"}, {"italic", "o"}, {"underlined", "n"}, {"strikethrough", "m"}, {"obfuscated", "k"}};
        for (String[] f : flags) {
            Object v = m.get(f[0]);
            String code = "\u00a7" + f[1];
            boolean on = v instanceof Boolean ? (Boolean) v : v instanceof Number ? ((Number) v).intValue() != 0 : fmt.indexOf(code) >= 0;
            int at = fmt.indexOf(code);
            if (on && at < 0) fmt.append(code);
            if (!on && at >= 0) fmt.delete(at, at + 2);
        }
        return "\u00a7r" + (color == null ? "" : color) + fmt;
    }

    /**
     * Turns a text component into a string with "§" style codes (Minecraft's legacy format),
     * which the HUD draws in colour. Hex colours become "§#RRGGBB".
     */
    public static String formatted(Object c) { return formatted(c, "\u00a7r"); }

    @SuppressWarnings("unchecked")
    private static String formatted(Object c, String parent) {
        if (c == null) return "";
        if (c instanceof String) return parent + c;
        if (c instanceof List) {
            List<Object> list = (List<Object>) c;
            StringBuilder sb = new StringBuilder();
            // in a list, the first element's style applies to the rest
            String st = parent;
            for (int i = 0; i < list.size(); i++) {
                Object o = list.get(i);
                if (i == 0 && o instanceof Map) st = style((Map<String, Object>) o, parent);
                sb.append(formatted(o, i == 0 ? parent : st));
            }
            return sb.toString();
        }
        if (!(c instanceof Map)) return parent + text(c);
        Map<String, Object> m = (Map<String, Object>) c;
        String st = style(m, parent);
        StringBuilder sb = new StringBuilder();
        if (m.containsKey("text")) sb.append(st).append(String.valueOf(m.get("text")));
        else if (m.containsKey("")) sb.append(st).append(String.valueOf(m.get("")));
        else if (m.containsKey("translate")) {
            String key = String.valueOf(m.get("translate"));
            List<String> args = new ArrayList<>();
            Object with = m.get("with");
            if (with instanceof List) for (Object o : (List<Object>) with) args.add(formatted(o, st) + st);
            String fmt = TRANSLATIONS.get(key);
            if (fmt == null && m.get("fallback") instanceof String) fmt = (String) m.get("fallback");
            if (fmt == null) fmt = args.isEmpty() ? key : key + " %s".repeat(args.size());
            sb.append(st).append(applyFormat(fmt, args));
        } else if (m.containsKey("selector")) sb.append(st).append(String.valueOf(m.get("selector")));
        else if (m.containsKey("keybind")) sb.append(st).append(String.valueOf(m.get("keybind")));
        Object extra = m.get("extra");
        if (extra instanceof List) for (Object o : (List<Object>) extra) sb.append(formatted(o, st));
        return sb.toString();
    }

    /** Removes "§" style codes, e.g. for the console log. */
    public static String strip(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u00a7' && i + 1 < s.length()) {
                i += s.charAt(i + 1) == '#' ? 7 : 1;
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ writing (for dialog payloads)

    /** Encodes a value as anonymous network NBT (type byte + payload). Supports maps, lists, strings, numbers, booleans. */
    public static byte[] writeAnonymous(Object value) {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream out = new java.io.DataOutputStream(bo);
        try {
            out.writeByte(typeOf(value));
            writePayload(out, value);
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
        return bo.toByteArray();
    }

    private static int typeOf(Object v) {
        if (v instanceof Boolean || v instanceof Byte) return 1;
        if (v instanceof Short) return 2;
        if (v instanceof Integer) return 3;
        if (v instanceof Long) return 4;
        if (v instanceof Float) return 5;
        if (v instanceof Double) return 6;
        if (v instanceof String) return 8;
        if (v instanceof List) return 9;
        if (v instanceof Map) return 10;
        return 8;
    }

    @SuppressWarnings("unchecked")
    private static void writePayload(java.io.DataOutputStream out, Object v) throws java.io.IOException {
        if (v instanceof Boolean) out.writeByte((Boolean) v ? 1 : 0);
        else if (v instanceof Byte) out.writeByte((Byte) v);
        else if (v instanceof Short) out.writeShort((Short) v);
        else if (v instanceof Integer) out.writeInt((Integer) v);
        else if (v instanceof Long) out.writeLong((Long) v);
        else if (v instanceof Float) out.writeFloat((Float) v);
        else if (v instanceof Double) out.writeDouble((Double) v);
        else if (v instanceof List) {
            List<Object> l = (List<Object>) v;
            out.writeByte(l.isEmpty() ? 0 : typeOf(l.get(0)));
            out.writeInt(l.size());
            for (Object o : l) writePayload(out, o);
        } else if (v instanceof Map) {
            for (Map.Entry<String, Object> e : ((Map<String, Object>) v).entrySet()) {
                out.writeByte(typeOf(e.getValue()));
                out.writeUTF(e.getKey());
                writePayload(out, e.getValue());
            }
            out.writeByte(0);
        } else out.writeUTF(String.valueOf(v));
    }

    /** Login-phase disconnect reasons arrive as JSON text. */
    public static String jsonText(String json) {
        try {
            return jsonToText(JsonParser.parseString(json));
        } catch (Exception e) {
            return json;
        }
    }

    private static String jsonToText(JsonElement e) {
        if (e == null || e.isJsonNull()) return "";
        if (e.isJsonPrimitive()) return e.getAsString();
        if (e.isJsonArray()) {
            StringBuilder sb = new StringBuilder();
            for (JsonElement x : (JsonArray) e) sb.append(jsonToText(x));
            return sb.toString();
        }
        JsonObject o = e.getAsJsonObject();
        StringBuilder sb = new StringBuilder();
        if (o.has("text")) sb.append(o.get("text").getAsString());
        else if (o.has("translate")) {
            List<String> args = new ArrayList<>();
            if (o.has("with")) for (JsonElement x : o.getAsJsonArray("with")) args.add(jsonToText(x));
            sb.append(translate(o.get("translate").getAsString(), args, o.has("fallback") ? o.get("fallback").getAsString() : null));
        }
        if (o.has("extra")) for (JsonElement x : o.getAsJsonArray("extra")) sb.append(jsonToText(x));
        return sb.toString();
    }
}
