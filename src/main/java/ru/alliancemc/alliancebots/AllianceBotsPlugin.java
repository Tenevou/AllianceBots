package ru.alliancemc.alliancebots;

import ru.alliancemc.alliancebots.service.NpcPlayerList;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.trait.TraitInfo;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import ru.alliancemc.alliancebots.bot.BotSettings;
import ru.alliancemc.alliancebots.bot.ClipBotManager;
import ru.alliancemc.alliancebots.bot.ClipBotTrait;
import ru.alliancemc.alliancebots.command.ClipBotCommand;
import ru.alliancemc.alliancebots.inventory.BotInventoryGui;
import ru.alliancemc.alliancebots.listener.ClipBotListener;
import ru.alliancemc.alliancebots.message.MessageService;
import ru.alliancemc.alliancebots.service.BuildFfaIntegration;
import ru.alliancemc.alliancebots.service.ProxyBridgeService;

public final class AllianceBotsPlugin extends JavaPlugin {
    public static final String BUILD_REVISION = "ffa-r25";
    private static AllianceBotsPlugin instance;

    private BotSettings defaults;
    private ClipBotManager botManager;
    private MessageService messageService;
    private BuildFfaIntegration buildFfaIntegration;
    private ProxyBridgeService proxyBridgeService;
    private BotInventoryGui botInventoryGui;
    private NpcPlayerList npcPlayerList;

    public static AllianceBotsPlugin getInstance() {
        return instance;
    }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        reloadLocalConfig();
        buildFfaIntegration = new BuildFfaIntegration(this);
        proxyBridgeService = new ProxyBridgeService(this);
        proxyBridgeService.start();
        botInventoryGui = new BotInventoryGui(this);

        botManager = new ClipBotManager(this);
        botManager.start();

        CitizensAPI.getTraitFactory().registerTrait(TraitInfo.create(ClipBotTrait.class).withName("clipbot"));

        try {
            npcPlayerList = new NpcPlayerList(this);
        } catch (ReflectiveOperationException | LinkageError ex) {
            getLogger().warning("Using Citizens tab removal: " + ex);
        }
        ClipBotCommand command = new ClipBotCommand(this);
        PluginCommand pluginCommand = getCommand("bot");
        if (pluginCommand != null) {
            pluginCommand.setExecutor(command);
            pluginCommand.setTabCompleter(command);
        }

        getServer().getPluginManager().registerEvents(new ClipBotListener(this), this);
        getServer().getPluginManager().registerEvents(botInventoryGui, this);
        getLogger().info("AllianceBots enabled. build=" + BUILD_REVISION
                + " configVersion=" + getConfig().getInt("config-version", 0));
    }

    @Override
    public void onDisable() {
        if (npcPlayerList != null) npcPlayerList.close();
        if (botInventoryGui != null) {
            botInventoryGui.closeAll();
        }
        if (botManager != null) {
            botManager.stop();
        }
        if (proxyBridgeService != null) {
            proxyBridgeService.stop();
        }
        try {
            CitizensAPI.getTraitFactory().deregisterTrait(TraitInfo.create(ClipBotTrait.class).withName("clipbot"));
        } catch (RuntimeException ignored) {
            // Citizens may already be disabling.
        }
        instance = null;
    }

    public void reloadLocalConfig() {
        if (proxyBridgeService != null) proxyBridgeService.stop();
        reloadConfig();
        mergeMissingConfigDefaults();
        if (proxyBridgeService != null) proxyBridgeService.start();
        defaults = BotSettings.fromConfig(getConfig());
        messageService = new MessageService(getConfig().getString("messages.prefix", "&8[&6AllianceBots&8] "));
    }

    private void mergeMissingConfigDefaults() {
        InputStream stream = getResource("config.yml");
        if (stream == null) {
            return;
        }
        YamlConfiguration bundled = YamlConfiguration.loadConfiguration(
                new InputStreamReader(stream, StandardCharsets.UTF_8));
        int currentVersion = getConfig().getInt("config-version", 0);
        boolean changed = false;
        for (String path : bundled.getKeys(true)) {
            if (bundled.isConfigurationSection(path) || getConfig().contains(path)) {
                continue;
            }
            getConfig().set(path, bundled.get(path));
            changed = true;
        }
        if (currentVersion < 2 && getConfig().getInt("fight.building.jump-place-delay-ticks", -1) == 4) {
            getConfig().set("fight.building.jump-place-delay-ticks", 2);
            changed = true;
        }
        if (currentVersion < 3 && getConfig().getBoolean("fight.navigation.prefer-pathfinder", false)) {
            getConfig().set("fight.navigation.prefer-pathfinder", false);
            changed = true;
        }
        if (currentVersion < 10) {
            // Version 9 briefly made every chase use slow route parameters.
            // Preserve the normal combat chase and let route-planner decide per target.
            getConfig().set("fight.ai.route-first-navigation", false);
            changed = true;
        }
        if (currentVersion < 11) {
            // Route waypoints are experimental and must never take over the
            // established Citizens combat movement after an upgrade.
            getConfig().set("fight.ai.route-planner.enabled", false);
            changed = true;
        }
        if (currentVersion < 13) {
            // Citizens' new A* moves 1.8 Player NPCs by replacing velocity.
            // Keep the native 1.8 navigator that preserves normal jumps and KB.
            getConfig().set("fight.navigation.navigator.use-new-pathfinder", false);
            getConfig().set("fight.navigation.navigator.use-new-pathfinder-on-recovery", false);
            getConfig().set("fight.navigation.navigator.stable-location-targets", false);
            changed = true;
        }
        if (currentVersion < 21) {
            getLogger().info("For FFA routes and gap jumps enable fight.ai.route-planner.enabled"
                    + " and fight.ai.allow-parkour-jumps in config.yml. Existing choices were preserved.");
        }
        if (currentVersion < 24) {
            for (String key : new String[]{"hide-from-player-list", "force-player-list-entry",
                    "tablist-prefix", "tablist-suffix", "plain-player-list-suffix", "ping"}) {
                getConfig().set("fight.tab." + key, null);
            }
            for (String key : new String[]{"nametag", "fallback-scoreboard"}) {
                getConfig().set("fight.tab." + key + "-prefix", "&7[bots] &f");
                getConfig().set("fight.tab." + key + "-suffix", "");
            }
            changed = true;
        }
        int bundledVersion = bundled.getInt("config-version", 6);
        if (getConfig().getInt("config-version", 0) < bundledVersion) {
            getConfig().set("config-version", bundledVersion);
            changed = true;
        }
        if (changed) {
            saveConfig();
            getLogger().info("Updated AllianceBots config with missing settings.");
        }
    }

    public BotSettings getDefaults() {
        return defaults.copy();
    }

    public ClipBotManager getBotManager() {
        return botManager;
    }

    public MessageService getMessageService() {
        return messageService;
    }

    public BuildFfaIntegration getBuildFfaIntegration() {
        return buildFfaIntegration;
    }

    public ProxyBridgeService getProxyBridgeService() {
        return proxyBridgeService;
    }

    public BotInventoryGui getBotInventoryGui() {
        return botInventoryGui;
    }

    public int getMaximumBots() {
        return getConfig().getInt("limits.maximum-bots", 10);
    }
}
