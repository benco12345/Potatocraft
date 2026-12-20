package potatocraft.render;

import org.lwjgl.BufferUtils;
import org.lwjgl.stb.STBEasyFont;

import java.nio.ByteBuffer;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER;
import static org.lwjgl.opengl.GL15.glBindBuffer;

/** 2D overlay drawing: text (stb_easy_font, no texture needed), boxes and lines. */
public final class Hud {
    private final ByteBuffer textBuf = BufferUtils.createByteBuffer(270 * 1024);
    public int width, height;
    public float scale = 2f;

    public void begin(int w, int h) {
        width = w;
        height = h;
        glBindBuffer(GL_ARRAY_BUFFER, 0);
        glMatrixMode(GL_PROJECTION);
        glLoadIdentity();
        glOrtho(0, w, h, 0, -1, 1);
        glMatrixMode(GL_MODELVIEW);
        glLoadIdentity();
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_CULL_FACE);
        glDisable(GL_FOG);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
    }

    public void end() {
        glDisable(GL_BLEND);
        glEnable(GL_DEPTH_TEST);
        glEnable(GL_CULL_FACE);
    }

    public int textWidth(String s) { return (int) (STBEasyFont.stb_easy_font_width(s) * scale); }

    public int lineHeight() { return (int) (11 * scale); }

    public void text(String s, float x, float y, int rgb) {
        text(s, x, y, rgb, 1f);
    }

    public void text(String s, float x, float y, int rgb, float alpha) {
        if (s == null || s.isEmpty()) return;
        s = ascii(s);
        textBuf.clear();
        int quads = STBEasyFont.stb_easy_font_print(0, 0, s, null, textBuf);
        glEnableClientState(GL_VERTEX_ARRAY);
        glVertexPointer(2, GL_FLOAT, 16, textBuf);
        // shadow
        glPushMatrix();
        glTranslatef(x + scale, y + scale, 0);
        glScalef(scale, scale, 1);
        glColor4f(0.1f, 0.1f, 0.1f, 0.8f * alpha);
        glDrawArrays(GL_QUADS, 0, quads * 4);
        glPopMatrix();
        glPushMatrix();
        glTranslatef(x, y, 0);
        glScalef(scale, scale, 1);
        glColor4f(((rgb >> 16) & 255) / 255f, ((rgb >> 8) & 255) / 255f, (rgb & 255) / 255f, alpha);
        glDrawArrays(GL_QUADS, 0, quads * 4);
        glPopMatrix();
        glDisableClientState(GL_VERTEX_ARRAY);
    }

    /** stb_easy_font only draws ASCII; swap anything else for '?'. */
    private static String ascii(String s) {
        StringBuilder sb = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 32 || c > 126) {
                if (sb == null) sb = new StringBuilder(s.substring(0, i));
                if (c == '\u00a7' && i + 1 < s.length()) { i++; continue; } // strip legacy colour codes
                sb.append('?');
            } else if (sb != null) sb.append(c);
        }
        return sb == null ? s : sb.toString();
    }

    public void rect(float x, float y, float w, float h, int rgb, float alpha) {
        glColor4f(((rgb >> 16) & 255) / 255f, ((rgb >> 8) & 255) / 255f, (rgb & 255) / 255f, alpha);
        glBegin(GL_QUADS);
        glVertex2f(x, y);
        glVertex2f(x, y + h);
        glVertex2f(x + w, y + h);
        glVertex2f(x + w, y);
        glEnd();
    }

    public void outline(float x, float y, float w, float h, int rgb, float alpha, float thick) {
        rect(x, y, w, thick, rgb, alpha);
        rect(x, y + h - thick, w, thick, rgb, alpha);
        rect(x, y, thick, h, rgb, alpha);
        rect(x + w - thick, y, thick, h, rgb, alpha);
    }

    // ------------------------------------------------------------------ coloured text ("§" codes)

    private static final int[] LEGACY = {0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
            0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF};

    /** Width of text that contains "§" codes (the codes themselves take no space). */
    public float formattedWidth(String s) { return textWidth(potatocraft.net.Nbt.strip(s)); }

    /** Draws text with Minecraft colour/format codes: §0-§f, §#RRGGBB, §l bold, §n underline, §m strike, §r reset. */
    public void textFormatted(String s, float x, float y, int defColor, float alpha) {
        int color = defColor;
        boolean bold = false, under = false, strike = false;
        StringBuilder seg = new StringBuilder();
        float cx = x;
        for (int i = 0; i <= s.length(); i++) {
            boolean end = i == s.length();
            char ch = end ? 0 : s.charAt(i);
            if (end || (ch == '\u00a7' && i + 1 < s.length())) {
                if (seg.length() > 0) {
                    String t = seg.toString();
                    float w = textWidth(t);
                    text(t, cx, y, color, alpha);
                    if (bold) text(t, cx + Math.max(1, scale / 2), y, color, alpha);
                    if (under) rect(cx, y + lineHeight() - scale * 2, w, Math.max(1, scale / 2), color, alpha);
                    if (strike) rect(cx, y + lineHeight() / 2f - scale, w, Math.max(1, scale / 2), color, alpha);
                    cx += w + (bold ? Math.max(1, scale / 2) : 0);
                    seg.setLength(0);
                }
                if (end) break;
                char c = Character.toLowerCase(s.charAt(i + 1));
                if (c == '#' && i + 7 < s.length()) {
                    try { color = Integer.parseInt(s.substring(i + 2, i + 8), 16); } catch (NumberFormatException ignored) { }
                    bold = under = strike = false;
                    i += 7;
                    continue;
                }
                int idx = "0123456789abcdef".indexOf(c);
                if (idx >= 0) { color = LEGACY[idx]; bold = under = strike = false; }
                else if (c == 'l') bold = true;
                else if (c == 'n') under = true;
                else if (c == 'm') strike = true;
                else if (c == 'r') { color = defColor; bold = under = strike = false; }
                i++;
                continue;
            }
            seg.append(ch);
        }
    }

    // ------------------------------------------------------------------ textures and pixel icons

    /** Draws part of a texture (atlas tile) as a rectangle. */
    public void texRect(float x, float y, float w, float h, int tex, float[] uv, float shade) {
        glEnable(GL_TEXTURE_2D);
        glBindTexture(GL_TEXTURE_2D, tex);
        glColor4f(shade, shade, shade, 1);
        glBegin(GL_QUADS);
        glTexCoord2f(uv[0], uv[1]); glVertex2f(x, y);
        glTexCoord2f(uv[0], uv[3]); glVertex2f(x, y + h);
        glTexCoord2f(uv[2], uv[3]); glVertex2f(x + w, y + h);
        glTexCoord2f(uv[2], uv[1]); glVertex2f(x + w, y);
        glEnd();
        glBindTexture(GL_TEXTURE_2D, 0);
        glDisable(GL_TEXTURE_2D);
    }

    /** A little 3D block (top + two sides) like Minecraft's inventory icons. */
    public void isoBlock(float x, float y, float s, int tex, float[] top, float[] side) {
        float cx = x + s / 2, h = s * 0.25f;
        glEnable(GL_TEXTURE_2D);
        glBindTexture(GL_TEXTURE_2D, tex);
        glBegin(GL_QUADS);
        // top
        glColor4f(1, 1, 1, 1);
        glTexCoord2f(top[0], top[1]); glVertex2f(cx, y);
        glTexCoord2f(top[0], top[3]); glVertex2f(x, y + h);
        glTexCoord2f(top[2], top[3]); glVertex2f(cx, y + 2 * h);
        glTexCoord2f(top[2], top[1]); glVertex2f(x + s, y + h);
        // left side
        glColor4f(0.8f, 0.8f, 0.8f, 1);
        glTexCoord2f(side[0], side[1]); glVertex2f(x, y + h);
        glTexCoord2f(side[0], side[3]); glVertex2f(x, y + s - h);
        glTexCoord2f(side[2], side[3]); glVertex2f(cx, y + s);
        glTexCoord2f(side[2], side[1]); glVertex2f(cx, y + 2 * h);
        // right side
        glColor4f(0.62f, 0.62f, 0.62f, 1);
        glTexCoord2f(side[0], side[1]); glVertex2f(cx, y + 2 * h);
        glTexCoord2f(side[0], side[3]); glVertex2f(cx, y + s);
        glTexCoord2f(side[2], side[3]); glVertex2f(x + s, y + s - h);
        glTexCoord2f(side[2], side[1]); glVertex2f(x + s, y + h);
        glEnd();
        glBindTexture(GL_TEXTURE_2D, 0);
        glDisable(GL_TEXTURE_2D);
    }

    /** Draws a small pixel picture: each row is a string, '.' = empty, other letters index the colour list. */
    public void pixels(String[] rows, float x, float y, float px, int[] colors, float alpha) {
        for (int r = 0; r < rows.length; r++) {
            String row = rows[r];
            for (int c = 0; c < row.length(); c++) {
                char ch = row.charAt(c);
                if (ch == '.') continue;
                int idx = ch - 'a';
                if (idx < 0 || idx >= colors.length) continue;
                rect(x + c * px, y + r * px, px, px, colors[idx], alpha);
            }
        }
    }

    public void centered(String s, float y, int rgb) {
        text(s, (width - textWidth(s)) / 2f, y, rgb);
    }
}
