package potatocraft.world;

import java.util.concurrent.atomic.AtomicInteger;

/** One 16-wide column of the world. Sections that are all air stay null to save memory. */
public final class Chunk {
    public final int cx, cz;
    public final short[][] sections;
    /**
     * Light per section, 2048 bytes (two 4-bit values per byte), indexed like the protocol:
     * index 0 is the section just below the world, index i + 1 is block section i.
     * null = no data (sky counts as full daylight, block light as dark).
     */
    public final byte[][] skyLight, blockLight;
    /** Bit i set means section i needs its mesh rebuilt. */
    public final AtomicInteger dirty = new AtomicInteger();

    public Chunk(int cx, int cz, int sectionCount) {
        this.cx = cx;
        this.cz = cz;
        this.sections = new short[sectionCount][];
        this.skyLight = new byte[sectionCount + 2][];
        this.blockLight = new byte[sectionCount + 2][];
    }

    /** Shared arrays for all-dark and all-bright sections, so empty light data costs no memory. */
    public static final byte[] DARK = new byte[2048];
    public static final byte[] BRIGHT = new byte[2048];
    static { java.util.Arrays.fill(BRIGHT, (byte) 0xFF); }

    /** Stores light data, reusing the shared arrays for uniform sections. */
    public static byte[] compact(byte[] data) {
        if (data == null || data.length != 2048) return null;
        boolean allZero = true, allFull = true;
        for (byte b : data) {
            if (b != 0) allZero = false;
            if (b != (byte) 0xFF) allFull = false;
            if (!allZero && !allFull) return data;
        }
        return allZero ? DARK : BRIGHT;
    }

    /** Light level 0-15 at local x, z and block y relative to the world bottom (ry may be -16..height+15). */
    public int light(boolean sky, int lx, int ry, int lz) {
        int idx = (ry >> 4) + 1;
        byte[][] arr = sky ? skyLight : blockLight;
        if (idx < 0) return 0;
        if (idx >= arr.length) return sky ? 15 : 0;
        byte[] a = arr[idx];
        if (a == null) return sky ? 15 : 0;
        int i = ((ry & 15) << 8) | (lz << 4) | lx;
        int b = a[i >> 1];
        return (i & 1) == 0 ? b & 15 : (b >> 4) & 15;
    }

    public int get(int lx, int sy, int ly, int lz) {
        if (sy < 0 || sy >= sections.length) return 0;
        short[] s = sections[sy];
        return s == null ? 0 : s[(ly << 8) | (lz << 4) | lx] & 0xFFFF;
    }

    public void set(int lx, int sy, int ly, int lz, int state) {
        if (sy < 0 || sy >= sections.length) return;
        short[] s = sections[sy];
        if (s == null) {
            if (state == 0) return;
            s = new short[4096];
            sections[sy] = s;
        }
        s[(ly << 8) | (lz << 4) | lx] = (short) state;
    }

    public void markDirty(int sy) {
        if (sy < 0 || sy >= sections.length) return;
        int bit = 1 << sy;
        dirty.getAndUpdate(v -> v | bit);
    }

    public void markAllDirty() {
        dirty.set(sections.length >= 32 ? -1 : (1 << sections.length) - 1);
    }
}
