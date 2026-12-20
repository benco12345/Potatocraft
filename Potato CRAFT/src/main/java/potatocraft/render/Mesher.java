package potatocraft.render;

import potatocraft.world.Blocks;
import potatocraft.world.Chunk;
import potatocraft.world.World;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Turns one 16x16x16 section into two quad lists (opaque and see-through).
 * Only faces that touch a non-solid neighbour are emitted, so underground blocks cost nothing.
 *
 * Vertex format: 3 floats position, 2 floats texture uv, 4 bytes RGBA = 24 bytes.
 * Lighting uses the server's sky and block light; "smooth" also averages corners and adds
 * ambient occlusion (soft shadows where blocks meet), like Minecraft's smooth lighting.
 */
public final class Mesher {
    public static final int STRIDE = 24;

    /** Mesh settings, changed from the menu. Changing them rebuilds the world. */
    public static volatile boolean textures = true;
    public static volatile int lighting = 2;      // 0 off, 1 fast, 2 smooth
    public static volatile int skyDarken = 0;     // 0 at noon .. 11 at midnight

    /** Face corner positions, counter-clockwise seen from outside. Order: +Y, -Y, +X, -X, +Z, -Z. */
    static final float[][] FACES = {
            {0, 1, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0},
            {0, 0, 0, 1, 0, 0, 1, 0, 1, 0, 0, 1},
            {1, 0, 0, 1, 1, 0, 1, 1, 1, 1, 0, 1},
            {0, 0, 0, 0, 0, 1, 0, 1, 1, 0, 1, 0},
            {0, 0, 1, 1, 0, 1, 1, 1, 1, 0, 1, 1},
            {0, 0, 0, 0, 1, 0, 1, 1, 0, 1, 0, 0},
    };
    static final int[][] DIR = {{0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
    static final int[] NORMAL_AXIS = {1, 1, 0, 0, 2, 2};
    static final float[] SHADE = {1.0f, 0.5f, 0.8f, 0.8f, 0.65f, 0.65f};
    static final float[] AO = {0.45f, 0.62f, 0.8f, 1.0f};
    static final float[] BRIGHT = new float[16];
    static {
        for (int l = 0; l < 16; l++) BRIGHT[l] = 0.07f + 0.93f * (float) Math.pow(0.82, 15 - l);
    }

    public static final class Result {
        public final long key;
        public final int cx, cz, sy;
        public ByteBuffer opaque, trans;
        public int opaqueVerts, transVerts;

        Result(long key, int cx, int cz, int sy) {
            this.key = key;
            this.cx = cx;
            this.cz = cz;
            this.sy = sy;
        }
    }

    private static final class Builder {
        ByteBuffer buf = ByteBuffer.allocate(STRIDE * 4096).order(ByteOrder.nativeOrder());
        int verts;

        void ensure(int extraVerts) {
            if (buf.remaining() < extraVerts * STRIDE) {
                ByteBuffer n = ByteBuffer.allocate(Math.max(buf.capacity() * 2, buf.position() + extraVerts * STRIDE)).order(ByteOrder.nativeOrder());
                buf.flip();
                n.put(buf);
                buf = n;
            }
        }

        void v(float x, float y, float z, float u, float vv, int r, int g, int b, int a) {
            buf.putFloat(x).putFloat(y).putFloat(z).putFloat(u).putFloat(vv);
            buf.put((byte) r).put((byte) g).put((byte) b).put((byte) a);
            verts++;
        }

        ByteBuffer finish() {
            buf.flip();
            return buf;
        }
    }

    private final World world;
    private final Blocks blocks;

    public Mesher(World world) {
        this.world = world;
        this.blocks = world.blocks;
    }

    // padded 18x18x18 copy of the section and its neighbours: states and light
    private static int pi(int x, int y, int z) { return ((y + 1) * 18 + (z + 1)) * 18 + (x + 1); }

    public Result build(Chunk c, int sy, long key) {
        Result res = new Result(key, c.cx, c.cz, sy);
        short[] sec = sy < c.sections.length ? c.sections[sy] : null;
        if (sec == null) return res;

        boolean tex = textures;
        int lightMode = lighting;
        int darken = skyDarken;
        int baseX = c.cx << 4, baseY = world.minY + (sy << 4), baseZ = c.cz << 4;

        // gather the padded volume once, so every neighbour lookup after this is a plain array read
        int[] st = new int[18 * 18 * 18];
        byte[] lt = lightMode > 0 ? new byte[18 * 18 * 18] : null;
        for (int y = -1; y <= 16; y++) {
            for (int z = -1; z <= 16; z++) {
                for (int x = -1; x <= 16; x++) {
                    int idx = pi(x, y, z);
                    int s;
                    if (x >= 0 && x < 16 && y >= 0 && y < 16 && z >= 0 && z < 16) s = sec[(y << 8) | (z << 4) | x] & 0xFFFF;
                    else {
                        s = world.get(baseX + x, baseY + y, baseZ + z);
                        if (s < 0) s = 0;
                    }
                    st[idx] = s;
                    if (lt != null) {
                        int sky = world.light(true, baseX + x, baseY + y, baseZ + z);
                        int bl = world.light(false, baseX + x, baseY + y, baseZ + z);
                        lt[idx] = (byte) Math.max(sky - darken, bl);
                    }
                }
            }
        }

        Builder op = new Builder();
        Builder tr = new Builder();

        for (int i = 0; i < 4096; i++) {
            int state = sec[i] & 0xFFFF;
            if (state == 0) continue;
            byte kind = blocks.kind(state);
            if (kind == Blocks.AIR) continue;
            int lx = i & 15, lz = (i >> 4) & 15, ly = i >> 8;
            int noise = hash(baseX + lx, baseY + ly, baseZ + lz);

            if (kind == Blocks.PLANT) {
                float bright = lt == null ? 1f : BRIGHT[Math.max(0, Math.min(15, lt[pi(lx, ly, lz)]))];
                int tile = tileOf(state, 1);
                if (blocks.flat != null && blocks.flat[state]) emitFlat(op, lx, ly, lz, state, tile, tex, bright);
                else emitCross(op, lx, ly, lz, state, tile, tex, bright, noise);
                continue;
            }

            Builder out = (kind == Blocks.SOLID) ? op : tr;
            for (int f = 0; f < 6; f++) {
                int nx = lx + DIR[f][0], ny = ly + DIR[f][1], nz = lz + DIR[f][2];
                int ns = st[pi(nx, ny, nz)];
                byte nk = blocks.kind(ns);
                boolean visible;
                if (kind == Blocks.SOLID) visible = nk != Blocks.SOLID;
                else if (kind == Blocks.LIQUID) visible = nk != Blocks.SOLID && nk != Blocks.LIQUID;
                else visible = nk != Blocks.SOLID && ns != state; // glass, ice
                if (!visible) continue;

                int color = tex ? 0xFFFFFF : (f == 0 ? blocks.topColor[state] : blocks.sideColor[state]);
                float faceShade = SHADE[f] * (tex ? 1f : (0.94f + (noise & 15) * 0.008f));
                int a = kind == Blocks.SOLID ? 255 : kind == Blocks.LIQUID ? 180 : (tex ? 255 : 110);
                int tile = tileOf(state, f == 0 ? 0 : f == 1 ? 2 : 1);
                float[] uv = TextureAtlas.uv(tile);

                float topY = 1f;
                if (kind == Blocks.LIQUID && blocks.kind(st[pi(lx, ly + 1, lz)]) != Blocks.LIQUID) topY = 0.875f;

                out.ensure(4);
                float[] q = FACES[f];
                for (int k = 0; k < 4; k++) {
                    float vx = q[k * 3], vy = q[k * 3 + 1], vz = q[k * 3 + 2];
                    float light = 1f;
                    if (lt != null) {
                        if (lightMode == 1 || kind != Blocks.SOLID) {
                            light = BRIGHT[clampL(lt[pi(nx, ny, nz)])];
                        } else {
                            light = smoothLight(st, lt, nx, ny, nz, f, vx, vy, vz);
                        }
                    }
                    float s = faceShade * light;
                    int r = clamp((int) (((color >> 16) & 255) * s));
                    int g = clamp((int) (((color >> 8) & 255) * s));
                    int b = clamp((int) ((color & 255) * s));
                    float y = vy > 0.5f ? topY : vy;
                    // texture coordinates: top/bottom use x/z, sides use the horizontal axis and height
                    float tu, tv;
                    if (f <= 1) { tu = vx; tv = vz; }
                    else if (f <= 3) { tu = f == 2 ? 1 - vz : vz; tv = 1 - y; }
                    else { tu = f == 4 ? vx : 1 - vx; tv = 1 - y; }
                    out.v(lx + vx, ly + y, lz + vz, uv[0] + (uv[2] - uv[0]) * tu, uv[1] + (uv[3] - uv[1]) * tv, r, g, b, a);
                }
            }
        }
        res.opaque = op.finish();
        res.opaqueVerts = op.verts;
        res.trans = tr.finish();
        res.transVerts = tr.verts;
        return res;
    }

    private int tileOf(int state, int which) {
        int[] t = which == 0 ? blocks.tileTop : which == 2 ? blocks.tileBottom : blocks.tileSide;
        return t == null || state >= t.length ? 0 : t[state];
    }

    private boolean opaque(int[] st, int x, int y, int z) {
        return blocks.kind(st[pi(x, y, z)]) == Blocks.SOLID;
    }

    /** Smooth lighting for one corner: average light of the 4 cells around it, darkened by ambient occlusion. */
    private float smoothLight(int[] st, byte[] lt, int nx, int ny, int nz, int f, float vx, float vy, float vz) {
        int axis = NORMAL_AXIS[f];
        int[] d1 = new int[3], d2 = new int[3];
        int a1 = (axis + 1) % 3, a2 = (axis + 2) % 3;
        float[] v = {vx, vy, vz};
        d1[a1] = v[a1] > 0.5f ? 1 : -1;
        d2[a2] = v[a2] > 0.5f ? 1 : -1;
        int s1x = nx + d1[0], s1y = ny + d1[1], s1z = nz + d1[2];
        int s2x = nx + d2[0], s2y = ny + d2[1], s2z = nz + d2[2];
        int cx = nx + d1[0] + d2[0], cy = ny + d1[1] + d2[1], cz = nz + d1[2] + d2[2];
        boolean o1 = opaque(st, s1x, s1y, s1z), o2 = opaque(st, s2x, s2y, s2z), oc = opaque(st, cx, cy, cz);
        int ao = (o1 && o2) ? 0 : 3 - ((o1 ? 1 : 0) + (o2 ? 1 : 0) + (oc ? 1 : 0));
        int sum = clampL(lt[pi(nx, ny, nz)]), n = 1;
        if (!o1) { sum += clampL(lt[pi(s1x, s1y, s1z)]); n++; }
        if (!o2) { sum += clampL(lt[pi(s2x, s2y, s2z)]); n++; }
        if (!oc && !(o1 && o2)) { sum += clampL(lt[pi(cx, cy, cz)]); n++; }
        float avg = sum / (float) n;
        int lo = (int) avg;
        float frac = avg - lo;
        float b = BRIGHT[lo] + (BRIGHT[Math.min(15, lo + 1)] - BRIGHT[lo]) * frac;
        return b * AO[ao];
    }

    private static int clampL(int v) { return v < 0 ? 0 : Math.min(15, v); }

    /** Two crossed quads, both sides, for flowers, grass, torches and other thin blocks. */
    private void emitCross(Builder out, int x, int y, int z, int state, int tile, boolean tex, float bright, int noise) {
        int color = tex ? 0xFFFFFF : blocks.sideColor[state];
        float s = (tex ? 1f : 0.85f + (noise & 7) * 0.02f) * bright;
        int r = clamp((int) (((color >> 16) & 255) * s));
        int g = clamp((int) (((color >> 8) & 255) * s));
        int b = clamp((int) ((color & 255) * s));
        float[] uv = TextureAtlas.uv(tile);
        float a0 = 0.15f, a1 = 0.85f, h = tex ? 1f : 0.9f;
        out.ensure(16);
        float[][] quads = {
                {a0, 0, a0, a1, 0, a1, a1, h, a1, a0, h, a0},
                {a0, 0, a1, a1, 0, a0, a1, h, a0, a0, h, a1},
        };
        float[][] tuv = {{0, 1}, {1, 1}, {1, 0}, {0, 0}};
        for (float[] q : quads) {
            for (int k = 0; k < 4; k++)
                out.v(x + q[k * 3], y + q[k * 3 + 1], z + q[k * 3 + 2], uv[0] + (uv[2] - uv[0]) * tuv[k][0], uv[1] + (uv[3] - uv[1]) * tuv[k][1], r, g, b, 255);
            for (int k = 3; k >= 0; k--)
                out.v(x + q[k * 3], y + q[k * 3 + 1], z + q[k * 3 + 2], uv[0] + (uv[2] - uv[0]) * tuv[k][0], uv[1] + (uv[3] - uv[1]) * tuv[k][1], r, g, b, 255);
        }
    }

    /** Rails, carpets, snow layers, lily pads ...: one flat quad just above the block below. */
    private void emitFlat(Builder out, int x, int y, int z, int state, int tile, boolean tex, float bright) {
        String n = blocks.nameOf(state);
        float h = n.equals("snow") ? 0.125f : n.contains("carpet") ? 0.0625f : 0.02f;
        int color = tex ? 0xFFFFFF : blocks.sideColor[state];
        int r = clamp((int) (((color >> 16) & 255) * bright)), g = clamp((int) (((color >> 8) & 255) * bright)), b = clamp((int) ((color & 255) * bright));
        float[] uv = TextureAtlas.uv(tile);
        out.ensure(4);
        out.v(x, y + h, z, uv[0], uv[1], r, g, b, 255);
        out.v(x, y + h, z + 1, uv[0], uv[3], r, g, b, 255);
        out.v(x + 1, y + h, z + 1, uv[2], uv[3], r, g, b, 255);
        out.v(x + 1, y + h, z, uv[2], uv[1], r, g, b, 255);
    }

    private static int clamp(int v) { return v < 0 ? 0 : Math.min(255, v); }

    private static int hash(int x, int y, int z) {
        int h = x * 73856093 ^ y * 19349663 ^ z * 83492791;
        h ^= h >>> 13;
        h *= 0x5bd1e995;
        return h ^ (h >>> 15);
    }
}
