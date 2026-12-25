package potatocraft.ui;

import potatocraft.net.Nbt;
import potatocraft.render.Hud;

import java.util.*;

/**
 * Server-driven HUD parts that plugin servers use a lot: big titles and subtitles, boss bars,
 * the scoreboard sidebar and the Tab player list (header, footer and names). Main thread only.
 */
public final class HudState {
    // ---- titles (times are in ticks, like the server sends them)
    private String title, subtitle;
    private double titleStart = -1;
    private int fadeIn = 10, stay = 70, fadeOut = 20;

    // ---- boss bars
    private static final class Boss { String title = ""; float health = 1; int color = 5; }
    private final LinkedHashMap<UUID, Boss> bosses = new LinkedHashMap<>();
    private static final int[] BOSS_COLORS = {0xEC00B8, 0x00B7EC, 0xEC3500, 0x1DEC00, 0xE9EC00, 0x7B00EC, 0xECECEC};

    // ---- scoreboard
    private static final class Score { int value; String display, fixed; }
    private final Map<String, String> objectives = new HashMap<>();
    private final Map<String, Map<String, Score>> scores = new HashMap<>();
    public String sidebar;

    // ---- tab list
    private String tabHeader = "", tabFooter = "";

    private static double now() { return org.lwjgl.glfw.GLFW.glfwGetTime(); }

    public void setTitle(String t) { title = t; titleStart = now(); }
    public void setSubtitle(String t) { subtitle = t; }
    public void setTimes(int in, int st, int out) { fadeIn = Math.max(0, in); stay = Math.max(0, st); fadeOut = Math.max(0, out); }
    public void clearTitles(boolean reset) {
        title = null; subtitle = null; titleStart = -1;
        if (reset) { fadeIn = 10; stay = 70; fadeOut = 20; }
    }

    /** action: 0 add, 1 remove, 2 health, 3 title, 4 style, 5 flags. */
    public void boss(UUID id, int action, String t, float hp, int color) {
        if (action == 1) { bosses.remove(id); return; }
        Boss b = bosses.computeIfAbsent(id, k -> new Boss());
        if (t != null) b.title = t;
        if (hp >= 0) b.health = Math.max(0, Math.min(1, hp));
        if (color >= 0) b.color = color;
    }

    /** action: 0 add, 1 remove, 2 update. */
    public void objective(String name, int action, String display) {
        if (action == 1) { objectives.remove(name); scores.remove(name); if (name.equals(sidebar)) sidebar = null; return; }
        objectives.put(name, display == null ? name : display);
    }

    public void score(String owner, String obj, int value, String display, String fixed) {
        Score s = scores.computeIfAbsent(obj, k -> new HashMap<>()).computeIfAbsent(owner, k -> new Score());
        s.value = value;
        s.display = display;
        s.fixed = fixed;
    }

    public void resetScore(String owner, String obj) {
        if (obj == null) { for (Map<String, Score> m : scores.values()) m.remove(owner); }
        else { Map<String, Score> m = scores.get(obj); if (m != null) m.remove(owner); }
    }

    public void tabList(String header, String footer) { tabHeader = header; tabFooter = footer; }

    public void clearAll() {
        clearTitles(true);
        bosses.clear();
        objectives.clear();
        scores.clear();
        sidebar = null;
        tabHeader = "";
        tabFooter = "";
    }

    // ------------------------------------------------------------------ drawing

    public void draw(Hud hud, int w, int h, boolean showTab, List<String> players) {
        drawBosses(hud, w);
        drawSidebar(hud, w, h);
        drawTitles(hud, w, h);
        if (showTab) drawTab(hud, w, players);
    }

    private void drawBosses(Hud hud, int w) {
        float y = 6;
        float bw = Math.min(w - 20, 182 * hud.scale);
        for (Boss b : bosses.values()) {
            float tw = hud.formattedWidth(b.title);
            hud.textFormatted(b.title, (w - tw) / 2f, y, 0xFFFFFF, 1f);
            y += hud.lineHeight() + 1;
            float x = (w - bw) / 2f;
            int c = BOSS_COLORS[Math.max(0, Math.min(BOSS_COLORS.length - 1, b.color))];
            hud.rect(x, y, bw, 3 * hud.scale, 0x202020, 0.85f);
            hud.rect(x, y, bw * b.health, 3 * hud.scale, c, 1f);
            y += 3 * hud.scale + 6;
        }
    }

    private void drawSidebar(Hud hud, int w, int h) {
        if (sidebar == null) return;
        Map<String, Score> m = scores.get(sidebar);
        String head = objectives.getOrDefault(sidebar, sidebar);
        List<Map.Entry<String, Score>> rows = new ArrayList<>(m == null ? List.of() : m.entrySet());
        rows.sort((a, b) -> b.getValue().value != a.getValue().value
                ? Integer.compare(b.getValue().value, a.getValue().value) : a.getKey().compareTo(b.getKey()));
        if (rows.size() > 15) rows = rows.subList(0, 15);
        int lh = hud.lineHeight();
        float width = hud.formattedWidth(head);
        List<String[]> lines = new ArrayList<>();
        for (Map.Entry<String, Score> e : rows) {
            Score s = e.getValue();
            String left = s.display != null ? s.display : e.getKey();
            String right = s.fixed != null ? s.fixed : "\u00a7c" + s.value;
            lines.add(new String[]{left, right});
            width = Math.max(width, hud.formattedWidth(left) + hud.formattedWidth(right) + 12);
        }
        float x = w - width - 10, y = h / 2f - (lines.size() + 1) * lh / 2f;
        hud.rect(x - 3, y - 2, width + 6, lh + 2, 0x000000, 0.45f);
        hud.textFormatted(head, x + (width - hud.formattedWidth(head)) / 2, y, 0xFFFFFF, 1f);
        y += lh + 1;
        hud.rect(x - 3, y - 1, width + 6, lines.size() * lh + 2, 0x000000, 0.3f);
        for (String[] l : lines) {
            hud.textFormatted(l[0], x, y, 0xFFFFFF, 1f);
            hud.textFormatted(l[1], x + width - hud.formattedWidth(l[1]), y, 0xFF5555, 1f);
            y += lh;
        }
    }

    private void drawTitles(Hud hud, int w, int h) {
        if (titleStart < 0 || (title == null && subtitle == null)) return;
        double t = (now() - titleStart) * 20; // ticks since the title appeared
        double total = fadeIn + stay + fadeOut;
        if (t > total) { titleStart = -1; return; }
        float alpha = t < fadeIn ? (float) (t / Math.max(1, fadeIn)) : t > fadeIn + stay ? (float) ((total - t) / Math.max(1, fadeOut)) : 1f;
        alpha = Math.max(0.05f, Math.min(1, alpha));
        float old = hud.scale;
        if (title != null) {
            hud.scale = old * 2.2f;
            hud.textFormatted(title, (w - hud.formattedWidth(title)) / 2f, h * 0.32f, 0xFFFFFF, alpha);
        }
        if (subtitle != null) {
            hud.scale = old * 1.2f;
            hud.textFormatted(subtitle, (w - hud.formattedWidth(subtitle)) / 2f, h * 0.32f + old * 2.2f * 12, 0xFFFFFF, alpha);
        }
        hud.scale = old;
    }

    private void drawTab(Hud hud, int w, List<String> players) {
        int lh = hud.lineHeight();
        List<String> header = tabHeader == null || Nbt.strip(tabHeader).isBlank() ? List.of() : Arrays.asList(tabHeader.split("\n"));
        List<String> footer = tabFooter == null || Nbt.strip(tabFooter).isBlank() ? List.of() : Arrays.asList(tabFooter.split("\n"));
        List<String> names = new ArrayList<>(players);
        Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
        int cols = names.size() > 20 ? 3 : names.size() > 10 ? 2 : 1;
        int perCol = (names.size() + cols - 1) / Math.max(1, cols);
        float colW = 0;
        for (String n : names) colW = Math.max(colW, hud.formattedWidth(n) + 16);
        colW = Math.max(colW, 120);
        float width = Math.max(cols * colW, 200);
        for (String l : header) width = Math.max(width, hud.formattedWidth(l) + 16);
        for (String l : footer) width = Math.max(width, hud.formattedWidth(l) + 16);
        width = Math.min(width, w - 20);
        float height = (header.size() + perCol + footer.size()) * lh + 16;
        float x = (w - width) / 2, y = 20;
        hud.rect(x, y, width, height, 0x000000, 0.6f);
        float yy = y + 4;
        for (String l : header) { hud.textFormatted(l, (w - hud.formattedWidth(l)) / 2f, yy, 0xFFFFFF, 1f); yy += lh; }
        yy += 4;
        for (int i = 0; i < names.size(); i++) {
            int c = i / Math.max(1, perCol), r = i % Math.max(1, perCol);
            float cx = x + 6 + c * (width / cols), cy = yy + r * lh;
            hud.rect(cx - 2, cy - 1, width / cols - 8, lh, 0xFFFFFF, 0.12f);
            hud.textFormatted(names.get(i), cx, cy, 0xFFFFFF, 1f);
        }
        yy += perCol * lh + 4;
        for (String l : footer) { hud.textFormatted(l, (w - hud.formattedWidth(l)) / 2f, yy, 0xFFFFFF, 1f); yy += lh; }
    }
}
