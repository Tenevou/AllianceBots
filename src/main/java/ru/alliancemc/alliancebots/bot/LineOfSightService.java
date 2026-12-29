package ru.alliancemc.alliancebots.bot;

import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;

public interface LineOfSightService {
    boolean canSeeTarget(Entity attacker, LivingEntity target);

    boolean canHitTarget(Entity attacker, LivingEntity target, double reach);
}
