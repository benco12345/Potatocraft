package potatocraft.inv;

/** A stack of items as the server sent it. Only the details this client shows are kept. */
public final class ItemStack {
    public final int id;
    public final int count;
    /** Custom name from an anvil or a command, or null. */
    public final String customName;
    public final int damage, maxDamage;
    public final boolean enchanted;
    /** True when some item details couldn't be read (rare components); the item itself is still right. */
    public final boolean partial;

    public ItemStack(int id, int count, String customName, int damage, int maxDamage, boolean enchanted, boolean partial) {
        this.id = id;
        this.count = count;
        this.customName = customName;
        this.damage = damage;
        this.maxDamage = maxDamage;
        this.enchanted = enchanted;
        this.partial = partial;
    }

    public static ItemStack of(int id, int count) {
        return new ItemStack(id, count, null, 0, 0, false, false);
    }
}
