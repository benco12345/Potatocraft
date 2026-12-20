package potatocraft.render;

import static org.lwjgl.opengl.GL11.*;

/** Day/night cycle from the server's clock: sky and fog colour, sun, moon and a simple cloud layer. */
public final class Sky {
    /** Time of day in ticks: 0 sunrise, 6000 noon, 12000 sunset, 18000 midnight. */
    public double dayTime = 6000;

    /** Vanilla's celestial angle: 0 at noon, 0.25 at sunset, 0.5 at midnight, 0.75 at sunrise. */
    public double angle() {
        double d = (dayTime / 24000.0 - 0.25) % 1.0;
        if (d < 0) d += 1;
        double e = 0.5 - Math.cos(d * Math.PI) / 2;
        return (d * 2 + e) / 3;
    }

    /** 1 in full daylight, 0 at night. */
    public float brightness() {
        float b = (float) (Math.cos(angle() * Math.PI * 2) * 2 + 0.5);
        return Math.max(0f, Math.min(1f, b));
    }

    /** How many levels skylight is lowered right now (0 day .. 11 night), like vanilla. */
    public int skyDarken() { return Math.round((1 - brightness()) * 11); }

    public float[] skyColor() {
        float b = brightness();
        float r = 0.47f * b + 0.01f, g = 0.65f * b + 0.012f, bl = 1.0f * b + 0.04f;
        return new float[]{Math.min(1, r), Math.min(1, g), Math.min(1, bl)};
    }

    public float[] fogColor() {
        float b = brightness();
        float[] c = {0.72f * b + 0.02f, 0.83f * b + 0.025f, 1.0f * b + 0.05f};
        // orange tint around sunrise and sunset
        double a = angle();
        double sun = Math.cos(a * Math.PI * 2);
        if (Math.abs(sun) < 0.4) {
            float t = (float) (1 - Math.abs(sun) / 0.4) * 0.45f;
            c[0] += (1.0f - c[0]) * t;
            c[1] += (0.55f - c[1]) * t;
            c[2] += (0.3f - c[2]) * t;
        }
        return c;
    }

    /** Draws sun and moon. Call with only the camera rotation on the matrix stack. */
    public void drawSunMoon() {
        glDisable(GL_FOG);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_CULL_FACE);
        double phi = angle() * Math.PI * 2 + Math.PI / 2;
        float dx = (float) Math.cos(phi), dy = (float) Math.sin(phi);
        body(dx, dy, 12f, 1f, 0.95f, 0.6f);       // sun
        body(-dx, -dy, 9f, 0.85f, 0.87f, 0.95f);  // moon
        glEnable(GL_CULL_FACE);
        glEnable(GL_DEPTH_TEST);
    }

    private static void body(float dx, float dy, float size, float r, float g, float b) {
        float dist = 100;
        float cx = dx * dist, cy = dy * dist;
        // square facing the camera along the sun direction (the sun moves in the X/Y plane)
        float ux = -dy, uy = dx; // perpendicular inside the X/Y plane
        glColor4f(r, g, b, 1);
        glBegin(GL_QUADS);
        glVertex3f(cx - ux * size, cy - uy * size, -size);
        glVertex3f(cx + ux * size, cy + uy * size, -size);
        glVertex3f(cx + ux * size, cy + uy * size, size);
        glVertex3f(cx - ux * size, cy - uy * size, size);
        glEnd();
    }

    /** Flat blocky clouds at y = 192, drifting slowly. Camera rotation only on the stack; positions relative. */
    public void drawClouds(double camX, double camY, double camZ, int renderDistance, double gameSeconds, boolean fog) {
        float b = Math.max(0.15f, brightness());
        double drift = gameSeconds * 0.6;
        int cell = 12;
        int range = Math.max(8, (renderDistance * 16 + 48) / cell);
        double cloudY = 192.33 - camY;
        int ox = (int) Math.floor((camX + drift) / cell), oz = (int) Math.floor(camZ / cell);
        glDisable(GL_CULL_FACE);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        if (fog) glEnable(GL_FOG);
        glColor4f(b, b, b * 1.02f, 0.78f);
        glBegin(GL_QUADS);
        for (int dz = -range; dz <= range; dz++) {
            for (int dxc = -range; dxc <= range; dxc++) {
                int gx = ox + dxc, gz = oz + dz;
                if (!cloudAt(gx, gz)) continue;
                float x0 = (float) (gx * cell - drift - camX), z0 = (float) (gz * cell - camZ);
                float y = (float) cloudY;
                glVertex3f(x0, y, z0);
                glVertex3f(x0, y, z0 + cell);
                glVertex3f(x0 + cell, y, z0 + cell);
                glVertex3f(x0 + cell, y, z0);
            }
        }
        glEnd();
        glDisable(GL_BLEND);
        glEnable(GL_CULL_FACE);
    }

    private static boolean cloudAt(int x, int z) {
        // smooth-ish blobs: sum of a few hashed cells at two sizes
        float v = cell(x / 3, z / 3) * 0.6f + cell(x, z) * 0.4f;
        return v > 0.58f;
    }

    private static float cell(int x, int z) {
        int h = x * 374761393 + z * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFF) / 65535f;
    }
}
