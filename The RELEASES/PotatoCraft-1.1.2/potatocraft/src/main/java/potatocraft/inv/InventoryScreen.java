package potatocraft.inv;

import potatocraft.render.Hud;

import java.util.ArrayList;
import java.util.List;

/**
 * Draws the inventory / container screen and turns mouse clicks into server clicks.
 * Items are drawn as flat coloured squares (no textures) with the count, a durability bar
 * and a tooltip with the item name.
 */
public final class InventoryScreen {
    /** What a click should do; the Game turns these into packets. */
    public interface Actions {
        void click(int windowId, int stateId, int slot, int button, int mode);
        void creativeSet(int slot, ItemStack item);
    }

    private static final class Rect {
        final float x, y, s;
        final int slot;      // window slot, or palette index when palette = true
        final boolean palette;
        Rect(float x, float y, float s, int slot, boolean palette) { this.x = x; this.y = y; this.s = s; this.slot = slot; this.palette = palette; }
        boolean hit(double mx, double my) { return mx >= x && mx < x + s && my >= y && my < y + s; }
    }

    // menu types (26.3 order)
    private static final int CRAFTING = 12, FURNACE = 14, BLAST_FURNACE = 10, SMOKER = 22;

    /**
     * Slot positions for the special menus, as {slot, column, row} on a 9-wide grid (halves allowed),
     * plus the number of rows they use. Anything not listed is drawn as a plain grid (chests, plugin menus).
     */
    private static float[][] special(int type) {
        switch (type) {
            case 6: case 7: return grid3x3(type == 7 ? 0 : 0);                                  // dispenser, dropper, crafter
            case 8: return new float[][]{{0, 1, 1}, {1, 3, 1}, {2, 6.5f, 1}};                      // anvil: 2 inputs -> result
            case 9: return new float[][]{{0, 4, 1}};                                              // beacon payment
            case 10: case 14: case 22: return new float[][]{{0, 2, 0}, {1, 2, 2}, {2, 6, 1}};    // furnaces
            case 11: return new float[][]{{0, 2, 2}, {1, 3.5f, 2.3f}, {2, 5, 2}, {3, 3.5f, 0}, {4, 0.5f, 0}}; // brewing stand
            case 12: return null;                                                                 // crafting table (own layout)
            case 13: return new float[][]{{0, 1, 1}, {1, 2, 1}};                                  // enchanting: item, lapis
            case 15: return new float[][]{{0, 2, 0.5f}, {1, 2, 1.5f}, {2, 6, 1}};                 // grindstone
            case 16: return new float[][]{{0, 2, 1}, {1, 3, 1}, {2, 4, 1}, {3, 5, 1}, {4, 6, 1}}; // hopper
            case 17: return new float[][]{{0, 4, 1}};                                             // lectern book
            case 18: return new float[][]{{0, 0.5f, 0.5f}, {1, 1.5f, 0.5f}, {2, 1, 1.5f}, {3, 7, 1}}; // loom
            case 19: return new float[][]{{0, 2, 1}, {1, 3, 1}, {2, 6.5f, 1}};                    // villager: 2 costs -> result
            case 21: return new float[][]{{0, 0.5f, 1}, {1, 1.5f, 1}, {2, 2.5f, 1}, {3, 6.5f, 1}}; // smithing
            case 23: return new float[][]{{0, 1, 0.5f}, {1, 1, 1.5f}, {2, 6.5f, 1}};              // cartography
            case 24: return new float[][]{{0, 1, 1}, {1, 7, 1}};                                  // stonecutter
            default: return null;
        }
    }

    private static float[][] grid3x3(int unused) {
        float[][] r = new float[9][];
        for (int i = 0; i < 9; i++) r[i] = new float[]{i, 3 + i % 3, i / 3};
        return r;
    }

    private static final String[] MENU_NAMES = {"Chest", "Chest", "Chest", "Chest", "Chest", "Chest", "Dispenser", "Crafter",
            "Anvil", "Beacon", "Blast Furnace", "Brewing Stand", "Crafting", "Enchant", "Furnace", "Grindstone", "Hopper",
            "Lectern", "Loom", "Trading", "Shulker Box", "Smithing", "Smoker", "Cartography Table", "Stonecutter"};

    private final Items items;
    private final Inventory inv;
    private final List<Rect> rects = new ArrayList<>();
    private float panelX, panelY, panelW, panelH, palX, palY, palW, palH, searchX, searchY, searchW, searchH;

    public boolean creative;
    public final StringBuilder search = new StringBuilder();
    public boolean searchFocused;
    private int paletteScroll;
    private final List<Integer> palette = new ArrayList<>();
    private String lastSearch = null;

    private potatocraft.world.Blocks blocks;
    private int atlasTex;

    /** Lets item icons use the block textures (3D cubes for blocks, pictures for plants). */
    public void setTextures(potatocraft.world.Blocks blocks, int atlasTex) {
        this.blocks = blocks;
        this.atlasTex = atlasTex;
    }

    public InventoryScreen(Items items, Inventory inv) {
        this.items = items;
        this.inv = inv;
    }

    private boolean showingContainer() { return inv.containerId >= 0; }

    private void rebuildPalette() {
        String q = search.toString().trim().toLowerCase().replace(' ', '_');
        if (q.equals(lastSearch)) return;
        lastSearch = q;
        palette.clear();
        for (int i = 1; i < items.count(); i++) {
            if (q.isEmpty() || items.nameOf(i).contains(q)) palette.add(i);
        }
        paletteScroll = 0;
    }

    private void layout(int w, int h, float scale) {
        rects.clear();
        boolean pal = creative && !showingContainer();
        int rowsNeeded = 9;
        float s = Math.min((h - 40 * scale) / (rowsNeeded + 1.6f), (w - 30) / (pal ? 19.5f : 10f));
        s = Math.max(16, Math.min(40, s));
        float gap = s * 0.25f;

        // ---- container / player panel
        float px, py;
        int containerRows;
        int n = inv.container.length;
        int cSlots = showingContainer() ? Math.max(0, n - 36) : 0;
        int type = inv.containerType;
        float[][] table = showingContainer() ? special(type) : null;
        boolean special = showingContainer() && (type == CRAFTING || table != null);
        if (!showingContainer()) containerRows = 4;
        else if (special) containerRows = 3;
        else containerRows = Math.max(1, (cSlots + 8) / 9);

        panelW = 9 * s + 2 * gap;
        panelH = gap + (containerRows * s) + gap * 2 + 3 * s + gap + s + gap + 12 * scale;
        float totalW = panelW + (pal ? (9 * s + 2 * gap + gap * 2) : 0);
        float left = (w - totalW) / 2;
        panelX = pal ? left + 9 * s + 2 * gap + gap * 2 : left;
        panelY = Math.max(4, (h - panelH) / 2);
        px = panelX + gap;
        py = panelY + gap + 12 * scale;

        if (!showingContainer()) {
            for (int i = 0; i < 4; i++) rects.add(new Rect(px, py + i * s, s, 5 + i, false));            // armor
            rects.add(new Rect(px + 3.5f * s, py + 3 * s, s, 45, false));                                  // offhand
            rects.add(new Rect(px + 5 * s, py + 0.5f * s, s, 1, false));
            rects.add(new Rect(px + 6 * s, py + 0.5f * s, s, 2, false));
            rects.add(new Rect(px + 5 * s, py + 1.5f * s, s, 3, false));
            rects.add(new Rect(px + 6 * s, py + 1.5f * s, s, 4, false));
            rects.add(new Rect(px + 8 * s, py + 1 * s, s, 0, false));                                      // result
        } else if (type == CRAFTING) {
            for (int i = 0; i < 9; i++) rects.add(new Rect(px + (1 + i % 3) * s, py + (i / 3) * s, s, 1 + i, false));
            rects.add(new Rect(px + 6.5f * s, py + s, s, 0, false));
        } else if (table != null) {
            for (float[] t : table) if ((int) t[0] < cSlots) rects.add(new Rect(px + t[1] * s, py + t[2] * s, s, (int) t[0], false));
        } else {
            for (int i = 0; i < cSlots; i++) rects.add(new Rect(px + (i % 9) * s, py + (i / 9) * s, s, i, false));
        }
        float invY = py + containerRows * s + gap * 2;
        int mainBase = showingContainer() ? cSlots : 9;
        int hotBase = showingContainer() ? cSlots + 27 : 36;
        for (int i = 0; i < 27; i++) rects.add(new Rect(px + (i % 9) * s, invY + (i / 9) * s, s, mainBase + i, false));
        float hotY = invY + 3 * s + gap;
        for (int i = 0; i < 9; i++) rects.add(new Rect(px + i * s, hotY, s, hotBase + i, false));

        // ---- creative palette
        if (pal) {
            rebuildPalette();
            palX = left;
            palY = panelY;
            palW = 9 * s + 2 * gap;
            palH = panelH;
            searchX = palX + gap;
            searchY = palY + gap;
            searchW = 9 * s;
            searchH = 12 * scale;
            float gy = searchY + searchH + gap;
            int rows = Math.max(1, (int) ((palY + palH - gap - gy) / s));
            int maxScroll = Math.max(0, (palette.size() + 8) / 9 - rows);
            paletteScroll = Math.max(0, Math.min(paletteScroll, maxScroll));
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < 9; c++) {
                    int idx = (paletteScroll + r) * 9 + c;
                    if (idx >= palette.size()) break;
                    rects.add(new Rect(palX + gap + c * s, gy + r * s, s, idx, true));
                }
            }
        }
    }

    public void scroll(double dy) {
        if (creative && !showingContainer()) paletteScroll -= (int) Math.signum(dy) * 2;
    }

    // ------------------------------------------------------------------ drawing

    public void draw(Hud hud, int w, int h, double mx, double my) {
        layout(w, h, hud.scale);
        hud.rect(0, 0, w, h, 0x000000, 0.45f);
        boolean pal = creative && !showingContainer();

        hud.rect(panelX, panelY, panelW, panelH, 0xC6C6C6, 1f);
        hud.outline(panelX, panelY, panelW, panelH, 0x555555, 1f, 2);
        String title = showingContainer()
                ? (potatocraft.net.Nbt.strip(inv.containerTitle).isEmpty()
                    ? (inv.containerType >= 0 && inv.containerType < MENU_NAMES.length ? MENU_NAMES[inv.containerType] : "Container")
                    : inv.containerTitle)
                : "Inventory";
        hud.textFormatted(title, panelX + 8, panelY + 6, 0x404040, 1f);
        boolean special = showingContainer() && (inv.containerType == CRAFTING || special(inv.containerType) != null)
                && inv.containerType != 6 && inv.containerType != 7 && inv.containerType != 16 && inv.containerType != 9 && inv.containerType != 17;
        if (special && !rects.isEmpty()) {
            float s = rects.get(0).s;
            float cy = panelY + 12 * hud.scale + s * 0.25f + s * 1.25f;
            hud.text("->", panelX + s * 0.25f + 5.2f * s, cy, 0x404040); // arrow toward the result slot
        }
        if (!showingContainer()) {
            float s = rects.get(0).s;
            hud.text("Crafting", panelX + 8 + 5 * s, panelY + 6, 0x404040);
        }

        if (pal) {
            hud.rect(palX, palY, palW, palH, 0xC6C6C6, 1f);
            hud.outline(palX, palY, palW, palH, 0x555555, 1f, 2);
            hud.rect(searchX, searchY, searchW, searchH, searchFocused ? 0x000000 : 0x303030, 1f);
            String q = search.length() == 0 && !searchFocused ? "Click to search items" : search + (searchFocused && ((System.nanoTime() / 400_000_000L) % 2 == 0) ? "_" : "");
            hud.text(q, searchX + 4, searchY + 2, search.length() == 0 && !searchFocused ? 0x999999 : 0xFFFFFF);
        }

        Rect hover = null;
        for (Rect r : rects) {
            hud.rect(r.x + 1, r.y + 1, r.s - 2, r.s - 2, 0x8B8B8B, 1f);
            hud.outline(r.x + 1, r.y + 1, r.s - 2, r.s - 2, 0x373737, 1f, 1);
            ItemStack st = stackAt(r);
            if (st != null) drawItem(hud, st, r.x, r.y, r.s, !r.palette);
            if (r.hit(mx, my)) {
                hover = r;
                hud.rect(r.x + 1, r.y + 1, r.s - 2, r.s - 2, 0xFFFFFF, 0.3f);
            }
        }

        ItemStack carried = inv.carried;
        if (carried != null) {
            float s = rects.isEmpty() ? 32 : rects.get(0).s;
            drawItem(hud, carried, (float) mx - s / 2, (float) my - s / 2, s, true);
        } else if (hover != null) {
            ItemStack st = stackAt(hover);
            if (st != null) tooltip(hud, st, mx, my, w, hover.palette);
        }
        String help = pal ? "Click item: get 1 in hand slot   Shift+click: 64   Del on a slot: clear   E: close"
                : "Left/right click: move   Shift+click: quick move   1-9: swap with hotbar   Q: drop   E: close";
        hud.text(help, Math.max(4, (w - hud.textWidth(help)) / 2f), h - hud.lineHeight() - 4, 0xDDDDDD);
    }

    private ItemStack stackAt(Rect r) {
        if (r.palette) return r.slot < palette.size() ? ItemStack.of(palette.get(r.slot), 1) : null;
        ItemStack[] arr = showingContainer() ? inv.container : inv.player;
        return r.slot >= 0 && r.slot < arr.length ? arr[r.slot] : null;
    }

    public void drawItem(Hud hud, ItemStack st, float x, float y, float s, boolean showCount) {
        int state = blocks != null && atlasTex != 0 && potatocraft.render.Mesher.textures
                && st.id >= 0 && st.id < items.isBlock.length && items.isBlock[st.id] ? blocks.stateOf(items.nameOf(st.id)) : -1;
        if (state >= 0 && blocks.tileSide != null) {
            byte kind = blocks.kind(state);
            float pad = s * 0.16f;
            if (kind == potatocraft.world.Blocks.PLANT) {
                hud.texRect(x + pad, y + pad, s - 2 * pad, s - 2 * pad, atlasTex, potatocraft.render.TextureAtlas.uv(blocks.tileSide[state]), 1f);
            } else {
                hud.isoBlock(x + pad, y + pad, s - 2 * pad, atlasTex,
                        potatocraft.render.TextureAtlas.uv(blocks.tileTop[state]), potatocraft.render.TextureAtlas.uv(blocks.tileSide[state]));
            }
            drawCountAndBar(hud, st, x, y, s, showCount);
            return;
        }
        int c = items.colorOf(st.id);
        float pad = s * (items.isBlock[st.id < items.isBlock.length && st.id >= 0 ? st.id : 0] ? 0.2f : 0.3f);
        hud.rect(x + pad, y + pad, s - 2 * pad, s - 2 * pad, c, 1f);
        hud.outline(x + pad, y + pad, s - 2 * pad, s - 2 * pad, darker(c), 1f, 1);
        if (st.enchanted) hud.outline(x + pad - 1, y + pad - 1, s - 2 * pad + 2, s - 2 * pad + 2, 0xB060FF, 0.9f, 1);
        String abbr = abbreviation(items.nameOf(st.id));
        float old = hud.scale;
        hud.scale = Math.max(1f, s / 22f);
        hud.text(abbr, x + pad + 1, y + pad + 1, brightness(c) > 140 ? 0x202020 : 0xF0F0F0);
        hud.scale = old;
        drawCountAndBar(hud, st, x, y, s, showCount);
    }

    private void drawCountAndBar(Hud hud, ItemStack st, float x, float y, float s, boolean showCount) {
        float old = hud.scale;
        hud.scale = Math.max(1f, s / 22f);
        if (st.enchanted) hud.rect(x + 2, y + 2, s - 4, s - 4, 0xB060FF, 0.18f);
        if (showCount && st.count > 1) {
            String cnt = Integer.toString(st.count);
            hud.text(cnt, x + s - hud.textWidth(cnt) - 2, y + s - hud.lineHeight() + 1, 0xFFFFFF);
        }
        hud.scale = old;
        if (st.maxDamage > 0 && st.damage > 0) {
            float f = Math.max(0, 1f - st.damage / (float) st.maxDamage);
            hud.rect(x + 3, y + s - 5, s - 6, 2, 0x000000, 1f);
            int col = f > 0.5f ? 0x40D040 : f > 0.2f ? 0xE0C030 : 0xE04030;
            hud.rect(x + 3, y + s - 5, (s - 6) * f, 2, col, 1f);
        }
    }

    private void tooltip(Hud hud, ItemStack st, double mx, double my, int w, boolean palette) {
        if (st.hideTooltip) return;
        String name = st.customName != null && !potatocraft.net.Nbt.strip(st.customName).isEmpty()
                ? st.customName : "\u00a7f" + items.pretty(st.id);
        List<String> lines = new ArrayList<>();
        lines.add(name);
        if (st.lore != null) for (String l : st.lore) lines.add(l.startsWith("\u00a7") ? l : "\u00a75\u00a7o" + l);
        if (st.maxDamage > 0 && st.damage > 0) lines.add("\u00a77Durability " + (st.maxDamage - st.damage) + "/" + st.maxDamage);
        if (st.enchanted && st.lore == null) lines.add("\u00a7bEnchanted");
        lines.add("\u00a78minecraft:" + items.nameOf(st.id));
        float tw = 0;
        for (String l : lines) tw = Math.max(tw, hud.formattedWidth(l));
        float lh = hud.lineHeight();
        float th = lh * lines.size() + 6;
        float x = (float) mx + 14, y = (float) my - 8;
        if (x + tw + 10 > w) x = Math.max(2, (float) mx - tw - 18);
        if (y + th > hud.height) y = Math.max(2, hud.height - th - 2);
        hud.rect(x, y, tw + 10, th, 0x100010, 0.94f);
        hud.outline(x, y, tw + 10, th, 0x5000A0, 1f, 1);
        for (int i = 0; i < lines.size(); i++) hud.textFormatted(lines.get(i), x + 5, y + 3 + i * lh, i == 0 ? 0xFFFFFF : 0xAAAAAA, 1f);
    }

    private static String abbreviation(String n) {
        String[] parts = n.split("_");
        if (parts.length == 1) return n.substring(0, Math.min(2, n.length())).toUpperCase();
        return ("" + parts[0].charAt(0) + parts[parts.length - 1].charAt(0)).toUpperCase();
    }

    private static int darker(int c) {
        return (((c >> 16) & 255) * 6 / 10 << 16) | (((c >> 8) & 255) * 6 / 10 << 8) | ((c & 255) * 6 / 10);
    }

    private static int brightness(int c) {
        return (((c >> 16) & 255) * 3 + ((c >> 8) & 255) * 6 + (c & 255)) / 10;
    }

    // ------------------------------------------------------------------ input

    /** mode: 0 pickup, 1 quick move, 2 swap with hotbar, 4 throw. */
    public void mouseClick(double mx, double my, int button, boolean shift, int selectedHotbar, Actions act) {
        if (creative && !showingContainer() && mx >= searchX && mx < searchX + searchW && my >= searchY && my < searchY + searchH) {
            searchFocused = true;
            return;
        }
        searchFocused = false;
        Rect r = rectAt(mx, my);
        int window = showingContainer() ? inv.containerId : 0;
        int state = showingContainer() ? inv.containerStateId : inv.playerStateId;
        if (r == null) {
            boolean inside = inPanel(mx, my);
            if (!inside && inv.carried != null) act.click(window, state, -999, button == 1 ? 1 : 0, 0); // drop what we hold
            return;
        }
        if (r.palette) {
            int id = palette.get(r.slot);
            act.creativeSet(36 + selectedHotbar, ItemStack.of(id, shift || button == 2 ? 64 : 1));
            return;
        }
        act.click(window, state, r.slot, button == 1 ? 1 : 0, shift ? 1 : 0);
    }

    /** Number key 1-9 over a slot swaps it with that hotbar slot. Returns true if handled. */
    public boolean hotbarKey(double mx, double my, int hotbarIndex, Actions act) {
        Rect r = rectAt(mx, my);
        if (r == null || r.palette) return false;
        int window = showingContainer() ? inv.containerId : 0;
        int state = showingContainer() ? inv.containerStateId : inv.playerStateId;
        act.click(window, state, r.slot, hotbarIndex, 2);
        return true;
    }

    public boolean dropKey(double mx, double my, boolean wholeStack, Actions act) {
        Rect r = rectAt(mx, my);
        if (r == null || r.palette) return false;
        int window = showingContainer() ? inv.containerId : 0;
        int state = showingContainer() ? inv.containerStateId : inv.playerStateId;
        act.click(window, state, r.slot, wholeStack ? 1 : 0, 4);
        return true;
    }

    /** Creative only: clear the hovered slot of our own inventory. */
    public boolean clearKey(double mx, double my, Actions act) {
        if (!creative || showingContainer()) return false;
        Rect r = rectAt(mx, my);
        if (r == null || r.palette) return false;
        act.creativeSet(r.slot, null);
        return true;
    }

    private Rect rectAt(double mx, double my) {
        for (Rect r : rects) if (r.hit(mx, my)) return r;
        return null;
    }

    private boolean inPanel(double mx, double my) {
        boolean inMain = mx >= panelX && mx < panelX + panelW && my >= panelY && my < panelY + panelH;
        boolean inPal = creative && !showingContainer() && mx >= palX && mx < palX + palW && my >= palY && my < palY + palH;
        return inMain || inPal;
    }
}
