package potatocraft.net;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

/** Writes Minecraft protocol types into a growable byte array. */
public final class Out {
    private byte[] a = new byte[64];
    private int n;

    private void ensure(int k) {
        if (n + k > a.length) a = Arrays.copyOf(a, Math.max(a.length * 2, n + k));
    }

    public Out u8(int v) { ensure(1); a[n++] = (byte) v; return this; }
    public Out bool(boolean v) { return u8(v ? 1 : 0); }
    public Out i16(int v) { return u8(v >> 8).u8(v); }
    public Out i32(int v) { return u8(v >> 24).u8(v >> 16).u8(v >> 8).u8(v); }
    public Out i64(long v) { return i32((int) (v >> 32)).i32((int) v); }
    public Out f32(float v) { return i32(Float.floatToIntBits(v)); }
    public Out f64(double v) { return i64(Double.doubleToLongBits(v)); }

    public Out varInt(int v) {
        while ((v & ~0x7F) != 0) {
            u8((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        return u8(v);
    }

    public Out str(String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        varInt(b.length);
        return bytes(b);
    }

    public Out bytes(byte[] b) { return bytes(b, 0, b.length); }

    public Out bytes(byte[] b, int off, int len) {
        ensure(len);
        System.arraycopy(b, off, a, n, len);
        n += len;
        return this;
    }

    public Out uuid(UUID u) { return i64(u.getMostSignificantBits()).i64(u.getLeastSignificantBits()); }

    public Out position(int x, int y, int z) {
        long v = ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
        return i64(v);
    }

    public int size() { return n; }
    public byte[] array() { return a; }
    public byte[] toArray() { return Arrays.copyOf(a, n); }
}
