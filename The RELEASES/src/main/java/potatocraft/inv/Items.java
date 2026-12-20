package potatocraft.inv;

import potatocraft.world.Blocks;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Minecraft Java 26.3 item ids (built into the jar) with a display name and a flat colour each. */
public final class Items {
    public final String[] name;
    public final int[] color;
    public final boolean[] isBlock;
    private final Map<String, Integer> byName = new HashMap<>();

    /** Component id -> how to read it (varint, nbt, ...). */
    public final String[] componentKind;
    public final String[] componentName;

    private Items(List<String> names, List<String[]> comps, Blocks blocks) {
        int n = names.size();
        name = names.toArray(new String[0]);
        color = new int[n];
        isBlock = new boolean[n];
        java.util.Set<String> blockNames = new java.util.HashSet<>();
        for (String s : blocks.name) if (s != null) blockNames.add(s);
        for (int i = 0; i < n; i++) {
            byName.put(name[i], i);
            isBlock[i] = blockNames.contains(name[i]);
            color[i] = Blocks.colorFor(name[i]);
        }
        int maxComp = 0;
        for (String[] c : comps) maxComp = Math.max(maxComp, Integer.parseInt(c[0]));
        componentKind = new String[maxComp + 1];
        componentName = new String[maxComp + 1];
        for (String[] c : comps) {
            int id = Integer.parseInt(c[0]);
            componentName[id] = c[1];
            componentKind[id] = c[2];
        }
    }

    public static Items loadBuiltin(Blocks blocks) throws IOException {
        List<String> names = new ArrayList<>();
        for (String line : lines("/potatocraft/items.txt")) names.add(line);
        List<String[]> comps = new ArrayList<>();
        for (String line : lines("/potatocraft/components.txt")) {
            String[] f = line.split("\\s+");
            if (f.length >= 3) comps.add(f);
        }
        return new Items(names, comps, blocks);
    }

    private static List<String> lines(String res) throws IOException {
        InputStream in = Items.class.getResourceAsStream(res);
        if (in == null) throw new IOException(res + " is missing from the jar");
        List<String> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (!line.isEmpty() && !line.startsWith("#")) out.add(line);
            }
        }
        return out;
    }

    public int count() { return name.length; }

    public String nameOf(int id) { return id >= 0 && id < name.length ? name[id] : "item #" + id; }

    public int colorOf(int id) { return id >= 0 && id < color.length ? color[id] : 0x808080; }

    public int idOf(String n) { Integer i = byName.get(n); return i == null ? -1 : i; }

    /** "diamond_pickaxe" -> "Diamond Pickaxe" */
    public String pretty(int id) {
        String n = nameOf(id);
        StringBuilder sb = new StringBuilder();
        boolean up = true;
        for (char c : n.toCharArray()) {
            if (c == '_') { sb.append(' '); up = true; continue; }
            sb.append(up ? Character.toUpperCase(c) : c);
            up = false;
        }
        return sb.toString();
    }
}
