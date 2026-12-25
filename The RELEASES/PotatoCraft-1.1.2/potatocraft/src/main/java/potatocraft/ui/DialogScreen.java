package potatocraft.ui;

import potatocraft.net.Nbt;
import potatocraft.render.Hud;

import java.util.*;

/**
 * Server dialogs (the menu system added in Minecraft 1.21.6 and used by many plugins):
 * a title, body text, optional inputs (text boxes, toggles, option pickers, number sliders)
 * and buttons whose actions run commands, send a custom click to the server, copy text,
 * show a link, or open another dialog.
 */
public final class DialogScreen {
    /** What a button can make the game do. */
    public interface Actions {
        void command(String command);
        void custom(String id, Object payload);
        void suggest(String command);
        void url(String url);
        void copy(String text);
        void close();
        void open(Object dialog);
    }

    private static final class Input {
        String type, key, label;
        final StringBuilder text = new StringBuilder();
        int maxLength = 32;
        boolean bool;
        String onTrue = "true", onFalse = "false";
        final List<String[]> options = new ArrayList<>(); // {id, display}
        int option;
        float start, end, step, value;
    }

    private static final class ButtonDef {
        String label;
        Map<String, Object> action; // may be null (just closes)
    }

    private static final class Hit {
        final float x, y, w, h;
        final Runnable action;
        Hit(float x, float y, float w, float h, Runnable action) { this.x = x; this.y = y; this.w = w; this.h = h; this.action = action; }
    }

    private String title = "";
    private final List<String> body = new ArrayList<>();
    private final List<Input> inputs = new ArrayList<>();
    private final List<ButtonDef> buttons = new ArrayList<>();
    private ButtonDef exit;
    private boolean canEscape = true;
    private int columns = 2;
    private String afterAction = "close";
    private Input focus;
    private final List<Hit> hits = new ArrayList<>();
    private final Actions actions;

    @SuppressWarnings("unchecked")
    public DialogScreen(Object nbt, Actions actions) {
        this.actions = actions;
        if (!(nbt instanceof Map)) { title = "Server dialog"; return; }
        Map<String, Object> d = (Map<String, Object>) nbt;
        String type = strip(str(d.get("type"), "notice"));
        title = Nbt.formatted(d.get("title"));
        canEscape = !Boolean.FALSE.equals(bool(d.get("can_close_with_escape"), true));
        afterAction = str(d.get("after_action"), "close");
        // body: one element or a list
        Object b = d.get("body");
        List<Object> bodies = b instanceof List ? (List<Object>) b : b == null ? List.of() : List.of(b);
        for (Object o : bodies) {
            if (!(o instanceof Map)) continue;
            Map<String, Object> m = (Map<String, Object>) o;
            String bt = strip(str(m.get("type"), "plain_message"));
            if (bt.equals("plain_message")) for (String line : Nbt.formatted(m.get("contents")).split("\n")) body.add(line);
            else if (bt.equals("item") && m.get("item") instanceof Map) {
                Object id = ((Map<String, Object>) m.get("item")).get("id");
                body.add("\u00a77[item: " + id + "]");
            }
        }
        // inputs
        Object in = d.get("inputs");
        if (in instanceof List) for (Object o : (List<Object>) in) if (o instanceof Map) inputs.add(input((Map<String, Object>) o));
        // buttons by dialog type
        switch (type) {
            case "notice": buttons.add(button(d.get("action"), "OK")); break;
            case "confirmation": buttons.add(button(d.get("yes"), "Yes")); buttons.add(button(d.get("no"), "No")); break;
            case "multi_action":
                if (d.get("actions") instanceof List) for (Object o : (List<Object>) d.get("actions")) buttons.add(button(o, "?"));
                if (d.get("exit_action") != null) exit = button(d.get("exit_action"), "Back");
                if (d.get("columns") instanceof Number) columns = Math.max(1, ((Number) d.get("columns")).intValue());
                break;
            default:
                // dialog_list / server_links refer to data this client doesn't have: show what we can
                if (d.get("exit_action") != null) exit = button(d.get("exit_action"), "Back");
                break;
        }
        if (exit != null) buttons.add(exit);
        if (buttons.isEmpty()) { ButtonDef c = new ButtonDef(); c.label = "Close"; buttons.add(c); }
        for (Input i : inputs) if (i.type.equals("text")) { focus = i; break; }
    }

    private static String strip(String t) { return t.startsWith("minecraft:") ? t.substring(10) : t; }

    private static String str(Object o, String def) { return o instanceof String ? (String) o : def; }

    private static Boolean bool(Object o, boolean def) {
        if (o instanceof Boolean) return (Boolean) o;
        if (o instanceof Number) return ((Number) o).intValue() != 0;
        return def;
    }

    private static float num(Object o, float def) { return o instanceof Number ? ((Number) o).floatValue() : def; }

    @SuppressWarnings("unchecked")
    private Input input(Map<String, Object> m) {
        Input i = new Input();
        i.type = strip(str(m.get("type"), "text"));
        i.key = str(m.get("key"), "value");
        i.label = m.get("label") == null ? i.key : Nbt.formatted(m.get("label"));
        switch (i.type) {
            case "text":
                i.text.append(str(m.get("initial"), ""));
                i.maxLength = (int) num(m.get("max_length"), 32);
                break;
            case "boolean":
                i.bool = bool(m.get("initial"), false);
                i.onTrue = str(m.get("on_true"), "true");
                i.onFalse = str(m.get("on_false"), "false");
                break;
            case "single_option":
                if (m.get("options") instanceof List) {
                    for (Object o : (List<Object>) m.get("options")) {
                        if (o instanceof String) i.options.add(new String[]{(String) o, (String) o});
                        else if (o instanceof Map) {
                            Map<String, Object> op = (Map<String, Object>) o;
                            String id = str(op.get("id"), "?");
                            i.options.add(new String[]{id, op.get("display") == null ? id : Nbt.formatted(op.get("display"))});
                            if (Boolean.TRUE.equals(bool(op.get("initial"), false))) i.option = i.options.size() - 1;
                        }
                    }
                }
                break;
            case "number_range":
                i.start = num(m.get("start"), 0);
                i.end = num(m.get("end"), 10);
                i.step = num(m.get("step"), 0);
                i.value = num(m.get("initial"), (i.start + i.end) / 2);
                break;
            default: break;
        }
        return i;
    }

    @SuppressWarnings("unchecked")
    private static ButtonDef button(Object o, String def) {
        ButtonDef b = new ButtonDef();
        b.label = def;
        if (o instanceof Map) {
            Map<String, Object> m = (Map<String, Object>) o;
            if (m.get("label") != null) b.label = Nbt.formatted(m.get("label"));
            if (m.get("action") instanceof Map) b.action = (Map<String, Object>) m.get("action");
        }
        return b;
    }

    private String valueOf(Input i) {
        switch (i.type) {
            case "text": return i.text.toString();
            case "boolean": return i.bool ? i.onTrue : i.onFalse;
            case "single_option": return i.options.isEmpty() ? "" : i.options.get(i.option)[0];
            case "number_range": return i.value == Math.rint(i.value) ? Integer.toString((int) i.value) : Float.toString(i.value);
            default: return "";
        }
    }

    // ------------------------------------------------------------------ actions

    @SuppressWarnings("unchecked")
    private void run(ButtonDef b) {
        Map<String, Object> a = b.action;
        if (a != null) {
            String t = strip(str(a.get("type"), ""));
            switch (t) {
                case "run_command": actions.command(str(a.get("command"), "")); break;
                case "suggest_command": actions.suggest(str(a.get("command"), "")); break;
                case "open_url": actions.url(str(a.get("url"), "")); break;
                case "copy_to_clipboard": actions.copy(str(a.get("value"), "")); break;
                case "show_dialog": actions.open(a.get("dialog")); return;
                case "custom": actions.custom(str(a.get("id"), "minecraft:unknown"), a.get("payload")); break;
                case "dynamic/run_command": {
                    String cmd = str(a.get("template"), "");
                    for (Input i : inputs) cmd = cmd.replace("$(" + i.key + ")", valueOf(i));
                    actions.command(cmd);
                    break;
                }
                case "dynamic/custom": {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    for (Input i : inputs) {
                        switch (i.type) {
                            case "boolean": payload.put(i.key, i.bool); break;
                            case "number_range": payload.put(i.key, i.value); break;
                            default: payload.put(i.key, valueOf(i)); break;
                        }
                    }
                    if (a.get("additions") instanceof Map) payload.putAll((Map<String, Object>) a.get("additions"));
                    actions.custom(str(a.get("id"), "minecraft:unknown"), payload);
                    break;
                }
                default: break;
            }
        }
        if (!"none".equals(strip(afterAction))) actions.close();
    }

    /** Esc: runs the exit button if there is one, else closes (when allowed). */
    public void escape() {
        if (!canEscape) return;
        if (exit != null) run(exit);
        else actions.close();
    }

    // ------------------------------------------------------------------ drawing and input

    public void draw(Hud hud, int w, int h, double mx, double my) {
        hits.clear();
        int lh = hud.lineHeight();
        hud.rect(0, 0, w, h, 0x000000, 0.6f);
        float pw = Math.min(w - 30, 40 * lh);
        float x = (w - pw) / 2;
        int maxChars = Math.max(20, (int) ((pw - 20) / (6 * hud.scale)));
        List<String> lines = new ArrayList<>();
        for (String l : body) lines.addAll(potatocraft.Game.wrap(l, maxChars));
        int rowsOfButtons = (buttons.size() + columns - 1) / columns;
        float bh = lh * 1.9f;
        float total = lh * 2.2f + lines.size() * lh + inputs.size() * (lh * 2.6f) + rowsOfButtons * (bh + 6) + lh;
        float y = Math.max(6, (h - total) / 2);
        hud.textFormatted(title, (w - hud.formattedWidth(title)) / 2f, y, 0xFFFFFF, 1f);
        y += lh * 2.2f;
        for (String l : lines) { hud.textFormatted(l, x + 10, y, 0xFFFFFF, 1f); y += lh; }
        for (Input i : inputs) {
            hud.textFormatted(i.label, x + 10, y, 0xC0C0C0, 1f);
            float fy = y + lh, fh = lh * 1.4f, fw = pw - 20;
            switch (i.type) {
                case "text": {
                    boolean f = focus == i;
                    hud.rect(x + 10, fy, fw, fh, 0x000000, 1f);
                    hud.outline(x + 10, fy, fw, fh, f ? 0xFFFFFF : 0x909090, 1f, 1);
                    String t = i.text.toString();
                    if (t.length() > maxChars - 4) t = t.substring(t.length() - (maxChars - 4));
                    boolean blink = f && (System.nanoTime() / 400_000_000L) % 2 == 0;
                    hud.text(t + (blink ? "_" : ""), x + 14, fy + 2, 0xFFFFFF);
                    final Input fi = i;
                    hits.add(new Hit(x + 10, fy, fw, fh, () -> focus = fi));
                    break;
                }
                case "boolean":
                    button(hud, x + 10, fy, fw, fh, (i.bool ? "[x] " : "[ ] ") + "On", mx, my, () -> i.bool = !i.bool);
                    break;
                case "single_option": {
                    String disp = i.options.isEmpty() ? "-" : i.options.get(i.option)[1];
                    button(hud, x + 10, fy, fw, fh, "< " + Nbt.strip(disp) + " >", mx, my, () -> { if (!i.options.isEmpty()) i.option = (i.option + 1) % i.options.size(); });
                    break;
                }
                case "number_range": {
                    float bw = fh;
                    button(hud, x + 10, fy, bw, fh, "-", mx, my, () -> stepNumber(i, -1));
                    button(hud, x + 10 + fw - bw, fy, bw, fh, "+", mx, my, () -> stepNumber(i, 1));
                    hud.rect(x + 14 + bw, fy + fh / 2 - 2, fw - 2 * bw - 8, 4, 0x505050, 1f);
                    float f = i.end == i.start ? 0 : (i.value - i.start) / (i.end - i.start);
                    hud.rect(x + 14 + bw + (fw - 2 * bw - 14) * f, fy + 1, 6, fh - 2, 0xFFFFFF, 1f);
                    String v = valueOf(i);
                    hud.text(v, x + 10 + fw / 2 - hud.textWidth(v) / 2f, fy - lh + 1, 0xFFFF88);
                    break;
                }
                default: break;
            }
            y += lh * 2.6f;
        }
        y += lh * 0.4f;
        float gap = 6, bw = (pw - gap * (columns - 1)) / columns;
        for (int k = 0; k < buttons.size(); k++) {
            ButtonDef b = buttons.get(k);
            int c = k % columns, r = k / columns;
            button(hud, x + c * (bw + gap), y + r * (bh + gap), bw, bh, b.label, mx, my, () -> run(b));
        }
    }

    private static void stepNumber(Input i, int dir) {
        float st = i.step > 0 ? i.step : (i.end - i.start) / 10f;
        i.value = Math.max(Math.min(i.start, i.end), Math.min(Math.max(i.start, i.end), i.value + dir * st));
    }

    private void button(Hud hud, float x, float y, float w, float h, String label, double mx, double my, Runnable action) {
        boolean hover = mx >= x && mx < x + w && my >= y && my < y + h;
        hud.rect(x, y, w, h, hover ? 0x7A7AA8 : 0x6B6B6B, 1f);
        hud.outline(x, y, w, h, hover ? 0xFFFFFF : 0x000000, 1f, hover ? 2 : 1);
        hud.textFormatted(label, x + (w - hud.formattedWidth(label)) / 2, y + (h - hud.lineHeight()) / 2 + 1, 0xFFFFFF, 1f);
        hits.add(new Hit(x, y, w, h, action));
    }

    public void click(double mx, double my) {
        for (Hit hit : new ArrayList<>(hits)) {
            if (mx >= hit.x && mx < hit.x + hit.w && my >= hit.y && my < hit.y + hit.h) { hit.action.run(); return; }
        }
    }

    public void typed(int cp) {
        if (focus != null && focus.text.length() < focus.maxLength && cp >= 32) focus.text.appendCodePoint(cp);
    }

    public void backspace() {
        if (focus != null && focus.text.length() > 0) focus.text.setLength(focus.text.length() - 1);
    }

    public void paste(String s) { if (s != null) s.replace("\n", " ").codePoints().forEach(this::typed); }

    /** Enter presses the first button (like vanilla's default action). */
    public void enter() { if (!buttons.isEmpty()) run(buttons.get(0)); }
}
