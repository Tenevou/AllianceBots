package ru.alliancemc.alliancebots.bot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.scheduler.BukkitTask;
import ru.alliancemc.alliancebots.AllianceBotsPlugin;

public final class ClipBotManager {
    private final AllianceBotsPlugin plugin;
    private final Set<ClipBotTrait> bots = new LinkedHashSet<ClipBotTrait>();
    private BukkitTask task;
    private long tick;
    private int searches;

    // Bound the amount of synchronous terrain work when a whole group spawns.
    boolean reserveSearch() {
        if (searches >= 2) return false;
        searches++;
        return true;
    }

    public ClipBotManager(AllianceBotsPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        if (task != null) {
            return;
        }
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, new Runnable() {
            @Override
            public void run() {
                tick++;
                if (tick == 200 || tick == 600) {
                    for (ClipBotTrait bot : snapshot()) {
                        Entity entity = bot.getNPC().getEntity();
                        plugin.getLogger().info("FFA " + bot.getNPC().getName() + " running=" + bot.isRunning()
                                + " difficulty=" + bot.getDifficulty() + " vsBots=" + bot.isAttackOtherBots()
                                + " location=" + (entity == null ? "despawned" : entity.getWorld().getName() + " "
                                + entity.getLocation().getBlockX() + "," + entity.getLocation().getBlockY() + ","
                                + entity.getLocation().getBlockZ()) + " target=" + (bot.getTargetUuid() != null)
                                + " swordSlot=" + bot.getBotInventory().findWeaponSlot());
                    }
                }
                searches = 0;
                for (ClipBotTrait bot : snapshot()) {
                    bot.tick(tick);
                }
                int visibilityInterval = Math.max(20, plugin.getConfig()
                        .getInt("fight.tab.visibility-sync-interval-ticks", 40));
                if (tick % visibilityInterval == 0L) {
                    plugin.getBuildFfaIntegration().syncTabVisibilityForAllViewers();
                }
            }
        }, 1L, 1L);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (ClipBotTrait bot : snapshot()) {
            bot.shutdown();
        }
        bots.clear();
    }

    public void register(ClipBotTrait bot) {
        if (bot != null) {
            bots.add(bot);
        }
    }

    public void unregister(ClipBotTrait bot) {
        if (bot != null) {
            bots.remove(bot);
        }
    }

    public int count() {
        return bots.size();
    }

    public int countBuildFfaOnlineBots() {
        return countBuildFfaOnlineBots(null);
    }

    public int countBuildFfaOnlineBots(World world) {
        int count = 0;
        for (ClipBotTrait bot : snapshot()) {
            if (!bot.isBuildFfaOnlineLikePlayer()) {
                continue;
            }
            Entity entity = bot.getNPC() == null ? null : bot.getNPC().getEntity();
            World botWorld = entity == null ? null : entity.getWorld();
            if (botWorld == null) {
                botWorld = bot.getSpawnLocation() == null ? null : bot.getSpawnLocation().getWorld();
            }
            if (botWorld == null || (world != null && !world.equals(botWorld))) {
                continue;
            }
            if (plugin.getBuildFfaIntegration().isFfaWorld(botWorld)) {
                count++;
            }
        }
        return count;
    }

    public List<ClipBotTrait> snapshot() {
        return Collections.unmodifiableList(new ArrayList<ClipBotTrait>(bots));
    }
}
