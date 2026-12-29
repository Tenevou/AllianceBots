package ru.alliancemc.alliancebots.service;

import io.netty.channel.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.event.NPCSpawnEvent;
import net.citizensnpcs.api.event.NPCDespawnEvent;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** 1.8 needs a profile for named entity spawn. Keep it only for that packet. */
public final class NpcPlayerList implements Listener {
    private static final String KEY = "alliancebots_npc_list";
    private final Map<UUID, Object[]> profiles = new ConcurrentHashMap<>();
    private final Map<UUID, Channel> channels = new HashMap<>();
    private final JavaPlugin plugin;
    private final Class<?> info, spawn, entity, action;
    private final Field entries, spawnId, kind;
    private final Method profile, profileId;
    private final Constructor<?> constructor;

    public NpcPlayerList(JavaPlugin plugin) throws ReflectiveOperationException {
        this.plugin = plugin;
        String nms = Bukkit.getServer().getClass().getPackage().getName().replace("org.bukkit.craftbukkit", "net.minecraft.server") + ".";
        info = Class.forName(nms + "PacketPlayOutPlayerInfo");
        spawn = Class.forName(nms + "PacketPlayOutNamedEntitySpawn");
        entity = Class.forName(nms + "EntityPlayer");
        action = Class.forName(info.getName() + "$EnumPlayerInfoAction");
        constructor = info.getConstructor(action, Array.newInstance(entity, 0).getClass());
        entries = field(info, "b");
        kind = field(info, "a");
        spawnId = field(spawn, "b");
        profile = Class.forName(info.getName() + "$PlayerInfoData").getMethod("a");
        profileId = profile.getReturnType().getMethod("getId");
        Bukkit.getPluginManager().registerEvents(this, plugin);
        for (NPC npc : CitizensAPI.getNPCRegistry()) if (npc.isSpawned()) track(npc);
        for (Player p : Bukkit.getOnlinePlayers()) attach(p);
    }

    private static Field field(Class<?> type, String key) throws NoSuchFieldException {
        Field f = type.getDeclaredField(key);
        f.setAccessible(true);
        return f;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Object packet(String name, Object array) throws ReflectiveOperationException {
        return constructor.newInstance(Enum.valueOf((Class) action, name), array);
    }

    private void track(NPC npc) {
        if (!(npc.getEntity() instanceof Player)) return;
        Player p = (Player) npc.getEntity();
        try {
            Object array = Array.newInstance(entity, 1);
            Array.set(array, 0, p.getClass().getMethod("getHandle").invoke(p));
            Object[] pair = {packet("ADD_PLAYER", array), packet("REMOVE_PLAYER", array)};
            profiles.put(p.getUniqueId(), pair);
            for (Channel channel : channels.values()) channel.writeAndFlush(pair[1]);
        } catch (ReflectiveOperationException ex) {
            plugin.getLogger().warning("NPC profile unavailable: " + ex);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void spawned(NPCSpawnEvent e) { track(e.getNPC()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void despawned(NPCDespawnEvent e) {
        if (e.getNPC().getEntity() != null) profiles.remove(e.getNPC().getEntity().getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void join(PlayerJoinEvent e) { attach(e.getPlayer()); }

    @EventHandler
    public void quit(PlayerQuitEvent e) { detach(channels.remove(e.getPlayer().getUniqueId())); }

    private void attach(Player p) {
        if (CitizensAPI.getNPCRegistry().isNPC(p)) return;
        try {
            Object handle = p.getClass().getMethod("getHandle").invoke(p);
            Object connection = entity.getField("playerConnection").get(handle);
            Object manager = connection.getClass().getField("networkManager").get(connection);
            Channel ch = (Channel) manager.getClass().getField("channel").get(manager);
            ch.pipeline().addBefore("packet_handler", KEY, new Filter());
            channels.put(p.getUniqueId(), ch);
            for (Object[] pair : profiles.values()) ch.writeAndFlush(pair[1]);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            plugin.getLogger().warning("Using Citizens tab removal: " + ex);
        }
    }

    private void detach(Channel ch) {
        if (ch != null && ch.pipeline().get(KEY) != null) ch.pipeline().remove(KEY);
    }

    public void close() {
        for (Channel ch : channels.values()) detach(ch);
        channels.clear();
        profiles.clear();
    }

    private final class Filter extends ChannelOutboundHandlerAdapter {
        @Override
        @SuppressWarnings("unchecked")
        public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
            if (spawn.isInstance(msg)) {
                Object[] pair = profiles.get(spawnId.get(msg));
                if (pair != null) {
                    ctx.write(pair[0]);
                    ctx.write(msg, promise);
                    ctx.write(pair[1]);
                    return;
                }
            } else if (info.isInstance(msg) && "ADD_PLAYER".equals(String.valueOf(kind.get(msg)))) {
                // Packets may be shared across viewers. Copy only mixed lists.
                List<Object> all = (List<Object>) entries.get(msg);
                List<Object> keep = new ArrayList<>();
                for (Object row : all) {
                    if (!profiles.containsKey(profileId.invoke(profile.invoke(row)))) keep.add(row);
                }
                if (keep.isEmpty()) { promise.trySuccess(); return; }
                if (keep.size() != all.size()) {
                    Object copy = info.getConstructor().newInstance();
                    kind.set(copy, kind.get(msg));
                    ((List<Object>) entries.get(copy)).addAll(keep);
                    msg = copy;
                }
            }
            ctx.write(msg, promise);
        }
    }
}
