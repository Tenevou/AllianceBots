package ru.alliancemc.alliancebots.bot;

import java.util.UUID;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.exception.NPCLoadException;
import net.citizensnpcs.api.persistence.Persist;
import net.citizensnpcs.api.trait.Trait;
import net.citizensnpcs.api.trait.trait.Spawned;
import net.citizensnpcs.api.trait.TraitName;
import net.citizensnpcs.api.util.DataKey;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.metadata.FixedMetadataValue;
import ru.alliancemc.alliancebots.AllianceBotsPlugin;
import ru.alliancemc.alliancebots.api.event.ClipBotStartEvent;
import ru.alliancemc.alliancebots.api.event.ClipBotStopEvent;
import ru.alliancemc.alliancebots.api.event.ClipBotTargetChangeEvent;

@TraitName("clipbot")
public class ClipBotTrait extends Trait {
    @Persist("target-uuid")
    private UUID targetUuid;
    private boolean running;
    @Persist("attack-other-bots")
    private boolean attackOtherBots;
    @Persist("target-locked")
    private boolean targetLocked;
    @Persist("armor-color")
    private String armorColorName;

    private BotSettings settings;
    private BotState state = BotState.IDLE;
    private boolean retired;
    private BotDifficulty difficulty = BotDifficulty.MEDIUM;
    private boolean debug;
    private Location spawnLocation;
    private UUID lastDamagerUuid;
    private long lastDamagerMillis;
    private boolean deathInProgress;
    private boolean resumeAfterShutdown;
    private int loadoutGeneration;
    private long expiresAt;
    private int ffaSyncTicks;
    private int ffaAppearanceSyncTicks;
    private int ffaPassiveHealTicks;
    private int initialSpawnExitTicks;
    private boolean ffaJoinAnnounced;
    private boolean removed;
    private int lifecycleGeneration;
    private String lastFfaSpawnSignature;
    private Player collisionConfiguredPlayer;
    private boolean collisionsDisabledForConfiguredPlayer;
    private final BotInventory botInventory = new BotInventory();
    private FightBotController fightController;

    public ClipBotTrait() {
        super("clipbot");
    }

    @Override
    public void onAttach() {
        if (retired) return;
        removed = false;
        ensureReady();
        configureNpcMetadata();
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin != null && plugin.getBotManager() != null) {
            plugin.getBotManager().register(this);
        }
        if (npc != null) {
            npc.setProtected(false);
        }
    }

    private static final int MAX_NO_DAMAGE_TICKS = 20;
    private int lastMeleeTick;
    private boolean hasMeleeHit;

    // Citizens can decrement noDamageTicks twice per server tick on 1.8.
    public boolean isMeleeProtected(int tick) {
        return hasMeleeHit && Integer.compareUnsigned(tick - lastMeleeTick, MAX_NO_DAMAGE_TICKS / 2) < 0;
    }

    public void recordMeleeHit(int tick) {
        lastMeleeTick = tick;
        hasMeleeHit = true;
    }

    @Override
    public void onSpawn() {
        hasMeleeHit = false;
        if (retired) {
            hideRetiredNpc();
            return;
        }
        configureNpcMetadata();
        // Citizens can run its Inventory trait after this callback. For external
        // spawns wait one tick. Our own respawn equips immediately and supersedes it.
        final int generation = ++loadoutGeneration;
        final Entity spawned = npc.getEntity();
        if (spawned instanceof Player) ((Player) spawned).setMaximumNoDamageTicks(MAX_NO_DAMAGE_TICKS);
        Bukkit.getScheduler().runTask(AllianceBotsPlugin.getInstance(), () -> {
            if (generation == loadoutGeneration && !retired && !removed && npc.isSpawned()
                    && npc.getEntity() == spawned) applyLoadout();
        });
        collisionConfiguredPlayer = null;
        if (npc != null && npc.getEntity() instanceof Player) {
            configureEntityCollisions((Player) npc.getEntity());
        }
    }

    @Override
    public void onRemove() {
        removed = true;
        cancelPendingRespawn();
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin != null && plugin.getBotManager() != null) {
            plugin.getBotManager().unregister(this);
        }
        if (plugin != null && plugin.getBotInventoryGui() != null && npc != null) {
            plugin.getBotInventoryGui().closeForBot(npc.getId());
        }
        stop(false);
    }

    @Override
    public void load(DataKey key) throws NPCLoadException {
        ensureSettings();
        String uuid = key.getString("target-uuid", "");
        if (uuid != null && uuid.length() > 0) {
            try {
                targetUuid = UUID.fromString(uuid);
            } catch (IllegalArgumentException ignored) {
                targetUuid = null;
            }
        }
        expiresAt = key.getLong("expires-at", 0L);
        running = key.getBoolean("enabled", false);
        // Missing mode in legacy Citizens data meant a training NPC.
        retired = !"FIGHT".equalsIgnoreCase(key.getString("mode", ""));
        if (retired) {
            running = false;
            AllianceBotsPlugin.getInstance().getBotManager().unregister(this);
            hideRetiredNpc();
        }
        difficulty = BotDifficulty.parse(key.getString("difficulty", "MEDIUM"));
        debug = key.getBoolean("debug", false);
        attackOtherBots = key.getBoolean("attack-other-bots", false);
        targetLocked = key.getBoolean("target-locked", false);
        armorColorName = normalizeArmorColorName(key.getString("armor-color", ""));
        spawnLocation = loadLocation(key.getRelative("spawn"));
        applyFightDefaults();
        settings.load(key.getRelative("settings"), settings.copy());
        state = running ? BotState.CHASE : BotState.IDLE;
    }

    @Override
    public void save(DataKey key) {
        ensureSettings();
        key.setString("target-uuid", targetUuid == null ? "" : targetUuid.toString());
        key.setBoolean("enabled", !retired && (resumeAfterShutdown || running || (deathInProgress && settings.isAutoRespawn())));
        key.setLong("expires-at", expiresAt);
        key.setString("mode", retired ? "RETIRED" : "FIGHT");
        key.setString("difficulty", difficulty.name());
        key.setBoolean("debug", debug);
        key.setBoolean("attack-other-bots", attackOtherBots);
        key.setBoolean("target-locked", targetLocked);
        key.setString("armor-color", armorColorName == null ? "" : armorColorName);
        saveLocation(key.getRelative("spawn"), spawnLocation);
        settings.save(key.getRelative("settings"));
    }

    private void hideRetiredNpc() {
        Bukkit.getScheduler().runTask(AllianceBotsPlugin.getInstance(), () -> {
            if (!retired || removed || npc == null) return;
            if (npc.isSpawned()) npc.despawn();
            npc.getOrAddTrait(Spawned.class).setSpawned(false);
        });
    }

    public boolean isRetired() {
        return retired;
    }

    public void setExpiresAt(long deadline) {
        expiresAt = deadline;
    }

    public void tick(long tick) {
        if (!removed && !retired && npc != null && expiresAt > 0 && System.currentTimeMillis() >= expiresAt) {
            AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
            if (npc.isSpawned() && npc.getEntity() instanceof Player) {
                plugin.getBuildFfaIntegration().sendLeaveMessage((Player) npc.getEntity());
            }
            markRemoved();
            npc.destroy(Bukkit.getConsoleSender());
            net.citizensnpcs.api.CitizensAPI.getNPCRegistry().saveToStore();
            plugin.getProxyBridgeService().sendUpdate();
            return;
        }
        if (removed || retired || !running || npc == null) return;
        // A saved NPC may point to an unloaded chunk on a previous rotation.
        if (!npc.isSpawned()) {
            if (!deathInProgress && tick % 100 == 0) respawn();
            return;
        }
        ensureReady();
        syncFfaState();
        if (!npc.isSpawned() || npc.getEntity() == null) return;
        if (!AllianceBotsPlugin.getInstance().getBuildFfaIntegration().isFfaWorld(npc.getEntity().getWorld())) {
            stop(false);
            return;
        }
        if (checkFfaVoidDeath()) {
            return;
        }
        fightController.tick(tick);
    }

    public void start() {
        if (retired || removed || running) {
            return;
        }
        updateFfaSpawn(true);
        if (npc == null) return;
        if (!npc.isSpawned()) {
            respawn();
            if (running) {
                announceFfaJoin();
                Bukkit.getPluginManager().callEvent(new ClipBotStartEvent(this));
            }
            return;
        }
        if (!AllianceBotsPlugin.getInstance().getBuildFfaIntegration().isFfaWorld(npc.getEntity().getWorld())) return;
        running = true;
        state = BotState.CHASE;
        beginInitialSpawnExit();
        announceFfaJoin();
        Bukkit.getPluginManager().callEvent(new ClipBotStartEvent(this));
    }

    void shutdown() {
        resumeAfterShutdown = running || (deathInProgress && settings.isAutoRespawn());
        stop(false);
    }

    public void stop(boolean notify) {
        boolean wasActive = running || state != BotState.IDLE || deathInProgress;
        cancelPendingRespawn();
        if (!wasActive) {
            return;
        }
        running = false;
        state = BotState.IDLE;
        if (fightController != null) {
            fightController.stop();
        }
        if (notify) {
            Bukkit.getPluginManager().callEvent(new ClipBotStopEvent(this));
        }
    }

    public void setTarget(Player target) {
        setTargetUuid(target == null ? null : target.getUniqueId());
    }

    public void setTargetUuid(UUID targetUuid) {
        UUID oldTarget = this.targetUuid;
        this.targetUuid = targetUuid;
        Player target = targetUuid == null ? null : Bukkit.getPlayer(targetUuid);
        Bukkit.getPluginManager().callEvent(new ClipBotTargetChangeEvent(this, oldTarget, target));
    }

    public void handleDamage(Entity damager) {
        ensureReady();
        Entity source = damager;
        if (damager instanceof org.bukkit.entity.Fireball) {
            Object shooter = ((org.bukkit.entity.Fireball) damager).getShooter();
            if (shooter instanceof Player) source = (Player) shooter;
        }
        if (damager instanceof org.bukkit.entity.Fish) {
            Object shooter = ((org.bukkit.entity.Fish) damager).getShooter();
            if (shooter instanceof Player) source = (Player) shooter;
        }
        if (source instanceof Player && isDamageableGameMode((Player) source)) {
            lastDamagerUuid = source.getUniqueId();
            lastDamagerMillis = System.currentTimeMillis();
        }
        fightController.enterKnockback(damager);
    }

    public boolean handleFatalDamage(double damage) {
        ensureReady();
        if (npc == null || !npc.isSpawned() || !(npc.getEntity() instanceof Player)) {
            return false;
        }
        if (settings.isInvulnerable()) {
            return false;
        }
        Player botPlayer = (Player) npc.getEntity();
        if (botPlayer.getHealth() - damage > 0.0D) {
            return false;
        }
        Player killer = getRecentDamager();
        if (killer == null) {
            killer = botPlayer.getKiller();
        }
        killAndRespawn(botPlayer, killer);
        return true;
    }

    public boolean handleVanillaDeath(Player deadPlayer) {
        ensureReady();
        if (deadPlayer == null || npc == null) {
            return false;
        }
        Player killer = deadPlayer.getKiller();
        if (killer == null) {
            killer = getRecentDamager();
        }
        killAndRespawn(deadPlayer, killer);
        return true;
    }

    private boolean checkFfaVoidDeath() {
        if (deathInProgress || npc == null || !npc.isSpawned() || !(npc.getEntity() instanceof Player)) {
            return false;
        }
        Player botPlayer = (Player) npc.getEntity();
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin == null || !plugin.getBuildFfaIntegration().isFfaWorld(botPlayer.getWorld())) {
            return false;
        }
        if (botPlayer.getLocation().getY() >= plugin.getBuildFfaIntegration().getVoidHeight(botPlayer.getWorld())) {
            return false;
        }
        killAndRespawn(botPlayer, getRecentDamager());
        return true;
    }

    private Player getRecentDamager() {
        if (lastDamagerUuid == null) {
            return null;
        }
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        long timeout = plugin == null ? 10000L : plugin.getBuildFfaIntegration().getCombatLogMillis();
        if (System.currentTimeMillis() - lastDamagerMillis > timeout) {
            lastDamagerUuid = null;
            return null;
        }
        Player player = Bukkit.getPlayer(lastDamagerUuid);
        if (player != null) return player;
        NPC damager = net.citizensnpcs.api.CitizensAPI.getNPCRegistry().getByUniqueId(lastDamagerUuid);
        return damager != null && damager.isSpawned() && damager.getEntity() instanceof Player
                ? (Player) damager.getEntity() : null;
    }

    private void killAndRespawn(Player botPlayer, Player killer) {
        if (deathInProgress) {
            return;
        }
        deathInProgress = true;
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin != null && plugin.getBotInventoryGui() != null && npc != null) {
            plugin.getBotInventoryGui().closeForBot(npc.getId());
        }
        AllianceBotsPlugin.getInstance().getBuildFfaIntegration().syncBotHealth(botPlayer);
        if (killer != null) {
            boolean recorded = AllianceBotsPlugin.getInstance().getBuildFfaIntegration().recordBotKilledByPlayer(
                    botPlayer, killer, botPlayer.getLocation());
            if (!recorded) {
                AllianceBotsPlugin.getInstance().getBuildFfaIntegration().sendDeathMessage(botPlayer, killer);
            }
            AllianceBotsPlugin.getInstance().getBuildFfaIntegration().healLikeBuildFfa(killer);
        } else {
            AllianceBotsPlugin.getInstance().getBuildFfaIntegration().sendDeathMessage(botPlayer, null);
        }
        running = false;
        state = BotState.IDLE;
        if (fightController != null) {
            fightController.stop();
        }
        if (npc.isSpawned()) {
            npc.despawn();
        }
        if (settings.isAutoRespawn()) {
            final int generation = ++lifecycleGeneration;
            Bukkit.getScheduler().runTaskLater(AllianceBotsPlugin.getInstance(), new Runnable() {
                @Override
                public void run() {
                    if (removed || generation != lifecycleGeneration) {
                        return;
                    }
                    respawn();
                }
            }, settings.getRespawnDelayTicks());
        }
        lastDamagerUuid = null;
        lastDamagerMillis = 0L;
    }

    public boolean isRunning() {
        return !retired && running;
    }

    public BotInventory getBotInventory() {
        return botInventory;
    }

    public void syncBotInventory(Player player) {
        botInventory.capture(player);
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin != null) {
            plugin.getBuildFfaIntegration().syncHeldItem(this);
        }
        if (plugin != null && plugin.getBotInventoryGui() != null) {
            plugin.getBotInventoryGui().syncFromBot(this);
        }
    }

    public void syncHeldItem() {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin != null) {
            plugin.getBuildFfaIntegration().syncHeldItem(this);
        }
    }

    public boolean isBuildFfaOnlineLikePlayer() {
        return !retired && !removed && (deathInProgress || (running && npc != null && npc.isSpawned()));
    }

    public void markRemoved() {
        removed = true;
        stop(false);
    }

    public UUID getTargetUuid() {
        return targetUuid;
    }

    public BotSettings getSettings() {
        ensureSettings();
        return settings;
    }

    public BotState getState() {
        return state;
    }

    public void setState(BotState state) {
        this.state = state == null ? BotState.IDLE : state;
    }

    public BotDifficulty getDifficulty() {
        return difficulty;
    }

    public void setDifficulty(BotDifficulty difficulty) {
        ensureSettings();
        this.difficulty = difficulty == null ? BotDifficulty.MEDIUM : difficulty;
        applyFightDefaults();
    }

    public boolean isDebug() {
        return debug;
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
    }

    public boolean isAttackOtherBots() {
        return attackOtherBots;
    }

    public void setAttackOtherBots(boolean attackOtherBots) {
        this.attackOtherBots = attackOtherBots;
    }

    public boolean isTargetLocked() {
        return targetLocked;
    }

    public void setTargetLocked(boolean targetLocked) {
        this.targetLocked = targetLocked;
    }

    public String getArmorColorName() {
        return armorColorName;
    }

    public void setArmorColorName(String armorColorName) {
        this.armorColorName = normalizeArmorColorName(armorColorName);
        if (npc != null && npc.isSpawned() && npc.getEntity() instanceof Player) {
            Player player = (Player) npc.getEntity();
            applyArmorColorOverride(player);
            syncBotInventory(player);
            AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
            if (plugin != null) {
                plugin.getBuildFfaIntegration().refreshBotAppearance(player);
            }
        }
    }

    public boolean isSameArmorTeam(ClipBotTrait other) {
        return other != null
                && armorColorName != null
                && other.armorColorName != null
                && armorColorName.equalsIgnoreCase(other.armorColorName);
    }

    public Location getSpawnLocation() {
        return spawnLocation == null ? null : spawnLocation.clone();
    }

    public void setSpawnLocation(Location spawnLocation) {
        this.spawnLocation = spawnLocation == null ? null : spawnLocation.clone();
    }

    // Citizens cross-world teleport registers the NPC as an online player on 1.8.
    // Recreate only the entity so Silex keeps using the NPC damage callback.
    public boolean moveToFfaLocation(Location location) {
        location.getWorld().loadChunk(location.getBlockX() >> 4, location.getBlockZ() >> 4);
        if (npc.isSpawned()) {
            if (npc.getEntity().getWorld().equals(location.getWorld())) {
                npc.teleport(location, org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN);
                return true;
            }
            if (fightController != null) fightController.stop();
            if (!npc.despawn()) return false;
        }
        return npc.spawn(location);
    }

    public void respawn() {
        ensureReady();
        if (retired || removed || npc == null) {
            return;
        }
        updateFfaSpawn(false);
        Location location = spawnLocation;
        if (location == null && npc != null) {
            location = npc.getStoredLocation();
        }
        if (location == null || !AllianceBotsPlugin.getInstance().getBuildFfaIntegration().isFfaWorld(location.getWorld())) {
            deathInProgress = false;
            return;
        }
        if (!moveToFfaLocation(location)) {
            running = running || deathInProgress;
            deathInProgress = false;
            return;
        }
        if (npc.getEntity() instanceof LivingEntity) {
            LivingEntity living = (LivingEntity) npc.getEntity();
            living.setHealth(Math.min(living.getMaxHealth(), settings.getMaximumHealth()));
        }
        applyLoadout();
        syncFfaState();
        deathInProgress = false;
        running = true;
        state = BotState.CHASE;
        beginInitialSpawnExit();
    }

    private void cancelPendingRespawn() {
        lifecycleGeneration++;
        deathInProgress = false;
        initialSpawnExitTicks = 0;
    }

    public boolean isInitialSpawnExitActive() {
        return initialSpawnExitTicks > 0;
    }

    public void tickInitialSpawnExit() {
        if (initialSpawnExitTicks > 0) {
            initialSpawnExitTicks--;
        }
    }

    private void beginInitialSpawnExit() {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin == null) {
            initialSpawnExitTicks = 0;
            return;
        }
        initialSpawnExitTicks = Math.max(0, plugin.getConfig().getInt("fight.initial-spawn-exit-only-ticks", 45));
        alignInitialSpawnLook();
    }

    private void alignInitialSpawnLook() {
        if (npc == null || !npc.isSpawned() || spawnLocation == null || !(npc.getEntity() instanceof Player)) {
            return;
        }
        Player player = (Player) npc.getEntity();
        if (spawnLocation.getWorld() == null || !spawnLocation.getWorld().equals(player.getWorld())) {
            return;
        }
        Location look = player.getLocation().clone();
        look.setYaw(spawnLocation.getYaw());
        look.setPitch(0.0F);
        npc.teleport(look, org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN);
    }

    private void announceFfaJoin() {
        if (ffaJoinAnnounced || npc == null || !npc.isSpawned()
                || !(npc.getEntity() instanceof Player)) {
            return;
        }
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin == null) {
            return;
        }
        plugin.getBuildFfaIntegration().sendJoinMessage((Player) npc.getEntity());
        ffaJoinAnnounced = true;
    }

    private void syncFfaState() {
        if (npc == null || !npc.isSpawned() || !(npc.getEntity() instanceof Player)) {
            return;
        }
        boolean spawnChanged = updateFfaSpawn(false);
        Player player = (Player) npc.getEntity();
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin == null) {
            return;
        }
        configureEntityCollisions(player);
        Location currentSpawn = plugin.getBuildFfaIntegration().getCurrentSpawn();
        if (currentSpawn != null && currentSpawn.getWorld() != null
                && plugin.getConfig().getBoolean("fight.ffa.follow-current-map-spawn", true)
                && !deathInProgress
                && shouldTeleportToCurrentFfaSpawn(player, currentSpawn, spawnChanged, plugin)) {
            if (!moveToFfaLocation(currentSpawn)) return;
            applyLoadout();
            beginInitialSpawnExit();
            return;
        }
        applyPassiveFfaHeal(player, plugin);
        refreshFfaAppearance(player, plugin);
        if (ffaSyncTicks-- > 0) {
            return;
        }
        ffaSyncTicks = Math.max(1, plugin.getConfig().getInt("fight.ffa.sync-interval-ticks", 5));
        plugin.getBuildFfaIntegration().syncBotHealth(player);
    }

    private void configureEntityCollisions(Player player) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (player == null || plugin == null) {
            return;
        }
        boolean disableCollisions = plugin.getConfig()
                .getBoolean("fight.navigation.disable-entity-collisions", true);
        if (collisionConfiguredPlayer == player
                && collisionsDisabledForConfiguredPlayer == disableCollisions) {
            return;
        }
        EntityCollisionSupport.setEntityCollisions(player, !disableCollisions);
        collisionConfiguredPlayer = player;
        collisionsDisabledForConfiguredPlayer = disableCollisions;
    }

    private void refreshFfaAppearance(Player player, AllianceBotsPlugin plugin) {
        if (plugin == null || player == null || !player.isValid()) {
            return;
        }
        if (ffaAppearanceSyncTicks-- > 0) {
            return;
        }
        ffaAppearanceSyncTicks = Math.max(20, plugin.getConfig()
                .getInt("fight.tab.appearance-refresh-interval-ticks", 40));
        plugin.getBuildFfaIntegration().refreshBotAppearance(player);
    }

    private boolean shouldTeleportToCurrentFfaSpawn(Player player, Location currentSpawn,
                                                   boolean spawnChanged, AllianceBotsPlugin plugin) {
        if (!player.getWorld().equals(currentSpawn.getWorld())) {
            return true;
        }
        if (!spawnChanged || !plugin.getConfig().getBoolean("fight.ffa.teleport-on-map-rotation", true)) {
            return false;
        }
        return true;
    }

    private boolean updateFfaSpawn(boolean teleportIfSpawned) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin == null || !plugin.getConfig().getBoolean("fight.ffa.use-buildffa-spawn", true)) {
            return false;
        }
        Location currentSpawn = plugin.getBuildFfaIntegration().getCurrentSpawn();
        if (currentSpawn == null || currentSpawn.getWorld() == null) {
            return false;
        }
        String signature = ffaSpawnSignature(currentSpawn);
        boolean changed = lastFfaSpawnSignature != null && !lastFfaSpawnSignature.equals(signature);
        lastFfaSpawnSignature = signature;
        spawnLocation = currentSpawn.clone();
        if (teleportIfSpawned && npc != null && npc.isSpawned()) {
            moveToFfaLocation(currentSpawn);
        }
        return changed;
    }

    private String ffaSpawnSignature(Location location) {
        return location.getWorld().getName() + ":"
                + location.getBlockX() + ":"
                + location.getBlockY() + ":"
                + location.getBlockZ() + ":"
                + Math.round(location.getYaw()) + ":"
                + Math.round(location.getPitch());
    }

    private void applyPassiveFfaHeal(Player player, AllianceBotsPlugin plugin) {
        if (!plugin.getConfig().getBoolean("fight.ffa.passive-heal.enabled", true)
                || deathInProgress || player.isDead() || !isDamageableGameMode(player)) {
            ffaPassiveHealTicks = 0;
            return;
        }
        if (player.getHealth() <= 0.0D || player.getHealth() >= player.getMaxHealth()) {
            ffaPassiveHealTicks = 0;
            return;
        }
        if (plugin.getConfig().getBoolean("fight.ffa.passive-heal.respect-natural-regeneration-gamerule", true)) {
            String natural = player.getWorld().getGameRuleValue("naturalRegeneration");
            if ("false".equalsIgnoreCase(natural)) {
                ffaPassiveHealTicks = 0;
                return;
            }
        }

        EntityRegainHealthEvent.RegainReason reason;
        int interval;
        if (player.getWorld().getDifficulty() == Difficulty.PEACEFUL) {
            reason = EntityRegainHealthEvent.RegainReason.REGEN;
            interval = plugin.getConfig().getInt("fight.ffa.passive-heal.peaceful-interval-ticks", 20);
        } else {
            int foodMinimum = plugin.getConfig().getInt("fight.ffa.passive-heal.food-minimum", 18);
            if (player.getFoodLevel() < foodMinimum) {
                ffaPassiveHealTicks = 0;
                return;
            }
            reason = EntityRegainHealthEvent.RegainReason.SATIATED;
            interval = plugin.getConfig().getInt("fight.ffa.passive-heal.satiated-interval-ticks", 80);
        }

        interval = Math.max(1, interval);
        if (ffaPassiveHealTicks <= 0) {
            ffaPassiveHealTicks = interval;
        }
        ffaPassiveHealTicks--;
        if (ffaPassiveHealTicks > 0) {
            return;
        }

        double amount = Math.max(0.0D, plugin.getConfig().getDouble("fight.ffa.passive-heal.amount", 1.0D));
        if (amount <= 0.0D) {
            return;
        }
        EntityRegainHealthEvent event = new EntityRegainHealthEvent(player, amount, reason);
        Bukkit.getPluginManager().callEvent(event);
        if (!event.isCancelled() && event.getAmount() > 0.0D) {
            player.setHealth(Math.min(player.getMaxHealth(), player.getHealth() + event.getAmount()));
            plugin.getBuildFfaIntegration().syncBotHealth(player);
        }
        ffaPassiveHealTicks = interval;
    }

    private boolean isDamageableGameMode(Player player) {
        return player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE;
    }

    private void ensureReady() {
        ensureSettings();
        if (fightController == null) {
            fightController = new FightBotController(this);
        }
    }

    private void configureNpcMetadata() {
        if (npc == null) {
            return;
        }
        npc.data().set(net.citizensnpcs.api.npc.NPC.Metadata.KEEP_CHUNK_LOADED, true);
        npc.data().setPersistent(net.citizensnpcs.api.npc.NPC.Metadata.REMOVE_FROM_PLAYERLIST, true);
        npc.data().setPersistent("removefromtablist", true);
        npc.data().setPersistent("removefromplayerlist", true);
        npc.data().set("removefromtablist", true);
        npc.data().set("removefromplayerlist", true);
        npc.data().set(net.citizensnpcs.api.npc.NPC.Metadata.NAMEPLATE_VISIBLE, true);
        npc.data().set("nameplate-visible", true);
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        String teamName = plugin == null ? "ab_bot" : plugin.getBuildFfaIntegration().getScoreboardTeamName();
        npc.data().setPersistent(net.citizensnpcs.api.npc.NPC.Metadata.SCOREBOARD_FAKE_TEAM_NAME, teamName);
        npc.data().setPersistent("fake-scoreboard-team-name", teamName);
        npc.data().set("fake-scoreboard-team-name", teamName);
        npc.data().setPersistent("alliancebots", true);
        npc.data().setPersistent("AllianceBotsNPC", true);
        npc.data().set(net.citizensnpcs.api.npc.NPC.Metadata.SPAWN_NODAMAGE_TICKS, 0);
        npc.data().set(net.citizensnpcs.api.npc.NPC.Metadata.TARGETABLE, true);
        npc.data().set(net.citizensnpcs.api.npc.NPC.Metadata.DAMAGE_OTHERS, true);
        if (npc.isSpawned() && npc.getEntity() instanceof Player) {
            configurePlayerMetadata((Player) npc.getEntity());
        }
    }

    private boolean receivingBlast;

    public boolean isReceivingBlast() {
        return receivingBlast;
    }

    // Silex calls this once, after its radius and exposure checks. NPCs have no
    // BuildFFA session, so only the damage/protection step belongs to this plugin.
    private boolean receiveBlast(org.bukkit.entity.Fireball ball, Double damage) {
        if (receivingBlast || retired || removed || deathInProgress || !running || npc == null
                || !npc.isSpawned() || !(npc.getEntity() instanceof Player)) return false;
        Player player = (Player) npc.getEntity();
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (player.isDead() || player.getWorld() != ball.getWorld()
                || !plugin.getBuildFfaIntegration().isFfaWorld(player.getWorld())
                || plugin.getBuildFfaIntegration().isPlayerInSpawn(player)) return false;
        if (ball.getShooter() instanceof Player) {
            Player shooter = (Player) ball.getShooter();
            if (!shooter.isOnline() || shooter.isDead() || shooter.getWorld() != player.getWorld()
                    || plugin.getBuildFfaIntegration().isPlayerInSpawn(shooter)) return false;
        }
        receivingBlast = true;
        try {
            handleDamage(ball);
            if (damage > 0) player.damage(damage);
            return !deathInProgress && npc.isSpawned() && npc.getEntity() == player;
        } finally {
            receivingBlast = false;
        }
    }

    private void configurePlayerMetadata(Player player) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin == null || player == null) {
            return;
        }
        java.util.function.BiPredicate<org.bukkit.entity.Fireball, Double> handler = this::receiveBlast;
        player.setMetadata("silex-fireball-damage", new FixedMetadataValue(plugin, handler));
        player.setMetadata("alliancebots", new FixedMetadataValue(plugin, true));
        player.setMetadata("AllianceBotsNPC", new FixedMetadataValue(plugin, true));
        player.setMetadata("NPC", new FixedMetadataValue(plugin, true));
        player.setMetadata("CitizensNPC", new FixedMetadataValue(plugin, true));
        player.setDisplayName(org.bukkit.ChatColor.GRAY + player.getName());
    }

    private void ensureSettings() {
        if (settings == null) {
            settings = getDefaultSettings();
            applyFightDefaults();
        }
    }

    private BotSettings getDefaultSettings() {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin != null) {
            return plugin.getDefaults();
        }
        return BotSettings.fromConfig(new org.bukkit.configuration.file.YamlConfiguration());
    }

    private void equipSword() {
        if (npc == null || !npc.isSpawned() || !(npc.getEntity() instanceof Player)) {
            return;
        }
        Player player = (Player) npc.getEntity();
        Material material = Material.getMaterial("DIAMOND_SWORD");
        if (material == null) {
            material = Material.getMaterial("IRON_SWORD");
        }
        if (material != null && player.getItemInHand() == null) {
            player.setItemInHand(new ItemStack(material));
        } else if (material != null && player.getItemInHand().getType() == Material.AIR) {
            player.setItemInHand(new ItemStack(material));
        }
    }

    private void applyLoadout() {
        if (npc == null || !npc.isSpawned() || !(npc.getEntity() instanceof Player)) {
            return;
        }
        loadoutGeneration++;
        Player player = (Player) npc.getEntity();
        configurePlayerMetadata(player);
        player.setGameMode(GameMode.SURVIVAL);
        player.setFoodLevel(20);
        player.setSaturation(20.0F);
        player.setExhaustion(0.0F);
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin != null && plugin.getBuildFfaIntegration().giveDefaultKit(player)) {
            applyArmorColorOverride(player);
            syncBotInventory(player);
            plugin.getBuildFfaIntegration().syncBotHealth(player);
            plugin.getBuildFfaIntegration().applyTabIntegration(player);
            plugin.getBuildFfaIntegration().refreshBotAppearance(player);
            return;
        }
        equipSword();
        syncBotInventory(player);
    }

    private void applyArmorColorOverride(Player player) {
        Color color = resolveArmorColor(armorColorName);
        if (color == null) {
            return;
        }
        PlayerInventory inventory = player.getInventory();
        inventory.setHelmet(colorLeatherPiece(inventory.getHelmet(), Material.LEATHER_HELMET, color));
        inventory.setChestplate(colorLeatherPiece(inventory.getChestplate(), Material.LEATHER_CHESTPLATE, color));
    }

    private ItemStack colorLeatherPiece(ItemStack current, Material fallbackMaterial, Color color) {
        ItemStack item = current == null || current.getType() == Material.AIR
                ? new ItemStack(fallbackMaterial)
                : current.clone();
        if (!isLeatherArmor(item.getType())) {
            return item;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta instanceof LeatherArmorMeta) {
            ((LeatherArmorMeta) meta).setColor(color);
            item.setItemMeta(meta);
        }
        return item;
    }

    private boolean isLeatherArmor(Material material) {
        return material == Material.LEATHER_HELMET
                || material == Material.LEATHER_CHESTPLATE
                || material == Material.LEATHER_LEGGINGS
                || material == Material.LEATHER_BOOTS;
    }

    private String normalizeArmorColorName(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim().toLowerCase(java.util.Locale.ENGLISH);
        if (normalized.length() == 0 || "none".equals(normalized) || "default".equals(normalized)
                || "обычно".equals(normalized) || "обычная".equals(normalized)) {
            return null;
        }
        if ("красный".equals(normalized) || "красная".equals(normalized) || "red".equals(normalized)) {
            return "red";
        }
        if ("синий".equals(normalized) || "синяя".equals(normalized) || "blue".equals(normalized)) {
            return "blue";
        }
        if ("green".equals(normalized) || "зелёный".equals(normalized) || "зеленый".equals(normalized)) {
            return "green";
        }
        if ("yellow".equals(normalized) || "жёлтый".equals(normalized) || "желтый".equals(normalized)) {
            return "yellow";
        }
        return null;
    }

    private Color resolveArmorColor(String value) {
        String normalized = normalizeArmorColorName(value);
        if ("red".equals(normalized)) {
            return Color.fromRGB(255, 0, 0);
        }
        if ("blue".equals(normalized)) {
            return Color.fromRGB(45, 105, 255);
        }
        if ("green".equals(normalized)) {
            return Color.fromRGB(85, 255, 85);
        }
        if ("yellow".equals(normalized)) {
            return Color.fromRGB(255, 220, 45);
        }
        return null;
    }

    private void applyFightDefaults() {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin == null) {
            return;
        }
        String base = "fight.";
        settings.setDetectRange(plugin.getConfig().getDouble(base + "detect-range", 24.0));
        settings.setSwingRange(plugin.getConfig().getDouble(base + "swing-range", 4.0));
        settings.setMovementSpeed(plugin.getConfig().getDouble(base + "movement-speed", settings.getMovementSpeed()));
        settings.setPreferredDistance(plugin.getConfig().getDouble(base + "preferred-distance", 2.4));
        settings.setTooCloseDistance(plugin.getConfig().getDouble(base + "too-close-distance", 1.2));
        settings.setInvulnerable(plugin.getConfig().getBoolean(base + "health.invulnerable", false));
        settings.setMaximumHealth(plugin.getConfig().getDouble(base + "health.maximum", 20.0));

        String difficultyPath = base + "difficulty." + difficulty.name().toLowerCase() + ".";
        settings.setCpsMin(plugin.getConfig().getInt(difficultyPath + "cps-min", settings.getCpsMin()));
        settings.setCpsMax(plugin.getConfig().getInt(difficultyPath + "cps-max", settings.getCpsMax()));
        settings.setHitRange(plugin.getConfig().getDouble(difficultyPath + "hit-range",
                plugin.getConfig().getDouble(base + "hit-range", 3.0)));
        settings.setMaxYawChangePerTick(plugin.getConfig().getDouble(difficultyPath + "yaw-per-tick",
                settings.getMaxYawChangePerTick()));
        settings.setMaxPitchChangePerTick(plugin.getConfig().getDouble(difficultyPath + "pitch-per-tick",
                settings.getMaxPitchChangePerTick()));
    }

    private Location loadLocation(DataKey key) {
        String worldName = key.getString("world", "");
        if (worldName == null || worldName.length() == 0) {
            return null;
        }
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            return null;
        }
        Location location = new Location(world,
                key.getDouble("x", 0.0),
                key.getDouble("y", 0.0),
                key.getDouble("z", 0.0));
        location.setYaw((float) key.getDouble("yaw", 0.0));
        location.setPitch((float) key.getDouble("pitch", 0.0));
        return location;
    }

    private void saveLocation(DataKey key, Location location) {
        if (location == null || location.getWorld() == null) {
            key.removeKey("world");
            return;
        }
        key.setString("world", location.getWorld().getName());
        key.setDouble("x", location.getX());
        key.setDouble("y", location.getY());
        key.setDouble("z", location.getZ());
        key.setDouble("yaw", location.getYaw());
        key.setDouble("pitch", location.getPitch());
    }
}
