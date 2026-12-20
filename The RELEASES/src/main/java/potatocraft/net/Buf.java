package potatocraft.net;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Reads Minecraft protocol types (big-endian, VarInts, strings) from a byte array. */
public final class Buf {
    public final byte[] a;
    public int p;
    public final int end;

    public Buf(byte[] a) { this(a, 0, a.length); }

    public Buf(byte[] a, int off, int end) {
        this.a = a;
        this.p = off;
        this.end = end;
    }

    public int remaining() { return end - p; }

    private void need(int n) {
        if (n < 0 || p + n > end) throw new IndexOutOfBoundsException("Packet ended early (need " + n + ", have " + remaining() + ")");
    }

    public int u8() { need(1); return a[p++] & 0xFF; }
    public byte i8() { return (byte) u8(); }
    public boolean bool() { return u8() != 0; }
    public short i16() { need(2); short v = (short) (((a[p] & 0xFF) << 8) | (a[p + 1] & 0xFF)); p += 2; return v; }

    public int i32() {
        need(4);
        int v = ((a[p] & 0xFF) << 24) | ((a[p + 1] & 0xFF) << 16) | ((a[p + 2] & 0xFF) << 8) | (a[p + 3] & 0xFF);
        p += 4;
        return v;
    }

    public long i64() { return ((long) i32() << 32) | (i32() & 0xFFFFFFFFL); }
    public float f32() { return Float.intBitsToFloat(i32()); }
    public double f64() { return Double.longBitsToDouble(i64()); }

    public int varInt() {
        int v = 0, shift = 0, b;
        do {
            b = u8();
            v |= (b & 0x7F) << shift;
            shift += 7;
            if (shift > 35) throw new RuntimeException("VarInt too big");
        } while ((b & 0x80) != 0);
        return v;
    }

    public long varLong() {
        long v = 0;
        int shift = 0, b;
        do {
            b = u8();
            v |= (long) (b & 0x7F) << shift;
            shift += 7;
            if (shift > 70) throw new RuntimeException("VarLong too big");
        } while ((b & 0x80) != 0);
        return v;
    }

    public String str() {
        int n = varInt();
        need(n);
        String s = new String(a, p, n, StandardCharsets.UTF_8);
        p += n;
        return s;
    }

    public byte[] bytes(int n) {
        need(n);
        byte[] r = new byte[n];
        System.arraycopy(a, p, r, 0, n);
        p += n;
        return r;
    }

    public void skip(int n) { need(n); p += n; }

    public UUID uuid() { return new UUID(i64(), i64()); }

    /** Block position packed into a long: x (26 bits), z (26 bits), y (12 bits). */
    public int[] position() {
        long v = i64();
        int x = (int) (v >> 38);
        int y = (int) (v << 52 >> 52);
        int z = (int) (v << 26 >> 38);
        return new int[]{x, y, z};
    }
}
