package ru.alliancemc.alliancebots.bot;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import ru.alliancemc.alliancebots.AllianceBotsPlugin;

public final class StuckDetector {
    private Location lastSample;
    private int sampleTicks;
    private int stationaryTicks;
    private int noProgressTicks;
    private double lastMovementDistance;
    private double lastTargetDistance;
    private double lastTargetProgress;
    private Location routeAnchor;
    private Location trackedProgressGoal;
    private double routeAnchorDisplacement;
    private double lastRouteProgress;
    private double progressGoalDistance;
    private String progressMode = "target-distance";

    public int tick(Player player, Player target, boolean tryingToMove, boolean movementLocked) {
        return tick(player, target, tryingToMove, movementLocked, false, null);
    }

    public int tick(Player player, Player target, boolean tryingToMove, boolean movementLocked,
            boolean routeNavigation, Location routeGoal) {
        if (player == null || target == null || !tryingToMove) {
            reset(player == null ? null : player.getLocation());
            return stationaryTicks;
        }
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        int interval = plugin == null ? 10 : Math.max(1, plugin.getConfig()
                .getInt("fight.navigation.stuck-detector.check-interval-ticks", 10));
        if (lastSample == null || lastSample.getWorld() == null
                || !lastSample.getWorld().equals(player.getWorld())) {
            reset(player.getLocation(), target.getLocation());
            return stationaryTicks;
        }
        if (movementLocked || !player.isOnGround()) {
            // A normal jump, W-tap or incoming knockback pauses sampling. It
            // must not erase the progress history of a chase that is looping.
            lastSample = player.getLocation().clone();
            lastTargetDistance = horizontalDistance(player.getLocation(), target.getLocation());
            sampleTicks = 0;
            return stationaryTicks;
        }
        if (++sampleTicks < interval) {
            return stationaryTicks;
        }
        sampleTicks = 0;
        double x = player.getLocation().getX() - lastSample.getX();
        double z = player.getLocation().getZ() - lastSample.getZ();
        lastMovementDistance = Math.sqrt(x * x + z * z);
        double minimum = plugin == null ? 0.12D : plugin.getConfig()
                .getDouble("fight.navigation.stuck-detector.minimum-horizontal-movement", 0.12D);
        double targetDistance = horizontalDistance(player.getLocation(), target.getLocation());
        double minimumProgress = plugin == null ? 0.18D : plugin.getConfig()
                .getDouble("fight.navigation.stuck-detector.minimum-target-progress", 0.18D);
        double progress = lastTargetDistance - targetDistance;
        lastTargetProgress = progress;
        if (lastMovementDistance < minimum) {
            stationaryTicks += interval;
        } else {
            stationaryTicks = Math.max(0, stationaryTicks - interval);
        }
        if (routeNavigation) {
            updateRouteProgress(player.getLocation(), routeGoal, interval, minimumProgress, plugin);
        } else if (progress >= minimumProgress) {
            progressMode = "target-distance";
            lastRouteProgress = progress;
            progressGoalDistance = targetDistance;
            noProgressTicks = 0;
        } else {
            progressMode = "target-distance";
            lastRouteProgress = progress;
            progressGoalDistance = targetDistance;
            noProgressTicks += interval;
        }
        lastSample = player.getLocation().clone();
        lastTargetDistance = targetDistance;
        return stationaryTicks;
    }

    private void updateRouteProgress(Location current, Location routeGoal, int interval,
            double minimumProgress, AllianceBotsPlugin plugin) {
        if (routeAnchor == null || routeAnchor.getWorld() == null
                || !routeAnchor.getWorld().equals(current.getWorld())) {
            routeAnchor = current.clone();
        }
        routeAnchorDisplacement = distance(routeAnchor, current);
        double minimumDisplacement = plugin == null ? 1.25D : Math.max(0.25D, plugin.getConfig()
                .getDouble("fight.navigation.stuck-detector.minimum-route-displacement", 1.25D));
        boolean validGoal = routeGoal != null && routeGoal.getWorld() != null
                && routeGoal.getWorld().equals(current.getWorld());
        boolean goalChanged = validGoal && (trackedProgressGoal == null
                || trackedProgressGoal.getWorld() == null
                || !trackedProgressGoal.getWorld().equals(routeGoal.getWorld())
                || trackedProgressGoal.distanceSquared(routeGoal) > 0.25D);
        if (goalChanged) {
            trackedProgressGoal = routeGoal.clone();
            progressGoalDistance = distance(current, routeGoal);
            lastRouteProgress = 0.0D;
            routeAnchor = current.clone();
            routeAnchorDisplacement = 0.0D;
            noProgressTicks = 0;
            progressMode = "route-waypoint-changed";
            return;
        }

        boolean progressed = routeAnchorDisplacement >= minimumDisplacement;
        if (validGoal) {
            double currentGoalDistance = distance(current, routeGoal);
            lastRouteProgress = progressGoalDistance - currentGoalDistance;
            progressGoalDistance = currentGoalDistance;
            progressed |= lastRouteProgress >= minimumProgress;
            progressMode = "route-waypoint";
        } else {
            trackedProgressGoal = null;
            progressGoalDistance = -1.0D;
            lastRouteProgress = routeAnchorDisplacement;
            progressMode = "route-displacement";
        }
        if (progressed) {
            noProgressTicks = 0;
            routeAnchor = current.clone();
            routeAnchorDisplacement = 0.0D;
        } else {
            noProgressTicks += interval;
        }
    }

    public int getStuckTicks() {
        return stationaryTicks;
    }

    public int getNoProgressTicks() {
        return noProgressTicks;
    }

    public double getLastMovementDistance() {
        return lastMovementDistance;
    }

    public double getLastTargetDistance() {
        return lastTargetDistance;
    }

    public double getLastTargetProgress() {
        return lastTargetProgress;
    }

    public double getRouteAnchorDisplacement() {
        return routeAnchorDisplacement;
    }

    public double getLastRouteProgress() {
        return lastRouteProgress;
    }

    public double getProgressGoalDistance() {
        return progressGoalDistance;
    }

    public String getProgressMode() {
        return progressMode;
    }

    public Location getTrackedProgressGoal() {
        return trackedProgressGoal == null ? null : trackedProgressGoal.clone();
    }

    public void reset(Location location) {
        reset(location, null);
    }

    public void reset(Location location, Location target) {
        lastSample = location == null ? null : location.clone();
        sampleTicks = 0;
        stationaryTicks = 0;
        noProgressTicks = 0;
        lastMovementDistance = 0.0D;
        lastTargetProgress = 0.0D;
        lastTargetDistance = location == null || target == null ? 0.0D : horizontalDistance(location, target);
        routeAnchor = location == null ? null : location.clone();
        trackedProgressGoal = null;
        routeAnchorDisplacement = 0.0D;
        lastRouteProgress = 0.0D;
        progressGoalDistance = -1.0D;
        progressMode = "target-distance";
    }

    private double horizontalDistance(Location first, Location second) {
        double x = first.getX() - second.getX();
        double z = first.getZ() - second.getZ();
        return Math.sqrt(x * x + z * z);
    }

    private double distance(Location first, Location second) {
        if (first == null || second == null || first.getWorld() == null
                || !first.getWorld().equals(second.getWorld())) {
            return Double.MAX_VALUE;
        }
        return first.distance(second);
    }
}
