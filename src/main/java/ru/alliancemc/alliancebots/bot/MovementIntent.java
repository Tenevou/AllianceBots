package ru.alliancemc.alliancebots.bot;

import org.bukkit.util.Vector;

public final class MovementIntent {
    private final Vector horizontalDirection;
    private final double speed;
    private final boolean sprint;
    private final boolean jump;
    private final boolean allowNavigator;
    private final MovementPriority priority;

    public MovementIntent(Vector horizontalDirection, double speed, boolean sprint, boolean jump,
            boolean allowNavigator, MovementPriority priority) {
        this.horizontalDirection = horizontalDirection == null ? null : horizontalDirection.clone();
        this.speed = Math.max(0.0D, speed);
        this.sprint = sprint;
        this.jump = jump;
        this.allowNavigator = allowNavigator;
        this.priority = priority == null ? MovementPriority.IDLE : priority;
    }

    public Vector getHorizontalDirection() {
        return horizontalDirection == null ? null : horizontalDirection.clone();
    }

    public double getSpeed() {
        return speed;
    }

    public boolean isSprint() {
        return sprint;
    }

    public boolean isJump() {
        return jump;
    }

    public boolean isAllowNavigator() {
        return allowNavigator;
    }

    public MovementPriority getPriority() {
        return priority;
    }
}
