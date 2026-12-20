package potatocraft.inv;

import potatocraft.net.Buf;
import potatocraft.net.Nbt;
import potatocraft.net.Out;

/**
 * Reads and writes item slots in the Minecraft Java 26.3 format:
 * count (VarInt); if > 0: item id (VarInt), components added (VarInt), components removed (VarInt),
 * then each added component as id + data, then each removed component id.
 *
 * Clientbound components have no length prefix, so each one must be understood to skip it.
 * The common ones (damage, names, lore, enchantments, potions ...) are read here. If a rare one
 * shows up, UnreadableItemException tells the caller that the rest of that packet can't be read.
 */
public final class ItemCodec {
    public static final class UnreadableItemException extends RuntimeException {
        public final int itemId;
        public UnreadableItemException(int itemId, String component) {
            super("item " + itemId + " has component " + component + " that this version can't read");
            this.itemId = itemId;
        }
    }

    private final Items items;

    public ItemCodec(Items items) { this.items = items; }

    /** Returns null for an empty slot. */
    public ItemStack read(Buf b) {
        int count = b.varInt();
        if (count <= 0) return null;
        int id = b.varInt();
        int added = b.varInt();
        int removed = b.varInt();
        String customName = null;
        int damage = 0, maxDamage = 0;
        boolean enchanted = false;
        for (int i = 0; i < added; i++) {
            int type = b.varInt();
            String kind = type >= 0 && type < items.componentKind.length ? items.componentKind[type] : null;
            String cname = type >= 0 && type < items.componentName.length ? items.componentName[type] : "#" + type;
            if (kind == null) throw new UnreadableItemException(id, cname);
            switch (kind) {
                case "varint": {
                    int v = b.varInt();
                    if ("damage".equals(cname)) damage = v;
                    if ("max_damage".equals(cname)) maxDamage = v;
                    break;
                }
                case "int": b.i32(); break;
                case "float": b.f32(); break;
                case "bool": {
                    boolean v = b.bool();
                    if ("enchantment_glint_override".equals(cname)) enchanted = v;
                    break;
                }
                case "unit": break;
                case "string": b.str(); break;
                case "nbt": {
                    Object tag = Nbt.readAnonymous(b);
                    if ("custom_name".equals(cname)) customName = Nbt.text(tag);
                    else if ("item_name".equals(cname) && customName == null) customName = Nbt.text(tag);
                    break;
                }
                case "nbtlist": {
                    int n = b.varInt();
                    for (int k = 0; k < n; k++) Nbt.readAnonymous(b);
                    break;
                }
                case "enchantments": {
                    int n = b.varInt();
                    for (int k = 0; k < n; k++) { b.varInt(); b.varInt(); }
                    if (n > 0) enchanted = true;
                    break;
                }
                case "tooltip_display": {
                    b.bool();
                    int n = b.varInt();
                    for (int k = 0; k < n; k++) b.varInt();
                    break;
                }
                case "potion": {
                    if (b.bool()) b.varInt();       // potion id
                    if (b.bool()) b.i32();          // custom colour
                    int effects = b.varInt();
                    if (effects != 0) throw new UnreadableItemException(id, "potion custom effects");
                    if (b.bool()) b.str();          // custom name
                    break;
                }
                default:
                    throw new UnreadableItemException(id, cname);
            }
        }
        for (int i = 0; i < removed; i++) b.varInt();
        if (damage > 0 && maxDamage == 0) maxDamage = guessMaxDamage(items.nameOf(id));
        return new ItemStack(id, count, customName, damage, maxDamage, enchanted, false);
    }

    /** Writes a plain item (no components), for creative-mode slots. */
    public static void writePlain(Out o, ItemStack s) {
        if (s == null || s.count <= 0) { o.varInt(0); return; }
        o.varInt(s.count).varInt(s.id).varInt(0).varInt(0);
    }

    private static int guessMaxDamage(String n) {
        if (n.startsWith("wooden_") || n.startsWith("golden_")) return n.startsWith("golden_") ? 32 : 59;
        if (n.startsWith("stone_")) return 131;
        if (n.startsWith("iron_")) return 250;
        if (n.startsWith("diamond_")) return 1561;
        if (n.startsWith("netherite_")) return 2031;
        return 0;
    }
}
