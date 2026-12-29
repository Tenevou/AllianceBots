package ru.alliancemc.alliancebots.bot;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

public final class BotInventory {
    private final ItemStack[] contents = new ItemStack[36];
    private int selectedHotbarSlot;
    private int previousHotbarSlot;

    public ItemStack getItem(int slot) {
        return isValidSlot(slot) ? cloneItem(contents[slot]) : null;
    }

    public void setItem(int slot, ItemStack item) {
        if (isValidSlot(slot)) {
            contents[slot] = cloneItem(item);
        }
    }

    public ItemStack[] getContents() {
        ItemStack[] copy = new ItemStack[contents.length];
        for (int i = 0; i < contents.length; i++) {
            copy[i] = cloneItem(contents[i]);
        }
        return copy;
    }

    public void setContents(ItemStack[] updatedContents) {
        for (int i = 0; i < contents.length; i++) {
            contents[i] = updatedContents != null && i < updatedContents.length
                    ? cloneItem(updatedContents[i]) : null;
        }
    }

    public ItemStack getSelectedItem() {
        return getItem(selectedHotbarSlot);
    }

    public int getSelectedHotbarSlot() {
        return selectedHotbarSlot;
    }

    public int getPreviousHotbarSlot() {
        return previousHotbarSlot;
    }

    public boolean selectHotbarSlot(int slot) {
        if (slot < 0 || slot > 8) {
            return false;
        }
        previousHotbarSlot = selectedHotbarSlot;
        selectedHotbarSlot = slot;
        return true;
    }

    public boolean restorePreviousSlot() {
        return selectHotbarSlot(previousHotbarSlot);
    }

    public int findWeaponSlot() {
        for (int i = 0; i < 9; i++) {
            Material material = getMaterial(i);
            if (material == Material.DIAMOND_SWORD || material == Material.IRON_SWORD
                    || material == Material.STONE_SWORD || material == Material.WOOD_SWORD
                    || material == Material.GOLD_SWORD) {
                return i;
            }
        }
        return -1;
    }

    public int findGoldenAppleSlot() {
        return findMaterial(Material.GOLDEN_APPLE);
    }

    public int findEnderPearlSlot() {
        return findMaterial(Material.ENDER_PEARL);
    }

    public int findPickaxeSlot() {
        for (int i = 0; i < 9; i++) {
            Material material = getMaterial(i);
            if (material != null && material.name().endsWith("_PICKAXE")) {
                return i;
            }
        }
        return -1;
    }

    public int findBuildingBlockSlot() {
        for (int i = 0; i < 9; i++) {
            ItemStack item = contents[i];
            if (item != null && item.getAmount() > 0 && item.getType().isBlock()) {
                return i;
            }
        }
        return -1;
    }

    public boolean removeOneFromSlot(int slot) {
        if (!isValidSlot(slot) || contents[slot] == null || contents[slot].getAmount() <= 0) {
            return false;
        }
        if (contents[slot].getAmount() == 1) {
            contents[slot] = null;
        } else {
            contents[slot].setAmount(contents[slot].getAmount() - 1);
        }
        return true;
    }

    public int count(Material material) {
        int total = 0;
        for (ItemStack item : contents) {
            if (item != null && item.getType() == material) {
                total += item.getAmount();
            }
        }
        return total;
    }

    public void capture(Player player) {
        if (player == null) {
            return;
        }
        setContents(player.getInventory().getContents());
        selectedHotbarSlot = player.getInventory().getHeldItemSlot();
        previousHotbarSlot = selectedHotbarSlot;
    }

    public void applyTo(Player player) {
        if (player == null) {
            return;
        }
        player.getInventory().setContents(getContents());
        player.getInventory().setHeldItemSlot(Math.max(0, Math.min(8, selectedHotbarSlot)));
        player.updateInventory();
    }

    private int findMaterial(Material material) {
        for (int i = 0; i < contents.length; i++) {
            if (getMaterial(i) == material) {
                return i;
            }
        }
        return -1;
    }

    private Material getMaterial(int slot) {
        ItemStack item = getItem(slot);
        return item == null ? null : item.getType();
    }

    private boolean isValidSlot(int slot) {
        return slot >= 0 && slot < contents.length;
    }

    private ItemStack cloneItem(ItemStack item) {
        return item == null ? null : item.clone();
    }
}
