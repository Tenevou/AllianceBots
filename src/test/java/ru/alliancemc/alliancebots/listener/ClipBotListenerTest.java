package ru.alliancemc.alliancebots.listener;

import org.bukkit.entity.Entity;
import org.bukkit.entity.LargeFireball;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.junit.Test;

import java.lang.reflect.Proxy;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ClipBotListenerTest {
    @Test
    public void letsNativePrimedTntDamageThrough() {
        Entity tnt = entity(TNTPrimed.class);
        assertFalse(ClipBotListener.isExternalFireballDamage(hit(tnt, DamageCause.ENTITY_EXPLOSION)));
        assertFalse(ClipBotListener.isExternalFireballDamage(hit(tnt, DamageCause.BLOCK_EXPLOSION)));
    }

    @Test
    public void stillFiltersFireballsAndUnidentifiedBlasts() {
        assertTrue(ClipBotListener.isExternalFireballDamage(hit(entity(LargeFireball.class), DamageCause.ENTITY_EXPLOSION)));
        assertTrue(ClipBotListener.isExternalFireballDamage(hit(null, DamageCause.BLOCK_EXPLOSION)));
        assertTrue(ClipBotListener.isExternalFireballDamage(hit(null, DamageCause.CUSTOM)));
    }

    private static EntityDamageByEntityEvent hit(Entity source, DamageCause cause) {
        return new EntityDamageByEntityEvent(source, entity(Entity.class), cause, 4.0D);
    }

    private static Entity entity(Class<? extends Entity> type) {
        return (Entity) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> { throw new UnsupportedOperationException(method.getName()); });
    }
}
