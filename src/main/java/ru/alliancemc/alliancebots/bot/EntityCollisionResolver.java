package ru.alliancemc.alliancebots.bot;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import ru.alliancemc.alliancebots.AllianceBotsPlugin;

public final class EntityCollisionResolver {
    public Vector findEscapeDirection(Player player, Player target) {
        if (player == null || player.getWorld() == null) {
            return null;
        }
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        double minimumDistance = plugin == null ? 1.15D : plugin.getConfig()
                .getDouble("fight.navigation.entity-collision.minimum-distance", 1.15D);
        Entity closest = null;
        double closestDistance = minimumDistance * minimumDistance;
        for (Entity entity : player.getNearbyEntities(minimumDistance, 1.2D, minimumDistance)) {
            if (!(entity instanceof Player) || entity.equals(player) || entity.equals(target) || entity.isDead()) {
                continue;
            }
            double distance = horizontalDistanceSquared(player.getLocation(), entity.getLocation());
            if (distance < closestDistance) {
                closest = entity;
                closestDistance = distance;
            }
        }
        if (closest == null) {
            return null;
        }
        Vector away = player.getLocation().toVector().subtract(closest.getLocation().toVector());
        away.setY(0.0D);
        if (away.lengthSquared() < 0.0001D && target != null) {
            away = player.getLocation().toVector().subtract(target.getLocation().toVector());
            away.setY(0.0D);
        }
        if (away.lengthSquared() < 0.0001D) {
            away = new Vector(1.0D, 0.0D, 0.0D);
        }
        away.normalize();
        Vector left = new Vector(-away.getZ(), 0.0D, away.getX());
        Vector right = left.clone().multiply(-1.0D);
        Vector[] candidates = new Vector[] {away, left, right};
        for (Vector candidate : candidates) {
            if (isSafeStep(player.getLocation(), candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private boolean isSafeStep(Location location, Vector direction) {
        Location destination = location.clone().add(direction.clone().normalize().multiply(0.55D));
        Block feet = destination.getBlock();
        Block head = feet.getRelative(0, 1, 0);
        Block ground = feet.getRelative(0, -1, 0);
        return isSupport(ground.getType()) && !feet.getType().isSolid() && !head.getType().isSolid();
    }

    private boolean isSupport(Material material) {
        return material != null && material != Material.AIR && material.isSolid();
    }

    private double horizontalDistanceSquared(Location first, Location second) {
        double x = first.getX() - second.getX();
        double z = first.getZ() - second.getZ();
        return x * x + z * z;
    }
}
