package ru.alliancemc.alliancebots.bot;

import java.util.UUID;
import net.citizensnpcs.api.ai.Navigator;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import ru.alliancemc.alliancebots.AllianceBotsPlugin;

public final class MovementController {
    private final ClipBotTrait bot;
    private int retargetCooldown;
    private UUID navigatorTargetId;
    private Location navigatorTargetLocation;
    private boolean navigatorUsesPathfinder;
    private boolean navigatorUsesLocationTarget;
    private int repathCount;
    private String lastNavigationReason = "none";
    private MovementPriority owner = MovementPriority.IDLE;

    public MovementController(ClipBotTrait bot) {
        this.bot = bot;
    }

    public void chase(Player target) {
        chase(target, false);
    }

    public void chase(Player target, boolean usePathfinder) {
        Entity entity = bot.getNPC().getEntity();
        if (entity == null || target == null) {
            stop();
            return;
        }
        Navigator navigator = bot.getNPC().getNavigator();
        if (navigator.isPaused() && navigator.getPathStrategy() != null) {
            navigator.setPaused(false);
        }
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        boolean stablePathTarget = usePathfinder && useStablePathTarget();
        int refreshTicks = plugin == null ? 20 : Math.max(1, plugin.getConfig()
                .getInt(stablePathTarget
                        ? "fight.navigation.navigator.path-target-refresh-ticks"
                        : "fight.navigation.navigator.target-refresh-ticks",
                        stablePathTarget ? 20 : 6));
        double minimumTargetMove = plugin == null ? 1.5D : Math.max(0.05D, plugin.getConfig()
                .getDouble(stablePathTarget
                        ? "fight.navigation.navigator.minimum-path-target-movement-for-refresh"
                        : "fight.navigation.navigator.minimum-target-movement-for-refresh",
                        stablePathTarget ? 1.5D : 0.5D));
        boolean targetChanged = navigatorTargetId == null
                || !navigatorTargetId.equals(target.getUniqueId());
        boolean targetMoved = navigatorTargetLocation == null
                || !navigatorTargetLocation.getWorld().equals(target.getWorld())
                || navigatorTargetLocation.distanceSquared(target.getLocation())
                        >= minimumTargetMove * minimumTargetMove;
        boolean navigationModeChanged = navigatorUsesPathfinder != usePathfinder
                || navigatorUsesLocationTarget != stablePathTarget;
        if (retargetCooldown > 0) {
            retargetCooldown--;
        }
        // Entity strategies already track their target. Only the stable
        // pathfinder snapshot needs an explicit refresh when the player moves.
        boolean targetRefreshDue = stablePathTarget && targetMoved && retargetCooldown <= 0;
        boolean navigatorRestartDue = !navigator.isNavigating() && retargetCooldown <= 0;
        if (targetChanged || navigationModeChanged || targetRefreshDue || navigatorRestartDue) {
            String reason = targetChanged ? "target-changed"
                    : navigationModeChanged ? "mode-changed"
                    : targetRefreshDue ? "target-moved" : "navigator-stopped";
            startChase(navigator, target, usePathfinder, refreshTicks, reason);
        }
        if (bot.getSettings().isSprint() && entity instanceof Player) {
            ((Player) entity).setSprinting(true);
        }
        owner = MovementPriority.CHASE;
        if (bot.getState() != BotState.SWING && bot.getState() != BotState.ATTACK) {
            bot.setState(BotState.CHASE);
        }
    }

    public void navigateTo(Location target) {
        Entity entity = bot.getNPC().getEntity();
        if (entity == null || target == null || target.getWorld() == null
                || !target.getWorld().equals(entity.getWorld())) {
            stop();
            return;
        }
        Navigator navigator = bot.getNPC().getNavigator();
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        int refreshTicks = plugin == null ? 20 : Math.max(5, plugin.getConfig()
                .getInt("fight.ai.route-planner.waypoint-refresh-ticks", 20));
        boolean targetChanged = !navigatorUsesLocationTarget || navigatorTargetLocation == null
                || !navigatorTargetLocation.getWorld().equals(target.getWorld())
                || navigatorTargetLocation.distanceSquared(target) > 0.01D;
        if (retargetCooldown > 0) {
            retargetCooldown--;
        }
        // A route waypoint is static. If Citizens rejects or finishes it early,
        // retry immediately so the route follower can detect a real failure.
        if (targetChanged || !navigator.isNavigating()) {
            navigator.setPaused(false);
            navigator.setTarget(target.clone());
            navigatorTargetId = null;
            navigatorTargetLocation = target.clone();
            navigatorUsesPathfinder = true;
            navigatorUsesLocationTarget = true;
            retargetCooldown = refreshTicks;
        }
        if (bot.getSettings().isSprint() && entity instanceof Player) {
            ((Player) entity).setSprinting(true);
        }
        owner = MovementPriority.CHASE;
        if (bot.getState() != BotState.SWING && bot.getState() != BotState.ATTACK) {
            bot.setState(BotState.CHASE);
        }
    }

    public void applyManual(Entity entity, MovementIntent intent) {
        if (entity == null || intent == null || intent.getHorizontalDirection() == null) {
            return;
        }
        stopNavigator();
        Vector direction = intent.getHorizontalDirection();
        direction.setY(0.0D);
        if (direction.lengthSquared() < 0.0001D) {
            return;
        }
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        double maxSpeed = plugin == null ? 0.32D : plugin.getConfig()
                .getDouble("fight.navigation.movement.maximum-horizontal-speed", 0.32D);
        double acceleration = plugin == null ? 0.08D : plugin.getConfig()
                .getDouble("fight.navigation.movement.acceleration-per-tick", 0.08D);
        double deceleration = plugin == null ? 0.12D : plugin.getConfig()
                .getDouble("fight.navigation.movement.deceleration-per-tick", 0.12D);
        Vector desired = direction.normalize().multiply(Math.min(intent.getSpeed(), maxSpeed));
        Vector velocity = entity.getVelocity();
        Vector horizontal = new Vector(velocity.getX(), 0.0D, velocity.getZ());
        Vector change = desired.clone().subtract(horizontal);
        double limit = desired.lengthSquared() >= horizontal.lengthSquared() ? acceleration : deceleration;
        if (change.lengthSquared() > limit * limit) {
            change.normalize().multiply(limit);
        }
        horizontal.add(change);
        if (horizontal.lengthSquared() > maxSpeed * maxSpeed) {
            horizontal.normalize().multiply(maxSpeed);
        }
        horizontal.setY(intent.isJump() ? Math.max(velocity.getY(), 0.42D) : velocity.getY());
        entity.setVelocity(horizontal);
        if (entity instanceof Player) {
            ((Player) entity).setSprinting(intent.isSprint());
        }
        owner = intent.getPriority();
    }

    public MovementPriority getOwner() {
        return owner;
    }

    public void forceRepath(Player target, boolean usePathfinder, String reason) {
        if (target == null || bot.getNPC() == null || !bot.getNPC().isSpawned()) {
            stop();
            return;
        }
        Navigator navigator = bot.getNPC().getNavigator();
        navigator.cancelNavigation();
        repathCount++;
        startChase(navigator, target, usePathfinder, 0,
                reason == null ? "forced-repath" : reason);
        Entity entity = bot.getNPC().getEntity();
        if (bot.getSettings().isSprint() && entity instanceof Player) {
            ((Player) entity).setSprinting(true);
        }
        owner = MovementPriority.CHASE;
    }

    private void startChase(Navigator navigator, Player target, boolean usePathfinder,
            int refreshTicks, String reason) {
        navigator.setPaused(false);
        boolean stablePathTarget = usePathfinder && useStablePathTarget();
        if (stablePathTarget) {
            navigator.setTarget(target.getLocation().clone());
        } else if (usePathfinder) {
            navigator.setTarget(target, false);
        } else {
            navigator.setStraightLineTarget(target, false);
        }
        navigatorTargetId = target.getUniqueId();
        navigatorTargetLocation = target.getLocation().clone();
        navigatorUsesPathfinder = usePathfinder;
        navigatorUsesLocationTarget = stablePathTarget;
        retargetCooldown = Math.max(0, refreshTicks);
        lastNavigationReason = reason;
    }

    private boolean useStablePathTarget() {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        return plugin != null && plugin.getConfig()
                .getBoolean("fight.navigation.navigator.stable-location-targets", false);
    }

    public boolean isUsingPathfinder() {
        return navigatorUsesPathfinder;
    }

    public boolean isUsingLocationTarget() {
        return navigatorUsesLocationTarget;
    }

    public int getRetargetCooldown() {
        return retargetCooldown;
    }

    public int getRepathCount() {
        return repathCount;
    }

    public String getLastNavigationReason() {
        return lastNavigationReason;
    }

    public Location getNavigatorTargetLocation() {
        return navigatorTargetLocation == null ? null : navigatorTargetLocation.clone();
    }

    public boolean isNavigatorActive() {
        return bot.getNPC() != null && bot.getNPC().isSpawned() && bot.getNPC().getNavigator().isNavigating();
    }

    public boolean hasNavigatorStrategy() {
        return bot.getNPC() != null && bot.getNPC().isSpawned()
                && bot.getNPC().getNavigator().getPathStrategy() != null;
    }

    public boolean isNavigatorPaused() {
        return bot.getNPC() != null && bot.getNPC().isSpawned()
                && bot.getNPC().getNavigator().isPaused();
    }

    public void pausePathForAirborne() {
        if (!navigatorUsesPathfinder || !hasNavigatorStrategy()) {
            return;
        }
        bot.getNPC().getNavigator().setPaused(true);
        owner = MovementPriority.CHASE;
        lastNavigationReason = "airborne-pause";
    }

    public void resumePathAfterLanding() {
        if (!navigatorUsesPathfinder || !hasNavigatorStrategy() || !isNavigatorPaused()) {
            return;
        }
        bot.getNPC().getNavigator().setPaused(false);
        owner = MovementPriority.CHASE;
        lastNavigationReason = "landed-resume";
    }

    public void stopNavigator() {
        if (bot.getNPC() != null && bot.getNPC().isSpawned()) {
            bot.getNPC().getNavigator().cancelNavigation();
        }
        navigatorTargetId = null;
        navigatorTargetLocation = null;
        navigatorUsesPathfinder = false;
        navigatorUsesLocationTarget = false;
        retargetCooldown = 0;
    }

    public void stop() {
        stopNavigator();
        owner = MovementPriority.IDLE;
    }

    public void release() {
        owner = MovementPriority.IDLE;
    }
}
