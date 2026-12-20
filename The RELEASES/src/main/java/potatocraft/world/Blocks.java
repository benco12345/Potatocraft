package potatocraft.world;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Maps every block-state id (from the server's blocks.json report) to a render kind,
 * a flat colour and a rough break time. No textures: colours keep it fast on weak GPUs.
 */
public final class Blocks {
    public static final byte AIR = 0, SOLID = 1, GLASS = 2, LIQUID = 3, PLANT = 4;

    public byte[] kind = new byte[1];
    public int[] topColor = new int[1];
    public int[] sideColor = new int[1];
    public float[] breakSeconds = new float[1];
    public String[] name = new String[1];
    /** Texture tiles per state (filled by TextureAtlas), and thin-on-the-ground blocks. */
    public int[] tileTop, tileSide, tileBottom;
    public boolean[] flat;
    private final java.util.Map<String, Integer> firstState = new java.util.HashMap<>();

    /** First block-state id of a block name, or -1. */
    public int stateOf(String n) {
        if (firstState.isEmpty()) {
            for (int i = name.length - 1; i >= 0; i--) if (name[i] != null) firstState.put(name[i], i);
        }
        Integer s = firstState.get(n);
        return s == null ? -1 : s;
    }

    /** Loads the block list built into the jar: lines of "name minStateId maxStateId hardness [needsTool]". */
    public static Blocks loadBuiltin() throws IOException {
        java.io.InputStream in = Blocks.class.getResourceAsStream("/potatocraft/blocks.txt");
        if (in == null) throw new IOException("Built-in block list is missing from the jar");
        java.util.List<String[]> rows = new java.util.ArrayList<>();
        int max = 0;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] f = line.split("\\s+");
                if (f.length < 4) continue;
                rows.add(f);
                max = Math.max(max, Integer.parseInt(f[2]));
            }
        }
        Blocks b = new Blocks();
        b.allocate(max + 1);
        for (String[] f : rows) {
            float hardness = Float.parseFloat(f[3]);
            Boolean tool = f.length >= 5 ? Boolean.valueOf("1".equals(f[4])) : null;
            b.assign(f[0], Integer.parseInt(f[1]), Integer.parseInt(f[2]), hardness, tool);
        }
        return b;
    }

    private void allocate(int n) {
        kind = new byte[n];
        topColor = new int[n];
        sideColor = new int[n];
        breakSeconds = new float[n];
        name = new String[n];
    }

    /** Fills the info for a range of state ids. hardness < 0 means unknown (or unbreakable when exactly -1 from data). */
    private void assign(String nm, int from, int to, float hardness, Boolean toolFlag) {
        byte k = kindOf(nm);
        int side = colorOf(nm);
        int top = topColorOf(nm, side);
        float t;
        if (hardness == -1f) t = 9999f;            // bedrock, barrier, portals ...
        else if (hardness >= 0f) t = k == PLANT ? 0.05f : Math.max(0.05f, hardness * ((toolFlag != null ? toolFlag : needsTool(nm)) ? 5f : 1.5f)); // bare-hand time
        else t = breakTimeOf(nm, k);
        for (int id = from; id <= to && id < kind.length; id++) {
            kind[id] = k;
            topColor[id] = top;
            sideColor[id] = side;
            breakSeconds[id] = t;
            name[id] = nm;
        }
    }

    /** Blocks that break slowly by hand because they need a pickaxe (vanilla multiplies by 5 instead of 1.5). */
    private static boolean needsTool(String n) {
        return has(n, "stone", "_ore", "deepslate", "brick", "obsidian", "terracotta", "concrete", "andesite", "diorite",
                "granite", "tuff", "basalt", "netherrack", "end_stone", "prismarine", "quartz", "anvil", "furnace", "smoker",
                "iron", "gold_block", "diamond_block", "emerald_block", "copper", "netherite", "purpur", "calcite", "dripstone",
                "amethyst", "magma", "nylium", "rail", "lantern", "chain", "hopper", "cauldron", "bell", "observer", "dispenser",
                "dropper", "enchanting_table", "spawner", "lodestone", "respawn_anchor", "crafter", "vault", "trial_spawner");
    }

    /** Optional: loads a blocks.json report that you made yourself from a server jar. */
    public static Blocks load(Path file) throws IOException {
        JsonObject root;
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            root = JsonParser.parseReader(r).getAsJsonObject();
        }
        int max = 0;
        for (Map.Entry<String, JsonElement> e : root.entrySet()) {
            for (JsonElement s : e.getValue().getAsJsonObject().getAsJsonArray("states")) {
                max = Math.max(max, s.getAsJsonObject().get("id").getAsInt());
            }
        }
        Blocks b = new Blocks();
        b.allocate(max + 1);
        for (Map.Entry<String, JsonElement> e : root.entrySet()) {
            String full = e.getKey();
            String nm = full.startsWith("minecraft:") ? full.substring(10) : full;
            for (JsonElement s : e.getValue().getAsJsonObject().getAsJsonArray("states")) {
                int id = s.getAsJsonObject().get("id").getAsInt();
                b.assign(nm, id, id, -2f, null);
            }
        }
        return b;
    }

    public byte kind(int state) {
        if (state < 0) return AIR;
        return state < kind.length ? kind[state] : SOLID;
    }

    public String nameOf(int state) {
        if (state < 0 || state >= name.length || name[state] == null) return "unknown";
        return name[state];
    }

    public boolean solid(int state) { byte k = kind(state); return k == SOLID || k == GLASS; }

    private static boolean has(String n, String... parts) {
        for (String p : parts) if (n.contains(p)) return true;
        return false;
    }

    static byte kindOf(String n) {
        if (n.equals("air") || n.equals("cave_air") || n.equals("void_air") || n.equals("structure_void") || n.equals("light")
                || n.equals("barrier") || n.endsWith("moving_piston")) {
            return n.equals("barrier") ? SOLID : AIR;
        }
        if (n.equals("water") || n.equals("lava") || n.equals("bubble_column")) return LIQUID;
        if (n.endsWith("glass") || n.endsWith("glass_pane") || n.equals("ice") || n.equals("frosted_ice") || n.equals("slime_block")
                || n.equals("honey_block")) return GLASS;
        if (n.endsWith("coral_block") || n.endsWith("_mushroom_block") || n.endsWith("_leaves") || n.equals("snow_block")
                || n.equals("moss_block") || n.equals("pale_moss_block") || n.equals("sculk")) return SOLID;
        if (n.equals("short_grass") || n.equals("tall_grass") || n.equals("fern") || n.equals("large_fern") || n.equals("dead_bush")
                || n.equals("bush") || n.equals("snow") || n.equals("cobweb") || n.equals("ladder") || n.equals("lever")
                || n.equals("redstone_wire") || n.equals("tripwire") || n.equals("tripwire_hook") || n.equals("sugar_cane")
                || n.equals("wheat") || n.equals("carrots") || n.equals("potatoes") || n.equals("beetroots") || n.equals("nether_wart")
                || n.equals("sweet_berry_bush") || n.equals("cave_vines") || n.equals("cave_vines_plant") || n.equals("lily_pad")
                || n.equals("fire") || n.equals("soul_fire") || n.equals("end_rod") || n.equals("hanging_roots")
                || n.equals("spore_blossom") || n.equals("leaf_litter") || n.equals("firefly_bush") || n.equals("glow_lichen")
                || n.equals("sculk_vein") || n.equals("big_dripleaf_stem") || n.equals("small_dripleaf") || n.equals("pink_petals")
                || n.equals("wildflowers") || n.equals("short_dry_grass") || n.equals("tall_dry_grass") || n.equals("pitcher_plant")
                || n.equals("pitcher_crop") || n.equals("torchflower") || n.equals("torchflower_crop") || n.equals("cactus_flower")
                || n.equals("hanging_moss") || n.equals("pale_hanging_moss") || n.equals("frogspawn") || n.equals("nether_portal")
                || n.equals("end_portal") || n.equals("end_gateway") || n.equals("scaffolding")) return PLANT;
        if (has(n, "torch", "sapling", "_button", "pressure_plate", "rail", "_sign", "banner", "carpet", "vine", "seagrass",
                "kelp", "flower", "tulip", "poppy", "dandelion", "orchid", "allium", "bluet", "daisy", "cornflower", "lily_of",
                "lilac", "rose", "peony", "mushroom", "fungus", "roots", "sprouts", "coral", "candle", "_stem", "head", "skull",
                "pointed_dripstone", "amethyst_bud", "amethyst_cluster", "chain", "lantern", "_bars", "button", "eyeblossom",
                "flower_pot", "potted_", "repeater", "comparator", "daylight_detector", "sea_pickle", "turtle_egg", "tendril",
                "sculk_sensor", "sculk_shrieker", "lightning_rod", "bell", "brewing_stand", "conduit", "heavy_core", "decorated_pot",
                "creaking_heart_vine"))
            return PLANT;
        return SOLID;
    }

    private static int dyeColor(String n) {
        String[][] dyes = {
                {"light_gray", "8E8E86"}, {"light_blue", "3AAFD9"}, {"white", "E9ECEC"}, {"orange", "F07613"},
                {"magenta", "BD44B3"}, {"yellow", "F8C527"}, {"lime", "70B919"}, {"pink", "ED8DAC"}, {"gray", "3E4447"},
                {"cyan", "158991"}, {"purple", "792AAC"}, {"blue", "35399D"}, {"brown", "724728"}, {"green", "546D1B"},
                {"red", "A12722"}, {"black", "141519"}};
        for (String[] d : dyes) if (n.startsWith(d[0] + "_")) return Integer.parseInt(d[1], 16);
        return -1;
    }

    private static int woodColor(String n) {
        String[][] woods = {
                {"dark_oak", "4F3218"}, {"pale_oak", "E6DCD8"}, {"oak", "B48E57"}, {"spruce", "7A5A35"}, {"birch", "C8B77A"},
                {"jungle", "B0805A"}, {"acacia", "AD5D32"}, {"mangrove", "763631"}, {"cherry", "E3B3AD"}, {"bamboo", "C6B254"},
                {"crimson", "6A344B"}, {"warped", "2B6963"}};
        for (String[] w : woods) if (n.startsWith(w[0] + "_") || n.startsWith("stripped_" + w[0] + "_")) return Integer.parseInt(w[1], 16);
        return -1;
    }

    /** Flat colour for a block or item name (items reuse the block colour rules: diamond, iron, wood ...). */
    public static int colorFor(String n) {
        int side = colorOf(n);
        return n.equals("grass_block") ? topColorOf(n, side) : side;
    }

    static int colorOf(String n) {
        if (n.equals("water") || n.equals("bubble_column")) return 0x3A5FCD;
        if (n.equals("lava")) return 0xE0601A;
        if (n.equals("grass_block") || n.equals("podzol") || n.equals("mycelium") || n.contains("dirt") || n.equals("farmland")
                || n.equals("dirt_path")) return 0x866043;
        if (n.contains("glass")) { int d = dyeColor(n); return d >= 0 ? d : 0xC0E8F0; }
        if (has(n, "wool", "concrete", "terracotta", "carpet", "_bed", "candle", "banner", "shulker_box")) {
            int d = dyeColor(n);
            if (d >= 0) return d;
            if (n.contains("terracotta")) return 0x985E43;
        }
        if (n.endsWith("_leaves")) {
            if (n.startsWith("cherry")) return 0xE9A8C6;
            if (n.startsWith("pale_oak")) return 0x9EA59A;
            if (n.startsWith("birch")) return 0x6A9A45;
            if (n.startsWith("spruce")) return 0x3D6340;
            if (n.contains("azalea")) return 0x5F8A2E;
            return 0x3E8C2A;
        }
        if (n.startsWith("birch_log") || n.startsWith("birch_wood")) return 0xD8D7D2;
        if (n.endsWith("_log") || n.endsWith("_wood") || n.endsWith("_stem") && !n.contains("melon") && !n.contains("pumpkin")
                || n.endsWith("_hyphae")) {
            if (n.startsWith("stripped_")) { int w = woodColor(n); if (w >= 0) return w; }
            if (n.startsWith("cherry")) return 0x3B2330;
            if (n.startsWith("pale_oak")) return 0x5B514C;
            if (n.startsWith("crimson")) return 0x5C1C1E;
            if (n.startsWith("warped")) return 0x3A3A4F;
            if (n.startsWith("dark_oak")) return 0x3C2E1A;
            if (n.startsWith("spruce")) return 0x3B2612;
            return 0x6B5232;
        }
        int w = woodColor(n);
        if (w >= 0 && has(n, "planks", "stairs", "slab", "fence", "door", "trapdoor", "sign", "button", "pressure_plate", "shelf")) return w;
        if (n.equals("short_grass") || n.equals("tall_grass") || n.endsWith("fern") || n.equals("bush") || n.equals("vine")) return 0x5A9A36;
        if (n.contains("sapling")) return 0x4E8A2E;
        if (has(n, "poppy", "rose", "red_tulip")) return 0xC8302A;
        if (has(n, "dandelion", "sunflower")) return 0xF0D32A;
        if (has(n, "cornflower", "blue_orchid")) return 0x3E6FD8;
        if (n.contains("tulip")) return 0xE07A3A;
        if (has(n, "allium", "lilac")) return 0xA36ACB;
        if (has(n, "daisy", "bluet", "lily_of")) return 0xEEEEEE;
        if (has(n, "kelp", "seagrass", "lily_pad")) return 0x2F7D3A;
        if (has(n, "torch", "lantern", "glowstone", "shroomlight")) return 0xFFD35A;
        if (n.equals("snow") || n.equals("snow_block") || n.equals("powder_snow")) return 0xF2FAFA;
        if (n.equals("packed_ice")) return 0x8DB4F0;
        if (n.equals("blue_ice")) return 0x74A8F5;
        if (n.contains("ice")) return 0x9DBEF5;
        if (n.equals("red_sand") || n.startsWith("red_sandstone") || n.startsWith("cut_red_sandstone") || n.startsWith("smooth_red_sandstone")) return 0xBE6621;
        if (n.contains("sand")) return 0xDBCF9F;
        if (n.contains("gravel")) return 0x837E7C;
        if (n.equals("clay")) return 0x9FA4B1;
        if (n.contains("mud")) return 0x3C3437;
        if (n.contains("coal")) return n.endsWith("_block") ? 0x101010 : 0x5E5E5E;
        if (n.contains("iron")) return n.endsWith("_block") ? 0xDCDCDC : 0x9A8676;
        if (n.contains("gold")) return n.endsWith("_block") ? 0xF5D23C : 0xA79B5B;
        if (n.contains("diamond")) return n.endsWith("_block") ? 0x62DBD5 : 0x6EA5A6;
        if (n.contains("redstone")) return 0xAA1E14;
        if (n.contains("lapis")) return 0x3456A0;
        if (n.contains("emerald")) return 0x4FA06A;
        if (n.contains("copper")) return n.contains("oxidized") ? 0x52A386 : n.contains("weathered") ? 0x6C9C74 : n.contains("exposed") ? 0xA07D67 : 0xB06A4E;
        if (n.contains("cinnabar")) return 0xA3392E;
        if (n.contains("sulfur")) return 0xD6C64A;
        if (n.contains("deepslate")) return 0x4D4D50;
        if (n.equals("bedrock")) return 0x333333;
        if (n.contains("cobblestone")) return n.contains("mossy") ? 0x6E7A5C : 0x7A7A7A;
        if (n.contains("andesite")) return 0x888889;
        if (n.contains("diorite")) return 0xBCBCBD;
        if (n.contains("granite")) return 0x956756;
        if (n.contains("tuff")) return 0x6C6D66;
        if (n.contains("calcite")) return 0xDFE0DC;
        if (n.contains("dripstone")) return 0x866B5C;
        if (n.contains("netherrack") || n.contains("nether_brick")) return 0x6F3535;
        if (n.contains("basalt")) return 0x4F4F55;
        if (n.contains("blackstone")) return 0x2B2428;
        if (n.contains("soul")) return 0x513E32;
        if (n.contains("end_stone")) return 0xDBDE9E;
        if (n.contains("purpur")) return 0xA97CA9;
        if (n.contains("obsidian")) return 0x14121D;
        if (n.contains("brick")) return 0x96614F;
        if (n.contains("quartz")) return 0xECE6DF;
        if (n.contains("prismarine")) return 0x63A496;
        if (n.contains("magma")) return 0x8E3F1F;
        if (n.contains("sculk")) return 0x0D1E24;
        if (n.contains("moss")) return 0x596E2D;
        if (n.contains("cactus")) return 0x5A8A2E;
        if (n.contains("pumpkin")) return 0xC67418;
        if (n.contains("melon")) return 0x71A229;
        if (n.contains("hay")) return 0xA68B0C;
        if (n.contains("amethyst")) return 0x8A63C4;
        if (n.contains("bookshelf")) return 0x8A6A3C;
        if (n.contains("crafting_table")) return 0x9A6E3C;
        if (n.contains("furnace") || n.contains("smoker") || n.contains("dispenser") || n.contains("dropper")) return 0x6E6E6E;
        if (n.contains("chest") || n.contains("barrel")) return 0xA0702E;
        if (n.contains("mushroom")) return n.startsWith("red") ? 0xC0302A : 0x9A7457;
        if (n.contains("stone")) return 0x7D7D7D;
        int h = n.hashCode();
        int r = 90 + ((h >> 16) & 0x5F), g = 90 + ((h >> 8) & 0x5F), bl = 90 + (h & 0x5F);
        return (r << 16) | (g << 8) | bl;
    }

    static int topColorOf(String n, int side) {
        switch (n) {
            case "grass_block": return 0x5DA33C;
            case "podzol": return 0x6B4A23;
            case "mycelium": return 0x7E6C7A;
            case "dirt_path": return 0x947C47;
            case "farmland": return 0x5C3B1E;
            case "crimson_nylium": return 0x8A1F1F;
            case "warped_nylium": return 0x2B7265;
            default: break;
        }
        if ((n.endsWith("_log") || n.endsWith("_stem")) && !n.contains("melon") && !n.contains("pumpkin")) {
            int w = woodColor(n.replace("_log", "_planks").replace("_stem", "_planks"));
            return w >= 0 ? w : 0x9C7C4C;
        }
        return side;
    }

    static float breakTimeOf(String n, byte kind) {
        if (kind == PLANT) return 0.05f;
        if (n.equals("bedrock") || n.equals("barrier") || n.contains("portal_frame")) return 9999f;
        if (n.contains("obsidian")) return 250f;
        if (n.endsWith("_leaves")) return 0.35f;
        if (has(n, "glass", "glowstone")) return 0.45f;
        if (has(n, "dirt", "grass_block", "sand", "gravel", "clay", "farmland", "mycelium", "podzol", "snow", "mud", "soul_soil", "moss"))
            return 0.9f;
        if (has(n, "wool", "carpet", "cactus", "sponge", "hay")) return 1.2f;
        if (has(n, "_log", "_wood", "planks", "stairs", "fence", "door", "chest", "crafting_table", "bookshelf", "barrel", "_stem", "hyphae"))
            return 3.0f;
        if (has(n, "netherrack")) return 2.0f;
        if (has(n, "ore", "deepslate")) return 15f;
        return 7.5f;
    }
}
