package ru.alliancemc.alliancebots.inventory;

import java.util.UUID;
import org.bukkit.inventory.Inventory;

public final class BotInventorySession {
    private final UUID adminUuid;
    private final int npcId;
    private final Inventory inventory;

    public BotInventorySession(UUID adminUuid, int npcId, Inventory inventory) {
        this.adminUuid = adminUuid;
        this.npcId = npcId;
        this.inventory = inventory;
    }

    public UUID getAdminUuid() {
        return adminUuid;
    }

    public int getNpcId() {
        return npcId;
    }

    public Inventory getInventory() {
        return inventory;
    }
}
