package ru.alliancemc.alliancebots.bot;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.BlockIterator;
import org.bukkit.util.Vector;

public final class StrictLineOfSightService implements LineOfSightService {
    @Override
    public boolean canSeeTarget(Entity attacker, LivingEntity target) {
        if (attacker == null || target == null || attacker.isDead() || target.isDead()
                || attacker.getWorld() == null || !attacker.getWorld().equals(target.getWorld())) {
            return false;
        }
        Location start = attacker instanceof LivingEntity
                ? ((LivingEntity) attacker).getEyeLocation() : attacker.getLocation();
        Location head = target.getEyeLocation();
        Location chest = target.getLocation().clone().add(0.0D, target.getEyeHeight() * 0.55D, 0.0D);
        Location lower = target.getLocation().clone().add(0.0D, target.getEyeHeight() * 0.25D, 0.0D);
        return hasClearRay(start, head) || hasClearRay(start, chest) || hasClearRay(start, lower);
    }

    @Override
    public boolean canHitTarget(Entity attacker, LivingEntity target, double reach) {
        if (attacker == null || target == null || reach <= 0.0D
                || attacker.getLocation().distanceSquared(target.getLocation()) > reach * reach) {
            return false;
        }
        return canSeeTarget(attacker, target);
    }

    private boolean hasClearRay(Location start, Location end) {
        Vector between = end.toVector().subtract(start.toVector());
        double distance = between.length();
        if (distance < 0.001D) {
            return true;
        }
        BlockIterator iterator = new BlockIterator(start.getWorld(), start.toVector(), between.normalize(),
                0.0D, (int) Math.ceil(distance));
        while (iterator.hasNext()) {
            Block block = iterator.next();
            if (isSameBlock(block, start)) {
                continue;
            }
            if (isSameBlock(block, end)) {
                return true;
            }
            Material material = block.getType();
            if (material != null && material != Material.AIR && material.isSolid()) {
                return false;
            }
        }
        return true;
    }

    private boolean isSameBlock(Block block, Location location) {
        return block != null && location != null && block.getX() == location.getBlockX()
                && block.getY() == location.getBlockY() && block.getZ() == location.getBlockZ();
    }
}
