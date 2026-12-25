package potatocraft.ui;

import potatocraft.Config;
import potatocraft.render.Hud;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.IntFunction;

/**
 * The Esc menu: a pause screen (Back to game / Settings / Quit) and a settings screen.
 * Every change is applied at once and saved to potatocraft.properties.
 */
public final class Menu {
    public enum Screen { NONE, PAUSE, SETTINGS, CONTROLS }

    /** What the game should do after a click. */
    public enum Result { NOTHING, RESUME, QUIT, CHANGED, DISCONNECT }

    /** One setting: a whole-number value between min and max, shown through a label function. */
    private static final class Option {
        final String label;
        final int min, max, step;
        final IntSupplier get;
        final IntConsumer set;
        final IntFunction<String> show;
        Option(String label, int min, int max, int step, IntSupplier get, IntConsumer set, IntFunction<String> show) {
            this.label = label; this.min = min; this.max = max; this.step = step; this.get = get; this.set = set; this.show = show;
        }
        void change(int dir) {
            int v = get.getAsInt() + dir * step;
            boolean list = (max - min) / step <= 4; // on/off and short lists wrap around, numbers stop at the ends
            if (v > max) v = list ? min : max;
            if (v < min) v = list ? max : min;
            set.accept(v);
        }
    }

    private static final class Button {
        final float x, y, w, h;
        final Runnable action;
        Button(float x, float y, float w, float h, Runnable action) { this.x = x; this.y = y; this.w = w; this.h = h; this.action = action; }
        boolean hit(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }
    }

    private final Config cfg;
    private final List<Option> options = new ArrayList<>();
    private final List<Button> buttons = new ArrayList<>();
    private final List<float[]> rows = new ArrayList<>(); // x, y, w, h of each option row (for the mouse wheel)
    public Screen screen = Screen.NONE;
    private Result pending = Result.NOTHING;
    /** Settings opened from the title screen: closing them goes back there, not to the game menu. */
    private boolean fromTitle;

    public void openSettingsFromTitle() { fromTitle = true; screen = Screen.SETTINGS; }

    private void leaveSettings() {
        if (fromTitle) { fromTitle = false; screen = Screen.NONE; }
        else screen = Screen.PAUSE;
    }
    /** Index of the control waiting for a key press, or -1. */
    private int waitingKey = -1;

    public Menu(Config cfg) {
        this.cfg = cfg;
        options.add(new Option("Textures", 0, 1, 1,
                () -> cfg.textures ? 1 : 0, v -> cfg.textures = v == 1, v -> v == 1 ? "Minecraft-like" : "Flat colours"));
        options.add(new Option("Lighting", 0, 2, 1,
                () -> cfg.lighting, v -> cfg.lighting = v, v -> v == 0 ? "Off (fastest)" : v == 1 ? "Fast" : "Smooth"));
        options.add(new Option("Clouds", 0, 1, 1,
                () -> cfg.clouds ? 1 : 0, v -> cfg.clouds = v == 1, v -> v == 1 ? "On" : "Off"));
        options.add(new Option("Render distance", 2, 16, 1,
                () -> cfg.renderDistance, v -> cfg.renderDistance = v, v -> v + " chunks"));
        options.add(new Option("Field of view", 50, 110, 5,
                () -> Math.round(cfg.fov), v -> cfg.fov = v, v -> v + " degrees"));
        options.add(new Option("Mouse sensitivity", 2, 60, 1,
                () -> Math.round(cfg.sensitivity * 100), v -> cfg.sensitivity = v / 100f, v -> Math.round(v * 100f / 15) + "%"));
        options.add(new Option("GUI size", 0, 3, 1,
                () -> cfg.guiScale, v -> cfg.guiScale = v, v -> v == 0 ? "Auto" : v == 1 ? "Small" : v == 2 ? "Normal" : "Large"));
        options.add(new Option("VSync", 0, 1, 1,
                () -> cfg.vsync ? 1 : 0, v -> cfg.vsync = v == 1, v -> v == 1 ? "On" : "Off"));
        options.add(new Option("Max FPS (VSync off)", 0, 4, 1,
                () -> fpsIndex(cfg.maxFps), v -> cfg.maxFps = FPS_STEPS[v], v -> FPS_STEPS[v] == 0 ? "Unlimited" : FPS_STEPS[v] + " fps"));
        options.add(new Option("Fog", 0, 1, 1,
                () -> cfg.fog ? 1 : 0, v -> cfg.fog = v == 1, v -> v == 1 ? "On" : "Off"));
        options.add(new Option("Info text (F3)", 0, 1, 1,
                () -> cfg.showInfo ? 1 : 0, v -> cfg.showInfo = v == 1, v -> v == 1 ? "Shown" : "Hidden"));
        options.add(new Option("Chunk loading speed", 1, 20, 1,
                () -> Math.round(cfg.chunksPerTick), v -> cfg.chunksPerTick = v, v -> v + " per tick"));
        options.add(new Option("Server resource packs", 0, 1, 1,
                () -> cfg.resourcePacks, v -> cfg.resourcePacks = v, v -> v == 0 ? "Say yes" : "Decline"));
        options.add(new Option("Download player skins", 0, 1, 1,
                () -> cfg.downloadSkins ? 1 : 0, v -> cfg.downloadSkins = v == 1, v -> v == 1 ? "On" : "Off"));
    }

    private static final int[] FPS_STEPS = {30, 60, 120, 240, 0};

    private static int fpsIndex(int fps) {
        for (int i = 0; i < FPS_STEPS.length; i++) if (FPS_STEPS[i] == fps) return i;
        return 1;
    }

    public boolean isOpen() { return screen != Screen.NONE; }

    public void openPause() { fromTitle = false; screen = Screen.PAUSE; }

    /** Esc inside the menu: settings -> pause -> back to game. */
    public Result back() {
        if (screen == Screen.CONTROLS) { waitingKey = -1; screen = Screen.SETTINGS; return Result.NOTHING; }
        if (screen == Screen.SETTINGS) { leaveSettings(); return Result.NOTHING; }
        screen = Screen.NONE;
        return Result.RESUME;
    }

    // ------------------------------------------------------------------ drawing

    public void draw(Hud hud, int w, int h, double mx, double my) {
        buttons.clear();
        rows.clear();
        hud.rect(0, 0, w, h, 0x000000, 0.55f);
        if (screen == Screen.PAUSE) drawPause(hud, w, h, mx, my);
        else if (screen == Screen.SETTINGS) drawSettings(hud, w, h, mx, my);
        else if (screen == Screen.CONTROLS) drawControls(hud, w, h, mx, my);
    }

    public boolean isWaitingForKey() { return screen == Screen.CONTROLS && waitingKey >= 0; }

    /** Key pressed while a control is waiting: Esc cancels, anything else becomes the new key. */
    public Result keyPressed(int key) {
        if (waitingKey < 0) return Result.NOTHING;
        int idx = waitingKey;
        waitingKey = -1;
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) return Result.NOTHING;
        cfg.keys[idx] = key;
        return Result.CHANGED;
    }

    /** Two controls on the same key clash, except the inventory-only one with in-game-only ones. */
    private boolean conflicts(int i) {
        for (int j = 0; j < Keys.count(); j++) {
            if (j == i || cfg.keys[j] != cfg.keys[i] || cfg.keys[i] <= 0) continue;
            boolean iInv = i == Keys.SWAP_OFFHAND, jInv = j == Keys.SWAP_OFFHAND;
            boolean inventoryToo = j == Keys.DROP || j == Keys.INVENTORY || i == Keys.DROP || i == Keys.INVENTORY;
            if (iInv != jInv && !inventoryToo) continue;
            return true;
        }
        return false;
    }

    private void drawControls(Hud hud, int w, int h, double mx, double my) {
        int lh = hud.lineHeight();
        int n = Keys.count();
        boolean twoCols = w >= 46 * lh;
        int perCol = twoCols ? (n + 1) / 2 : n;
        float rowH = lh * 1.6f;
        float colW = twoCols ? Math.min((w - 60) / 2f, 24 * lh) : Math.min(w - 40, 26 * lh);
        float gapX = 16;
        float totalW = twoCols ? colW * 2 + gapX : colW;
        float total = rowH * perCol + lh * 7;
        float top = Math.max(lh * 0.5f, (h - total) / 2);
        float left = (w - totalW) / 2;
        hud.centered("Controls", top, 0xFFFFFF);
        hud.centered(waitingKey >= 0 ? "Press the new key for \"" + Keys.LABEL[waitingKey] + "\" (Esc cancels)"
                : "Click a control, then press the key you want", top + lh * 1.2f, waitingKey >= 0 ? 0xFFFF55 : 0xAAAAAA);
        float y0 = top + lh * 2.6f;
        for (int i = 0; i < n; i++) {
            int col = i / perCol, row = i % perCol;
            float x = left + col * (colW + gapX), y = y0 + row * rowH;
            boolean waiting = waitingKey == i;
            boolean hover = mx >= x && mx < x + colW && my >= y && my < y + rowH - 3;
            hud.rect(x, y, colW, rowH - 3, waiting ? 0x50502A : hover ? 0x3A3A3A : 0x2A2A2A, 0.92f);
            hud.text(Keys.LABEL[i], x + 8, y + (rowH - 3 - lh) / 2 + 1, 0xFFFFFF);
            String value = waiting ? "> ? <" : Keys.name(cfg.keys[i]);
            int color = waiting ? 0xFFFF55 : conflicts(i) ? 0xFF5555 : 0x88FF88;
            hud.text(value, x + colW - hud.textWidth(value) - 10, y + (rowH - 3 - lh) / 2 + 1, color);
            final int idx = i;
            buttons.add(new Button(x, y, colW, rowH - 3, () -> waitingKey = idx));
        }
        float by = y0 + perCol * rowH + lh * 0.6f;
        float bw = Math.min(totalW / 2 - 8, 14 * lh), bh = lh * 2f;
        button(hud, w / 2f - bw - 8, by, bw, bh, "Reset to defaults", mx, my, () -> {
            cfg.keys = Keys.defaults();
            waitingKey = -1;
            pending = Result.CHANGED;
        });
        button(hud, w / 2f + 8, by, bw, bh, "Done", mx, my, () -> { waitingKey = -1; screen = Screen.SETTINGS; });
        boolean anyConflict = false;
        for (int i = 0; i < n; i++) anyConflict |= conflicts(i);
        if (anyConflict) hud.centered("Red = two controls share a key", by + bh + lh * 0.5f, 0xFF7777);
    }

    private void drawPause(Hud hud, int w, int h, double mx, double my) {
        int lh = hud.lineHeight();
        float bw = Math.min(w - 40, 26 * lh), bh = lh * 2f, gap = lh * 0.6f;
        float x = (w - bw) / 2, y = h / 2f - (bh * 4 + gap * 3) / 2 - lh;
        hud.centered("Game menu", y - lh * 2.5f, 0xFFFFFF);
        button(hud, x, y, bw, bh, "Back to game", mx, my, () -> { screen = Screen.NONE; pending = Result.RESUME; });
        button(hud, x, y + bh + gap, bw, bh, "Settings...", mx, my, () -> screen = Screen.SETTINGS);
        button(hud, x, y + 2 * (bh + gap), bw, bh, "Disconnect (change server)", mx, my, () -> { screen = Screen.NONE; pending = Result.DISCONNECT; });
        button(hud, x, y + 3 * (bh + gap), bw, bh, "Quit game", mx, my, () -> pending = Result.QUIT);
    }

    private void drawSettings(Hud hud, int w, int h, double mx, double my) {
        int lh = hud.lineHeight();
        int n = options.size();
        float rowH = lh * 1.8f;
        boolean twoCols = rowH * n + lh * 7 > h && w >= 44 * lh;
        int perCol = twoCols ? (n + 1) / 2 : n;
        if (!twoCols) rowH = Math.max(lh * 1.3f, Math.min(rowH, (h - lh * 7f) / n));
        float colW = twoCols ? Math.min((w - 50) / 2f, 26 * lh) : Math.min(w - 40, 34 * lh);
        float gapX = 14;
        float totalW = twoCols ? colW * 2 + gapX : colW;
        float total = rowH * perCol + lh * 6;
        float top = Math.max(lh * 0.5f, (h - total) / 2);
        float left = (w - totalW) / 2;
        hud.centered("Settings", top, 0xFFFFFF);
        float y0 = top + lh * 1.8f;
        float btn = rowH - 6;
        for (int i = 0; i < n; i++) {
            Option o = options.get(i);
            int col = i / perCol, row = i % perCol;
            float x = left + col * (colW + gapX), y = y0 + row * rowH;
            boolean hover = my >= y && my < y + rowH && mx >= x && mx < x + colW;
            hud.rect(x, y, colW, rowH - 4, hover ? 0x3A3A3A : 0x2A2A2A, 0.9f);
            hud.text(o.label, x + 8, y + (rowH - 4 - lh) / 2 + 1, 0xFFFFFF);
            String value = o.show.apply(o.get.getAsInt());
            float valueRight = x + colW - btn - 6;
            float vx = valueRight - Math.max(hud.textWidth(value), hud.textWidth("Minecraft-like")) - btn - 8;
            button(hud, vx, y + 1, btn, btn, "<", mx, my, () -> { o.change(-1); pending = Result.CHANGED; });
            hud.text(value, (vx + btn + valueRight - hud.textWidth(value)) / 2f, y + (rowH - 4 - lh) / 2 + 1, 0xFFFF88);
            button(hud, valueRight, y + 1, btn, btn, ">", mx, my, () -> { o.change(1); pending = Result.CHANGED; });
            rows.add(new float[]{x, y, colW, rowH});
        }
        float y = y0 + perCol * rowH;
        float bw = Math.min(totalW / 2 - 8, 14 * lh), bh = lh * 2f;
        button(hud, w / 2f - bw - 8, y + lh * 0.6f, bw, bh, "Controls...", mx, my, () -> screen = Screen.CONTROLS);
        button(hud, w / 2f + 8, y + lh * 0.6f, bw, bh, "Done", mx, my, this::leaveSettings);
        String where = "Saved automatically to " + Config.file().toAbsolutePath();
        float old = hud.scale;
        hud.scale = Math.max(1f, old * 0.75f);
        hud.centered(where, y + lh * 0.6f + bh + lh * 0.4f, 0x999999);
        hud.scale = old;
    }

    private void button(Hud hud, float x, float y, float w, float h, String label, double mx, double my, Runnable action) {
        boolean hover = mx >= x && mx < x + w && my >= y && my < y + h;
        hud.rect(x, y, w, h, hover ? 0x6A6A9A : 0x4A4A5A, 1f);
        hud.outline(x, y, w, h, hover ? 0xFFFFFF : 0x202020, 1f, 2);
        hud.text(label, x + (w - hud.textWidth(label)) / 2, y + (h - hud.lineHeight()) / 2 + 1, 0xFFFFFF);
        buttons.add(new Button(x, y, w, h, action));
    }

    // ------------------------------------------------------------------ input

    public Result click(double mx, double my) {
        pending = Result.NOTHING;
        for (Button b : new ArrayList<>(buttons)) {
            if (b.hit(mx, my)) { b.action.run(); break; }
        }
        Result r = pending;
        pending = Result.NOTHING;
        return r;
    }

    /** Mouse wheel over a settings row changes that setting. */
    public Result scroll(double mx, double my, double dy) {
        if (screen != Screen.SETTINGS || dy == 0) return Result.NOTHING;
        for (int i = 0; i < rows.size() && i < options.size(); i++) {
            float[] r = rows.get(i);
            if (mx >= r[0] && mx < r[0] + r[2] && my >= r[1] && my < r[1] + r[3]) {
                options.get(i).change(dy > 0 ? 1 : -1);
                return Result.CHANGED;
            }
        }
        return Result.NOTHING;
    }
}
