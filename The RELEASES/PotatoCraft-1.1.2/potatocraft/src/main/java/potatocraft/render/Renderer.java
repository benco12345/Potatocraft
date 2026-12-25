package potatocraft.render;

import org.lwjgl.system.MemoryUtil;
import potatocraft.world.Chunk;
import potatocraft.world.World;

import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL15.*;

/**
 * Draws the world with plain OpenGL 1.5 vertex buffers (works on very old integrated GPUs).
 * Meshes are built on a background thread and uploaded on the render thread.
 */
public final class Renderer {
    private static final class SectionMesh {
        int vboOpaque, opaqueVerts, vboTrans, transVerts;
        int cx, cz, sy;
    }

    private final World world;
    private final Mesher mesher;
    private final Map<Long, SectionMesh> meshes = new HashMap<>();
    private final Set<Long> pending = ConcurrentHashMap.newKeySet();
    private final ConcurrentLinkedQueue<Mesher.Result> results = new ConcurrentLinkedQueue<>();
    private final ExecutorService worker;
    public int drawnSections;

    public Renderer(World world, int threads) {
        this.world = world;
        this.mesher = new Mesher(world);
        this.worker = Executors.newFixedThreadPool(Math.max(1, threads), r -> {
            Thread t = new Thread(r, "mesher");
            t.setDaemon(true);
            t.setPriority(Thread.NORM_PRIORITY - 1);
            return t;
        });
    }

    static long key(int cx, int cz, int sy) {
        return ((long) (cx & 0x3FFFFF) << 42) | ((long) (cz & 0x3FFFFF) << 20) | (sy & 0xFFFFF);
    }

    /** Queues dirty sections near the camera for meshing, nearest first. */
    public void schedule(double camX, double camZ, int renderDistance) {
        int pcx = (int) Math.floor(camX) >> 4, pcz = (int) Math.floor(camZ) >> 4;
        List<Chunk> list = new ArrayList<>();
        for (Chunk c : world.chunks.values()) {
            if (c.dirty.get() == 0) continue;
            if (Math.abs(c.cx - pcx) > renderDistance + 1 || Math.abs(c.cz - pcz) > renderDistance + 1) continue;
            list.add(c);
        }
        list.sort(Comparator.comparingInt(c -> (c.cx - pcx) * (c.cx - pcx) + (c.cz - pcz) * (c.cz - pcz)));
        int budget = 48 - pending.size();
        for (Chunk c : list) {
            if (budget <= 0) break;
            int mask = c.dirty.getAndSet(0);
            for (int sy = 0; sy < c.sections.length && sy < 32; sy++) {
                if ((mask & (1 << sy)) == 0) continue;
                long k = key(c.cx, c.cz, sy);
                if (!pending.add(k)) {
                    c.markDirty(sy); // already building; redo afterwards
                    continue;
                }
                final int fsy = sy;
                budget--;
                worker.execute(() -> {
                    try {
                        results.add(mesher.build(c, fsy, k));
                    } catch (Throwable t) {
                        pending.remove(k);
                    }
                });
            }
        }
    }

    /** Uploads finished meshes. Call on the render thread. */
    public void upload(long maxNanos) {
        long start = System.nanoTime();
        Mesher.Result r;
        while ((r = results.poll()) != null) {
            pending.remove(r.key);
            Chunk live = world.chunk(r.cx, r.cz);
            if (live == null) { deleteMesh(r.key); continue; }
            SectionMesh m = meshes.get(r.key);
            if (r.opaqueVerts == 0 && r.transVerts == 0) {
                deleteMesh(r.key);
            } else {
                if (m == null) {
                    m = new SectionMesh();
                    m.cx = r.cx; m.cz = r.cz; m.sy = r.sy;
                    meshes.put(r.key, m);
                }
                m.vboOpaque = uploadBuffer(m.vboOpaque, r.opaque, r.opaqueVerts);
                m.opaqueVerts = r.opaqueVerts;
                m.vboTrans = uploadBuffer(m.vboTrans, r.trans, r.transVerts);
                m.transVerts = r.transVerts;
            }
            if (System.nanoTime() - start > maxNanos) break;
        }
    }

    private static int uploadBuffer(int vbo, ByteBuffer data, int verts) {
        if (verts == 0) {
            if (vbo != 0) glDeleteBuffers(vbo);
            return 0;
        }
        if (vbo == 0) vbo = glGenBuffers();
        int bytes = verts * Mesher.STRIDE;
        ByteBuffer direct = MemoryUtil.memAlloc(bytes);
        try {
            data.position(0).limit(bytes);
            direct.put(data).flip();
            glBindBuffer(GL_ARRAY_BUFFER, vbo);
            glBufferData(GL_ARRAY_BUFFER, direct, GL_STATIC_DRAW);
        } finally {
            MemoryUtil.memFree(direct);
        }
        return vbo;
    }

    private void deleteMesh(long k) {
        SectionMesh m = meshes.remove(k);
        if (m == null) return;
        if (m.vboOpaque != 0) glDeleteBuffers(m.vboOpaque);
        if (m.vboTrans != 0) glDeleteBuffers(m.vboTrans);
    }

    public void unloadChunk(int cx, int cz) {
        for (int sy = 0; sy < 32; sy++) deleteMesh(key(cx, cz, sy));
    }

    public void clearAll() {
        for (Long k : new ArrayList<>(meshes.keySet())) deleteMesh(k);
    }

    public int meshCount() { return meshes.size(); }

    /**
     * Draws all visible sections. The camera matrix must already hold the rotation only;
     * each section is translated relative to the camera to keep float precision.
     */
    public void draw(double cx, double cy, double cz, float fx, float fy, float fz, int renderDistance, float cosLimit, int atlasTexture) {
        boolean tex = Mesher.textures && atlasTexture != 0;
        glEnableClientState(GL_VERTEX_ARRAY);
        glEnableClientState(GL_COLOR_ARRAY);
        if (tex) {
            glEnableClientState(GL_TEXTURE_COORD_ARRAY);
            glEnable(GL_TEXTURE_2D);
            glBindTexture(GL_TEXTURE_2D, atlasTexture);
            glEnable(GL_ALPHA_TEST); // see-through pixels in flowers, grass, glass frames
            glAlphaFunc(GL_GREATER, 0.1f);
        }
        List<SectionMesh> visible = new ArrayList<>();
        double maxDist = renderDistance * 16 + 8;
        int minY = world.minY;
        for (SectionMesh m : meshes.values()) {
            double ox = (m.cx << 4) - cx, oy = minY + (m.sy << 4) - cy, oz = (m.cz << 4) - cz;
            double mx = ox + 8, my = oy + 8, mz = oz + 8;
            if (Math.abs(mx) > maxDist || Math.abs(mz) > maxDist) continue;
            double dist = Math.sqrt(mx * mx + my * my + mz * mz);
            if (dist > 20) {
                double dot = (mx * fx + my * fy + mz * fz) / dist;
                if (dot < cosLimit - 14.0 / dist) continue;
            }
            visible.add(m);
        }
        drawnSections = visible.size();

        for (SectionMesh m : visible) {
            if (m.opaqueVerts == 0) continue;
            drawMesh(m, m.vboOpaque, m.opaqueVerts, cx, cy, cz, minY);
        }

        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glDepthMask(false);
        glDisable(GL_CULL_FACE);
        for (SectionMesh m : visible) {
            if (m.transVerts == 0) continue;
            drawMesh(m, m.vboTrans, m.transVerts, cx, cy, cz, minY);
        }
        glEnable(GL_CULL_FACE);
        glDepthMask(true);
        glDisable(GL_BLEND);

        glBindBuffer(GL_ARRAY_BUFFER, 0);
        if (tex) {
            glDisable(GL_ALPHA_TEST);
            glBindTexture(GL_TEXTURE_2D, 0);
            glDisable(GL_TEXTURE_2D);
            glDisableClientState(GL_TEXTURE_COORD_ARRAY);
        }
        glDisableClientState(GL_COLOR_ARRAY);
        glDisableClientState(GL_VERTEX_ARRAY);
    }

    /** Rebuild every loaded section (after a lighting, texture or time-of-day change). */
    public void rebuildAll() {
        for (potatocraft.world.Chunk c : world.chunks.values()) c.markAllDirty();
    }

    private static void drawMesh(SectionMesh m, int vbo, int verts, double cx, double cy, double cz, int minY) {
        glPushMatrix();
        glTranslated((m.cx << 4) - cx, minY + (m.sy << 4) - cy, (m.cz << 4) - cz);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glVertexPointer(3, GL_FLOAT, Mesher.STRIDE, 0L);
        glTexCoordPointer(2, GL_FLOAT, Mesher.STRIDE, 12L);
        glColorPointer(4, GL_UNSIGNED_BYTE, Mesher.STRIDE, 20L);
        glDrawArrays(GL_QUADS, 0, verts);
        glPopMatrix();
    }

    public void shutdown() {
        worker.shutdownNow();
        clearAll();
    }
}
