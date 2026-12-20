package potatocraft.world;

import potatocraft.net.Buf;

import java.util.concurrent.ConcurrentHashMap;

/** Client-side copy of the blocks the server has sent us. */
public final class World {
    public final ConcurrentHashMap<Long, Chunk> chunks = new ConcurrentHashMap<>();
    public final Blocks blocks;
    public volatile int minY = -64;
    public volatile int sectionCount = 24;

    public World(Blocks blocks) { this.blocks = blocks; }

    public static long key(int cx, int cz) { return ((long) cx << 32) | (cz & 0xFFFFFFFFL); }

    public Chunk chunk(int cx, int cz) { return chunks.get(key(cx, cz)); }

    public boolean isLoaded(int x, int z) { return chunks.containsKey(key(x >> 4, z >> 4)); }

    /** Returns the block state, 0 for air or out of height, and -1 for an unloaded chunk. */
    public int get(int x, int y, int z) {
        Chunk c = chunks.get(key(x >> 4, z >> 4));
        if (c == null) return -1;
        int ry = y - minY;
        if (ry < 0) return 0;
        return c.get(x & 15, ry >> 4, ry & 15, z & 15);
    }

    public void set(int x, int y, int z, int state) {
        Chunk c = chunks.get(key(x >> 4, z >> 4));
        if (c == null) return;
        int ry = y - minY;
        if (ry < 0 || (ry >> 4) >= c.sections.length) return;
        int sy = ry >> 4, ly = ry & 15, lx = x & 15, lz = z & 15;
        c.set(lx, sy, ly, lz, state);
        c.markDirty(sy);
        if (ly == 0) c.markDirty(sy - 1);
        if (ly == 15) c.markDirty(sy + 1);
        if (lx == 0) markDirty(c.cx - 1, c.cz, sy);
        if (lx == 15) markDirty(c.cx + 1, c.cz, sy);
        if (lz == 0) markDirty(c.cx, c.cz - 1, sy);
        if (lz == 15) markDirty(c.cx, c.cz + 1, sy);
    }

    private void markDirty(int cx, int cz, int sy) {
        Chunk n = chunk(cx, cz);
        if (n != null) n.markDirty(sy);
    }

    public void clear() { chunks.clear(); }

    /** Light level 0-15 at a world position; unloaded or above the world counts as open sky. */
    public int light(boolean sky, int x, int y, int z) {
        Chunk c = chunks.get(key(x >> 4, z >> 4));
        if (c == null) return sky ? 15 : 0;
        return c.light(sky, x & 15, y - minY, z & 15);
    }

    /**
     * Reads light data (chunk packet tail or light_update): four bit masks, then the sky and block
     * light arrays. The masks are normally long arrays; if the numbers don't add up we retry them as
     * byte arrays. Returns the sections that changed (bit i = light section i), or 0 if unreadable.
     */
    public long readLight(Chunk c, Buf b) {
        int start = b.p;
        for (int attempt = 0; attempt < 2; attempt++) {
            b.p = start;
            try {
                java.util.BitSet sky = readMask(b, attempt == 0), block = readMask(b, attempt == 0);
                java.util.BitSet emptySky = readMask(b, attempt == 0), emptyBlock = readMask(b, attempt == 0);
                int skyCount = b.varInt();
                if (skyCount != sky.cardinality()) continue;
                byte[][] skyArrays = new byte[skyCount][];
                for (int i = 0; i < skyCount; i++) {
                    int n = b.varInt();
                    if (n != 2048) throw new IllegalStateException("bad light array");
                    skyArrays[i] = b.bytes(n);
                }
                int blockCount = b.varInt();
                if (blockCount != block.cardinality()) continue;
                byte[][] blockArrays = new byte[blockCount][];
                for (int i = 0; i < blockCount; i++) {
                    int n = b.varInt();
                    if (n != 2048) throw new IllegalStateException("bad light array");
                    blockArrays[i] = b.bytes(n);
                }
                long changed = 0;
                int si = 0, bi = 0;
                int total = c.skyLight.length;
                for (int i = 0; i < total; i++) {
                    if (sky.get(i)) { c.skyLight[i] = Chunk.compact(skyArrays[si++]); changed |= 1L << i; }
                    else if (emptySky.get(i)) { c.skyLight[i] = Chunk.DARK; changed |= 1L << i; }
                    if (block.get(i)) { c.blockLight[i] = Chunk.compact(blockArrays[bi++]); changed |= 1L << i; }
                    else if (emptyBlock.get(i)) { c.blockLight[i] = Chunk.DARK; changed |= 1L << i; }
                }
                return changed;
            } catch (RuntimeException e) {
                // try the other mask format
            }
        }
        b.p = start;
        return 0;
    }

    private static java.util.BitSet readMask(Buf b, boolean longs) {
        int n = b.varInt();
        if (n < 0 || n > 64) throw new IllegalStateException("bad mask");
        if (longs) {
            long[] l = new long[n];
            for (int i = 0; i < n; i++) l[i] = b.i64();
            return java.util.BitSet.valueOf(l);
        }
        return java.util.BitSet.valueOf(b.bytes(n));
    }

    /**
     * Decodes the chunk data buffer from a level_chunk_with_light packet.
     * Each section: block count (short), fluid count (short), block-state paletted
     * container (4096 entries), biome paletted container (64 entries, skipped).
     */
    public Chunk decodeChunk(int cx, int cz, byte[] data) {
        Buf b = new Buf(data);
        short[][] tmp = new short[64][];
        int count = 0;
        while (b.remaining() > 0 && count < 64) {
            b.i16(); // non-air block count
            b.i16(); // fluid count
            tmp[count] = readContainer(b, 4096, 9, true);
            readContainer(b, 64, 4, false);
            count++;
        }
        if (count > 0 && count != sectionCount) {
            sectionCount = count;
            minY = count == 24 ? -64 : 0;
        }
        Chunk c = new Chunk(cx, cz, Math.max(count, sectionCount));
        for (int i = 0; i < count; i++) c.sections[i] = tmp[i];
        c.markAllDirty();
        return c;
    }

    /** Reads a paletted container. Returns null for an all-air block section. */
    private static short[] readContainer(Buf b, int entries, int directFrom, boolean keep) {
        int bits = b.u8();
        if (bits == 0) {
            int value = b.varInt();
            if (!keep || value == 0) return null;
            short[] out = new short[entries];
            java.util.Arrays.fill(out, (short) value);
            return out;
        }
        int[] palette = null;
        if (bits < directFrom) {
            int n = b.varInt();
            palette = new int[n];
            for (int i = 0; i < n; i++) palette[i] = b.varInt();
        }
        int perLong = 64 / bits;
        int longs = (entries + perLong - 1) / perLong;
        if (!keep) {
            b.skip(longs * 8);
            return null;
        }
        short[] out = new short[entries];
        long mask = (1L << bits) - 1;
        int idx = 0;
        boolean any = false;
        for (int l = 0; l < longs; l++) {
            long v = b.i64();
            for (int j = 0; j < perLong && idx < entries; j++) {
                int raw = (int) ((v >>> (j * bits)) & mask);
                int state = palette == null ? raw : (raw < palette.length ? palette[raw] : 0);
                out[idx++] = (short) state;
                if (state != 0) any = true;
            }
        }
        return any ? out : null;
    }
}
