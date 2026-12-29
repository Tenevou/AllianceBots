package ru.alliancemc.alliancebots.bot;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import ru.alliancemc.alliancebots.AllianceBotsPlugin;

public final class BlockCollisionResolver {
    private static final double HALF_WIDTH = 0.31D;
    private static final double[] SAMPLE_XZ = new double[] {-HALF_WIDTH, 0.0D, HALF_WIDTH};
    private static final double[] SAMPLE_Y = new double[] {0.05D, 0.9D, 1.72D};

    private int insideBlockTicks;

    public boolean tick(Player player, Player target, int stuckTicks) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (player == null || plugin == null
                || !plugin.getConfig().getBoolean("fight.navigation.block-collision.enabled", true)) {
            insideBlockTicks = 0;
            return false;
        }

        boolean inside = isInsideCollision(player);
        if (!inside) {
            insideBlockTicks = 0;
            return false;
        }

        insideBlockTicks++;

        Location escape = findNearestSafeLocation(player.getLocation(), plugin.getConfig()
                .getInt("fight.navigation.block-collision.search-radius", 3), player);
        if (escape == null) {
            return inside;
        }

        pushToward(player, escape, target);
        return true;
    }

    public static boolean isInsideCollision(Player player) {
        if (player == null || player.getWorld() == null) {
            return false;
        }
        Location base = player.getLocation();
        for (double x : SAMPLE_XZ) {
            for (double z : SAMPLE_XZ) {
                for (double y : SAMPLE_Y) {
                    Block block = base.clone().add(x, y, z).getBlock();
                    if (isFullCollisionBlock(block.getType())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void pushToward(Player player, Location escape, Player target) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        Vector direction = escape.toVector().subtract(player.getLocation().toVector());
        direction.setY(0.0D);
        if (direction.lengthSquared() < 0.0001D && target != null
                && target.getWorld().equals(player.getWorld())) {
            direction = player.getLocation().toVector().subtract(target.getLocation().toVector());
            direction.setY(0.0D);
        }
        if (direction.lengthSquared() < 0.0001D) {
            direction = new Vector(1.0D, 0.0D, 0.0D);
        }
        double speed = plugin == null ? 0.18D : plugin.getConfig()
                .getDouble("fight.navigation.block-collision.push-speed", 0.18D);
        Vector velocity = direction.normalize().multiply(speed);
        double currentY = player.getVelocity().getY();
        // A vertical kick under a low ceiling makes a player NPC slide and
        // look like it is parachuting. Escape only sideways and leave normal
        // gravity/knockback untouched.
        velocity.setY(currentY);
        player.setVelocity(velocity);
    }

    private Location findNearestSafeLocation(Location origin, int radius, Player player) {
        if (origin == null || origin.getWorld() == null) {
            return null;
        }
        World world = origin.getWorld();
        int maxRadius = Math.max(1, radius);
        Location best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int r = 0; r <= maxRadius; r++) {
            for (int x = -r; x <= r; x++) {
                for (int z = -r; z <= r; z++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) != r) {
                        continue;
                    }
                    for (int y = -1; y <= 1; y++) {
                        Location candidate = new Location(world,
                                origin.getBlockX() + x + 0.5D,
                                origin.getBlockY() + y,
                                origin.getBlockZ() + z + 0.5D);
                        if (!isSafeStandLocation(candidate, player)) {
                            continue;
                        }
                        double distance = candidate.distanceSquared(origin);
                        if (distance < bestDistance) {
                            bestDistance = distance;
                            best = candidate;
                        }
                    }
                }
            }
            if (best != null) {
                return best;
            }
        }
        return null;
    }

    private boolean isSafeStandLocation(Location location, Player player) {
        if (location == null || location.getWorld() == null) {
            return false;
        }
        if (!hasStandableGround(location)) {
            return false;
        }
        for (double x : SAMPLE_XZ) {
            for (double z : SAMPLE_XZ) {
                for (double y : SAMPLE_Y) {
                    Material material = location.clone().add(x, y, z).getBlock().getType();
                    if (isFullCollisionBlock(material) || isLiquid(material)) {
                        return false;
                    }
                }
            }
        }
        Location center = location.clone().add(0.0D, 0.9D, 0.0D);
        for (Entity entity : location.getWorld().getNearbyEntities(center, 0.55D, 0.95D, 0.55D)) {
            if (entity instanceof Player && !entity.equals(player)) {
                return false;
            }
        }
        return true;
    }

    private boolean hasStandableGround(Location location) {
        Material material = location.clone().add(0.0D, -0.08D, 0.0D).getBlock().getType();
        return material != null && material != Material.AIR && material.isSolid() && !isLiquid(material);
    }

    private static boolean isFullCollisionBlock(Material material) {
        if (material == null || material == Material.AIR || !material.isSolid()) {
            return false;
        }
        String name = material.name();
        return !name.contains("STEP")
                && !name.contains("SLAB")
                && !name.contains("STAIRS")
                && !name.contains("FENCE")
                && !name.contains("WALL")
                && !name.contains("DOOR")
                && !name.contains("TRAP")
                && !name.contains("PLATE")
                && !name.contains("CARPET")
                && !name.contains("PANE")
                && material != Material.THIN_GLASS
                && material != Material.IRON_FENCE
                && material != Material.SIGN
                && material != Material.SIGN_POST
                && material != Material.WALL_SIGN;
    }

    private static boolean isLiquid(Material material) {
        return material == Material.WATER
                || material == Material.STATIONARY_WATER
                || material == Material.LAVA
                || material == Material.STATIONARY_LAVA;
    }
}
