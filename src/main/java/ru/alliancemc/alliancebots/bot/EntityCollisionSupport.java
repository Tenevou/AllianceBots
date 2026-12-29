package ru.alliancemc.alliancebots.bot;

import java.lang.reflect.Field;
import org.bukkit.entity.Player;

/**
 * SilexSpigot exposes EntityPlayer.collidesWithEntities. Turning it off keeps
 * normal block collision intact while preventing player/NPC body pushing.
 */
public final class EntityCollisionSupport {
    private static Class<?> handleClass;
    private static Field collisionField;
    private static boolean lookupAttempted;

    private EntityCollisionSupport() {
    }

    public static boolean setEntityCollisions(Player player, boolean enabled) {
        if (player == null) {
            return false;
        }
        try {
            Object handle = player.getClass().getMethod("getHandle").invoke(player);
            Field field = resolveCollisionField(handle.getClass());
            if (field == null) {
                return false;
            }
            field.setBoolean(handle, enabled);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static Field resolveCollisionField(Class<?> type) {
        if (collisionField != null && handleClass != null && handleClass.isAssignableFrom(type)) {
            return collisionField;
        }
        if (lookupAttempted && collisionField == null) {
            return null;
        }
        lookupAttempted = true;
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField("collidesWithEntities");
                if (field.getType() != Boolean.TYPE) {
                    continue;
                }
                field.setAccessible(true);
                handleClass = type;
                collisionField = field;
                return field;
            } catch (NoSuchFieldException ignored) {
                // Continue through EntityPlayer's superclasses for compatible forks.
            }
        }
        return null;
    }
}
