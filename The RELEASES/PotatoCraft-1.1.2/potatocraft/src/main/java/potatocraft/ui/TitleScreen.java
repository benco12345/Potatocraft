package potatocraft.ui;

import potatocraft.Config;
import potatocraft.render.Hud;
import potatocraft.render.TextureAtlas;

import java.util.ArrayList;
import java.util.List;

/**
 * The screens shown when not playing: title (Multiplayer / Settings / Quit), the server list,
 * add / edit server, direct connect, and the "log in as" username question asked before every join.
 */
public final class TitleScreen {
    public enum Screen { TITLE, SERVERS, EDIT, DIRECT, USERNAME }

    /** What the game should do. */
    public interface Actions {
        void join(String host, int port, String username);
        void openSettings();
        void quit();
    }

    /** A one-line text box. */
    private static final class Field {
        final StringBuilder text = new StringBuilder();
        final int max;
        final String allowed; // null = any printable character
        Field(int max, String allowed) { this.max = max; this.allowed = allowed; }
        void set(String s) { text.setLength(0); text.append(s); }
        String get() { return text.toString().trim(); }
        void type(int cp) {
            if (text.length() >= max || cp < 32 || cp == 127) return;
            if (allowed != null && allowed.indexOf(cp) < 0) return;
            text.appendCodePoint(cp);
        }
        void backspace() { if (text.length() > 0) text.setLength(text.length() - 1); }
    }

    private static final class Button {
        final float x, y, w, h;
        final Runnable action;
        Button(float x, float y, float w, float h, Runnable action) { this.x = x; this.y = y; this.w = w; this.h = h; this.action = action; }
        boolean hit(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }
    }

    private static final String NAME_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_";

    private final Config cfg;
    private final Actions actions;
    public Screen screen = Screen.TITLE;
    private final List<Button> buttons = new ArrayList<>();
    private final List<float[]> rows = new ArrayList<>();
    private int selected = -1, editing = -1, scroll;
    private double lastClickTime;
    private int lastClickRow = -1;

    private final Field serverName = new Field(32, null), serverAddress = new Field(80, null), direct = new Field(80, null);
    private final Field username = new Field(16, NAME_CHARS);
    private Field focus;
    private String joinHost = "localhost", joinLabel = "";
    private int joinPort = 25565;
    private String error;
    /** Set when a server we tried to join kicked us; shown on the server list. */
    public String lastMessage;

    public TitleScreen(Config cfg, Actions actions) {
        this.cfg = cfg;
        this.actions = actions;
        if (!cfg.servers.isEmpty()) selected = 0;
    }

    public void showServers() { screen = Screen.SERVERS; error = null; focus = null; }

    // ------------------------------------------------------------------ drawing

    public void draw(Hud hud, int w, int h, double mx, double my, int atlasTex, int dirtTile) {
        buttons.clear();
        rows.clear();
        background(hud, w, h, atlasTex, dirtTile);
        switch (screen) {
            case TITLE: drawTitle(hud, w, h, mx, my); break;
            case SERVERS: drawServers(hud, w, h, mx, my); break;
            case EDIT: drawEdit(hud, w, h, mx, my); break;
            case DIRECT: drawDirect(hud, w, h, mx, my); break;
            case USERNAME: drawUsername(hud, w, h, mx, my); break;
            default: break;
        }
    }

    /** Darkened dirt tiles, like Minecraft's menu background. */
    private static void background(Hud hud, int w, int h, int tex, int tile) {
        if (tex == 0) { hud.rect(0, 0, w, h, 0x2A2F3A, 1f); return; }
        float s = 32 * Math.max(1f, hud.scale / 1.5f);
        float[] uv = TextureAtlas.uv(tile);
        for (float y = 0; y < h; y += s) for (float x = 0; x < w; x += s) hud.texRect(x, y, s, s, tex, uv, 0.28f);
    }

    private void drawTitle(Hud hud, int w, int h, double mx, double my) {
        int lh = hud.lineHeight();
        float old = hud.scale;
        hud.scale = old * 2.4f;
        hud.centered("PotatoCraft", h * 0.18f, 0xFFFFFF);
        hud.scale = old;
        hud.centered("A light Minecraft Java 26.3 client", h * 0.18f + lh * 3f, 0xFFFF55);
        float bw = Math.min(w - 40, 24 * lh), bh = lh * 2f, gap = lh * 0.6f;
        float x = (w - bw) / 2, y = h * 0.42f;
        button(hud, x, y, bw, bh, "Multiplayer", mx, my, true, this::showServers);
        button(hud, x, y + bh + gap, bw, bh, "Settings...", mx, my, true, actions::openSettings);
        button(hud, x, y + 2 * (bh + gap), bw, bh, "Quit game", mx, my, true, actions::quit);
        hud.text("PotatoCraft " + potatocraft.Game.VERSION, 6, h - lh - 4, 0xAAAAAA);
    }

    private void drawServers(Hud hud, int w, int h, double mx, double my) {
        int lh = hud.lineHeight();
        hud.centered("Play Multiplayer", lh, 0xFFFFFF);
        float listW = Math.min(w - 40, 34 * lh);
        float lx = (w - listW) / 2, top = lh * 2.8f;
        float rowH = lh * 2.6f;
        float bottomArea = lh * 6.5f;
        int visible = Math.max(1, (int) ((h - top - bottomArea) / rowH));
        int n = cfg.servers.size();
        scroll = Math.max(0, Math.min(scroll, Math.max(0, n - visible)));
        hud.rect(lx - 4, top - 4, listW + 8, visible * rowH + 8, 0x000000, 0.45f);
        if (n == 0) hud.centered("No servers yet. Click \"Add server\".", top + lh, 0xAAAAAA);
        for (int i = scroll; i < Math.min(n, scroll + visible); i++) {
            String[] s = cfg.servers.get(i);
            float y = top + (i - scroll) * rowH;
            boolean hover = mx >= lx && mx < lx + listW && my >= y && my < y + rowH - 4;
            if (i == selected) {
                hud.rect(lx, y, listW, rowH - 4, 0x000000, 0.6f);
                hud.outline(lx, y, listW, rowH - 4, 0xFFFFFF, 1f, 2);
            } else if (hover) hud.rect(lx, y, listW, rowH - 4, 0xFFFFFF, 0.08f);
            hud.text(s[0], lx + 10, y + 4, 0xFFFFFF);
            hud.text(s[1], lx + 10, y + 4 + lh, 0x888888);
            rows.add(new float[]{lx, y, listW, rowH - 4, i});
        }
        if (n > visible) hud.text((scroll + 1) + "-" + Math.min(n, scroll + visible) + " of " + n + " (scroll)", lx, top + visible * rowH + 6, 0x888888);
        if (lastMessage != null) {
            hud.rect(lx, top + visible * rowH + lh * 0.2f, listW, lh + 4, 0x400000, 0.8f);
            hud.textFormatted(lastMessage, lx + 6, top + visible * rowH + lh * 0.2f + 2, 0xFF8080, 1f);
        }

        float bh = lh * 2f, gap = 8;
        float bw3 = (listW - 2 * gap) / 3;
        float y1 = h - bottomArea + lh * 1.6f, y2 = y1 + bh + gap;
        boolean sel = selected >= 0 && selected < n;
        button(hud, lx, y1, bw3, bh, "Join server", mx, my, sel, this::joinSelected);
        button(hud, lx + bw3 + gap, y1, bw3, bh, "Direct connect", mx, my, true, () -> {
            direct.set(cfg.host + (cfg.port == 25565 ? "" : ":" + cfg.port));
            focus = direct;
            error = null;
            screen = Screen.DIRECT;
        });
        button(hud, lx + 2 * (bw3 + gap), y1, bw3, bh, "Add server", mx, my, true, () -> {
            editing = -1;
            serverName.set("Minecraft Server");
            serverAddress.set("");
            focus = serverAddress;
            error = null;
            screen = Screen.EDIT;
        });
        button(hud, lx, y2, bw3, bh, "Edit", mx, my, sel, () -> {
            editing = selected;
            serverName.set(cfg.servers.get(selected)[0]);
            serverAddress.set(cfg.servers.get(selected)[1]);
            focus = serverName;
            error = null;
            screen = Screen.EDIT;
        });
        button(hud, lx + bw3 + gap, y2, bw3, bh, "Delete", mx, my, sel, () -> {
            cfg.servers.remove(selected);
            selected = Math.min(selected, cfg.servers.size() - 1);
            cfg.save();
        });
        button(hud, lx + 2 * (bw3 + gap), y2, bw3, bh, "Back", mx, my, true, () -> screen = Screen.TITLE);
    }

    private void drawEdit(Hud hud, int w, int h, double mx, double my) {
        int lh = hud.lineHeight();
        float fw = Math.min(w - 40, 30 * lh), x = (w - fw) / 2, y = h * 0.22f;
        hud.centered(editing >= 0 ? "Edit server" : "Add server", y - lh * 2, 0xFFFFFF);
        hud.text("Server name", x, y, 0xA0A0A0);
        field(hud, serverName, x, y + lh * 1.2f, fw, lh * 1.8f, mx, my);
        hud.text("Server address (for example localhost or 192.168.1.20:25565)", x, y + lh * 3.6f, 0xA0A0A0);
        field(hud, serverAddress, x, y + lh * 4.8f, fw, lh * 1.8f, mx, my);
        if (error != null) hud.text(error, x, y + lh * 7f, 0xFF5555);
        float bw = (fw - 8) / 2, bh = lh * 2f, by = y + lh * 8.5f;
        button(hud, x, by, bw, bh, "Done", mx, my, !serverAddress.get().isEmpty(), this::saveServer);
        button(hud, x + bw + 8, by, bw, bh, "Cancel", mx, my, true, this::showServers);
    }

    private void drawDirect(Hud hud, int w, int h, double mx, double my) {
        int lh = hud.lineHeight();
        float fw = Math.min(w - 40, 30 * lh), x = (w - fw) / 2, y = h * 0.3f;
        hud.centered("Direct connect", y - lh * 2, 0xFFFFFF);
        hud.text("Server address", x, y, 0xA0A0A0);
        field(hud, direct, x, y + lh * 1.2f, fw, lh * 1.8f, mx, my);
        if (error != null) hud.text(error, x, y + lh * 3.4f, 0xFF5555);
        float bw = (fw - 8) / 2, bh = lh * 2f, by = y + lh * 5f;
        button(hud, x, by, bw, bh, "Join server", mx, my, !direct.get().isEmpty(), () -> askUsername(direct.get(), direct.get()));
        button(hud, x + bw + 8, by, bw, bh, "Cancel", mx, my, true, this::showServers);
    }

    private void drawUsername(Hud hud, int w, int h, double mx, double my) {
        int lh = hud.lineHeight();
        float fw = Math.min(w - 40, 26 * lh), x = (w - fw) / 2, y = h * 0.3f;
        hud.centered("Joining " + joinLabel, y - lh * 2.4f, 0xFFFFFF);
        hud.centered(joinHost + ":" + joinPort, y - lh * 1.2f, 0x888888);
        hud.text("Log in as (username)", x, y + lh * 0.4f, 0xA0A0A0);
        field(hud, username, x, y + lh * 1.6f, fw, lh * 1.8f, mx, my);
        String hint = error != null ? error : "3-16 letters, numbers or _";
        hud.text(hint, x, y + lh * 3.8f, error != null ? 0xFF5555 : 0x888888);
        float bw = (fw - 8) / 2, bh = lh * 2f, by = y + lh * 5.4f;
        button(hud, x, by, bw, bh, "Connect", mx, my, username.get().length() >= 3, this::connectWithName);
        button(hud, x + bw + 8, by, bw, bh, "Back", mx, my, true, this::showServers);
    }

    private void field(Hud hud, Field f, float x, float y, float w, float h, double mx, double my) {
        boolean focused = focus == f;
        hud.rect(x, y, w, h, 0x000000, 1f);
        hud.outline(x, y, w, h, focused ? 0xFFFFFF : 0xA0A0A0, 1f, 1.5f);
        String t = f.text.toString();
        int maxChars = Math.max(4, (int) ((w - 16) / (6 * hud.scale)));
        if (t.length() > maxChars) t = t.substring(t.length() - maxChars);
        boolean blink = focused && (System.nanoTime() / 400_000_000L) % 2 == 0;
        hud.text(t + (blink ? "_" : ""), x + 6, y + (h - hud.lineHeight()) / 2 + 1, 0xE0E0E0);
        buttons.add(new Button(x, y, w, h, () -> focus = f));
    }

    private void button(Hud hud, float x, float y, float w, float h, String label, double mx, double my, boolean enabled, Runnable action) {
        boolean hover = enabled && mx >= x && mx < x + w && my >= y && my < y + h;
        hud.rect(x, y, w, h, enabled ? (hover ? 0x7A7AA8 : 0x6B6B6B) : 0x333333, 1f);
        hud.rect(x, y, w, 2, 0xFFFFFF, enabled ? 0.25f : 0.08f);          // light top edge
        hud.rect(x, y + h - 2, w, 2, 0x000000, 0.35f);                    // dark bottom edge
        hud.outline(x, y, w, h, hover ? 0xFFFFFF : 0x000000, 1f, hover ? 2 : 1);
        hud.text(label, x + (w - hud.textWidth(label)) / 2, y + (h - hud.lineHeight()) / 2 + 1, enabled ? (hover ? 0xFFFFA0 : 0xFFFFFF) : 0x777777);
        if (enabled) buttons.add(new Button(x, y, w, h, action));
    }

    // ------------------------------------------------------------------ actions

    private void joinSelected() {
        if (selected < 0 || selected >= cfg.servers.size()) return;
        String[] s = cfg.servers.get(selected);
        askUsername(s[1], s[0]);
    }

    /** Every join asks which username to use, starting with the one used last time. */
    private void askUsername(String address, String label) {
        String a = address.trim();
        int port = 25565;
        String host = a;
        int colon = a.lastIndexOf(':');
        if (colon > 0 && a.indexOf(':') == colon) {
            host = a.substring(0, colon);
            try { port = Integer.parseInt(a.substring(colon + 1).trim()); } catch (NumberFormatException e) { error = "That port isn't a number"; return; }
        }
        if (host.isEmpty()) { error = "Type an address first"; return; }
        joinHost = host;
        joinPort = port;
        joinLabel = label;
        username.set(cfg.username == null ? "" : cfg.username);
        focus = username;
        error = null;
        screen = Screen.USERNAME;
    }

    private void connectWithName() {
        String name = username.get();
        if (name.length() < 3 || name.length() > 16) { error = "The username must be 3-16 characters"; return; }
        cfg.username = name;
        cfg.host = joinHost;
        cfg.port = joinPort;
        cfg.save();
        lastMessage = null;
        actions.join(joinHost, joinPort, name);
    }

    private void saveServer() {
        String addr = serverAddress.get(), name = serverName.get();
        if (addr.isEmpty()) { error = "Type the server address"; return; }
        if (name.isEmpty()) name = addr;
        if (editing >= 0 && editing < cfg.servers.size()) cfg.servers.set(editing, new String[]{name, addr});
        else { cfg.servers.add(new String[]{name, addr}); selected = cfg.servers.size() - 1; }
        cfg.save();
        showServers();
    }

    // ------------------------------------------------------------------ input

    public void click(double mx, double my) {
        for (Button b : new ArrayList<>(buttons)) {
            if (b.hit(mx, my)) { b.action.run(); return; }
        }
        if (screen == Screen.SERVERS) {
            for (float[] r : rows) {
                if (mx >= r[0] && mx < r[0] + r[2] && my >= r[1] && my < r[1] + r[3]) {
                    int i = (int) r[4];
                    double now = System.nanoTime() / 1e9;
                    boolean dbl = i == lastClickRow && now - lastClickTime < 0.4;
                    selected = i;
                    lastClickRow = i;
                    lastClickTime = now;
                    if (dbl) joinSelected(); // double-click joins
                    return;
                }
            }
        }
    }

    public void scroll(double dy) {
        if (screen == Screen.SERVERS) scroll -= (int) Math.signum(dy);
    }

    /** Returns true if the key was used. Esc goes back one screen. */
    public boolean key(int key, boolean ctrl, String clipboard) {
        switch (key) {
            case org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE:
                if (screen == Screen.TITLE) return true;
                if (screen == Screen.SERVERS) screen = Screen.TITLE;
                else showServers();
                return true;
            case org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER:
            case org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER:
                if (screen == Screen.USERNAME) connectWithName();
                else if (screen == Screen.EDIT) saveServer();
                else if (screen == Screen.DIRECT && !direct.get().isEmpty()) askUsername(direct.get(), direct.get());
                else if (screen == Screen.SERVERS) joinSelected();
                return true;
            case org.lwjgl.glfw.GLFW.GLFW_KEY_TAB:
                if (screen == Screen.EDIT) focus = focus == serverName ? serverAddress : serverName;
                return true;
            case org.lwjgl.glfw.GLFW.GLFW_KEY_BACKSPACE:
                if (focus != null) focus.backspace();
                return true;
            case org.lwjgl.glfw.GLFW.GLFW_KEY_UP:
                if (screen == Screen.SERVERS && selected > 0) selected--;
                return true;
            case org.lwjgl.glfw.GLFW.GLFW_KEY_DOWN:
                if (screen == Screen.SERVERS && selected < cfg.servers.size() - 1) selected++;
                return true;
            case org.lwjgl.glfw.GLFW.GLFW_KEY_V:
                if (ctrl && focus != null && clipboard != null) {
                    clipboard.replace("\n", " ").codePoints().forEach(focus::type);
                }
                return true;
            default:
                return false;
        }
    }

    public void typed(int codePoint) {
        if (focus != null && screen != Screen.TITLE && screen != Screen.SERVERS) focus.type(codePoint);
    }
}
