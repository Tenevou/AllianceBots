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
    final GroupPaths paths = new GroupPaths();
    private int searches;
    private java.util.Map<java.util.UUID, Integer> melee = new java.util.HashMap<>();
    private java.util.Map<java.util.UUID, Integer> lastMelee = new java.util.HashMap<>();

    // Share melee work only among bots already in reach of the same victim.
    boolean combatTurn(org.bukkit.entity.Player target, int id) {
        java.util.UUID key = target.getUniqueId();
        melee.merge(key, 1, Integer::sum);
        int period = 1 + lastMelee.getOrDefault(key, 0) / 20;
        return (tick + id) % period == 0;
    }
    private final java.util.Map<String, List<ClipBotTrait>> teams = new java.util.HashMap<>();

    List<ClipBotTrait> opponents(ClipBotTrait bot) {
        String color = bot.getArmorColorName();
        return teams.computeIfAbsent(color, key -> {
            List<ClipBotTrait> list = new ArrayList<>();
            for (ClipBotTrait other : bots) if (!bot.isSameArmorTeam(other)) list.add(other);
            return list;
        });
    }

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
                java.util.Map<java.util.UUID, Integer> reuse = lastMelee;
                lastMelee = melee;
                melee = reuse;
                melee.clear();
                teams.clear();
                searches = 0;
                paths.advance(tick);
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

    // The order of repeating Bukkit tasks can change. Use the same tick for
    // attacks processed before and after the bot AI task.
    private static final java.lang.reflect.Field SERVER_TICK = findServerTick();

    private static java.lang.reflect.Field findServerTick() {
        try {
            return Class.forName("net.minecraft.server.v1_8_R3.MinecraftServer").getField("currentTick");
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    public int currentTick() {
        if (SERVER_TICK != null) {
            try {
                return SERVER_TICK.getInt(null);
            } catch (IllegalAccessException ignored) {
                // Use the manager clock on other server implementations.
            }
        }
        return (int) tick;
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
