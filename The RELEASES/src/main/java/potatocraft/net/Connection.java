package potatocraft.net;

import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/** TCP connection with Minecraft packet framing and zlib compression. */
public final class Connection implements Closeable {
    private final Socket socket;
    private final DataInputStream in;
    private final OutputStream out;
    private final Object writeLock = new Object();
    private final Inflater inflater = new Inflater();
    private final Deflater deflater = new Deflater(Deflater.BEST_SPEED);
    private volatile int threshold = -1;

    public Connection(String host, int port) throws IOException {
        socket = new Socket();
        socket.setTcpNoDelay(true);
        socket.connect(new InetSocketAddress(host, port), 5000);
        in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 1 << 16));
        out = new BufferedOutputStream(socket.getOutputStream(), 1 << 13);
    }

    public void setCompressionThreshold(int t) { threshold = t; }

    private static int readVarInt(DataInputStream in) throws IOException {
        int v = 0, shift = 0, b;
        do {
            b = in.readUnsignedByte();
            v |= (b & 0x7F) << shift;
            shift += 7;
            if (shift > 35) throw new IOException("VarInt too big");
        } while ((b & 0x80) != 0);
        return v;
    }

    /** Reads one packet. The returned buffer starts at the packet id. */
    public Buf read() throws IOException {
        int len = readVarInt(in);
        if (len <= 0 || len > (1 << 23)) throw new IOException("Bad packet length " + len);
        byte[] d = new byte[len];
        in.readFully(d);
        if (threshold < 0) return new Buf(d);

        Buf b = new Buf(d);
        int dataLen = b.varInt();
        if (dataLen == 0) return new Buf(d, b.p, d.length);
        if (dataLen > (1 << 25)) throw new IOException("Packet too large " + dataLen);

        byte[] r = new byte[dataLen];
        inflater.reset();
        inflater.setInput(d, b.p, d.length - b.p);
        try {
            int k = 0;
            while (k < dataLen) {
                int c = inflater.inflate(r, k, dataLen - k);
                if (c == 0 && (inflater.finished() || inflater.needsInput())) break;
                k += c;
            }
            if (k != dataLen) throw new IOException("Bad compressed packet");
        } catch (DataFormatException e) {
            throw new IOException(e);
        }
        return new Buf(r);
    }

    /** Sends a packet whose body already starts with its id. */
    public void send(Out packet) throws IOException {
        Out frame = new Out();
        int size = packet.size();
        int t = threshold;
        if (t < 0) {
            frame.varInt(size).bytes(packet.array(), 0, size);
        } else if (size < t) {
            frame.varInt(size + 1).varInt(0).bytes(packet.array(), 0, size);
        } else {
            byte[] compressed;
            synchronized (deflater) {
                deflater.reset();
                deflater.setInput(packet.array(), 0, size);
                deflater.finish();
                ByteArrayOutputStream bo = new ByteArrayOutputStream(size / 2 + 16);
                byte[] tmp = new byte[8192];
                while (!deflater.finished()) {
                    int c = deflater.deflate(tmp);
                    bo.write(tmp, 0, c);
                }
                compressed = bo.toByteArray();
            }
            Out inner = new Out().varInt(size).bytes(compressed);
            frame.varInt(inner.size()).bytes(inner.array(), 0, inner.size());
        }
        synchronized (writeLock) {
            out.write(frame.array(), 0, frame.size());
            out.flush();
        }
    }

    public boolean isOpen() { return !socket.isClosed(); }

    @Override
    public void close() {
        try { socket.close(); } catch (IOException ignored) { }
    }
}
