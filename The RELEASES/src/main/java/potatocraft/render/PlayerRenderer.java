package potatocraft.render;

import potatocraft.entity.Entities;

import static org.lwjgl.opengl.GL11.*;

/**
 * Draws other players as the classic Minecraft model (head, body, arms, legs, hat layer),
 * textured with their skin when one is available, otherwise in Steve-like flat colours.
 * Uses immediate mode: there are only ever a few players, so it's cheap.
 */
public final class PlayerRenderer {
    private static final float PX = 1f / 16f; // one skin pixel = 1/16 block

    private final SkinManager skins;
    private final Entities entities;

    public PlayerRenderer(SkinManager skins, Entities entities) {
        this.skins = skins;
        this.entities = entities;
    }

    /** Smooths movement toward the latest server position and advances the walk animation. */
    public void update(double dt) {
        float k = (float) Math.min(1.0, dt * 12);
        for (Entities.Player p : entities.players.values()) {
            if (!p.placed) {
                p.rx = p.x; p.ry = p.y; p.rz = p.z; p.ryaw = p.yaw; p.rhead = p.headYaw;
                p.placed = true;
                continue;
            }
            double ox = p.rx, oz = p.rz;
            p.rx += (p.x - p.rx) * k;
            p.ry += (p.y - p.ry) * k;
            p.rz += (p.z - p.rz) * k;
            p.ryaw += wrap(p.yaw - p.ryaw) * k;
            p.rhead += wrap(p.headYaw - p.rhead) * k;
            double moved = Math.sqrt((p.rx - ox) * (p.rx - ox) + (p.rz - oz) * (p.rz - oz));
            double speed = dt > 0 ? moved / dt : 0;
            float target = (float) Math.min(1.0, speed / 4.3);
            p.walkAmount += (target - p.walkAmount) * Math.min(1f, (float) dt * 8);
            p.walkPhase += (float) (moved * 2.6);
        }
    }

    private static double wrap(double a) {
        a %= 360;
        if (a >= 180) a -= 360;
        if (a < -180) a += 360;
        return a;
    }

    /** Draws every player within range. The camera rotation must already be on the matrix stack. */
    public void draw(double cx, double cy, double cz, double maxDist) {
        skins.upload();
        glEnable(GL_ALPHA_TEST);
        glAlphaFunc(GL_GREATER, 0.1f);
        for (Entities.Player p : entities.players.values()) {
            if (!p.placed) continue;
            double dx = p.rx - cx, dy = p.ry - cy, dz = p.rz - cz;
            if (dx * dx + dz * dz > maxDist * maxDist) continue;
            Entities.Profile prof = entities.profile(p.uuid);
            String url = prof == null ? null : prof.skinUrl;
            boolean slim = prof != null && prof.slim;
            int tex = skins.texture(url);
            int texH = tex != 0 ? skins.heightOf(url) : 64;

            glPushMatrix();
            glTranslated(dx, dy, dz);
            glRotatef((float) -p.ryaw, 0, 1, 0);
            glScalef(PX * 0.9375f, PX * 0.9375f, PX * 0.9375f); // players are 1.8 blocks tall: 32 px * 0.9375 / 16

            if (tex != 0) {
                glEnable(GL_TEXTURE_2D);
                glBindTexture(GL_TEXTURE_2D, tex);
                glColor4f(1, 1, 1, 1);
            }
            drawModel(p, tex != 0, texH, slim);
            if (tex != 0) {
                glBindTexture(GL_TEXTURE_2D, 0);
                glDisable(GL_TEXTURE_2D);
            }
            glPopMatrix();
        }
        glDisable(GL_ALPHA_TEST);
        glColor4f(1, 1, 1, 1);
    }

    private void drawModel(Entities.Player p, boolean textured, int texH, boolean slim) {
        float swing = (float) Math.sin(p.walkPhase) * 40f * p.walkAmount;
        int armW = slim ? 3 : 4;
        boolean legacy = texH == 32;

        // legs (pivot at the hip, y = 12)
        limb(-4, 0, 12, 0x2F3A8F, textured, texH, 0, 16, 4, -swing, false);
        limb(0, 4, 12, 0x2F3A8F, textured, texH, legacy ? 0 : 16, legacy ? 16 : 48, 4, swing, false);
        // body
        box(-4, 12, -2, 4, 24, 2, 8, 12, 4, 16, 16, 0x00A8A8, textured, texH, 0);
        // arms (pivot at the shoulder, y = 22)
        limb(-4 - armW, -4, 22, 0xC69C7A, textured, texH, 40, 16, armW, swing, true);
        limb(4, 4 + armW, 22, 0xC69C7A, textured, texH, legacy ? 40 : 32, legacy ? 16 : 48, armW, -swing, true);

        // head: turns separately from the body and looks up/down
        glPushMatrix();
        glTranslatef(0, 24, 0);
        glRotatef((float) -(p.rhead - p.ryaw), 0, 1, 0);
        glRotatef(p.pitch, 1, 0, 0);
        box(-4, 0, -4, 4, 8, 4, 8, 8, 8, 0, 0, 0xC69C7A, textured, texH, 0);
        if (textured) box(-4, 0, -4, 4, 8, 4, 8, 8, 8, 32, 0, 0, true, texH, 0.5f); // hat layer
        else box(-4, 6, -4, 4, 8, 4, 8, 2, 8, 0, 0, 0x4A3222, false, texH, 0.2f);  // hair
        glPopMatrix();
    }

    /** An arm or leg: a 4x12x4 box hanging from a pivot, swung forward/back by angle degrees. */
    private void limb(float x0, float x1, float pivotY, int color, boolean textured, int texH, int u, int v, int w, float angle, boolean arm) {
        glPushMatrix();
        glTranslatef(0, pivotY, 0);
        glRotatef(angle, 1, 0, 0);
        float top = arm ? 2 : 0;
        box(x0, top - 12, -2, x1, top, 2, w, 12, 4, u, v, color, textured, texH, 0);
        glPopMatrix();
    }

    /**
     * Box from (x0,y0,z0) to (x1,y1,z1) in skin pixels; its front faces +Z.
     * (u, v) is the top-left of the standard skin unwrap for a w x h x d box.
     */
    private void box(float x0, float y0, float z0, float x1, float y1, float z1,
                     int w, int h, int d, int u, int v, int color, boolean textured, int texH, float grow) {
        x0 -= grow; y0 -= grow; z0 -= grow; x1 += grow; y1 += grow; z1 += grow;
        float tw = 64f, th = texH;
        glBegin(GL_QUADS);
        // front (+Z)
        face(textured, color, 0.86f, tw, th,
                x0, y0, z1, u + d, v + d + h,
                x1, y0, z1, u + d + w, v + d + h,
                x1, y1, z1, u + d + w, v + d,
                x0, y1, z1, u + d, v + d);
        // back (-Z)
        face(textured, color, 0.86f, tw, th,
                x1, y0, z0, u + 2 * d + w, v + d + h,
                x0, y0, z0, u + 2 * d + 2 * w, v + d + h,
                x0, y1, z0, u + 2 * d + 2 * w, v + d,
                x1, y1, z0, u + 2 * d + w, v + d);
        // entity's right (-X)
        face(textured, color, 0.72f, tw, th,
                x0, y0, z0, u, v + d + h,
                x0, y0, z1, u + d, v + d + h,
                x0, y1, z1, u + d, v + d,
                x0, y1, z0, u, v + d);
        // entity's left (+X)
        face(textured, color, 0.72f, tw, th,
                x1, y0, z0, u + 2 * d + w, v + d + h,
                x1, y1, z0, u + 2 * d + w, v + d,
                x1, y1, z1, u + d + w, v + d,
                x1, y0, z1, u + d + w, v + d + h);
        // top
        face(textured, color, 1.0f, tw, th,
                x0, y1, z0, u + d, v,
                x0, y1, z1, u + d, v + d,
                x1, y1, z1, u + d + w, v + d,
                x1, y1, z0, u + d + w, v);
        // bottom
        face(textured, color, 0.55f, tw, th,
                x0, y0, z0, u + d + w, v + d,
                x1, y0, z0, u + d + 2 * w, v + d,
                x1, y0, z1, u + d + 2 * w, v,
                x0, y0, z1, u + d + w, v);
        glEnd();
    }

    private static void face(boolean textured, int color, float shade, float tw, float th,
                             float ax, float ay, float az, float au, float av,
                             float bx, float by, float bz, float bu, float bv,
                             float cx, float cy, float cz, float cu, float cv,
                             float dx, float dy, float dz, float du, float dv) {
        if (textured) glColor4f(shade, shade, shade, 1);
        else glColor4f(((color >> 16) & 255) / 255f * shade, ((color >> 8) & 255) / 255f * shade, (color & 255) / 255f * shade, 1);
        glTexCoord2f(au / tw, av / th); glVertex3f(ax, ay, az);
        glTexCoord2f(bu / tw, bv / th); glVertex3f(bx, by, bz);
        glTexCoord2f(cu / tw, cv / th); glVertex3f(cx, cy, cz);
        glTexCoord2f(du / tw, dv / th); glVertex3f(dx, dy, dz);
    }
}
