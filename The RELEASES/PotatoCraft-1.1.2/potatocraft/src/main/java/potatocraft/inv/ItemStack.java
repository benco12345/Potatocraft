package potatocraft.inv;

import java.util.List;

/** A stack of items as the server sent it. Only the details this client shows are kept. */
public final class ItemStack {
    public final int id;
    public final int count;
    /** Custom or item name with colour codes, or null for the normal name. */
    public final String customName;
    public final int damage, maxDamage;
    public final boolean enchanted;
    /** True when some item details couldn't be read; the item itself is still right. */
    public final boolean partial;
    /** Lore lines with colour codes (plugin menus use these for descriptions), or null. */
    public final List<String> lore;
    /** The server asked for no tooltip (used for decoration items in menus). */
    public final boolean hideTooltip;

    public ItemStack(int id, int count, String customName, int damage, int maxDamage, boolean enchanted, boolean partial,
                     List<String> lore, boolean hideTooltip) {
        this.id = id;
        this.count = count;
        this.customName = customName;
        this.damage = damage;
        this.maxDamage = maxDamage;
        this.enchanted = enchanted;
        this.partial = partial;
        this.lore = lore;
        this.hideTooltip = hideTooltip;
    }

    public ItemStack(int id, int count, String customName, int damage, int maxDamage, boolean enchanted, boolean partial) {
        this(id, count, customName, damage, maxDamage, enchanted, partial, null, false);
    }

    public static ItemStack of(int id, int count) {
        return new ItemStack(id, count, null, 0, 0, false, false);
    }
}
