package ru.alliancemc.alliancebots.inventory;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import ru.alliancemc.alliancebots.AllianceBotsPlugin;
import ru.alliancemc.alliancebots.bot.ClipBotTrait;

public final class BotInventoryGui implements Listener {
    private final AllianceBotsPlugin plugin;
    private final Map<UUID, BotInventorySession> sessionsByAdmin = new HashMap<UUID, BotInventorySession>();
    private final Map<Integer, UUID> editorByNpcId = new HashMap<Integer, UUID>();

    public BotInventoryGui(AllianceBotsPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (!player.isSneaking() || !player.hasPermission("alliancebots.inventory.admin")) {
            return;
        }
        Entity clicked = event.getRightClicked();
        NPC npc = CitizensAPI.getNPCRegistry().getNPC(clicked);
        if (npc == null || !npc.hasTrait(ClipBotTrait.class)) {
            return;
        }
        event.setCancelled(true);
        open(player, npc, npc.getTrait(ClipBotTrait.class));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player) {
            close((Player) event.getPlayer(), event.getInventory());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }
        BotInventorySession session = sessionsByAdmin.get(event.getWhoClicked().getUniqueId());
        if (session != null && event.getView().getTopInventory() == session.getInventory()) {
            scheduleSessionSync(session);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }
        BotInventorySession session = sessionsByAdmin.get(event.getWhoClicked().getUniqueId());
        if (session != null && event.getView().getTopInventory() == session.getInventory()) {
            scheduleSessionSync(session);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        BotInventorySession session = sessionsByAdmin.get(event.getPlayer().getUniqueId());
        if (session != null) {
            close(event.getPlayer(), session.getInventory());
        }
    }

    public void open(Player admin, NPC npc, ClipBotTrait bot) {
        UUID existingEditor = editorByNpcId.get(npc.getId());
        if (existingEditor != null && !existingEditor.equals(admin.getUniqueId())) {
            admin.sendMessage(ChatColor.RED + "That bot inventory is already being edited.");
            return;
        }
        BotInventorySession current = sessionsByAdmin.get(admin.getUniqueId());
        if (current != null) {
            close(admin, current.getInventory());
        }
        Inventory inventory = Bukkit.createInventory(null, 36,
                ChatColor.DARK_GRAY + "AllianceBot: " + npc.getName());
        inventory.setContents(bot.getBotInventory().getContents());
        BotInventorySession session = new BotInventorySession(admin.getUniqueId(), npc.getId(), inventory);
        sessionsByAdmin.put(admin.getUniqueId(), session);
        editorByNpcId.put(npc.getId(), admin.getUniqueId());
        admin.openInventory(inventory);
    }

    public void closeAll() {
        for (UUID adminUuid : sessionsByAdmin.keySet().toArray(new UUID[sessionsByAdmin.size()])) {
            Player admin = Bukkit.getPlayer(adminUuid);
            BotInventorySession session = sessionsByAdmin.get(adminUuid);
            if (admin != null && session != null) {
                admin.closeInventory();
                close(admin, session.getInventory());
            }
        }
        sessionsByAdmin.clear();
        editorByNpcId.clear();
    }

    public void closeForBot(int npcId) {
        UUID editor = editorByNpcId.get(npcId);
        if (editor == null) {
            return;
        }
        Player admin = Bukkit.getPlayer(editor);
        BotInventorySession session = sessionsByAdmin.get(editor);
        if (admin != null && session != null) {
            admin.closeInventory();
            close(admin, session.getInventory());
        }
    }

    public boolean isEditing(int npcId) {
        return editorByNpcId.containsKey(npcId);
    }

    public void syncFromBot(ClipBotTrait bot) {
        if (bot == null || bot.getNPC() == null) {
            return;
        }
        UUID editor = editorByNpcId.get(bot.getNPC().getId());
        BotInventorySession session = editor == null ? null : sessionsByAdmin.get(editor);
        if (session != null) {
            session.getInventory().setContents(bot.getBotInventory().getContents());
        }
    }

    private void close(Player admin, Inventory inventory) {
        BotInventorySession session = sessionsByAdmin.get(admin.getUniqueId());
        if (session == null || session.getInventory() != inventory) {
            return;
        }
        sessionsByAdmin.remove(admin.getUniqueId());
        editorByNpcId.remove(session.getNpcId());
        applySessionToBot(session);
    }

    private void scheduleSessionSync(final BotInventorySession session) {
        plugin.getServer().getScheduler().runTask(plugin, new Runnable() {
            @Override
            public void run() {
                UUID editor = editorByNpcId.get(session.getNpcId());
                BotInventorySession current = sessionsByAdmin.get(session.getAdminUuid());
                if (editor != null && editor.equals(session.getAdminUuid()) && current == session) {
                    applySessionToBot(session);
                }
            }
        });
    }

    private void applySessionToBot(BotInventorySession session) {
        NPC npc = CitizensAPI.getNPCRegistry().getById(session.getNpcId());
        if (npc == null || !npc.hasTrait(ClipBotTrait.class)) {
            return;
        }
        ClipBotTrait bot = npc.getTrait(ClipBotTrait.class);
        bot.getBotInventory().setContents(session.getInventory().getContents());
        if (npc.isSpawned() && npc.getEntity() instanceof Player) {
            Player botPlayer = (Player) npc.getEntity();
            bot.getBotInventory().applyTo(botPlayer);
            bot.syncHeldItem();
        }
    }
}
