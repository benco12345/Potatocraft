package potatocraft.inv;

/**
 * What the server says is in our inventory and in the open container. Touched on the main thread only.
 *
 * Player inventory (window 0) slots: 0 crafting result, 1-4 crafting grid, 5-8 armor (head..feet),
 * 9-35 main inventory, 36-44 hotbar, 45 offhand.
 */
public final class Inventory {
    public final ItemStack[] player = new ItemStack[46];
    public int playerStateId;
    public ItemStack carried;

    /** Open container other than our own inventory; containerId -1 when none. */
    public int containerId = -1;
    public int containerType = -1;
    public String containerTitle = "";
    public ItemStack[] container = new ItemStack[0];
    public int containerStateId;

    public ItemStack hotbar(int i) { return player[36 + i]; }

    public void openContainer(int id, int type, String title) {
        containerId = id;
        containerType = type;
        containerTitle = title == null ? "" : title;
        container = new ItemStack[0];
        containerStateId = 0;
    }

    public void closeContainer() {
        containerId = -1;
        containerType = -1;
        container = new ItemStack[0];
    }

    public void setContent(int windowId, int stateId, ItemStack[] items, ItemStack carriedItem) {
        if (windowId == 0) {
            System.arraycopy(items, 0, player, 0, Math.min(items.length, player.length));
            playerStateId = stateId;
        } else if (windowId == containerId) {
            container = items;
            containerStateId = stateId;
            copyPlayerPartFromContainer();
        }
        carried = carriedItem;
    }

    public void setSlot(int windowId, int stateId, int slot, ItemStack item) {
        if (windowId == 0) {
            if (slot >= 0 && slot < player.length) player[slot] = item;
            playerStateId = stateId;
        } else if (windowId == containerId) {
            if (slot >= 0 && slot < container.length) container[slot] = item;
            containerStateId = stateId;
            copyPlayerPartFromContainer();
        }
    }

    /** set_player_inventory uses inventory indexes: 0-8 hotbar, 9-35 main, 36-39 armor (feet..head), 40 offhand. */
    public void setPlayerInventory(int index, ItemStack item) {
        int slot;
        if (index >= 0 && index <= 8) slot = 36 + index;
        else if (index <= 35) slot = index;
        else if (index <= 39) slot = 8 - (index - 36);
        else if (index == 40) slot = 45;
        else return;
        player[slot] = item;
    }

    /** The last 36 slots of any container are our main inventory and hotbar. */
    private void copyPlayerPartFromContainer() {
        int n = container.length;
        if (n < 36) return;
        int base = n - 36;
        for (int i = 0; i < 27; i++) player[9 + i] = container[base + i];
        for (int i = 0; i < 9; i++) player[36 + i] = container[base + 27 + i];
    }

    public void clear() {
        java.util.Arrays.fill(player, null);
        carried = null;
        closeContainer();
    }
}
