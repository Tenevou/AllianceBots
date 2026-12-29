package ru.alliancemc.alliancebots.bot;

import java.util.Random;
import java.lang.reflect.Method;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.util.PlayerAnimation;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BlockIterator;
import org.bukkit.util.Vector;
import ru.alliancemc.alliancebots.AllianceBotsPlugin;
import ru.alliancemc.alliancebots.api.event.ClipBotAttackEvent;

public final class AttackController {
    private final ClipBotTrait bot;
    private final LineOfSightService lineOfSightService;
    private final Random random = new Random();
    private long nextSwingTick;

    public AttackController(ClipBotTrait bot) {
        this.bot = bot;
        this.lineOfSightService = new StrictLineOfSightService();
    }

    public boolean tryAttack(Player target, long tick) {
        Entity entity = bot.getNPC().getEntity();
        if (!(entity instanceof Player) || target == null) {
            return false;
        }
        Player attacker = (Player) entity;
        if (isProtectedFightAttack(attacker, target)) {
            return false;
        }
        if (BlockCollisionResolver.isInsideCollision(attacker)) {
            return false;
        }
        double distanceSquared = entity.getLocation().distanceSquared(target.getLocation());
        double swingRange = bot.getSettings().getSwingRange();
        if (distanceSquared > swingRange * swingRange) {
            return false;
        }
        if (bot.getSettings().isRequireLineOfSight() && !hasStrictLineOfSight(attacker, target)) {
            return false;
        }
        if (tick < nextSwingTick) {
            return false;
        }
        scheduleNextSwing(tick);
        PlayerAnimation.ARM_SWING.play((Player) entity);

        double hitRange = bot.getSettings().getHitRange();
        if (distanceSquared <= hitRange * hitRange && canHit(target)) {
            ClipBotAttackEvent event = new ClipBotAttackEvent(bot, target, getAttackDamage());
            Bukkit.getPluginManager().callEvent(event);
            if (!event.isCancelled() && event.getDamage() > 0.0) {
                double healthBefore = target.getHealth();
                int noDamageTicksBefore = target.getNoDamageTicks();
                performPlayerAttack(attacker, target);
                boolean damaged = didDamageApply(target, healthBefore, noDamageTicksBefore);
                if (damaged && (target.isDead() || target.getHealth() <= 0.0D)) {
                    AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
                    if (plugin != null) {
                        plugin.getBuildFfaIntegration().healLikeBuildFfa(attacker);
                    }
                }
                bot.setState(BotState.ATTACK);
                return damaged;
            }
        }
        bot.setState(BotState.SWING);
        return false;
    }

    private void scheduleNextSwing(long tick) {
        int min = bot.getSettings().getCpsMin();
        int max = bot.getSettings().getCpsMax();
        int cps = min + random.nextInt(Math.max(1, max - min + 1));
        double ticks = 20.0D / cps;
        double jitter = (random.nextDouble() - 0.5D) * 0.8D;
        nextSwingTick = tick + Math.max(1L, Math.round(ticks + jitter));
    }

    private boolean canHit(Player target) {
        Entity entity = bot.getNPC().getEntity();
        if (!(entity instanceof LivingEntity)) {
            return false;
        }
        if (entity instanceof Player && BlockCollisionResolver.isInsideCollision((Player) entity)) {
            return false;
        }
        if ((!CitizensAPI.getNPCRegistry().isNPC(target) && !target.isOnline()) || target.isDead()) {
            return false;
        }
        if (!isDamageableGameMode(target)) {
            return false;
        }
        if (!target.getWorld().equals(entity.getWorld())) {
            return false;
        }
        if (CitizensAPI.getNPCRegistry().isNPC(target)) {
            NPC targetNpc = CitizensAPI.getNPCRegistry().getNPC(target);
            if (targetNpc != null && targetNpc.hasTrait(ClipBotTrait.class)
                    && bot.isSameArmorTeam(targetNpc.getTrait(ClipBotTrait.class))) {
                return false;
            }
        }
        LivingEntity attacker = (LivingEntity) entity;
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin != null && !CitizensAPI.getNPCRegistry().isNPC(target)
                && plugin.getBuildFfaIntegration().isVanished(target)) {
            return false;
        }
        if (plugin != null && entity instanceof Player) {
            if (plugin.getBuildFfaIntegration().isPlayerInSpawn((Player) entity)
                    || plugin.getBuildFfaIntegration().isPlayerInSpawn(target)) {
                return false;
            }
        }
        return !bot.getSettings().isRequireLineOfSight() || hasStrictLineOfSight(attacker, target);
    }

    private double getAttackDamage() {
        return getWeaponDamage(bot.getBotInventory().getSelectedItem());
    }

    private void performPlayerAttack(Player attacker, Player target) {
        double attackDamage = getAttackDamage();
        try {
            Object attackerHandle = getHandle(attacker);
            Object targetHandle = getHandle(target);
            Method attack = findAttackMethod(attackerHandle.getClass(), targetHandle.getClass());
            if (attack != null) {
                invokeWithAttackDamage(attackerHandle, attackDamage, new Runnable() {
                    @Override
                    public void run() {
                        try {
                            attack.invoke(attackerHandle, targetHandle);
                        } catch (Exception ex) {
                            throw new RuntimeException(ex);
                        }
                    }
                });
                return;
            }
        } catch (Exception ignored) {
            return;
        }
        // This is used only when the server does not expose the NMS player attack method.
        target.damage(getAttackDamage(), attacker);
    }

    private boolean didDamageApply(Player target, double healthBefore, int noDamageTicksBefore) {
        return target.isDead()
                || target.getHealth() < healthBefore;
    }

    private boolean isProtectedFightAttack(Player attacker, Player target) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        return plugin != null
                && (plugin.getBuildFfaIntegration().isPlayerInSpawn(attacker)
                || plugin.getBuildFfaIntegration().isPlayerInSpawn(target));
    }

    private boolean hasStrictLineOfSight(LivingEntity attacker, Player target) {
        return lineOfSightService.canSeeTarget(attacker, target);
    }

    private boolean hasClearRay(Location start, Location end) {
        if (start == null || end == null || start.getWorld() == null
                || !start.getWorld().equals(end.getWorld())) {
            return false;
        }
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
            if (isBlockingHitRay(block.getType())) {
                return false;
            }
        }
        return true;
    }

    private boolean isSameBlock(Block block, Location location) {
        return block != null && location != null
                && block.getX() == location.getBlockX()
                && block.getY() == location.getBlockY()
                && block.getZ() == location.getBlockZ();
    }

    private boolean isBlockingHitRay(Material material) {
        if (material == null || material == Material.AIR) {
            return false;
        }
        return material.isSolid();
    }

    private boolean isDamageableGameMode(Player player) {
        return player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE;
    }

    private Object getHandle(Player player) throws Exception {
        return player.getClass().getMethod("getHandle").invoke(player);
    }

    private Method findAttackMethod(Class<?> attackerClass, Class<?> targetClass) {
        for (Method method : attackerClass.getMethods()) {
            if (!"attack".equals(method.getName()) || method.getParameterTypes().length != 1) {
                continue;
            }
            if (method.getParameterTypes()[0].isAssignableFrom(targetClass)) {
                return method;
            }
        }
        return null;
    }

    private void invokeWithAttackDamage(Object attackerHandle, double attackDamage, Runnable attack) {
        Object attribute = null;
        double previousValue = 1.0D;
        boolean restore = false;
        try {
            Class<?> nmsClass = attackerHandle.getClass();
            Class<?> genericAttributes = Class.forName(getNmsPackage() + ".GenericAttributes");
            Object attackAttribute = genericAttributes.getField("ATTACK_DAMAGE").get(null);
            Method getAttributeInstance = findGetAttributeInstanceMethod(nmsClass, attackAttribute.getClass());
            if (getAttributeInstance != null) {
                attribute = getAttributeInstance.invoke(attackerHandle, attackAttribute);
                if (attribute != null) {
                    Method getValue = attribute.getClass().getMethod("getValue");
                    Method setValue = attribute.getClass().getMethod("setValue", double.class);
                    previousValue = ((Number) getValue.invoke(attribute)).doubleValue();
                    setValue.invoke(attribute, attackDamage);
                    restore = true;
                }
            }
            attack.run();
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ignored) {
            attack.run();
        } finally {
            if (restore && attribute != null) {
                try {
                    attribute.getClass().getMethod("setValue", double.class).invoke(attribute, previousValue);
                } catch (Exception ignored) {
                    // Attribute restore is best-effort; the next swing will set it again.
                }
            }
        }
    }

    private String getNmsPackage() {
        String packageName = Bukkit.getServer().getClass().getPackage().getName();
        return "net.minecraft.server." + packageName.substring(packageName.lastIndexOf('.') + 1);
    }

    private Method findGetAttributeInstanceMethod(Class<?> attackerClass, Class<?> attributeClass) {
        for (Method method : attackerClass.getMethods()) {
            if (!"getAttributeInstance".equals(method.getName()) || method.getParameterTypes().length != 1) {
                continue;
            }
            if (method.getParameterTypes()[0].isAssignableFrom(attributeClass)) {
                return method;
            }
        }
        return null;
    }


    private double getWeaponDamage(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return 1.0D;
        }
        double damage = getBaseWeaponDamage(item);
        int sharpness = item.getEnchantmentLevel(Enchantment.DAMAGE_ALL);
        if (sharpness > 0) {
            damage += 1.25D * sharpness;
        }
        return damage;
    }

    private double getBaseWeaponDamage(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return 1.0D;
        }
        Material type = item.getType();
        if (type == Material.DIAMOND_SWORD) {
            return 7.0D;
        }
        if (type == Material.IRON_SWORD) {
            return 6.0D;
        }
        if (type == Material.STONE_SWORD) {
            return 5.0D;
        }
        if (type == Material.WOOD_SWORD || type == Material.GOLD_SWORD) {
            return 4.0D;
        }
        return 1.0D;
    }
}
