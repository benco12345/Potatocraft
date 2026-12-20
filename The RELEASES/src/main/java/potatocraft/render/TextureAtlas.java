package potatocraft.render;

import org.lwjgl.BufferUtils;
import potatocraft.world.Blocks;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.opengl.GL11.*;

/**
 * Builds Minecraft-style 16x16 pixel textures for every block, drawn in code from the block's
 * name and colour (no Mojang images are used), and packs them into one 1024x1024 atlas.
 * Blocks get tileTop / tileSide / tileBottom indexes that the mesher turns into texture coordinates.
 */
public final class TextureAtlas {
    public static final int TILE = 16, GRID = 64, SIZE = TILE * GRID; // 64 x 64 tiles
    private final int[] pixels = new int[SIZE * SIZE];
    private final Map<String, Integer> tiles = new HashMap<>();
    private int next = 1; // tile 0 = plain fallback
    private int textureId;

    public TextureAtlas(Blocks blocks) {
        fill(0, solid(0x808080));
        int n = blocks.kind.length;
        blocks.tileTop = new int[n];
        blocks.tileSide = new int[n];
        blocks.tileBottom = new int[n];
        blocks.flat = new boolean[n];
        for (int s = 0; s < n; s++) {
            String name = blocks.name[s];
            if (name == null) continue;
            byte kind = blocks.kind[s];
            int top = blocks.topColor[s], side = blocks.sideColor[s];
            blocks.flat[s] = isFlat(name);
            blocks.tileTop[s] = tile(name, 0, top, side, kind);
            blocks.tileSide[s] = tile(name, 1, top, side, kind);
            blocks.tileBottom[s] = tile(name, 2, top, side, kind);
        }
    }

    /** Thin things lying on the ground, drawn as a flat quad instead of a cross. */
    static boolean isFlat(String n) {
        return n.contains("carpet") || n.endsWith("rail") || n.equals("redstone_wire") || n.endsWith("pressure_plate")
                || n.equals("snow") || n.equals("lily_pad") || n.equals("leaf_litter") || n.equals("pink_petals")
                || n.equals("wildflowers") || n.equals("frogspawn");
    }

    /** UV of a tile: {u0, v0, u1, v1}, pulled in slightly so neighbouring tiles never bleed in. */
    public static float[] uv(int tile) {
        float e = 0.02f / SIZE;
        float u0 = (tile % GRID) / (float) GRID, v0 = (tile / GRID) / (float) GRID;
        float d = 1f / GRID;
        return new float[]{u0 + e, v0 + e, u0 + d - e, v0 + d - e};
    }

    public void upload() {
        ByteBuffer buf = BufferUtils.createByteBuffer(SIZE * SIZE * 4);
        for (int p : pixels) buf.put((byte) (p >> 16)).put((byte) (p >> 8)).put((byte) p).put((byte) (p >>> 24));
        buf.flip();
        textureId = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, textureId);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, SIZE, SIZE, 0, GL_RGBA, GL_UNSIGNED_BYTE, buf);
        glBindTexture(GL_TEXTURE_2D, 0);
    }

    public int textureId() { return textureId; }

    // ------------------------------------------------------------------ tile building

    private int tile(String name, int face, int top, int side, byte kind) {
        String key = name + "#" + face;
        Integer t = tiles.get(key);
        if (t != null) return t;
        // faces that look the same share one tile
        int[] px = draw(name, face, top, side, kind);
        if (face != 1) {
            int[] sidePx = draw(name, 1, top, side, kind);
            if (java.util.Arrays.equals(px, sidePx)) {
                int st = tile(name, 1, top, side, kind);
                tiles.put(key, st);
                return st;
            }
        }
        if (next >= GRID * GRID) { tiles.put(key, 0); return 0; }
        int id = next++;
        fill(id, px);
        tiles.put(key, id);
        return id;
    }

    private void fill(int tile, int[] px) {
        int ox = (tile % GRID) * TILE, oy = (tile / GRID) * TILE;
        for (int y = 0; y < TILE; y++) System.arraycopy(px, y * TILE, pixels, (oy + y) * SIZE + ox, TILE);
    }

    // ------------------------------------------------------------------ helpers

    private static int seedOf(String s) { return s.hashCode() * 0x9E3779B1; }

    private static float rnd(int x, int y, int seed) {
        int h = x * 374761393 + y * 668265263 + seed * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFF) / 65535f;
    }

    private static int shade(int rgb, float f) {
        int r = clamp((int) (((rgb >> 16) & 255) * f)), g = clamp((int) (((rgb >> 8) & 255) * f)), b = clamp((int) ((rgb & 255) * f));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int alpha(int argb, int a) { return (argb & 0xFFFFFF) | (a << 24); }

    private static int clamp(int v) { return v < 0 ? 0 : Math.min(255, v); }

    private static int[] solid(int rgb) {
        int[] p = new int[256];
        java.util.Arrays.fill(p, 0xFF000000 | rgb);
        return p;
    }

    private static int[] noise(int rgb, float amp, int seed) {
        int[] p = new int[256];
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) p[y * 16 + x] = shade(rgb, 1 + (rnd(x, y, seed) - 0.5f) * amp);
        return p;
    }

    private static boolean has(String n, String... parts) {
        for (String s : parts) if (n.contains(s)) return true;
        return false;
    }

    // ------------------------------------------------------------------ patterns

    private int[] draw(String n, int face, int top, int side, byte kind) {
        int seed = seedOf(n) + face * 7919;
        int base = face == 0 ? top : side;
        if (kind == Blocks.PLANT && !isFlat(n)) return plant(n, side, seed);
        if (isFlat(n)) return flat(n, side, seed);

        if (n.equals("water") || n.equals("bubble_column")) return water(side, seed);
        if (n.equals("lava")) return lava(seed);
        if (n.contains("glass")) return glass(n, side, seed);
        if (n.equals("grass_block") || n.equals("mycelium") || n.equals("podzol") || n.endsWith("nylium")) {
            if (face == 0) return noise(top, 0.28f, seed);
            if (face == 2) return dirt(n.endsWith("nylium") ? 0x6F3535 : 0x866043, seed);
            return grassSide(top, n.endsWith("nylium") ? 0x6F3535 : 0x866043, seed);
        }
        if (n.endsWith("_leaves")) return leaves(side, seed);
        if ((n.endsWith("_log") || n.endsWith("_wood") || n.endsWith("_stem") || n.endsWith("_hyphae")) && !n.contains("mushroom")) {
            if (face != 1 && n.endsWith("_log") || face != 1 && n.endsWith("_stem")) return rings(top, side, seed);
            return bark(side, seed);
        }
        if (n.contains("_ore") || n.equals("ancient_debris")) return ore(n, seed);
        if (n.contains("brick") && !n.contains("mud_brick")) return bricks(side, seed, 0xA8A29A);
        if (n.contains("mud_brick")) return bricks(side, seed, 0x6E5A48);
        if (n.contains("cobble") || n.equals("mossy_cobblestone")) return cobble(side, seed, n.contains("mossy"));
        if (n.contains("planks") || (has(n, "stairs", "slab", "fence", "door", "trapdoor") && woodLike(n))) return planks(side, seed);
        if (n.equals("crafting_table")) return face == 0 ? framed(planks(top, seed), 0x5A3A1A) : framed(planks(side, seed), 0x4A2E14);
        if (n.equals("bookshelf") || n.endsWith("bookshelf")) return face == 1 ? bookshelf(seed) : planks(0xB48E57, seed);
        if (n.equals("tnt")) return face == 1 ? tnt() : noise(face == 0 ? 0xB0B0B0 : 0xA03020, 0.1f, seed);
        if (n.contains("pumpkin") || n.equals("melon")) return ridges(base, seed);
        if (n.contains("sandstone")) return face == 1 ? bands(base, seed) : noise(base, 0.1f, seed);
        if (n.contains("sand") || n.contains("concrete_powder") || n.equals("snow_block") || n.equals("powder_snow") || n.equals("clay"))
            return noise(base, 0.14f, seed);
        if (n.contains("gravel")) return blobs(base, seed, 0.45f);
        if (n.contains("dirt") || n.contains("mud") || n.equals("farmland") || n.contains("soul_soil")) return dirt(base, seed);
        if (n.contains("wool")) return wool(base, seed);
        if (n.contains("concrete")) return noise(base, 0.05f, seed);
        if (n.contains("terracotta")) return noise(base, 0.1f, seed);
        if (n.equals("bedrock")) return noise(base, 0.75f, seed);
        if (n.contains("obsidian")) return specks(base, 0x5A2A8A, seed, 0.12f);
        if (n.equals("netherrack")) return specks(base, 0x4A1A1A, seed, 0.18f);
        if (n.contains("ice")) return noise(base, 0.1f, seed);
        if (n.endsWith("_block") && has(n, "iron", "gold", "diamond", "emerald", "lapis", "netherite", "copper", "redstone", "coal", "amethyst"))
            return bevel(base, seed);
        if (has(n, "furnace", "smoker", "dispenser", "dropper", "observer")) return framed(stone(0x7D7D7D, seed), 0x3A3A3A);
        if (has(n, "chest", "barrel")) return framed(planks(side, seed), 0x3A2410);
        return stone(base, seed);
    }

    private static boolean woodLike(String n) {
        return has(n, "oak", "spruce", "birch", "jungle", "acacia", "mangrove", "cherry", "bamboo", "crimson", "warped");
    }

    private static int[] stone(int c, int seed) {
        int[] p = new int[256];
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            float f = 1 + (rnd(x, y, seed) - 0.5f) * 0.18f + (rnd(x / 2, y / 2, seed + 3) - 0.5f) * 0.12f;
            if (rnd(x, y, seed + 9) < 0.06f) f *= 0.82f;
            p[y * 16 + x] = shade(c, f);
        }
        return p;
    }

    private static int[] dirt(int c, int seed) {
        int[] p = new int[256];
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            float r = rnd(x, y, seed);
            float f = 1 + (r - 0.5f) * 0.3f;
            if (r < 0.08f) f = 0.72f;
            else if (r > 0.95f) f = 1.18f;
            p[y * 16 + x] = shade(c, f);
        }
        return p;
    }

    private static int[] grassSide(int grass, int dirtColor, int seed) {
        int[] p = dirt(dirtColor, seed);
        for (int x = 0; x < 16; x++) {
            int h = 3 + (rnd(x, 0, seed + 1) < 0.45f ? 1 : 0) + (rnd(x, 1, seed + 2) < 0.15f ? 1 : 0);
            for (int y = 0; y < h; y++) p[y * 16 + x] = shade(grass, 0.9f + rnd(x, y, seed + 5) * 0.2f);
        }
        return p;
    }

    private static int[] leaves(int c, int seed) {
        int[] p = new int[256];
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            float r = rnd(x, y, seed);
            float f = 0.8f + r * 0.4f;
            if (rnd(x, y, seed + 4) < 0.13f) f = 0.5f;
            p[y * 16 + x] = shade(c, f);
        }
        return p;
    }

    private static int[] bark(int c, int seed) {
        int[] p = new int[256];
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            float f = 1 + (rnd(x, 0, seed) - 0.5f) * 0.35f + (rnd(x, y / 3, seed + 1) - 0.5f) * 0.18f;
            if (rnd(x, y / 4, seed + 2) < 0.08f) f *= 0.7f;
            p[y * 16 + x] = shade(c, f);
        }
        return p;
    }

    private static int[] rings(int inner, int barkColor, int seed) {
        int[] p = new int[256];
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            double d = Math.sqrt((x - 7.5) * (x - 7.5) + (y - 7.5) * (y - 7.5));
            if (x == 0 || y == 0 || x == 15 || y == 15) p[y * 16 + x] = shade(barkColor, 0.9f + rnd(x, y, seed) * 0.2f);
            else p[y * 16 + x] = shade(inner, (((int) (d * 1.1)) % 2 == 0 ? 0.88f : 1.04f) + (rnd(x, y, seed) - 0.5f) * 0.06f);
        }
        return p;
    }

    private static int[] planks(int c, int seed) {
        int[] p = new int[256];
        for (int y = 0; y < 16; y++) {
            int row = y / 4;
            int seam = (int) (rnd(row, 0, seed) * 16);
            for (int x = 0; x < 16; x++) {
                float f = 1 + (rnd(x / 3, y, seed + 1) - 0.5f) * 0.14f;
                if (y % 4 == 3) f = 0.68f;
                else if (x == seam) f *= 0.78f;
                p[y * 16 + x] = shade(c, f);
            }
        }
        return p;
    }

    private static int[] bricks(int c, int seed, int mortar) {
        int[] p = new int[256];
        for (int y = 0; y < 16; y++) {
            int off = (y / 4) % 2 == 0 ? 0 : 4;
            for (int x = 0; x < 16; x++) {
                boolean m = y % 4 == 3 || (x + off) % 8 == 7;
                p[y * 16 + x] = m ? shade(mortar, 0.95f + rnd(x, y, seed) * 0.1f) : shade(c, 0.9f + rnd(x, y, seed) * 0.2f);
            }
        }
        return p;
    }

    private static int[] cobble(int c, int seed, boolean mossy) {
        int[] px = new int[6], py = new int[6];
        for (int i = 0; i < 6; i++) { px[i] = (int) (rnd(i, 1, seed) * 16); py[i] = (int) (rnd(i, 2, seed) * 16); }
        int[] p = new int[256];
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            double d1 = 99, d2 = 99;
            int best = 0;
            for (int i = 0; i < 6; i++) {
                for (int wx = -16; wx <= 16; wx += 16) for (int wy = -16; wy <= 16; wy += 16) {
                    double d = Math.hypot(x - px[i] - wx, y - py[i] - wy);
                    if (d < d1) { d2 = d1; d1 = d; best = i; } else if (d < d2) d2 = d;
                }
            }
            int col = mossy && rnd(best, 9, seed) < 0.4f ? 0x5A7A3A : c;
            float f = d2 - d1 < 1.1 ? 0.6f : 0.85f + rnd(best, 3, seed) * 0.3f + (rnd(x, y, seed) - 0.5f) * 0.08f;
            p[y * 16 + x] = shade(col, f);
        }
        return p;
    }

    private static int[] ore(String n, int seed) {
        int stoneColor = n.startsWith("deepslate") ? 0x4D4D50 : n.startsWith("nether") || n.equals("ancient_debris") ? 0x6F3535 : 0x7D7D7D;
        int oreColor = n.contains("coal") ? 0x1E1E1E : n.contains("iron") ? 0xD8AF93 : n.contains("gold") ? 0xF5D23C
                : n.contains("diamond") ? 0x5DECF5 : n.contains("redstone") ? 0xE01010 : n.contains("lapis") ? 0x2850C8
                : n.contains("emerald") ? 0x17DD62 : n.contains("copper") ? 0xE07A4A : n.contains("quartz") ? 0xEEE8E0
                : n.equals("ancient_debris") ? 0x6A4A3A : 0xFFFFFF;
        int[] p = stone(stoneColor, seed);
        for (int k = 0; k < 6; k++) {
            int cx = 2 + (int) (rnd(k, 1, seed) * 12), cy = 2 + (int) (rnd(k, 2, seed) * 12);
            for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                if (Math.abs(dx) + Math.abs(dy) == 2 && rnd(k + dx, dy, seed) < 0.6f) continue;
                int x = cx + dx, y = cy + dy;
                p[y * 16 + x] = shade(oreColor, dx == -1 && dy == -1 ? 1.2f : 0.85f + rnd(x, y, seed) * 0.25f);
            }
        }
        return p;
    }

    private static int[] glass(String n, int c, int seed) {
        boolean clear = n.equals("glass") || n.equals("glass_pane");
        int frame = clear ? 0xDCEFF2 : c;
        int[] p = new int[256];
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            boolean edge = x == 0 || y == 0 || x == 15 || y == 15;
            boolean streak = (x + y == 9 || x + y == 10) && x > 3 && x < 9 || (x + y == 13 && x > 7 && x < 12);
            if (edge) p[y * 16 + x] = alpha(shade(frame, 0.95f), 255);
            else if (streak) p[y * 16 + x] = alpha(0xFFFFFF, clear ? 150 : 170);
            else p[y * 16 + x] = clear ? 0x00FFFFFF : alpha(shade(c, 1f), 110);
        }
        return p;
    }

    private static int[] water(int c, int seed) {
        int[] p = new int[256];
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            float f = 1 + 0.12f * (float) Math.sin((x + y * 0.6) * 0.9) + (rnd(x, y, seed) - 0.5f) * 0.08f;
            p[y * 16 + x] = shade(c, f);
        }
        return p;
    }

    private static int[] lava(int seed) {
        int[] p = new int[256];
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            float r = rnd(x / 3, y / 3, seed);
            p[y * 16 + x] = r > 0.72f ? shade(0xFFC040, 0.95f + rnd(x, y, seed) * 0.1f) : shade(0xD5501A, 0.85f + rnd(x, y, seed) * 0.3f);
        }
        return p;
    }

    private static int[] wool(int c, int seed) {
        int[] p = new int[256];
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            float f = 1 + (rnd(x, y, seed) - 0.5f) * 0.1f;
            if ((x + y) % 4 == 0) f *= 0.93f;
            p[y * 16 + x] = shade(c, f);
        }
        return p;
    }

    private static int[] blobs(int c, int seed, float amp) {
        int[] p = new int[256];
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            float f = 1 + (rnd((x + (y / 3) % 2) / 3, y / 3, seed) - 0.5f) * amp + (rnd(x, y, seed + 1) - 0.5f) * 0.1f;
            p[y * 16 + x] = shade(c, f);
        }
        return p;
    }

    private static int[] specks(int c, int speck, int seed, float chance) {
        int[] p = noise(c, 0.25f, seed);
        for (int i = 0; i < 256; i++) if (rnd(i, 7, seed) < chance) p[i] = shade(speck, 0.9f + rnd(i, 8, seed) * 0.2f);
        return p;
    }

    private static int[] bands(int c, int seed) {
        int[] p = new int[256];
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            float f = 1 + (rnd(x, y, seed) - 0.5f) * 0.08f - (y % 5 == 0 ? 0.08f : 0);
            p[y * 16 + x] = shade(c, f);
        }
        return p;
    }

    private static int[] ridges(int c, int seed) {
        int[] p = new int[256];
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            float f = (x % 4 == 0 ? 0.78f : 1f) + (rnd(x, y, seed) - 0.5f) * 0.1f;
            p[y * 16 + x] = shade(c, f);
        }
        return p;
    }

    private static int[] bevel(int c, int seed) {
        int[] p = noise(c, 0.06f, seed);
        for (int i = 0; i < 16; i++) {
            p[i] = shade(c, 1.25f);
            p[i * 16] = shade(c, 1.2f);
            p[15 * 16 + i] = shade(c, 0.7f);
            p[i * 16 + 15] = shade(c, 0.75f);
        }
        return p;
    }

    private static int[] framed(int[] p, int frame) {
        for (int i = 0; i < 16; i++) {
            p[i] = shade(frame, 1f);
            p[15 * 16 + i] = shade(frame, 0.9f);
            p[i * 16] = shade(frame, 1f);
            p[i * 16 + 15] = shade(frame, 0.9f);
        }
        return p;
    }

    private static int[] bookshelf(int seed) {
        int[] p = planks(0xB48E57, seed);
        int[] books = {0xA02828, 0x2850A0, 0x2E8A3A, 0xC8A030, 0x6A3A8A, 0x8A5A2A};
        for (int shelf = 0; shelf < 2; shelf++) {
            int y0 = 1 + shelf * 8;
            for (int x = 1; x < 15; ) {
                int w = 1 + (int) (rnd(x, shelf, seed) * 2.5f);
                int col = books[(int) (rnd(x, shelf + 5, seed) * books.length)];
                int h = 5 + (int) (rnd(x, shelf + 9, seed) * 2);
                for (int bx = x; bx < Math.min(15, x + w); bx++) for (int y = y0 + 6 - h; y < y0 + 6; y++) p[y * 16 + bx] = shade(col, 0.9f + rnd(bx, y, seed) * 0.15f);
                x += w;
            }
        }
        return p;
    }

    private static int[] tnt() {
        int[] p = new int[256];
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            boolean band = y >= 6 && y <= 9;
            p[y * 16 + x] = band ? shade(0xE8E8E8, x % 3 == 0 ? 0.85f : 1f) : shade(0xC03020, x % 4 == 0 ? 0.8f : 1f);
        }
        return p;
    }

    // ------------------------------------------------------------------ thin things

    private static int[] flat(String n, int c, int seed) {
        if (n.endsWith("rail")) {
            int[] p = new int[256];
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
                if (y % 4 == 1 && x >= 1 && x <= 14) p[y * 16 + x] = shade(0x6B4A2A, 1f);
                if (x == 3 || x == 12) p[y * 16 + x] = shade(n.contains("powered") ? 0xC8A030 : 0x9A9A9A, 1f);
            }
            return p;
        }
        if (n.equals("redstone_wire")) {
            int[] p = new int[256];
            for (int i = 0; i < 16; i++) { p[7 * 16 + i] = 0xFFB01010; p[8 * 16 + i] = 0xFFB01010; p[i * 16 + 7] = 0xFFB01010; p[i * 16 + 8] = 0xFFB01010; }
            return p;
        }
        if (n.equals("lily_pad") || n.contains("petals") || n.equals("wildflowers") || n.equals("leaf_litter")) {
            int[] p = new int[256];
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
                double d = Math.hypot(x - 7.5, y - 7.5);
                if (d < 7 && !(n.equals("lily_pad") && x > 7 && Math.abs(y - 7.5) < 1.5)) p[y * 16 + x] = shade(c, 0.85f + rnd(x, y, seed) * 0.3f);
            }
            return p;
        }
        if (n.contains("carpet")) return wool(c, seed);
        return noise(c, 0.12f, seed);
    }

    private static int[] plant(String n, int c, int seed) {
        int[] p = new int[256];
        if (n.contains("torch") && !n.contains("flower")) {
            for (int y = 6; y < 16; y++) { p[y * 16 + 7] = 0xFF6B4A2A; p[y * 16 + 8] = 0xFF5A3A1A; }
            int flame = n.contains("soul") ? 0x60E0F0 : n.contains("redstone") ? 0xFF3020 : 0xFFD040;
            for (int y = 3; y < 6; y++) { p[y * 16 + 7] = shade(flame, 1f); p[y * 16 + 8] = shade(flame, 0.85f); }
            return p;
        }
        boolean flower = has(n, "poppy", "dandelion", "orchid", "allium", "bluet", "tulip", "daisy", "cornflower", "lily_of",
                "rose", "peony", "lilac", "sunflower", "wither_rose", "torchflower", "eyeblossom", "pitcher");
        if (flower) {
            int stem = 0xFF3E7A2A;
            for (int y = 7; y < 16; y++) p[y * 16 + 7] = stem;
            p[11 * 16 + 6] = stem; p[11 * 16 + 5] = stem; p[12 * 16 + 9] = stem; p[12 * 16 + 10] = stem;
            for (int y = 2; y < 8; y++) for (int x = 4; x < 11; x++) {
                double d = Math.hypot(x - 7, y - 4.5);
                if (d < 2.9) p[y * 16 + x] = d < 1.1 ? 0xFFF0D030 : shade(c, 0.85f + rnd(x, y, seed) * 0.3f);
            }
            return p;
        }
        if (n.contains("mushroom") || n.contains("fungus")) {
            for (int y = 9; y < 16; y++) { p[y * 16 + 7] = 0xFFE8E0D0; p[y * 16 + 8] = 0xFFD8D0C0; }
            for (int y = 5; y < 10; y++) for (int x = 3; x < 13; x++) if (Math.hypot(x - 7.5, (y - 9) * 1.6) < 5) p[y * 16 + x] = shade(c, 0.9f + rnd(x, y, seed) * 0.2f);
            return p;
        }
        if (n.contains("sapling") || n.contains("propagule")) {
            for (int y = 9; y < 16; y++) p[y * 16 + 7] = 0xFF6B4A2A;
            for (int y = 2; y < 11; y++) for (int x = 3; x < 13; x++) if (Math.hypot(x - 7.5, y - 6) < 4.5 && rnd(x, y, seed) > 0.15f) p[y * 16 + x] = shade(c, 0.8f + rnd(x, y, seed + 1) * 0.4f);
            return p;
        }
        // grass, ferns, crops, vines, kelp ...: a tuft of blades
        int blades = 7;
        for (int b = 0; b < blades; b++) {
            float x0 = 1 + rnd(b, 1, seed) * 13;
            int h = 7 + (int) (rnd(b, 2, seed) * 9);
            float lean = (rnd(b, 3, seed) - 0.5f) * 0.5f;
            for (int y = 15; y > 15 - h; y--) {
                int x = Math.round(x0 + lean * (15 - y));
                if (x < 0 || x > 15) continue;
                p[y * 16 + x] = shade(c, 0.75f + rnd(x, y, seed) * 0.45f);
            }
        }
        return p;
    }
}
