package ru.alliancemc.alliancebots.bot;

import java.util.Locale;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.ai.Navigator;
import net.citizensnpcs.api.ai.NavigatorParameters;
import net.citizensnpcs.api.ai.PathStrategy;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.util.PlayerAnimation;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BlockIterator;
import org.bukkit.util.Vector;
import ru.alliancemc.alliancebots.AllianceBotsPlugin;

public final class FightBotController {
    private final ClipBotTrait bot;
    private final RotationController rotationController;
    private final AttackController attackController;
    private final KnockbackController knockbackController;
    private final MovementController movementController;
    private final BlockCollisionResolver blockCollisionResolver;
    private final StuckDetector stuckDetector;
    private final RoutePlanner routePlanner;
    private final Random random = new Random();
    private int targetRefreshTicks;
    private int strafeTicks;
    private int strafeDirection = 1;
    private int jumpCooldown;
    private int tapReleaseTicks;
    private int tapResumeTicks;
    private int tapCooldownTicks;
    private int hitSelectWaitTicks;
    private int hitSelectCooldownTicks;
    private int lastReleaseTicks;
    private int buildCooldownTicks;
    private int buildCombatLockTicks;
    private int supportPlaceTicks;
    private int supportPlaceDelayTicks;
    private int buildSelectedSlot = -1;
    private int buildPreviousSlot = -1;
    private int buildSelectionTicks;
    private int breakTicks;
    private int breakCooldownTicks;
    private int breakPreviousSlot = -1;
    private int debugMovementTicks;
    private int towerBlocksPlaced;
    private int towerStartBlockY;
    private int bridgeBlocksPlaced;
    private int movementLockTicks;
    private int edgeDetourTicks;
    private int stuckTicks;
    private int routePlanCooldown;
    private int routeNoProgressTicks;
    private boolean forwardMovementEnabled = true;
    private boolean sprintState = true;
    private boolean sTapActive;
    private boolean towerActive;
    private boolean bridgeActive;
    private Vector lockedMovementDirection;
    private Vector edgeDetourDirection;
    private Vector lastEdgeDetourDirection;
    private Location controlledLandingLocation;
    private int controlledLandingDrop = -1;
    private int controlledLandingTicks;
    private Location lastStableGroundLocation;
    private long lastStableGroundTick = -1L;
    private boolean previouslyStableSupport;
    private Location fallOriginLocation;
    private String fallOriginDecision = "none";
    private String fallOriginPathSafety = "none";
    private Location localStepDestination;
    private int localStepTicks;
    private String localStepReason = "none";
    private final List<String> recentLocalStepBlocks = new ArrayList<String>();
    private Block breakTarget;
    private BotState observedState = BotState.IDLE;
    private long stateEnteredTick = -1L;
    private long lastObservedTick;
    private long lastHorizontalMovementTick = -1L;
    private Location lastMovementLocation;
    private List<Location> routeWaypoints = Collections.emptyList();
    private Location patrolGoal;
    private long nextPatrol;
    private Location routeOrigin;
    private Location jumpLanding;
    private long takeoffTick;
    private int routeWaypointIndex;
    private long routeWaypointStartedTick = -1L;
    private Location routePlanTargetLocation;
    private UUID routeProgressTargetId;
    private double routeBestDistance = -1.0D;
    private long routeLastProgressTick = -1L;
    private long currentTick;
    private String routeStatus = "inactive";
    private String movementDecision = "none";
    private String aimOwner = "TARGET";
    private String pathJumpAssist = "none";
    private String pathStepSafety = "none";
    private int pathJumpCount;
    private int emptyNavigatorPathTicks;
    private int emptyPathFallbackCount;
    private int consecutiveEmptyPathFallbacks;
    private int emptyPathForceRepathCooldown;
    private int emptyPathRecoveryGraceTicks;
    private long lastPathRequestTick = -1L;
    private long lastPathAvailableTick = -1L;
    private String lastEmptyPathFallback = "none";
    private String lastActionFailure = "none";

    public FightBotController(ClipBotTrait bot) {
        this.bot = bot;
        this.rotationController = new RotationController(bot);
        this.attackController = new AttackController(bot);
        this.knockbackController = new KnockbackController(bot);
        this.movementController = new MovementController(bot);
        this.blockCollisionResolver = new BlockCollisionResolver();
        this.stuckDetector = new StuckDetector();
        this.routePlanner = new RoutePlanner();
    }

    public void tick(long tick) {
        if (!bot.isRunning() || bot.getNPC() == null || !bot.getNPC().isSpawned()) {
            return;
        }
        currentTick = tick;
        if (routePlanCooldown > 0) {
            routePlanCooldown--;
        }
        Entity observedEntity = bot.getNPC().getEntity();
        observeMovementState(tick, observedEntity);
        observeGroundSafetyState(tick, observedEntity);
        if (bot.getState() == BotState.KNOCKBACK) {
            jumpLanding = null;
            resetLeg();
            clearRoute("knockback");
            cancelTap();
            cancelTower();
            cancelBridge();
            if (knockbackController.tickPause()) {
                bot.setState(BotState.CHASE);
            } else {
                return;
            }
        }
        if (buildCooldownTicks > 0) {
            buildCooldownTicks--;
        }
        if (buildCombatLockTicks > 0) {
            buildCombatLockTicks--;
        }
        if (supportPlaceTicks > 0) {
            supportPlaceTicks--;
            if (supportPlaceTicks <= 0) {
                restorePreparedBuildItem();
            }
        }
        if (supportPlaceDelayTicks > 0) {
            supportPlaceDelayTicks--;
        }
        if (breakCooldownTicks > 0) {
            breakCooldownTicks--;
        }
        if (jumpCooldown > 0) {
            jumpCooldown--;
        }
        if (movementLockTicks > 0) {
            movementLockTicks--;
            if (movementLockTicks <= 0) {
                lockedMovementDirection = null;
            }
        }
        if (edgeDetourTicks > 0) {
            edgeDetourTicks--;
            if (edgeDetourTicks <= 0) {
                edgeDetourDirection = null;
            }
        }
        if (controlledLandingTicks > 0) {
            controlledLandingTicks--;
            if (controlledLandingTicks <= 0) {
                clearControlledLanding();
            }
        }
        if (emptyPathForceRepathCooldown > 0) {
            emptyPathForceRepathCooldown--;
        }
        if (emptyPathRecoveryGraceTicks > 0) {
            emptyPathRecoveryGraceTicks--;
        }
        if (localStepTicks > 0) {
            localStepTicks--;
            if (localStepTicks <= 0) {
                clearLocalStep("timeout");
            }
        }
        if (bot.isInitialSpawnExitActive()) {
            resetLeg();
            Entity entity = bot.getNPC().getEntity();
            if (entity != null) {
                moveFromSpawn(entity, null);
            }
            bot.tickInitialSpawnExit();
            return;
        }

        if (jumpLanding != null && observedEntity instanceof Player) {
            Player jumper = (Player) observedEntity;
            if (jumper.getWorld().equals(jumpLanding.getWorld()) && !jumper.isOnGround()
                    && tick - takeoffTick <= 18 && routePlanner.canStand(jumpLanding)) {
                steerTo(jumper, jumpLanding, 0.30D, false);
                return;
            }
            jumpLanding = null;
        }
        Player target = refreshTarget();

        if (target != null && !target.getUniqueId().equals(bot.getTargetUuid())) {
            bot.setTarget(target);
        }
        if (target == null) {
            resetLeg();
            if (!bot.isTargetLocked() && bot.getTargetUuid() != null) bot.setTarget(null);
            if (routeProgressTargetId != null) {
                clearRoute("no-target");
                resetRouteProgress();
                routePlanCooldown = 0;
            }
            Entity entity = bot.getNPC().getEntity();
            if (entity instanceof Player && blockCollisionResolver.tick((Player) entity, null, stuckTicks)) {
                stopNavigation();
                cancelTap();
                return;
            }
            if (moveFromSpawn(entity, null)) {
                return;
            }
            if (!bot.isTargetLocked() && entity instanceof Player && patrol((Player) entity)) {
                cancelTap();
                return;
            }
            stopNavigation();
            cancelTap();
            cancelTower();
            cancelBridge();
            cancelBreaking();
            bot.setState(BotState.IDLE);
            return;
        }

        patrolGoal = null;
        Entity controlled = bot.getNPC().getEntity();
        if (controlled instanceof Player && followGroup((Player) controlled, target, tick)) return;
        if (!isConstructionEnabled() && (hasConstructionAction() || bot.getState() == BotState.STUCK_ANALYSIS)) {
            resumeNormalMovement(target, tick, "construction-disabled");
            return;
        }
        if (controlled instanceof Player && isGrounded((Player) controlled)) {
            movementController.resumePathAfterLanding();
        }
        updateStuckCounter(controlled, target, Math.min(bot.getSettings().getPreferredDistance(), 1.65D));
        if (recoverStalledMovement(tick, target)) {
            return;
        }
        if (controlled instanceof Player
                && blockCollisionResolver.tick((Player) controlled, target, stuckTicks)) {
            stopNavigation();
            cancelTap();
            lastActionFailure = "inside-block";
            return;
        }
        if (controlled instanceof Player && !isGrounded((Player) controlled)) {
            Player airbornePlayer = (Player) controlled;
            if (applyAirborneEdgeSafety(airbornePlayer)) {
                cancelTap();
                setSprinting(airbornePlayer, true);
                bot.setState(BotState.SPRINTING);
                debugMovement(airbornePlayer, target);
                return;
            }
            // Preserve the server's vertical velocity while airborne. Any
            // horizontal safety correction above deliberately leaves Y intact.
            if (movementController.isUsingPathfinder() && movementController.hasNavigatorStrategy()) {
                if (bot.getNPC().getNavigator().getLocalParameters().useNewPathfinder()) {
                    movementController.pausePathForAirborne();
                    movementDecision = "airborne-route-paused";
                } else {
                    // The native 1.8 navigator owns only horizontal pathing and
                    // normal jump controls. Keep it alive through the jump.
                    movementDecision = "airborne-native-route";
                }
            } else {
                if (movementController.isNavigatorActive() || movementController.isUsingPathfinder()) {
                    stopNavigation();
                }
                movementDecision = "airborne";
            }
            cancelTap();
            setSprinting(airbornePlayer, true);
            bot.setState(BotState.SPRINTING);
            debugMovement(airbornePlayer, target);
            return;
        }
        boolean tapMovementActive = tickTapMovement(target);
        if (!tapMovementActive) {
            move(target);
            if (isEnvironmentAction()) {
                return;
            }
        }
        updateAim(controlled, target);
        if (shouldDelayForHitSelect(target)) {
            return;
        }
        boolean successfulHit = attackController.tryAttack(target, tick);
        if (successfulHit) {
            lockBuildingAfterCombat();
            maybeStartTap(target);
        }
        debugTap(successfulHit, bot.getState() == BotState.W_TAP_RELEASE);
        if (controlled instanceof Player) {
            debugMovement((Player) controlled, target);
        }
    }

    public void enterKnockback(Entity damager) {
        cancelTap();
        cancelTower();
        cancelBridge();
        cancelBreaking();
        lockBuildingAfterCombat();
        if (!bot.isTargetLocked() && damager instanceof Player && isValidTarget((Player) damager)) {
            bot.setTarget((Player) damager);
        }
        knockbackController.apply(damager);
    }

    public void stop() {
        stopNavigation();
        jumpLanding = null;
        patrolGoal = null;
        clearRoute("stopped");
        resetRouteProgress();
        cancelTower();
        cancelBridge();
        cancelBreaking();
    }

    private Player getTarget() {
        if (bot.getTargetUuid() == null || bot.getNPC().getEntity() == null) {
            return null;
        }
        Player target = bot.getNPC().getEntity().getServer().getPlayer(bot.getTargetUuid());
        if (target == null && bot.isAttackOtherBots()) {
            NPC npc = CitizensAPI.getNPCRegistry().getByUniqueId(bot.getTargetUuid());
            if (npc != null && npc.isSpawned() && npc.getEntity() instanceof Player) target = (Player) npc.getEntity();
        }
        if (!isValidTarget(target, getTargetSearchRange(bot.getNPC().getEntity()), bot.isTargetLocked())) {
            return null;
        }
        return target;
    }

    private Player refreshTarget() {
        Player current = getTarget();
        if (bot.isTargetLocked()) {
            return current;
        }
        if (targetRefreshTicks > 0) {
            targetRefreshTicks--;
            return current;
        }
        targetRefreshTicks = 9 + Math.floorMod(bot.getNPC().getId() - (int) currentTick, 10);
        Player nearest = findNearestTarget();
        if (nearest == null) {
            return current;
        }
        if (current == null) {
            return nearest;
        }
        Entity entity = bot.getNPC().getEntity();
        if (entity == null) {
            return nearest;
        }
        double currentDistance = entity.getLocation().distanceSquared(current.getLocation());
        double nearestDistance = entity.getLocation().distanceSquared(nearest.getLocation());
        if (nearestDistance + 4.0D < currentDistance) {
            return nearest;
        }
        return current;
    }

    private Player findNearestTarget() {
        Entity entity = bot.getNPC().getEntity();
        if (entity == null) {
            return null;
        }
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin != null && !plugin.getBuildFfaIntegration().isFfaWorld(entity.getWorld())) {
            return null;
        }
        double maxDistance = getTargetSearchRange(entity);
        double bestDistance = Double.POSITIVE_INFINITY;
        double bestPlatformDistance = bestDistance;
        Player best = null;
        Player bestPlatform = null;
        // Citizens can hide its NPCs from the Bukkit player list.
        Location origin = entity.getLocation();
        java.util.Set<Player> candidates = new java.util.LinkedHashSet<>(entity.getWorld().getPlayers());
        if (plugin != null && bot.isAttackOtherBots()) {
            for (ClipBotTrait other : plugin.getBotManager().opponents(bot)) {
                NPC npc = other.getNPC();
                if (other != bot && npc != null && npc.isSpawned() && npc.getEntity() instanceof Player)
                    candidates.add((Player) npc.getEntity());
            }
        }
        for (Player player : candidates) {
            if (player.getWorld() != origin.getWorld()) continue;
            double distance = origin.distanceSquared(player.getLocation());
            // Only a closer candidate can replace an unprotected target.
            if (distance >= bestDistance || !isValidTarget(player, maxDistance)) continue;
            boolean platformTarget = plugin != null && plugin.getBuildFfaIntegration().isPlayerInSpawn(player);
            if (platformTarget) {
                if (distance < bestPlatformDistance) {
                    bestPlatformDistance = distance;
                    bestPlatform = player;
                }
            } else if (distance < bestDistance) {
                bestDistance = distance;
                best = player;
            }
        }
        return best == null ? bestPlatform : best;
    }

    private boolean isValidTarget(Player player) {
        return isValidTarget(player, getTargetSearchRange(bot.getNPC() == null ? null : bot.getNPC().getEntity()));
    }

    private boolean isValidTarget(Player player, double maxDistance) {
        return isValidTarget(player, maxDistance, false);
    }

    private boolean isValidTarget(Player player, double maxDistance, boolean ignoreDistance) {
        Entity entity = bot.getNPC().getEntity();
        if (player == null || entity == null || player.isDead()) {
            return false;
        }
        boolean npcTarget = CitizensAPI.getNPCRegistry().isNPC(player);
        if (!npcTarget && !player.isOnline()) {
            return false;
        }
        if (!isDamageableGameMode(player)) {
            return false;
        }
        if (npcTarget) {
            NPC targetNpc = CitizensAPI.getNPCRegistry().getNPC(player);
            if (!bot.isAttackOtherBots() || targetNpc == null || targetNpc == bot.getNPC()
                    || !targetNpc.hasTrait(ClipBotTrait.class)) {
                return false;
            }
            ClipBotTrait targetBot = targetNpc.getTrait(ClipBotTrait.class);
            if (targetBot == null || !targetBot.isRunning()) {
                return false;
            }
            if (bot.isSameArmorTeam(targetBot)) {
                return false;
            }
        }
        if (!player.getWorld().equals(entity.getWorld())) {
            return false;
        }
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin != null) {
            if (!npcTarget && plugin.getBuildFfaIntegration().isVanished(player)) {
                return false;
            }
            if (plugin.getBuildFfaIntegration().isPlayerInSpawn(player)) {
                if (npcTarget && plugin.getConfig().getBoolean("fight.bot-vs-bot.ignore-spawn-bots-until-exit", true))
                    return false;
                if (!canChaseSpawnPlatformTarget(entity, player, plugin)) return false;
            }
        }
        // Detection spans the playable column. Combat still measures full 3D reach.
        return ignoreDistance || horizontalDistance(entity.getLocation(), player.getLocation()) <= maxDistance;
    }

    private boolean isDamageableGameMode(Player player) {
        return player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE;
    }

    private double getTargetSearchRange(Entity entity) {
        double range = bot.getSettings().getDetectRange();
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin != null && entity instanceof Player
                && plugin.getBuildFfaIntegration().isPlayerInSpawn((Player) entity)) {
            range = Math.max(range, plugin.getConfig().getDouble("fight.spawn-detect-range", 96.0D));
        }
        if (plugin != null && plugin.getConfig().getBoolean("fight.navigation.chase-spawn-platform-targets", true)) {
            range = Math.max(range, plugin.getConfig().getDouble("fight.navigation.platform-target-detect-range", 96.0D));
        }
        return range;
    }

    private GroupPaths.Field field;
    private GroupPaths.Cell legStart, legEnd;
    private int legTicks, pillarY = -1;
    private boolean landingOnPillar;
    private long waitSince;
    private java.util.UUID chaseId;

    private void resetLeg() {
        legStart = legEnd = null;
        pillarY = -1;
        landingOnPillar = false;
        legTicks = 0;
    }

    private boolean placeRouteBlock(Player player, Block block) {
        if (block.getType().isSolid()) return true;
        if (player.getLocation().distanceSquared(block.getLocation().add(.5, .5, .5)) > 9) return false;
        if (block.getType() != Material.AIR) return false;
        int slot = findBuildBlockSlot(player, Material.WOOL);
        if (slot < 0) return false;
        ItemStack stack = player.getInventory().getItem(slot);
        if (stack == null || stack.getType() != Material.WOOL) return false;
        int old = player.getInventory().getHeldItemSlot();
        try {
            if (slot < 9) player.getInventory().setHeldItemSlot(slot);
            if (!AllianceBotsPlugin.getInstance().getBuildFfaIntegration().placeBotBlock(player, block, stack)) return false;
            consumeBuildBlock(player, slot);
            PlayerAnimation.ARM_SWING.play(player);
            return true;
        } finally {
            player.getInventory().setHeldItemSlot(old);
            bot.syncBotInventory(player);
            bot.syncHeldItem();
        }
    }

    private boolean failedLeg() {
        field.reject(legStart, legEnd);
        resetLeg();
        return true;
    }

    private boolean followGroup(Player p, Player target, long tick) {
        Location here = p.getLocation();
        Location goal = target.getLocation();
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (!target.getUniqueId().equals(chaseId) || field != null && field.world != p.getWorld()) {
            chaseId = target.getUniqueId();
            resetLeg();
        }
        if (here.distanceSquared(goal) < 7 && Math.abs(here.getY()-goal.getY()) < 1.45) {
            resetLeg();
            if (p.isOnGround() && !plugin.getBotManager().combatTurn(target, bot.getNPC().getId())) return true;
            return false;
        }
        if (plugin.getBuildFfaIntegration().isPlayerInSpawn(p)
                || plugin.getBuildFfaIntegration().isPlayerInSpawn(target)) {
            resetLeg();
            return false;
        }
        boolean ground = p.isOnGround();
        if (legEnd != null && (++legTicks > 110 + 10 * Math.max(0, legEnd.y-legStart.y-7) || here.getY() < Math.min(legStart.y, legEnd.y)-1
                || Math.abs(legStart.x+.5-here.getX()) > 14 || Math.abs(legStart.z+.5-here.getZ()) > 14)) return failedLeg();
        // Ground can stay true while the back of the hitbox is still on the previous ledge.
        if (legEnd != null && ground && here.getBlockX() == legEnd.x && here.getBlockZ() == legEnd.z
                && Math.abs(here.getX()-legEnd.x-.5) < .31 && Math.abs(here.getZ()-legEnd.z-.5) < .31
                && here.clone().subtract(0,.1,0).getBlock().getType().isSolid()) resetLeg();
        if (legEnd == null) {
            if (!ground) return false;
            field = plugin.getBotManager().paths.request(target);
            if (field == null) return false;
            legStart = new GroupPaths.Cell(here.getBlockX(), (int) Math.ceil(here.getY()-.001), here.getBlockZ());
            if (field.reached(legStart)) return false;
            legEnd = field.step(legStart);
            if (legEnd == null) {
                if (waitSince == 0) waitSince = tick;
                if (tick - waitSince > 80) return false;
                steerTo(p, new Location(p.getWorld(), legStart.x+.5, legStart.y, legStart.z+.5), .18, false);
                return true;
            }
            waitSince = 0;
            if (bot.getNPC().getNavigator().isNavigating()) stopNavigation();
            cancelTap();
            bot.setState(BotState.SPRINTING);
            setSprinting(p, true);
            rotationController.lookAtDirection(new Vector(legEnd.x-legStart.x, 0, legEnd.z-legStart.z), false);
        }

        int dx = Integer.signum(legEnd.x-legStart.x), dz = Integer.signum(legEnd.z-legStart.z);
        int length = legStart.range(legEnd);
        Location destination = new Location(p.getWorld(), legEnd.x+.5, legEnd.y, legEnd.z+.5);
        if (pillarY >= 0) {
            if (here.getY() >= pillarY+1) {
                if (!placeRouteBlock(p, p.getWorld().getBlockAt(legStart.x, pillarY, legStart.z))) return failedLeg();
                pillarY = -1;
                landingOnPillar = true;
                legTicks = 0;
            } else if (ground && legTicks > 2) pillarY = -1;
            steerTo(p, new Location(p.getWorld(), legStart.x+.5, here.getY(), legStart.z+.5), .15, false);
            return true;
        }
        if (!ground) {
            // Moving towards the floating ledge at the apex walks off the new
            // wool block. Stay above it until the server confirms ground contact.
            if (landingOnPillar) destination = new Location(p.getWorld(), legStart.x+.5, here.getY(), legStart.z+.5);
            steerTo(p, destination, .30, false);
            return true;
        }

        landingOnPillar = false;
        int feet = (int) Math.ceil(here.getY()-.001);
        // A leader may have raised the landing while this bot was in transit.
        while (destination.getY() < legEnd.y+GroupPaths.CLIMB && destination.getBlock().getType().isSolid()) {
            destination.add(0, 1, 0);
        }
        if (length == 1 && destination.getY() > feet+1) {
            if (feet > field.maxBuild || feet-legStart.y >= GroupPaths.CLIMB
                    || GroupPaths.solid(p.getWorld(),legStart.x,feet+2,legStart.z)
                    || GroupPaths.solid(p.getWorld(),legStart.x,feet+3,legStart.z)) return failedLeg();
            Location center = new Location(p.getWorld(), legStart.x+.5, feet, legStart.z+.5);
            boolean ready = horizontalDistance(center, here) < .18;
            if (ready) pillarY = feet;
            steerTo(p, center, .2, ready);
            return true;
        }
        // Start a stair one cell before a cliff, reducing the next vertical climb.
        if (length == 1 && destination.getY() == feet && field.uphill(legEnd)
                && destination.clone().add(0, 2, 0).getBlock().isEmpty()
                && placeRouteBlock(p, destination.getBlock())) destination.add(0, 1, 0);
        if (length > 3) {
            int progress = (here.getBlockX()-legStart.x)*dx + (here.getBlockZ()-legStart.z)*dz;
            int index = Math.max(1, progress+1);
            if (index < length) {
                Block support = p.getWorld().getBlockAt(legStart.x+dx*index, legStart.y-1, legStart.z+dz*index);
                if (!placeRouteBlock(p, support)) return failedLeg();
                destination = support.getLocation().add(.5, 1, .5);
            }
        }
        if (!destination.clone().subtract(0,1,0).getBlock().getType().isSolid()) return failedLeg();
        if (destination.getY() > feet+1) return failedLeg();
        boolean jump = destination.getY() > feet || (length > 1 && length <= 3 && horizontalDistance(here,destination) > 1.1);
        steerTo(p, destination, jump ? .30 : .27, jump);
        return true;
    }


    private void move(Player target) {
        Entity entity = bot.getNPC().getEntity();
        if (entity == null) {
            return;
        }
        if (moveFromSpawn(entity, target)) {
            return;
        }
        double distance = entity.getLocation().distance(target.getLocation());
        Navigator navigator = bot.getNPC().getNavigator();

        double tooCloseDistance = Math.min(bot.getSettings().getTooCloseDistance(), 0.85D);
        double preferredDistance = Math.min(bot.getSettings().getPreferredDistance(), 1.65D);
        updateRouteProgress(entity, target, currentTick);
        boolean blockedLineOfSight = entity instanceof Player && !hasClearPathSight((Player) entity, target);
        boolean unsafeForwardPath = entity instanceof Player && requiresSafeRoute((Player) entity, target);
        if (distance <= preferredDistance) clearRoute("combat");
        if (distance <= tooCloseDistance) {
            navigator.cancelNavigation();
            Vector away = entity.getLocation().toVector().subtract(target.getLocation().toVector());
            away.setY(0.0);
            Location retreat = away.lengthSquared() < 0.0001D ? null : entity.getLocation().clone()
                    .add(away.clone().normalize().multiply(0.55D));
            if (away.lengthSquared() > 0.0001 && (retreat == null || isSafeGround(retreat))) {
                Vector velocity = entity.getVelocity();
                Vector horizontal = away.normalize().multiply(0.08D);
                horizontal.setY(velocity.getY());
                entity.setVelocity(horizontal);
            }
            movementDecision = "retreat";
            bot.setState(BotState.CHASE);
        } else if (distance > preferredDistance) {
            if (entity instanceof Player && (!routeWaypoints.isEmpty()
                    || shouldUseRoutePlanner((Player) entity, target, preferredDistance, blockedLineOfSight, unsafeForwardPath))
                    && followPlannedRoute((Player) entity, target.getLocation())) {
                movementDecision = "ffa-route";
                return;
            }
            if (entity instanceof Player && continueLocalStep((Player) entity)) {
                bot.setState(BotState.SPRINTING);
                return;
            }
            if (entity instanceof Player && continueEdgeDetour((Player) entity)) {
                bot.setState(BotState.SPRINTING);
                return;
            }
            if (entity instanceof Player && !blockedLineOfSight && !unsafeForwardPath
                    && AllianceBotsPlugin.getInstance().getConfig().getBoolean("fight.ai.route-planner.enabled")
                    && Math.abs(target.getLocation().getY() - entity.getLocation().getY()) < 0.6) {
                Player runner = (Player) entity;
                Vector dir = horizontalDirection(runner.getLocation(), target.getLocation());
                if (dir != null && routePlanner.canStand(runner.getLocation().add(dir.multiply(0.85)))) {
                    stopNavigation();
                    setSprinting(runner, true);
                    steerTo(runner, target.getLocation(), Math.min(0.26, distance - preferredDistance), false);
                    movementDecision = "ffa-direct";
                    bot.setState(BotState.SPRINTING);
                    return;
                }
            }
            boolean usePathfinder = shouldUsePathfinder(entity, target, blockedLineOfSight);
            if (usePathfinder) {
                configureNavigator(navigator, getPathNodeDistanceMargin());
                edgeDetourTicks = 0;
                edgeDetourDirection = null;
                if (!movementController.isUsingPathfinder()) {
                    lastPathRequestTick = currentTick;
                }
                movementController.chase(target, true);
                boolean pathAvailable = hasNavigatorPathNodes();
                if (pathAvailable) {
                    lastPathAvailableTick = currentTick;
                    if (stuckDetector.getNoProgressTicks() == 0
                            || stuckDetector.getLastTargetProgress() >= 0.05D) {
                        consecutiveEmptyPathFallbacks = 0;
                    }
                    emptyPathRecoveryGraceTicks = 0;
                }
                pathStepSafety = pathAvailable ? "unchecked" : "empty";
                emptyNavigatorPathTicks = pathAvailable ? 0 : emptyNavigatorPathTicks + 1;
                int graceTicks = Math.max(1, AllianceBotsPlugin.getInstance().getConfig()
                        .getInt("fight.navigation.navigator.empty-path-grace-ticks", 6));
                boolean unstableSupport = entity instanceof Player && !hasStableSupport((Player) entity);
                int recoveryGrace = Math.max(graceTicks, AllianceBotsPlugin.getInstance().getConfig()
                        .getInt("fight.navigation.navigator.empty-path-recovery-grace-ticks", 20));
                int allowedEmptyTicks = unstableSupport ? 1
                        : emptyPathRecoveryGraceTicks > 0 ? recoveryGrace : graceTicks;
                if (!pathAvailable && (unsafeForwardPath || unstableSupport)) {
                    // Native Citizens may publish its first path a few ticks
                    // after setTarget. Keep that strategy alive, but remove
                    // old edge-directed momentum while it is still empty.
                    dampUnsafeHorizontalVelocity(entity);
                }
                if (!pathAvailable && emptyNavigatorPathTicks >= allowedEmptyTicks) {
                    int localStepAfterFallbacks = Math.max(1, AllianceBotsPlugin.getInstance().getConfig()
                            .getInt("fight.navigation.navigator.empty-path-local-step-after-fallbacks", 2));
                    if (!unstableSupport && consecutiveEmptyPathFallbacks >= localStepAfterFallbacks
                            && startLocalStep((Player) entity, target, "empty-path")) {
                        consecutiveEmptyPathFallbacks++;
                        emptyPathFallbackCount++;
                        emptyNavigatorPathTicks = 0;
                        movementDecision = "empty-path-local-step";
                        lastEmptyPathFallback = movementDecision;
                        pathStepSafety = "local-step";
                        bot.setState(BotState.SPRINTING);
                        return;
                    }
                    int forceAfterFallbacks = Math.max(1, AllianceBotsPlugin.getInstance().getConfig()
                            .getInt("fight.navigation.navigator.empty-path-force-repath-after-fallbacks", 1));
                    if (!unstableSupport && consecutiveEmptyPathFallbacks >= forceAfterFallbacks
                            && emptyPathForceRepathCooldown <= 0) {
                        movementController.forceRepath(target, true, "empty-path-recovery");
                        lastPathRequestTick = currentTick;
                        emptyPathRecoveryGraceTicks = recoveryGrace;
                        emptyPathForceRepathCooldown = Math.max(recoveryGrace,
                                AllianceBotsPlugin.getInstance().getConfig().getInt(
                                        "fight.navigation.navigator.empty-path-force-repath-cooldown-ticks", 40));
                        consecutiveEmptyPathFallbacks++;
                        emptyPathFallbackCount++;
                        emptyNavigatorPathTicks = 0;
                        movementDecision = "empty-path-force-repath";
                        lastEmptyPathFallback = movementDecision;
                        pathStepSafety = "empty-repath";
                        bot.setState(BotState.SPRINTING);
                        return;
                    }
                    if (tryEdgeDetour((Player) entity, target)) {
                        movementDecision = unstableSupport || unsafeForwardPath
                                ? "empty-path-edge-detour" : "empty-path-search-detour";
                        lastEmptyPathFallback = movementDecision;
                        bot.setState(BotState.SPRINTING);
                    } else {
                        movementController.stopNavigator();
                        movementDecision = "empty-path-safe-hold";
                        lastEmptyPathFallback = movementDecision;
                        bot.setState(BotState.CHASE);
                    }
                    consecutiveEmptyPathFallbacks++;
                    emptyPathFallbackCount++;
                    emptyNavigatorPathTicks = 0;
                    return;
                }
                Player pathPlayer = (Player) entity;
                if (pathAvailable && tryPathObstacleJump(pathPlayer)) {
                    pathStepSafety = "obstacle-jump";
                    bot.setState(BotState.SPRINTING);
                    return;
                }
                Vector pathDirection = pathAvailable ? getNavigatorPathDirection(pathPlayer) : null;
                boolean stepablePath = pathAvailable && pathDirection != null
                        && hasStepableTerrainAlongPath(pathPlayer, pathDirection);
                if (pathAvailable && pathDirection != null
                        && !hasSafePathStep(pathPlayer, pathDirection, stepablePath)) {
                    pathStepSafety = "unsafe:" + describeVector(pathDirection);
                    dampUnsafeHorizontalVelocity(entity);
                    if (tryEdgeDetour(pathPlayer, target)) {
                        movementDecision = "path-turn-edge-detour";
                        bot.setState(BotState.SPRINTING);
                    } else {
                        movementController.stopNavigator();
                        movementDecision = "path-turn-safe-hold";
                        bot.setState(BotState.CHASE);
                    }
                    return;
                }
                if (!pathAvailable) {
                    movementDecision = "pathfinder-empty-wait";
                } else {
                    pathStepSafety = pathDirection == null ? "no-forward-node"
                            : stepablePath ? "safe-stepable" : "safe";
                    if (stepablePath) {
                        clearControlledLanding();
                    } else {
                        prepareControlledPathLanding(pathPlayer, pathDirection);
                    }
                    lastEdgeDetourDirection = null;
                    movementDecision = stuckDetector.getNoProgressTicks() > 0
                            ? "pathfinder-no-progress" : "pathfinder";
                }
                bot.setState(BotState.SPRINTING);
                return;
            }
            if (unsafeForwardPath) {
                int pathfinderAfterStuckTicks = Math.max(1, AllianceBotsPlugin.getInstance().getConfig()
                        .getInt("fight.navigation.pathfinder-after-stuck-ticks", 10));
                boolean localDetourTimedOut = Math.max(stuckTicks, stuckDetector.getNoProgressTicks())
                        >= pathfinderAfterStuckTicks;
                if (!localDetourTimedOut && tryEdgeDetour((Player) entity, target)) {
                    movementDecision = "edge-detour";
                    bot.setState(BotState.SPRINTING);
                    return;
                }
                // A local sidestep is not enough for this terrain. Hand the
                // chase to Citizens' pathfinder instead of deadlocking at the
                // edge; its stuck teleport remains disabled for player bots.
                edgeDetourTicks = 0;
                edgeDetourDirection = null;
                configureNavigator(navigator, getPathNodeDistanceMargin());
                movementController.chase(target, true);
                movementDecision = localDetourTimedOut ? "edge-pathfinder-stuck" : "edge-pathfinder";
                bot.setState(BotState.SPRINTING);
                return;
            }
            // Do not use the straight-line navigator when its next step has
            // no safe landing. Citizens' regular pathfinder can choose an
            // existing bridge or detour without taking over close combat.
            configureNavigator(navigator, preferredDistance);
            emptyNavigatorPathTicks = 0;
            pathStepSafety = "not-pathfinder";
            lastEdgeDetourDirection = null;
            clearControlledLanding();
            movementController.chase(target, false);
            movementDecision = "direct-chase";
            bot.setState(BotState.SPRINTING);
        } else {
            emptyNavigatorPathTicks = 0;
            pathStepSafety = "hold-distance";
            clearControlledLanding();
            navigator.cancelNavigation();
            movementDecision = "hold-distance";
        }
        // applyStrafe uses manual velocity and therefore owns movement for a
        // tick. Never let it cancel the navigator while the bot still needs
        // to close a meaningful gap to its target.
        boolean closeCombatRange = distance > tooCloseDistance
                && distance <= preferredDistance + 0.35D;
        if (!blockedLineOfSight && closeCombatRange) {
            applyStrafe(target);
        }
        maybeJump(entity, target, distance);
        if (entity instanceof Player) {
            setSprinting((Player) entity, true);
        }
    }

    private boolean moveFromSpawn(Entity entity, Player target) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin == null || !(entity instanceof Player)
                || !plugin.getBuildFfaIntegration().isPlayerInSpawn((Player) entity)) {
            return false;
        }
        Navigator navigator = bot.getNPC().getNavigator();
        Player player = (Player) entity;
        if (!isGrounded(player)) {
            navigator.cancelNavigation();
            setSprinting(player, true);
            bot.setState(BotState.SPRINTING);
            return true;
        }
        if (target != null && !shouldIgnoreSpawnBotTarget(entity, target, plugin) && shouldUseSpawnPathfinder(entity, target)) {
            configureNavigator(navigator, getPathNodeDistanceMargin());
            movementController.chase(target, true);
            setSprinting((Player) entity, true);
            bot.setState(BotState.SPRINTING);
            return true;
        }
        navigator.cancelNavigation();
        navigator.setPaused(false);

        Vector direction;
        if (target != null && !shouldIgnoreSpawnBotTarget(entity, target, plugin)) {
            direction = target.getLocation().toVector().subtract(entity.getLocation().toVector());
        } else {
            direction = getSpawnForwardDirection(entity);
            direction.add(spawnExitSpread());
        }
        direction.setY(0.0D);
        if (direction.lengthSquared() < 0.0001D) {
            direction = getSpawnForwardDirection(entity);
            direction.setY(0.0D);
        }
        if (direction.lengthSquared() < 0.0001D) {
            return false;
        }

        rotationController.lookAtDirection(direction, false);

        double speed = plugin.getConfig().getDouble("fight.spawn-exit-speed", 0.32D);
        double max = plugin.getConfig().getDouble("fight.spawn-exit-max-horizontal-speed", 0.42D);
        Vector velocity = entity.getVelocity();
        double y = velocity.getY();
        Vector horizontal = new Vector(velocity.getX(), 0.0D, velocity.getZ())
                .multiply(0.45D)
                .add(direction.normalize().multiply(speed));
        if (horizontal.lengthSquared() > max * max) {
            horizontal.normalize().multiply(max);
        }
        horizontal.setY(y);
        entity.setVelocity(horizontal);
        setSprinting((Player) entity, true);
        bot.setState(BotState.SPRINTING);
        return true;
    }

    private Vector getSpawnForwardDirection(Entity entity) {
        Location spawn = bot.getSpawnLocation();
        if (spawn != null && spawn.getWorld() != null && entity != null
                && spawn.getWorld().equals(entity.getWorld())) {
            return spawn.getDirection();
        }
        return entity == null ? new Vector(0.0D, 0.0D, 1.0D) : entity.getLocation().getDirection();
    }

    private boolean shouldIgnoreSpawnBotTarget(Entity entity, Player target, AllianceBotsPlugin plugin) {
        if (plugin == null || target == null || !bot.isAttackOtherBots()
                || !CitizensAPI.getNPCRegistry().isNPC(target)) {
            return false;
        }
        return entity instanceof Player
                && plugin.getBuildFfaIntegration().isPlayerInSpawn((Player) entity)
                && plugin.getBuildFfaIntegration().isPlayerInSpawn(target)
                && plugin.getConfig().getBoolean("fight.bot-vs-bot.ignore-spawn-bots-until-exit", true);
    }

    private Vector spawnExitSpread() {
        int seed = bot.getNPC() == null ? random.nextInt(360) : bot.getNPC().getId() * 47;
        double angle = Math.toRadians(seed % 360);
        double strength = AllianceBotsPlugin.getInstance().getConfig()
                .getDouble("fight.bot-vs-bot.spawn-exit-spread", 0.18D);
        return new Vector(Math.cos(angle) * strength, 0.0D, Math.sin(angle) * strength);
    }

    private void updateStuckCounter(Entity entity, Player target, double preferredDistance) {
        if (entity == null || target == null) {
            stuckTicks = 0;
            stuckDetector.reset(entity == null ? null : entity.getLocation());
            return;
        }
        boolean tryingToMove = entity.getLocation().distanceSquared(target.getLocation())
                > preferredDistance * preferredDistance;
        boolean movementLocked = movementLockTicks > 0 || tapReleaseTicks > 0 || towerActive
                || bot.getState() == BotState.KNOCKBACK;
        if (entity instanceof Player) {
            // Keep route progress semantics while Citizens is paused for a
            // normal jump or briefly rebuilding its strategy.
            boolean routeNavigation = movementController.isUsingPathfinder();
            stuckTicks = stuckDetector.tick((Player) entity, target, tryingToMove, movementLocked,
                    routeNavigation, routeNavigation ? getCurrentNavigationDestination() : null);
        } else {
            stuckTicks = 0;
        }
    }

    private Location getCurrentNavigationDestination() {
        if (bot.getNPC() == null || !bot.getNPC().isSpawned()) {
            return null;
        }
        PathStrategy strategy = bot.getNPC().getNavigator().getPathStrategy();
        if (strategy == null) {
            return null;
        }
        try {
            return strategy.getCurrentDestination();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private boolean tryPlaceSupportBlock(Player player, Player target) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (player == null || target == null || plugin == null || !isConstructionEnabled()) {
            return false;
        }
        if (buildCooldownTicks > 0 || buildCombatLockTicks > 0 || bot.getState() == BotState.KNOCKBACK
                || plugin.getBuildFfaIntegration().isPlayerInSpawn(player)) {
            return false;
        }
        boolean towerCandidate = shouldTowerToward(player, target, plugin);
        double enemyNearbyRange = plugin.getConfig().getDouble("fight.building.enemy-nearby-range", 5.0D);
        if (player.getWorld().equals(target.getWorld())
                && player.getLocation().distanceSquared(target.getLocation()) <= enemyNearbyRange * enemyNearbyRange
                && !towerCandidate) {
            return false;
        }
        boolean stuck = stuckTicks >= getBuildStuckTicks();
        boolean pendingSupportPlace = supportPlaceTicks > 0;
        if (!stuck && !pendingSupportPlace && !(towerActive && towerCandidate)) {
            return false;
        }

        if (isGrounded(player)) {
            if (towerActive && !canContinueTower(player, target, plugin)) {
                bot.setState(BotState.TOWER_FINISH);
                cancelTower();
                return false;
            }
            if (!stuck && !towerActive) {
                supportPlaceTicks = 0;
                supportPlaceDelayTicks = 0;
                return false;
            }
            if (towerCandidate && !towerActive) {
                startTower(player);
            }
            if (!hasBuildBlockAvailable(player, plugin)) {
                cancelTower();
                return false;
            }
            if (!hasTowerHeadroom(player)) {
                cancelTower();
                return false;
            }
            if (!prepareBuildItem(player, plugin)) {
                cancelTower();
                return false;
            }
            if (buildSelectionTicks > 0) {
                buildSelectionTicks--;
                bot.setState(towerActive ? BotState.TOWER_PREPARE : BotState.PLACE_SINGLE_BLOCK);
                return true;
            }
            Vector velocity = player.getVelocity();
            if (velocity.getY() < 0.32D) {
                velocity.setY(plugin.getConfig().getDouble("fight.building.jump-velocity", 0.42D));
                player.setVelocity(velocity);
                supportPlaceTicks = Math.max(2, plugin.getConfig()
                        .getInt("fight.building.place-window-ticks", 8));
                supportPlaceDelayTicks = Math.max(0, plugin.getConfig()
                        .getInt("fight.building.jump-place-delay-ticks", 2));
                bot.setState(towerActive ? BotState.TOWER_JUMP : BotState.PLACE_SINGLE_BLOCK);
            }
            return true;
        }

        if (supportPlaceTicks <= 0 || supportPlaceDelayTicks > 0) {
            return supportPlaceTicks > 0;
        }
        if (player.getVelocity().getY() < plugin.getConfig().getDouble("fight.building.minimum-place-y-velocity", -0.12D)) {
            return false;
        }
        Block block = getSelfSupportPlacementBlock(player);
        if (!canPlaceSupportBlock(player, block)) {
            return false;
        }

        Material configuredMaterial = getConfiguredBuildMaterial();
        int slot = buildSelectedSlot;
        boolean requireInventory = plugin.getConfig().getBoolean("fight.building.require-inventory-block", true);
        if (requireInventory && slot < 0) {
            return false;
        }

        int previousSlot = buildPreviousSlot >= 0 ? buildPreviousSlot : player.getInventory().getHeldItemSlot();
        ItemStack stack = slot >= 0 ? player.getInventory().getItem(slot) : new ItemStack(configuredMaterial, 1);
        if (stack == null || stack.getType() == Material.AIR || !stack.getType().isBlock()) {
            return false;
        }
        if (slot >= 0) {
            player.getInventory().setHeldItemSlot(slot);
            bot.syncBotInventory(player);
            bot.syncHeldItem();
        }
        bot.setState(towerActive ? BotState.TOWER_PLACE : BotState.PLACE_SINGLE_BLOCK);
        rotationController.lookAtDirection(block.getLocation().toVector()
                .add(new Vector(0.5D, 0.5D, 0.5D))
                .subtract(player.getEyeLocation().toVector()), false);
        PlayerAnimation.ARM_SWING.play(player);
        boolean registered = plugin.getBuildFfaIntegration().placeBotBlock(player, block, stack);
        if (!registered && plugin.getConfig().getBoolean("fight.building.require-ffa-registration", true)) {
            restoreCombatSlot(player, previousSlot);
            clearBuildSelection();
            supportPlaceTicks = 0;
            supportPlaceDelayTicks = 0;
            return false;
        }
        consumeBuildBlock(player, slot);
        restoreCombatSlot(player, previousSlot);
        clearBuildSelection();
        supportPlaceTicks = 0;
        supportPlaceDelayTicks = 0;
        if (towerActive) {
            towerBlocksPlaced++;
            bot.setState(BotState.TOWER_LAND);
            if (!canContinueTower(player, target, plugin)) {
                bot.setState(BotState.TOWER_FINISH);
                cancelTower();
            }
            buildCooldownTicks = Math.max(1, plugin.getConfig()
                    .getInt("fight.building.tower.land-delay-ticks", 5));
        } else {
            buildCooldownTicks = Math.max(1, plugin.getConfig().getInt("fight.building.cooldown-ticks", 8));
        }
        stuckTicks = 0;
        if (bot.isDebug()) {
            AllianceBotsPlugin.getInstance().getLogger().info("debug " + bot.getNPC().getName()
                    + " selectedSlot=" + player.getInventory().getHeldItemSlot()
                    + " selectedItem=" + (player.getItemInHand() == null ? "AIR" : player.getItemInHand().getType())
                    + " buildingBlockSlot=" + slot
                    + " buildingBlockAmount=" + (stack == null ? 0 : stack.getAmount())
                    + " placementLocation=" + block.getX() + "," + block.getY() + "," + block.getZ()
                    + " placementAllowed=true"
                    + " ffaBlockRegistered=" + registered
                    + " itemConsumed=" + (slot >= 0)
                    + " previousSlotRestored=true");
        }
        return true;
    }

    private int getBuildStuckTicks() {
        return Math.max(20, AllianceBotsPlugin.getInstance().getConfig()
                .getInt("fight.building.route-search-timeout-ticks", 1200));
    }

    private boolean isConstructionEnabled() {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        return plugin != null
                && plugin.getConfig().getBoolean("fight.ai.enable-construction-actions", false)
                && plugin.getConfig().getBoolean("fight.building.enabled", false);
    }

    private boolean hasConstructionAction() {
        BotState state = bot.getState();
        return isConstructionState(state) || towerActive || bridgeActive || breakTarget != null
                || supportPlaceTicks > 0 || supportPlaceDelayTicks > 0 || buildSelectedSlot >= 0
                || buildPreviousSlot >= 0 || breakTicks > 0 || breakPreviousSlot >= 0;
    }

    private boolean isConstructionState(BotState state) {
        return state == BotState.PLACE_SINGLE_BLOCK || state == BotState.TOWER_PREPARE
                || state == BotState.TOWER_JUMP || state == BotState.TOWER_PLACE
                || state == BotState.TOWER_LAND || state == BotState.TOWER_FINISH
                || state == BotState.BREAK_BLOCK;
    }

    private void observeMovementState(long tick, Entity entity) {
        BotState current = bot.getState();
        lastObservedTick = tick;
        if (current != observedState) {
            observedState = current;
            stateEnteredTick = tick;
        }
        if (!(entity instanceof Player)) {
            return;
        }
        Location location = entity.getLocation();
        if (lastMovementLocation == null || lastMovementLocation.getWorld() == null
                || !lastMovementLocation.getWorld().equals(location.getWorld())) {
            lastMovementLocation = location.clone();
            lastHorizontalMovementTick = tick;
            return;
        }
        double x = location.getX() - lastMovementLocation.getX();
        double z = location.getZ() - lastMovementLocation.getZ();
        if (x * x + z * z >= 0.01D) {
            lastMovementLocation = location.clone();
            lastHorizontalMovementTick = tick;
            lastActionFailure = "none";
        }
    }

    private void observeGroundSafetyState(long tick, Entity entity) {
        if (!(entity instanceof Player)) {
            return;
        }
        Player player = (Player) entity;
        boolean stable = isGrounded(player) && hasStableSupport(player);
        if (stable) {
            lastStableGroundLocation = player.getLocation().clone();
            lastStableGroundTick = tick;
            previouslyStableSupport = true;
            if (controlledLandingLocation != null
                    && controlledLandingLocation.getWorld().equals(player.getWorld())
                    && horizontalDistance(controlledLandingLocation, player.getLocation()) <= 0.65D
                    && Math.abs(controlledLandingLocation.getY() - player.getLocation().getY()) <= 0.75D) {
                clearControlledLanding();
            }
            return;
        }
        if (previouslyStableSupport) {
            fallOriginLocation = lastStableGroundLocation == null
                    ? player.getLocation().clone() : lastStableGroundLocation.clone();
            fallOriginDecision = movementDecision;
            fallOriginPathSafety = pathStepSafety;
            previouslyStableSupport = false;
        }
    }

    private boolean recoverStalledMovement(long tick, Player target) {
        Entity entity = bot.getNPC() == null ? null : bot.getNPC().getEntity();
        if (!(entity instanceof Player) || target == null || bot.getState() == BotState.KNOCKBACK
                || !isGrounded((Player) entity)) {
            return false;
        }
        int timeout = Math.max(20, AllianceBotsPlugin.getInstance().getConfig()
                .getInt("fight.ai.action-timeout-ticks", 40));
        boolean temporaryActionTimedOut = (isConstructionState(bot.getState())
                || bot.getState() == BotState.STUCK_ANALYSIS)
                && stateEnteredTick >= 0L && tick - stateEnteredTick >= timeout;
        double preferred = Math.max(1.0D, bot.getSettings().getPreferredDistance());
        boolean needsMovement = entity.getWorld().equals(target.getWorld())
                && entity.getLocation().distanceSquared(target.getLocation()) > preferred * preferred;
        boolean noHorizontalProgress = needsMovement && lastHorizontalMovementTick >= 0L
                && tick - lastHorizontalMovementTick >= timeout;
        int targetProgressTimeout = Math.max(20, AllianceBotsPlugin.getInstance().getConfig()
                .getInt("fight.navigation.stuck-detector.no-target-progress-timeout-ticks", 80));
        boolean noTargetProgress = needsMovement
                && stuckDetector.getNoProgressTicks() >= targetProgressTimeout;
        if (!temporaryActionTimedOut && !noHorizontalProgress && !noTargetProgress) {
            return false;
        }
        lastActionFailure = temporaryActionTimedOut ? "action-timeout"
                : noTargetProgress ? "target-progress-watchdog" : "movement-watchdog";
        if (bot.isDebug()) {
            AllianceBotsPlugin.getInstance().getLogger().info("STUCK WATCHDOG: bot=" + bot.getNPC().getName()
                    + " state=" + bot.getState()
                    + " movementOwner=" + movementController.getOwner()
                    + " navigatorActive=" + movementController.isNavigatorActive()
                    + " buildingEnabled=" + isConstructionEnabled()
                    + " blocksAvailable=" + bot.getBotInventory().count(getConfiguredBuildMaterial())
                    + " lastFailure=" + lastActionFailure);
        }
        resumeNormalMovement(target, tick, lastActionFailure);
        return true;
    }

    private void resumeNormalMovement(Player target, long tick, String reason) {
        if (bot.getState() == BotState.KNOCKBACK) {
            return;
        }
        int previousSlot = buildPreviousSlot;
        cancelTap();
        cancelTower();
        cancelBridge();
        cancelBreaking();
        supportPlaceTicks = 0;
        supportPlaceDelayTicks = 0;
        clearBuildSelection();
        if (previousSlot >= 0 && previousSlot <= 8) {
            bot.getBotInventory().selectHotbarSlot(previousSlot);
            bot.syncHeldItem();
        }
        bridgeBlocksPlaced = 0;
        movementLockTicks = 0;
        lockedMovementDirection = null;
        stuckTicks = 0;
        stuckDetector.reset(bot.getNPC().getEntity() == null ? null : bot.getNPC().getEntity().getLocation(),
                target == null ? null : target.getLocation());
        movementController.release();
        lastActionFailure = reason;
        lastMovementLocation = bot.getNPC().getEntity() == null ? null
                : bot.getNPC().getEntity().getLocation().clone();
        lastHorizontalMovementTick = tick;
        if (target != null && isValidTarget(target)) {
            Navigator navigator = bot.getNPC().getNavigator();
            movementController.forceRepath(target, true, reason);
            bot.setState(BotState.CHASE);
        } else {
            movementController.stop();
            bot.setState(BotState.IDLE);
        }
    }

    private boolean isEnvironmentAction() {
        BotState state = bot.getState();
        return isConstructionEnabled() && (state == BotState.PLACE_SINGLE_BLOCK
                || state == BotState.TOWER_PREPARE
                || state == BotState.TOWER_JUMP
                || state == BotState.TOWER_PLACE
                || state == BotState.TOWER_LAND
                || state == BotState.BREAK_BLOCK);
    }

    private void startTower(Player player) {
        towerActive = true;
        bridgeActive = false;
        towerBlocksPlaced = 0;
        towerStartBlockY = player == null ? 0 : player.getLocation().getBlockY();
        bot.setState(BotState.TOWER_PREPARE);
    }

    private void cancelTower() {
        int previousSlot = buildPreviousSlot;
        towerActive = false;
        towerBlocksPlaced = 0;
        towerStartBlockY = 0;
        supportPlaceTicks = 0;
        supportPlaceDelayTicks = 0;
        clearBuildSelection();
        Entity entity = bot.getNPC() == null ? null : bot.getNPC().getEntity();
        if (entity instanceof Player && previousSlot >= 0) {
            restoreCombatSlot((Player) entity, previousSlot);
        }
    }

    private boolean tryBridgeGap(Player player, Player target, boolean unsafeForwardPath) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (player == null || target == null || plugin == null || !isConstructionEnabled()
                || !plugin.getConfig().getBoolean("fight.building.bridge.enabled", true)
                || plugin.getBuildFfaIntegration().isPlayerInSpawn(player)
                || bot.getState() == BotState.KNOCKBACK) {
            cancelBridge();
            return false;
        }
        if (!unsafeForwardPath) {
            return false;
        }
        if (!bridgeActive) {
            if (stuckTicks < getBuildStuckTicks()) {
                return false;
            }
            bridgeActive = true;
            bridgeBlocksPlaced = 0;
        }
        int maxBlocks = Math.max(1, plugin.getConfig()
                .getInt("fight.building.bridge.maximum-blocks-per-attempt", 12));
        if (bridgeBlocksPlaced >= maxBlocks) {
            cancelBridge();
            return false;
        }
        if (buildCooldownTicks > 0) {
            bot.setState(BotState.STUCK_ANALYSIS);
            return true;
        }
        if (!hasBuildBlockAvailable(player, plugin) || !prepareBuildItem(player, plugin)) {
            cancelBridge();
            return false;
        }
        if (buildSelectionTicks > 0) {
            buildSelectionTicks--;
            bot.setState(BotState.PLACE_SINGLE_BLOCK);
            return true;
        }
        Block bridgeBlock = getBridgePlacementBlock(player, target);
        if (!canPlaceSupportBlock(player, bridgeBlock)) {
            cancelBridge();
            return false;
        }
        int slot = buildSelectedSlot;
        ItemStack stack = slot < 0 ? null : player.getInventory().getItem(slot);
        if (stack == null || stack.getType() == Material.AIR || !stack.getType().isBlock()) {
            cancelBridge();
            return false;
        }
        int previousSlot = buildPreviousSlot >= 0 ? buildPreviousSlot : player.getInventory().getHeldItemSlot();
        player.getInventory().setHeldItemSlot(slot);
        bot.syncBotInventory(player);
        bot.syncHeldItem();
        rotationController.lookAtDirection(bridgeBlock.getLocation().toVector().add(new Vector(0.5D, 0.5D, 0.5D))
                .subtract(player.getEyeLocation().toVector()), false);
        PlayerAnimation.ARM_SWING.play(player);
        boolean registered = plugin.getBuildFfaIntegration().placeBotBlock(player, bridgeBlock, stack);
        if (!registered && plugin.getConfig().getBoolean("fight.building.require-ffa-registration", true)) {
            restoreCombatSlot(player, previousSlot);
            clearBuildSelection();
            cancelBridge();
            return false;
        }
        consumeBuildBlock(player, slot);
        restoreCombatSlot(player, previousSlot);
        clearBuildSelection();
        bridgeBlocksPlaced++;
        buildCooldownTicks = Math.max(1, plugin.getConfig()
                .getInt("fight.building.bridge.cooldown-ticks", 6));
        bot.setState(BotState.PLACE_SINGLE_BLOCK);
        return true;
    }

    private boolean holdAtUnsafeEdge(Player player, Player target) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (player == null || target == null || plugin == null) {
            return false;
        }
        Vector toward = horizontalDirection(player.getLocation(), target.getLocation());
        if (toward == null) {
            return false;
        }
        int landingDistance = findGapLandingDistance(player, toward, Math.max(1, plugin.getConfig()
                .getInt("fight.navigation.gap-jump.max-gap-blocks", 3)));
        int immediateMax = Math.max(1, plugin.getConfig()
                .getInt("fight.navigation.gap-jump.immediate-max-gap-blocks", 1));
        if (landingDistance > 0 && landingDistance - 1 <= immediateMax) {
            return false;
        }
        Vector detour = findSafeEdgeDetour(player, target, toward);
        if (detour != null) {
            double speed = plugin.getConfig().getDouble("fight.navigation.safety.edge-avoid-speed", 0.18D);
            movementController.applyManual(player, new MovementIntent(detour, speed, true, false, false,
                    MovementPriority.COMBAT_MOVEMENT));
            bot.setState(BotState.CHASE);
            return true;
        }
        stopNavigation();
        Vector velocity = player.getVelocity();
        velocity.setX(0.0D);
        velocity.setZ(0.0D);
        player.setVelocity(velocity);
        bot.setState(BotState.STUCK_ANALYSIS);
        return true;
    }

    private Vector findSafeEdgeDetour(Player player, Player target, Vector toward) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        double distance = plugin == null ? 1.05D : plugin.getConfig()
                .getDouble("fight.navigation.safety.edge-detour-distance", 1.05D);
        Vector left = new Vector(-toward.getZ(), 0.0D, toward.getX()).normalize();
        Vector right = left.clone().multiply(-1.0D);
        boolean leftFirst = bot.getNPC() == null || bot.getNPC().getId() % 2 == 0;
        Vector preferredSide = leftFirst ? left : right;
        Vector otherSide = leftFirst ? right : left;
        Vector[] candidates = new Vector[] {
            preferredSide,
            toward.clone().add(preferredSide).normalize(),
            otherSide,
            toward.clone().add(otherSide).normalize()
        };
        for (Vector candidate : candidates) {
            Location firstStep = player.getLocation().clone().add(candidate.clone().multiply(0.52D));
            Location nextStep = player.getLocation().clone().add(candidate.clone().multiply(distance));
            if (!isSafeLandingLocation(firstStep) || !isSafeLandingLocation(nextStep)
                    || isWallInDirection(player, candidate, 0.6D)) {
                continue;
            }
            return candidate;
        }
        return null;
    }

    private Block getBridgePlacementBlock(Player player, Player target) {
        Vector direction = horizontalDirection(player.getLocation(), target.getLocation());
        if (direction == null) {
            return null;
        }
        int x = Math.abs(direction.getX()) >= Math.abs(direction.getZ())
                ? (direction.getX() >= 0.0D ? 1 : -1) : 0;
        int z = x == 0 ? (direction.getZ() >= 0.0D ? 1 : -1) : 0;
        Block ground = player.getLocation().getBlock().getRelative(0, -1, 0);
        return ground.getRelative(x, 0, z);
    }

    private void cancelBridge() {
        if (!bridgeActive) {
            return;
        }
        bridgeActive = false;
        bridgeBlocksPlaced = 0;
        restorePreparedBuildItem();
    }

    private boolean canContinueTower(Player player, Player target, AllianceBotsPlugin plugin) {
        if (!towerActive || player == null || target == null || plugin == null) {
            return false;
        }
        if (!shouldTowerToward(player, target, plugin)) {
            return false;
        }
        int maxBlocks = Math.max(1, plugin.getConfig()
                .getInt("fight.building.tower.maximum-blocks-per-attempt", 6));
        if (towerBlocksPlaced >= maxBlocks) {
            return false;
        }
        int maxHeightGain = Math.max(1, plugin.getConfig()
                .getInt("fight.building.tower.maximum-height-gain", 6));
        if (player.getLocation().getBlockY() - towerStartBlockY >= maxHeightGain) {
            return false;
        }
        return hasBuildBlockAvailable(player, plugin) && hasTowerHeadroom(player);
    }

    private boolean shouldTowerToward(Player player, Player target, AllianceBotsPlugin plugin) {
        if (player == null || target == null || plugin == null
                || !plugin.getConfig().getBoolean("fight.building.tower.enabled", true)
                || !player.getWorld().equals(target.getWorld())) {
            return false;
        }
        double yDelta = target.getLocation().getY() - player.getLocation().getY();
        double minYDelta = plugin.getConfig().getDouble("fight.building.tower.start-y-threshold", 1.35D);
        if (yDelta < minYDelta) {
            return false;
        }
        double maxHorizontal = plugin.getConfig()
                .getDouble("fight.building.tower.maximum-horizontal-distance", 5.5D);
        return horizontalDistanceSquared(player.getLocation(), target.getLocation()) <= maxHorizontal * maxHorizontal;
    }

    private double horizontalDistanceSquared(Location first, Location second) {
        if (first == null || second == null || !first.getWorld().equals(second.getWorld())) {
            return Double.MAX_VALUE;
        }
        double x = first.getX() - second.getX();
        double z = first.getZ() - second.getZ();
        return x * x + z * z;
    }

    private boolean hasBuildBlockAvailable(Player player, AllianceBotsPlugin plugin) {
        if (player == null || plugin == null) {
            return false;
        }
        Material configuredMaterial = getConfiguredBuildMaterial();
        if (!plugin.getConfig().getBoolean("fight.building.require-inventory-block", true)) {
            return true;
        }
        return findBuildBlockSlot(player, configuredMaterial) >= 0;
    }

    private boolean hasTowerHeadroom(Player player) {
        if (player == null) {
            return false;
        }
        Block feet = player.getLocation().getBlock();
        return !feet.getRelative(0, 2, 0).getType().isSolid()
                && !feet.getRelative(0, 3, 0).getType().isSolid();
    }

    private Block getSelfSupportPlacementBlock(Player player) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        Location location = player.getLocation();
        int feetBlockY = location.getBlockY();
        double clearance = location.getY() - feetBlockY;
        double minimumClearance = plugin.getConfig().getDouble("fight.building.minimum-feet-clearance", 0.72D);
        if (clearance < minimumClearance) {
            return null;
        }
        return location.getBlock();
    }

    private boolean canPlaceSupportBlock(Player player, Block block) {
        if (player == null || block == null || block.getType() != Material.AIR) {
            return false;
        }
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (!plugin.getBuildFfaIntegration().isFfaWorld(block.getWorld())) {
            return false;
        }
        if (block.getY() > plugin.getBuildFfaIntegration().getMaxBuildY(block.getWorld())) {
            return false;
        }
        if (block.getRelative(0, 1, 0).getType().isSolid()) {
            return false;
        }
        if (hasOtherEntityInBlock(player, block)) {
            return false;
        }
        return hasPlacementSupport(block);
    }

    private boolean hasOtherEntityInBlock(Player player, Block block) {
        Location center = block.getLocation().clone().add(0.5D, 0.5D, 0.5D);
        for (Entity entity : block.getWorld().getNearbyEntities(center, 0.48D, 0.95D, 0.48D)) {
            if (entity == null || entity.equals(player)) {
                continue;
            }
            if (entity instanceof Player) {
                return true;
            }
        }
        return false;
    }

    private boolean hasPlacementSupport(Block block) {
        return isSupportBlock(block.getRelative(0, -1, 0).getType())
                || isSupportBlock(block.getRelative(1, 0, 0).getType())
                || isSupportBlock(block.getRelative(-1, 0, 0).getType())
                || isSupportBlock(block.getRelative(0, 0, 1).getType())
                || isSupportBlock(block.getRelative(0, 0, -1).getType());
    }

    private Material getConfiguredBuildMaterial() {
        String value = AllianceBotsPlugin.getInstance().getConfig().getString("fight.building.material", "WOOL");
        Material material = Material.getMaterial(value == null ? "WOOL" : value.toUpperCase(Locale.ENGLISH));
        return material == null || !material.isBlock() ? Material.WOOL : material;
    }

    private int findBuildBlockSlot(Player player, Material configuredMaterial) {
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            if (item == null || item.getAmount() <= 0 || item.getType() == Material.AIR || !item.getType().isBlock()) {
                continue;
            }
            if (isAllowedBuildMaterial(item.getType(), configuredMaterial)) {
                return i;
            }
        }
        return -1;
    }

    private boolean isAllowedBuildMaterial(Material material, Material configuredMaterial) {
        if (material == null || !material.isBlock()) {
            return false;
        }
        List<String> configured = AllianceBotsPlugin.getInstance().getConfig()
                .getStringList("fight.building.materials");
        if (configured == null || configured.isEmpty()) {
            return material == configuredMaterial || material == Material.WOOL;
        }
        for (String value : configured) {
            Material allowed = Material.getMaterial(value == null ? "" : value.toUpperCase(Locale.ENGLISH));
            if (allowed == material) {
                return true;
            }
        }
        return false;
    }

    private void consumeBuildBlock(Player player, int slot) {
        if (slot < 0) {
            return;
        }
        ItemStack item = player.getInventory().getItem(slot);
        if (item == null) {
            return;
        }
        if (item.getAmount() <= 1) {
            player.getInventory().setItem(slot, null);
        } else {
            item.setAmount(item.getAmount() - 1);
        }
        player.updateInventory();
        bot.syncBotInventory(player);
    }

    private boolean prepareBuildItem(Player player, AllianceBotsPlugin plugin) {
        if (buildSelectedSlot >= 0) {
            return player.getInventory().getItem(buildSelectedSlot) != null;
        }
        int sourceSlot = findBuildBlockSlot(player, getConfiguredBuildMaterial());
        if (sourceSlot < 0) {
            return !plugin.getConfig().getBoolean("fight.building.require-inventory-block", true);
        }
        int hotbarSlot = moveToHotbar(player, sourceSlot);
        if (hotbarSlot < 0) {
            return false;
        }
        buildPreviousSlot = player.getInventory().getHeldItemSlot();
        buildSelectedSlot = hotbarSlot;
        buildSelectionTicks = 1;
        player.getInventory().setHeldItemSlot(hotbarSlot);
        bot.syncBotInventory(player);
        bot.syncHeldItem();
        return true;
    }

    private void clearBuildSelection() {
        buildSelectedSlot = -1;
        buildPreviousSlot = -1;
        buildSelectionTicks = 0;
    }

    private void restorePreparedBuildItem() {
        int previousSlot = buildPreviousSlot;
        clearBuildSelection();
        Entity entity = bot.getNPC() == null ? null : bot.getNPC().getEntity();
        if (entity instanceof Player && previousSlot >= 0) {
            restoreCombatSlot((Player) entity, previousSlot);
        }
    }

    private int moveToHotbar(Player player, int sourceSlot) {
        if (sourceSlot >= 0 && sourceSlot <= 8) {
            return sourceSlot;
        }
        if (sourceSlot < 0 || sourceSlot >= player.getInventory().getContents().length) {
            return -1;
        }
        int hotbarSlot = -1;
        for (int i = 0; i < 9; i++) {
            ItemStack item = player.getInventory().getItem(i);
            if (item == null || item.getType() == Material.AIR) {
                hotbarSlot = i;
                break;
            }
        }
        if (hotbarSlot < 0) {
            for (int i = 8; i >= 0; i--) {
                ItemStack item = player.getInventory().getItem(i);
                if (item == null || !isWeapon(item.getType())) {
                    hotbarSlot = i;
                    break;
                }
            }
        }
        if (hotbarSlot < 0) {
            return -1;
        }
        ItemStack selected = player.getInventory().getItem(sourceSlot);
        ItemStack replaced = player.getInventory().getItem(hotbarSlot);
        player.getInventory().setItem(hotbarSlot, selected);
        player.getInventory().setItem(sourceSlot, replaced);
        player.updateInventory();
        bot.syncBotInventory(player);
        return hotbarSlot;
    }

    private boolean tryBreakBlockingBlock(Player player, Player target, boolean blockedLineOfSight) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (player == null || target == null || plugin == null || !isConstructionEnabled()
                || !plugin.getConfig().getBoolean("fight.breaking.enabled", true)
                || bot.getState() == BotState.KNOCKBACK) {
            cancelBreaking();
            return false;
        }
        Block immediateBlock = findImmediateBlockingBlock(player, target);
        if (!blockedLineOfSight && immediateBlock == null && breakTarget == null) {
            cancelBreaking();
            return false;
        }
        int startAfter = Math.max(1, plugin.getConfig()
                .getInt("fight.breaking.route-search-before-break-ticks", 160));
        if (breakTarget == null && (breakCooldownTicks > 0 || stuckTicks < startAfter)) {
            return false;
        }
        Block blocking = breakTarget == null
                ? (immediateBlock == null ? findFirstBlockingBlock(player, target) : immediateBlock)
                : breakTarget;
        if (blocking == null) {
            cancelBreaking();
            return false;
        }
        int toolSlot = findPickaxeSlot(player);
        if (toolSlot < 0) {
            cancelBreaking();
            return false;
        }
        toolSlot = moveToHotbar(player, toolSlot);
        if (toolSlot < 0) {
            cancelBreaking();
            return false;
        }
        if (breakTarget == null) {
            breakTarget = blocking;
            breakTicks = Math.max(1, plugin.getConfig().getInt("fight.breaking.duration-ticks", 12));
            breakPreviousSlot = player.getInventory().getHeldItemSlot();
        }
        stopNavigation();
        player.getInventory().setHeldItemSlot(toolSlot);
        bot.syncBotInventory(player);
        bot.syncHeldItem();
        rotationController.lookAtDirection(breakTarget.getLocation().toVector().add(new Vector(0.5D, 0.5D, 0.5D))
                .subtract(player.getEyeLocation().toVector()), false);
        PlayerAnimation.ARM_SWING.play(player);
        bot.setState(BotState.BREAK_BLOCK);
        if (--breakTicks > 0) {
            return true;
        }
        boolean broken = plugin.getBuildFfaIntegration().breakFfaBlock(breakTarget);
        if (broken) {
            damageTool(player, toolSlot);
            stuckTicks = 0;
            breakCooldownTicks = Math.max(1, plugin.getConfig().getInt("fight.breaking.cooldown-ticks", 30));
        }
        restoreCombatSlot(player, breakPreviousSlot);
        breakTarget = null;
        breakTicks = 0;
        breakPreviousSlot = -1;
        return broken;
    }

    private Block findFirstBlockingBlock(Player player, Player target) {
        Location start = player.getEyeLocation();
        Vector between = target.getEyeLocation().toVector().subtract(start.toVector());
        double distance = between.length();
        if (distance < 0.01D) {
            return null;
        }
        BlockIterator iterator = new BlockIterator(start.getWorld(), start.toVector(), between.normalize(),
                0.0D, (int) Math.ceil(distance));
        while (iterator.hasNext()) {
            Block block = iterator.next();
            if (isSameBlock(block, start) || isSameBlock(block, target.getEyeLocation())) {
                continue;
            }
            if (isPathBlockingBlock(block)) {
                return block;
            }
        }
        return null;
    }

    private Block findImmediateBlockingBlock(Player player, Player target) {
        Vector direction = horizontalDirection(player.getLocation(), target.getLocation());
        if (direction == null) {
            return null;
        }
        Location origin = player.getLocation();
        for (double distance = 0.4D; distance <= 1.35D; distance += 0.3D) {
            Location probe = origin.clone().add(direction.clone().multiply(distance));
            Block feet = probe.getBlock();
            Block body = feet.getRelative(0, 1, 0);
            if (!isSameBlock(feet, origin) && isPathBlockingBlock(feet)) {
                return feet;
            }
            if (!isSameBlock(body, origin) && isPathBlockingBlock(body)) {
                return body;
            }
        }
        return null;
    }

    private int findPickaxeSlot(Player player) {
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            if (item != null && item.getAmount() > 0 && item.getType().name().endsWith("_PICKAXE")) {
                return i;
            }
        }
        return -1;
    }

    @SuppressWarnings("deprecation")
    private void damageTool(Player player, int slot) {
        ItemStack tool = player.getInventory().getItem(slot);
        if (tool == null || tool.getType().getMaxDurability() <= 0) {
            return;
        }
        short next = (short) (tool.getDurability() + 1);
        if (next >= tool.getType().getMaxDurability()) {
            player.getInventory().setItem(slot, null);
        } else {
            tool.setDurability(next);
        }
        bot.syncBotInventory(player);
    }

    private void cancelBreaking() {
        if (breakTarget == null && breakTicks <= 0) {
            return;
        }
        Entity entity = bot.getNPC() == null ? null : bot.getNPC().getEntity();
        if (entity instanceof Player && breakPreviousSlot >= 0) {
            restoreCombatSlot((Player) entity, breakPreviousSlot);
        }
        breakTarget = null;
        breakTicks = 0;
        breakPreviousSlot = -1;
    }

    private void restoreCombatSlot(Player player, int previousSlot) {
        int slot = previousSlot >= 0 && previousSlot <= 8
                ? previousSlot : bot.getBotInventory().getPreviousHotbarSlot();
        if (slot >= 0 && slot <= 8) {
            bot.getBotInventory().selectHotbarSlot(slot);
        }
        bot.syncHeldItem();
    }

    private boolean isWeapon(Material material) {
        return material == Material.DIAMOND_SWORD
                || material == Material.IRON_SWORD
                || material == Material.STONE_SWORD
                || material == Material.WOOD_SWORD
                || material == Material.GOLD_SWORD;
    }

    private void lockBuildingAfterCombat() {
        buildCombatLockTicks = Math.max(buildCombatLockTicks, AllianceBotsPlugin.getInstance().getConfig()
                .getInt("fight.building.combat-lock-ticks", 40));
    }

    private void updateRouteProgress(Entity entity, Player target, long tick) {
        if (!(entity instanceof Player) || target == null || !entity.getWorld().equals(target.getWorld())) {
            resetRouteProgress();
            return;
        }
        double distance = entity.getLocation().distance(target.getLocation());
        if (routeProgressTargetId == null || !routeProgressTargetId.equals(target.getUniqueId())) {
            routeProgressTargetId = target.getUniqueId();
            routeBestDistance = distance;
            routeLastProgressTick = tick;
            routeNoProgressTicks = 0;
            clearRoute("target-changed");
            routePlanCooldown = 0;
            return;
        }
        double minimumProgress = Math.max(0.15D, AllianceBotsPlugin.getInstance().getConfig()
                .getDouble("fight.ai.route-planner.minimum-target-progress", 0.35D));
        if (routeBestDistance < 0.0D || distance <= routeBestDistance - minimumProgress) {
            routeBestDistance = distance;
            routeLastProgressTick = tick;
            routeNoProgressTicks = 0;
            return;
        }
        if (distance <= Math.max(1.0D, bot.getSettings().getPreferredDistance())) {
            routeBestDistance = distance;
            routeLastProgressTick = tick;
            routeNoProgressTicks = 0;
            return;
        }
        routeNoProgressTicks = routeLastProgressTick < 0L ? 0
                : (int) Math.min(Integer.MAX_VALUE, tick - routeLastProgressTick);
    }

    private boolean shouldUseRoutePlanner(Player player, Player target, double preferredDistance,
            boolean blockedLineOfSight, boolean unsafeForwardPath) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin == null || !plugin.getConfig().getBoolean("fight.ai.route-planner.enabled", true)
                || player == null || target == null || !player.getWorld().equals(target.getWorld())
                || !isGrounded(player)) {
            return false;
        }
        if (player.getLocation().distanceSquared(target.getLocation())
                <= (preferredDistance + 0.35D) * (preferredDistance + 0.35D)) {
            return false;
        }
        if (blockedLineOfSight || unsafeForwardPath || hasOneBlockObstacle(player, target)) {
            return true;
        }
        double yDifference = Math.abs(target.getLocation().getY() - player.getLocation().getY());
        if (yDifference >= plugin.getConfig().getDouble("fight.navigation.platform-y-threshold", 1.35D)) {
            return true;
        }
        int triggerTicks = Math.max(10, plugin.getConfig()
                .getInt("fight.ai.route-planner.trigger-no-progress-ticks", 30));
        // If the target is visible at the same height, direct combat movement
        // is more reliable than a precomputed terrain route.
        return routeNoProgressTicks >= triggerTicks;
    }

    private boolean patrol(Player player) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (!plugin.getConfig().getBoolean("fight.ffa.patrol", true)
                || !plugin.getConfig().getBoolean("fight.ai.route-planner.enabled")
                || !plugin.getBuildFfaIntegration().isFfaWorld(player.getWorld()) || !player.isOnGround()) return false;
        Location here = player.getLocation();
        if (patrolGoal != null && (!player.getWorld().equals(patrolGoal.getWorld())
                || here.distanceSquared(patrolGoal) < 1 || currentTick >= nextPatrol)) {
            patrolGoal = null;
            clearRoute("patrol-ended");
            nextPatrol = currentTick + 10;
        }
        if (patrolGoal == null) {
            if (currentTick < nextPatrol || routePlanCooldown > 0) return false;
            nextPatrol = currentTick + 20;
            for (int attempt = 0; attempt < 12; attempt++) {
                int dx = random.nextInt(21) - 10, dz = random.nextInt(21) - 10;
                if (dx * dx + dz * dz < 25) continue;
                Location point = new Location(player.getWorld(), here.getBlockX() + dx + 0.5,
                        here.getBlockY() + random.nextInt(3) - 1, here.getBlockZ() + dz + 0.5);
                if (routePlanner.canStand(point)) {
                    patrolGoal = point;
                    nextPatrol = currentTick + 120;
                    break;
                }
            }
        }
        if (patrolGoal == null) return false;
        if (followPlannedRoute(player, patrolGoal)) {
            movementDecision = "patrol";
            return true;
        }
        patrolGoal = null;
        nextPatrol = currentTick + 10;
        return false;
    }

    private boolean followPlannedRoute(Player player, Location goal) {
        FileConfiguration cfg = AllianceBotsPlugin.getInstance().getConfig();
        String key = "fight.ai.route-planner.";
        Location here = player.getLocation();
        double shift = Math.max(1, cfg.getDouble(key + "replan-target-move-distance", 2.5));
        if (routePlanTargetLocation != null && (!goal.getWorld().equals(routePlanTargetLocation.getWorld())
                || goal.distanceSquared(routePlanTargetLocation) >= shift * shift)) {
            clearRoute("target-moved");
            routePlanCooldown = Math.min(5, routePlanCooldown);
        }
        if (routeWaypoints.isEmpty()) {
            if (routePlanCooldown > 0) return false;
            int gaps = cfg.getBoolean("fight.ai.allow-parkour-jumps")
                    && cfg.getBoolean("fight.navigation.gap-jump.enabled")
                    && cfg.getBoolean("fight.jump.enabled")
                    ? cfg.getInt("fight.navigation.gap-jump.max-gap-blocks", 2) : 0;
            int radius = Math.max(8, Math.min(48, cfg.getInt(key + "search-radius", 32)));
            if (horizontalDistance(here, goal) > radius + 1) return false;
            if (!AllianceBotsPlugin.getInstance().getBotManager().reserveSearch()) return false;
            RoutePlanner.Result result = routePlanner.plan(here, goal, radius,
                    Math.min(1500, cfg.getInt(key + "max-nodes", 900)),
                    cfg.getInt("fight.navigation.safety.maximum-safe-drop-blocks", 3),
                    cfg.getInt(key + "waypoint-step-blocks", 4),
                    Math.min(0.85, cfg.getDouble(key + "goal-distance", 0.8)), gaps);
            routePlanCooldown = Math.max(5, cfg.getInt(key + "replan-cooldown-ticks", 40));
            if (!result.hasRoute()) {
                routeStatus = "no-safe-route nodes=" + result.getVisitedNodes();
                return false;
            }
            routeWaypoints = result.getWaypoints();
            routeOrigin = new Location(here.getWorld(), here.getBlockX() + 0.5, here.getBlockY(), here.getBlockZ() + 0.5);
            routePlanTargetLocation = goal;
            routeWaypointStartedTick = currentTick;
        }
        double reach = Math.min(0.35, Math.max(0.12, cfg.getDouble(key + "waypoint-reach-distance", 0.30)));
        while (routeWaypointIndex < routeWaypoints.size()
                && here.distanceSquared(routeWaypoints.get(routeWaypointIndex)) <= reach * reach) {
            routeOrigin = routeWaypoints.get(routeWaypointIndex++);
            routeWaypointStartedTick = currentTick;
        }
        if (routeWaypointIndex >= routeWaypoints.size()) {
            clearRoute("finished");
            return false;
        }
        Location next = routeWaypoints.get(routeWaypointIndex);
        if (!routePlanner.canStand(next) || currentTick - routeWaypointStartedTick > 45
                || horizontalDistance(here, routeOrigin) > horizontalDistance(routeOrigin, next) + 1) {
            clearRoute("route-invalid");
            routePlanCooldown = 5;
            return false;
        }
        double span = horizontalDistance(routeOrigin, next);
        Location forward = here.clone().add(next.toVector().subtract(here.toVector()).normalize().multiply(Math.min(0.65, here.distance(next))));
        boolean gap = span >= 2 && cfg.getBoolean("fight.ai.allow-parkour-jumps")
                && cfg.getBoolean("fight.navigation.gap-jump.enabled") && cfg.getBoolean("fight.jump.enabled")
                && span <= 1 + cfg.getInt("fight.navigation.gap-jump.max-gap-blocks", 2)
                && routePlanner.canJump(routeOrigin, next);
        stopNavigation();
        setSprinting(player, true);
        bot.setState(BotState.SPRINTING);
        if (gap) {
            if (here.distanceSquared(routeOrigin) > 1.0) {
                clearRoute("displaced");
                return false;
            }
            if (here.distanceSquared(routeOrigin) > 0.13 || !player.isOnGround() || jumpCooldown > 0) {
                steerTo(player, routeOrigin, 0.16, false);
            } else {
                jumpLanding = next;
                takeoffTick = currentTick;
                jumpCooldown = Math.max(1, cfg.getInt("fight.navigation.gap-jump.cooldown-ticks", 10));
                steerTo(player, next, 0.30, true);
            }
        } else if (span >= 2 && (!routePlanner.canStand(forward) || next.getBlockY() != here.getBlockY())) {
            clearRoute("path-changed");
            routePlanCooldown = 3;
            dampUnsafeHorizontalVelocity(player);
        } else {
            boolean up = next.getY() - here.getY() > 0.6 && player.isOnGround();
            if (up) {
                jumpLanding = next;
                takeoffTick = currentTick;
            }
            steerTo(player, next, 0.24, up);
        }
        routeStatus = "following " + (routeWaypointIndex + 1) + "/" + routeWaypoints.size();
        return true;
    }

    private void steerTo(Player player, Location destination, double speed, boolean jump) {
        Vector delta = destination.toVector().subtract(player.getLocation().toVector()).setY(0);
        if (delta.lengthSquared() > speed * speed) delta.normalize().multiply(speed);
        delta.setY(jump ? 0.42 : player.getVelocity().getY());
        player.setVelocity(delta);
    }

    private double horizontalDistance(Location first, Location second) {
        double x = first.getX() - second.getX();
        double z = first.getZ() - second.getZ();
        return Math.sqrt(x * x + z * z);
    }

    private void clearRoute(String status) {
        routeOrigin = null;
        routeWaypoints = Collections.emptyList();
        routeWaypointIndex = 0;
        routeWaypointStartedTick = -1L;
        routePlanTargetLocation = null;
        routeStatus = status;
    }

    private void resetRouteProgress() {
        routeProgressTargetId = null;
        routeBestDistance = -1.0D;
        routeLastProgressTick = -1L;
        routeNoProgressTicks = 0;
    }

    private void configureNavigator(Navigator navigator, double distanceMargin) {
        configureNavigator(navigator, distanceMargin, false);
    }

    private double getPathNodeDistanceMargin() {
        return Math.max(0.15D, Math.min(0.75D, AllianceBotsPlugin.getInstance().getConfig()
                .getDouble("fight.navigation.navigator.path-node-distance-margin", 0.35D)));
    }

    private void configureNavigator(Navigator navigator, double distanceMargin, boolean routeMode) {
        float speed = (float) bot.getSettings().getMovementSpeed();
        int configuredUpdateRate = AllianceBotsPlugin.getInstance().getConfig()
                .getInt("fight.navigation.path-update-rate-ticks", 6);
        int routeUpdateRate = AllianceBotsPlugin.getInstance().getConfig()
                .getInt("fight.ai.route-path-update-ticks", 20);
        int configuredStationaryTicks = AllianceBotsPlugin.getInstance().getConfig()
                .getInt("fight.navigation.stationary-ticks", 30);
        int routeStationaryTicks = AllianceBotsPlugin.getInstance().getConfig()
                .getInt("fight.ai.route-stationary-ticks", 60);
        configureNavigatorParameters(navigator.getDefaultParameters(), speed, distanceMargin,
                routeMode ? routeUpdateRate : configuredUpdateRate,
                routeMode ? routeStationaryTicks : configuredStationaryTicks);
        if (navigator.getLocalParameters() != navigator.getDefaultParameters()) {
            configureNavigatorParameters(navigator.getLocalParameters(), speed, distanceMargin,
                    routeMode ? routeUpdateRate : configuredUpdateRate,
                    routeMode ? routeStationaryTicks : configuredStationaryTicks);
        }
    }

    private void configureNavigatorParameters(NavigatorParameters parameters, float speed,
            double distanceMargin, int updateRate, int stationaryTickLimit) {
        parameters
                .baseSpeed(speed)
                .speedModifier(speed)
                .distanceMargin(distanceMargin)
                .pathDistanceMargin(distanceMargin)
                .updatePathRate(Math.max(1, updateRate))
                .stationaryTicks(Math.max(10, stationaryTickLimit))
                .range((float) Math.max(bot.getSettings().getDetectRange(),
                        AllianceBotsPlugin.getInstance().getConfig()
                                .getDouble("fight.navigation.platform-target-detect-range", 96.0D)))
                .useNewPathfinder(AllianceBotsPlugin.getInstance().getConfig()
                        .getBoolean("fight.navigation.navigator.use-new-pathfinder", false));
        if (AllianceBotsPlugin.getInstance().getConfig()
                .getBoolean("fight.navigation.disable-stuck-teleport", true)) {
            // Citizens defaults to TeleportStuckAction, which can put a player
            // NPC at its target inside a wall. A failed path must cancel instead.
            parameters.stuckAction(null);
        }
    }

    private boolean shouldUsePathfinder(Entity entity, Player target, boolean blockedLineOfSight) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin == null || !plugin.getConfig().getBoolean("fight.navigation.use-pathfinder-for-platforms", true)) {
            return false;
        }
        if (plugin.getConfig().getBoolean("fight.ai.route-first-navigation", false)) {
            return true;
        }
        if (plugin.getConfig().getBoolean("fight.navigation.prefer-pathfinder", false)) {
            return true;
        }
        if (blockedLineOfSight && plugin.getConfig()
                .getBoolean("fight.navigation.pathfinder-when-line-of-sight-blocked", true)) {
            return true;
        }
        double yDifference = Math.abs(target.getLocation().getY() - entity.getLocation().getY());
        double threshold = plugin.getConfig().getDouble("fight.navigation.platform-y-threshold", 1.35D);
        if (yDifference >= threshold) {
            return true;
        }
        int afterStuckTicks = Math.max(1, plugin.getConfig()
                .getInt("fight.navigation.pathfinder-after-stuck-ticks", 10));
        if (Math.max(stuckTicks, stuckDetector.getNoProgressTicks()) >= afterStuckTicks) {
            return true;
        }
        return entity instanceof Player
                && target.getLocation().getBlockY() > entity.getLocation().getBlockY()
                && !hasClearPathSight((Player) entity, target);
    }

    private void updateAim(Entity entity, Player target) {
        if (!(entity instanceof Player) || target == null) {
            return;
        }
        double distance = entity.getLocation().distance(target.getLocation());
        double combatAimRange = Math.max(bot.getSettings().getSwingRange(), bot.getSettings().getHitRange()) + 0.75D;
        boolean pathfinderOwnsAim = movementController.isUsingPathfinder()
                && movementController.isNavigatorActive()
                && distance > combatAimRange
                && !hasClearPathSight((Player) entity, target);
        if (pathfinderOwnsAim) {
            // Citizens needs body yaw along its next path node. Forcing the NPC
            // to stare through a wall makes 1.8 player navigation circle.
            aimOwner = "NAVIGATOR";
            return;
        }
        aimOwner = "TARGET";
        rotationController.lookAt(target);
    }

    private boolean hasClearPathSight(Player player, Player target) {
        if (player == null || target == null || !player.getWorld().equals(target.getWorld())) {
            return false;
        }
        if (!player.hasLineOfSight(target)) {
            return false;
        }
        Location start = player.getEyeLocation();
        Location head = target.getEyeLocation();
        Location body = target.getLocation().clone().add(0.0D, target.getEyeHeight() * 0.55D, 0.0D);
        return hasClearRay(start, head) || hasClearRay(start, body);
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
            if (isPathBlockingBlock(block)) {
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

    private boolean shouldUseSpawnPathfinder(Entity entity, Player target) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (plugin == null || !(entity instanceof Player)
                || !plugin.getConfig().getBoolean("fight.navigation.use-pathfinder-for-platforms", true)) {
            return false;
        }
        double yDelta = target.getLocation().getY() - entity.getLocation().getY();
        double threshold = plugin.getConfig().getDouble("fight.navigation.spawn-platform-y-threshold", 1.0D);
        return yDelta >= threshold || plugin.getBuildFfaIntegration().isPlayerInSpawn(target);
    }

    private boolean canChaseSpawnPlatformTarget(Entity entity, Player player, AllianceBotsPlugin plugin) {
        if (!(entity instanceof Player)
                || !plugin.getConfig().getBoolean("fight.navigation.chase-spawn-platform-targets", true)) {
            return false;
        }
        double yDelta = player.getLocation().getY() - entity.getLocation().getY();
        return yDelta >= plugin.getConfig().getDouble("fight.navigation.spawn-platform-y-threshold", 1.0D)
                || plugin.getBuildFfaIntegration().isPlayerInSpawn((Player) entity);
    }

    private boolean tickTapMovement(Player target) {
        if (tapCooldownTicks > 0) {
            tapCooldownTicks--;
        }
        if (hitSelectCooldownTicks > 0) {
            hitSelectCooldownTicks--;
        }
        if (tapReleaseTicks <= 0 && tapResumeTicks <= 0) {
            return false;
        }
        Entity entity = bot.getNPC().getEntity();
        if (!(entity instanceof Player)) {
            cancelTap();
            return false;
        }
        Player player = (Player) entity;
        if (tapReleaseTicks > 0) {
            Navigator navigator = bot.getNPC().getNavigator();
            navigator.cancelNavigation();
            navigator.setPaused(true);
            forwardMovementEnabled = false;
            bot.setState(BotState.W_TAP_RELEASE);
            if (sTapActive) {
                applySTapVelocity(entity);
            } else {
                releaseForwardVelocity(entity, target);
            }
            applyStrafe(target);
            tapReleaseTicks--;
            if (tapReleaseTicks <= 0) {
                tapResumeTicks = 1;
                tapCooldownTicks = randomBetween(
                        getInt("w-tap", "cooldown-min-ticks", 3),
                        getInt("w-tap", "cooldown-max-ticks", 7));
                bot.setState(BotState.W_TAP_RESUME);
            }
            return true;
        }
        if (tapResumeTicks > 0) {
            bot.getNPC().getNavigator().setPaused(false);
            forwardMovementEnabled = true;
            if (getBoolean("w-tap", "resume-sprint", true)) {
                setSprinting(player, true);
            }
            bot.setState(BotState.W_TAP_RESUME);
            tapResumeTicks--;
            if (tapResumeTicks <= 0) {
                sTapActive = false;
                bot.setState(BotState.CHASE);
            }
        }
        return false;
    }

    private void maybeStartTap(Player target) {
        if (!canTap(target)) {
            return;
        }
        if (getBoolean("s-tap", "enabled", false) && random.nextDouble() < getDouble("s-tap", "chance", 0.25D)) {
            beginTap(randomBetween(
                    getInt("s-tap", "backward-ticks-min", 1),
                    getInt("s-tap", "backward-ticks-max", 2)), true);
            return;
        }
        if (!getBoolean("w-tap", "enabled", true) || random.nextDouble() >= getDouble("w-tap", "chance", defaultWTapChance())) {
            return;
        }
        beginTap(randomBetween(
                getInt("w-tap", "release-forward-min-ticks", defaultWTapReleaseMin()),
                getInt("w-tap", "release-forward-max-ticks", defaultWTapReleaseMax())), false);
    }

    private boolean canTap(Player target) {
        Entity entity = bot.getNPC().getEntity();
        if (!(entity instanceof Player) || target == null || bot.getState() == BotState.KNOCKBACK) {
            return false;
        }
        if (tapReleaseTicks > 0 || tapResumeTicks > 0 || tapCooldownTicks > 0) {
            return false;
        }
        Player player = (Player) entity;
        if (!player.isOnGround()) {
            return false;
        }
        double hitRange = bot.getSettings().getHitRange();
        return entity.getLocation().distanceSquared(target.getLocation()) <= hitRange * hitRange;
    }

    private void beginTap(int releaseTicks, boolean backward) {
        tapReleaseTicks = Math.max(1, releaseTicks);
        lastReleaseTicks = tapReleaseTicks;
        sTapActive = backward;
        forwardMovementEnabled = false;
        bot.setState(BotState.W_TAP_RELEASE);
        Entity entity = bot.getNPC().getEntity();
        if (entity instanceof Player && (backward || getBoolean("w-tap", "disable-sprint-during-release", true))) {
            setSprinting((Player) entity, false);
        }
    }

    private void releaseForwardVelocity(Entity entity, Player target) {
        Vector toTarget = target.getLocation().toVector().subtract(entity.getLocation().toVector());
        toTarget.setY(0.0D);
        if (toTarget.lengthSquared() < 0.0001D) {
            return;
        }
        Vector forward = toTarget.normalize();
        Vector velocity = entity.getVelocity();
        double y = velocity.getY();
        Vector horizontal = new Vector(velocity.getX(), 0.0D, velocity.getZ());
        double forwardComponent = horizontal.dot(forward);
        if (forwardComponent > 0.0D) {
            horizontal.subtract(forward.multiply(forwardComponent * 0.92D));
        }
        horizontal.setY(y);
        entity.setVelocity(horizontal);
    }

    private void applySTapVelocity(Entity entity) {
        Vector direction = entity.getLocation().getDirection();
        direction.setY(0.0D);
        if (direction.lengthSquared() < 0.0001D) {
            return;
        }
        Vector velocity = entity.getVelocity();
        double y = velocity.getY();
        Vector backward = direction.normalize().multiply(-getDouble("s-tap", "backward-speed-multiplier", 0.35D) * 0.18D);
        backward.setY(y);
        entity.setVelocity(backward);
    }

    private boolean shouldDelayForHitSelect(Player target) {
        if (hitSelectWaitTicks > 0) {
            hitSelectWaitTicks--;
            return true;
        }
        if (!getBoolean("hit-select", "enabled", false) || hitSelectCooldownTicks > 0 || tapReleaseTicks > 0) {
            return false;
        }
        Entity entity = bot.getNPC().getEntity();
        if (entity == null || target == null) {
            return false;
        }
        double hitRange = bot.getSettings().getHitRange();
        if (entity.getLocation().distanceSquared(target.getLocation()) > hitRange * hitRange) {
            return false;
        }
        if (random.nextDouble() >= getDouble("hit-select", "chance", 0.20D)) {
            return false;
        }
        hitSelectWaitTicks = randomBetween(
                getInt("hit-select", "wait-min-ticks", 1),
                getInt("hit-select", "wait-max-ticks", 4));
        hitSelectCooldownTicks = hitSelectWaitTicks + 8;
        return true;
    }

    private void cancelTap() {
        tapReleaseTicks = 0;
        tapResumeTicks = 0;
        sTapActive = false;
        forwardMovementEnabled = true;
        Entity entity = bot.getNPC() == null ? null : bot.getNPC().getEntity();
        if (entity instanceof Player) {
            setSprinting((Player) entity, true);
        }
    }

    private void setSprinting(Player player, boolean sprinting) {
        sprintState = sprinting;
        player.setSprinting(sprinting);
    }

    private int randomBetween(int min, int max) {
        int low = Math.min(min, max);
        int high = Math.max(min, max);
        return low + random.nextInt(Math.max(1, high - low + 1));
    }

    private boolean getBoolean(String section, String key, boolean fallback) {
        FileConfiguration config = AllianceBotsPlugin.getInstance().getConfig();
        String difficultyPath = difficultyPath(section, key);
        if (config.contains(difficultyPath)) {
            return config.getBoolean(difficultyPath);
        }
        String path = "fight." + section + "." + key;
        return config.contains(path) ? config.getBoolean(path) : fallback;
    }

    private int getInt(String section, String key, int fallback) {
        FileConfiguration config = AllianceBotsPlugin.getInstance().getConfig();
        String difficultyPath = difficultyPath(section, key);
        if (config.contains(difficultyPath)) {
            return config.getInt(difficultyPath);
        }
        String path = "fight." + section + "." + key;
        return config.contains(path) ? config.getInt(path) : fallback;
    }

    private double getDouble(String section, String key, double fallback) {
        FileConfiguration config = AllianceBotsPlugin.getInstance().getConfig();
        String difficultyPath = difficultyPath(section, key);
        if (config.contains(difficultyPath)) {
            return config.getDouble(difficultyPath);
        }
        String path = "fight." + section + "." + key;
        return config.contains(path) ? config.getDouble(path) : fallback;
    }

    private String difficultyPath(String section, String key) {
        return "fight.difficulty." + bot.getDifficulty().name().toLowerCase(Locale.ENGLISH) + "." + section + "." + key;
    }

    private double defaultWTapChance() {
        if (bot.getDifficulty() == BotDifficulty.EASY) {
            return 0.0D;
        }
        if (bot.getDifficulty() == BotDifficulty.HARD) {
            return 0.75D;
        }
        return 0.35D;
    }

    private int defaultWTapReleaseMin() {
        if (bot.getDifficulty() == BotDifficulty.MEDIUM) {
            return 2;
        }
        return 1;
    }

    private int defaultWTapReleaseMax() {
        if (bot.getDifficulty() == BotDifficulty.EASY) {
            return 3;
        }
        if (bot.getDifficulty() == BotDifficulty.HARD) {
            return 2;
        }
        return 4;
    }

    private void debugTap(boolean successfulHit, boolean wTapTriggered) {
        if (!bot.isDebug()) {
            return;
        }
        if (!successfulHit && !wTapTriggered
                && bot.getState() != BotState.W_TAP_RELEASE
                && bot.getState() != BotState.W_TAP_RESUME) {
            return;
        }
        AllianceBotsPlugin.getInstance().getLogger().info("debug " + bot.getNPC().getName()
                + " successfulHit=" + successfulHit
                + " wTapTriggered=" + wTapTriggered
                + " wTapState=" + bot.getState()
                + " releaseTicks=" + lastReleaseTicks
                + " sprintState=" + sprintState
                + " forwardMovementEnabled=" + forwardMovementEnabled
                + " wTapCooldown=" + tapCooldownTicks);
    }

    private void debugMovement(Player player, Player target) {
        if (!bot.isDebug() || player == null || target == null) {
            return;
        }
        if (debugMovementTicks-- > 0) {
            return;
        }
        debugMovementTicks = Math.max(1, AllianceBotsPlugin.getInstance().getConfig()
                .getInt("fight.debug.interval-ticks", 20));
        Vector velocity = player.getVelocity();
        ItemStack selectedItem = bot.getBotInventory().getSelectedItem();
        ItemStack displayedItem = player.getItemInHand();
        Navigator navigator = bot.getNPC().getNavigator();
        PathStrategy strategy = navigator.getPathStrategy();
        AllianceBotsPlugin.getInstance().getLogger().info("debug " + bot.getNPC().getName()
                + " build=" + AllianceBotsPlugin.BUILD_REVISION
                + " state=" + bot.getState()
                + " stateTicks=" + Math.max(0L, lastObservedTick - stateEnteredTick)
                + " movementOwner=" + movementController.getOwner()
                + " navigatorActive=" + movementController.isNavigatorActive()
                + " buildingEnabled=" + isConstructionEnabled()
                + " currentBuildAction=" + (hasConstructionAction() ? bot.getState() : "NONE")
                + " lastFailure=" + lastActionFailure
                + " actualVelocity=" + String.format(java.util.Locale.US, "%.3f,%.3f,%.3f",
                        velocity.getX(), velocity.getY(), velocity.getZ())
                + " distanceToTarget=" + String.format(java.util.Locale.US, "%.2f",
                        player.getLocation().distance(target.getLocation()))
                + " horizontalDistance=" + String.format(java.util.Locale.US, "%.2f",
                        horizontalDistance(player.getLocation(), target.getLocation()))
                + " targetYDelta=" + String.format(java.util.Locale.US, "%.2f",
                        target.getLocation().getY() - player.getLocation().getY())
                + " blockCollision=" + BlockCollisionResolver.isInsideCollision(player)
                + " grounded=" + isGrounded(player)
                + " rawOnGround=" + player.isOnGround()
                + " supportSamples=" + getSupportSampleCount(player)
                + " stableSupport=" + hasStableSupport(player)
                + " stepableSupport=" + hasStepableSupport(player)
                + " activelyFalling=" + isActivelyFalling(player)
                + " stationaryTicks=" + stuckTicks
                + " noTargetProgressTicks=" + stuckDetector.getNoProgressTicks()
                + " lastMovementDistance=" + String.format(java.util.Locale.US, "%.3f",
                        stuckDetector.getLastMovementDistance())
                + " lastTargetProgress=" + String.format(java.util.Locale.US, "%.3f",
                        stuckDetector.getLastTargetProgress())
                + " progressMode=" + stuckDetector.getProgressMode()
                + " progressGoal=" + describeLocation(stuckDetector.getTrackedProgressGoal())
                + " progressGoalDistance=" + String.format(java.util.Locale.US, "%.3f",
                        stuckDetector.getProgressGoalDistance())
                + " lastRouteProgress=" + String.format(java.util.Locale.US, "%.3f",
                        stuckDetector.getLastRouteProgress())
                + " routeAnchorDisplacement=" + String.format(java.util.Locale.US, "%.3f",
                        stuckDetector.getRouteAnchorDisplacement())
                + " yaw=" + String.format(java.util.Locale.US, "%.1f", player.getLocation().getYaw())
                + " pitch=" + String.format(java.util.Locale.US, "%.1f", player.getLocation().getPitch())
                + " aimOwner=" + aimOwner
                + " lineOfSight=" + hasClearPathSight(player, target)
                + " routeStatus=" + routeStatus
                + " routeWaypoint=" + routeWaypointIndex + "/" + routeWaypoints.size()
                + " routeNoProgressTicks=" + routeNoProgressTicks
                + " edgeDetourTicks=" + edgeDetourTicks
                + " emptyPathTicks=" + emptyNavigatorPathTicks
                + " emptyPathFallbacks=" + emptyPathFallbackCount
                + " consecutiveEmptyFallbacks=" + consecutiveEmptyPathFallbacks
                + " emptyRecoveryGraceTicks=" + emptyPathRecoveryGraceTicks
                + " emptyForceRepathCooldown=" + emptyPathForceRepathCooldown
                + " lastEmptyPathFallback=" + lastEmptyPathFallback
                + " pathRequestAge=" + (lastPathRequestTick < 0L ? -1L : currentTick - lastPathRequestTick)
                + " lastPathAge=" + (lastPathAvailableTick < 0L ? -1L : currentTick - lastPathAvailableTick)
                + " movementDecision=" + movementDecision
                + " pathJumpAssist=" + pathJumpAssist
                + " pathJumpCount=" + pathJumpCount
                + " pathStepSafety=" + pathStepSafety
                + " lastStableGround=" + describeLocation(lastStableGroundLocation)
                + " ticksSinceStable=" + (lastStableGroundTick < 0L ? -1L : currentTick - lastStableGroundTick)
                + " fallOrigin=" + describeLocation(fallOriginLocation)
                + " fallOriginDecision=" + fallOriginDecision
                + " fallOriginPathSafety=" + fallOriginPathSafety
                + " controlledLanding=" + describeLocation(controlledLandingLocation)
                + " controlledLandingDrop=" + controlledLandingDrop
                + " controlledLandingTicks=" + controlledLandingTicks
                + " controlledLandingSupportSamples=" + getLandingSupportSamples(controlledLandingLocation)
                + " localStep=" + describeLocation(localStepDestination)
                + " localStepTicks=" + localStepTicks
                + " localStepReason=" + localStepReason
                + " recentLocalSteps=" + recentLocalStepBlocks.size()
                + " movementLockTicks=" + movementLockTicks
                + " tapReleaseTicks=" + tapReleaseTicks
                + " tapResumeTicks=" + tapResumeTicks
                + " selectedSlot=" + bot.getBotInventory().getSelectedHotbarSlot()
                + " selectedInventoryItem=" + describeItem(selectedItem)
                + " displayedHeldItem=" + describeItem(displayedItem)
                + " heldItemMismatch=" + !sameItem(selectedItem, displayedItem)
                + " buildingBlocks=" + bot.getBotInventory().count(getConfiguredBuildMaterial()));
        AllianceBotsPlugin.getInstance().getLogger().info("debug-path " + bot.getNPC().getName()
                + " navigatorPaused=" + navigator.isPaused()
                + " requestedPathfinder=" + movementController.isUsingPathfinder()
                + " locationTarget=" + movementController.isUsingLocationTarget()
                + " useNewPathfinder=" + navigator.getLocalParameters().useNewPathfinder()
                + " targetType=" + navigator.getTargetType()
                + " strategy=" + (strategy == null ? "none" : strategy.getClass().getSimpleName())
                + " cancelReason=" + (strategy == null ? "none" : strategy.getCancelReason())
                + " navigatorTarget=" + describeLocation(navigator.getTargetAsLocation())
                + " currentDestination=" + describeLocation(getCurrentNavigationDestination())
                + " path=" + describePath(strategy, player.getLocation())
                + " navReason=" + movementController.getLastNavigationReason()
                + " repathCount=" + movementController.getRepathCount()
                + " retargetCooldown=" + movementController.getRetargetCooldown()
                + " terrain=" + describeTerrain(player, target));
        AllianceBotsPlugin.getInstance().getLogger().info("debug-diagnosis " + bot.getNPC().getName()
                + " build=" + AllianceBotsPlugin.BUILD_REVISION
                + " diagnosis=" + diagnoseMovement(player, target, strategy)
                + " exactLocation=" + describeExactLocation(player.getLocation())
                + " blockFraction=" + describeBlockFraction(player.getLocation())
                + " supportMap=" + describeSupportMap(player)
                + " supportDirection=" + describeVector(getSupportCentroidDirection(player))
                + " verticalColumn=" + describeVerticalColumn(player.getLocation())
                + " detourScan=" + describeDetourScan(player, target)
                + " neighborScan=" + describeNeighborScan(player, target));
    }

    private String describePath(PathStrategy strategy, Location current) {
        if (strategy == null) {
            return "none";
        }
        try {
            Iterable<Vector> path = strategy.getPath();
            if (path == null) {
                return "none";
            }
            List<Vector> nodes = new ArrayList<Vector>();
            for (Vector node : path) {
                if (node == null) {
                    continue;
                }
                nodes.add(node.clone());
                if (nodes.size() >= 256) {
                    break;
                }
            }
            if (nodes.isEmpty()) {
                return "empty";
            }
            int nearest = 0;
            double nearestDistance = Double.MAX_VALUE;
            Vector currentVector = current == null ? null : current.toVector();
            if (currentVector != null) {
                for (int index = 0; index < nodes.size(); index++) {
                    double distance = nodes.get(index).distanceSquared(currentVector);
                    if (distance < nearestDistance) {
                        nearestDistance = distance;
                        nearest = index;
                    }
                }
            }
            StringBuilder nearby = new StringBuilder();
            int lastNearby = Math.min(nodes.size(), nearest + 4);
            for (int index = nearest; index < lastNearby; index++) {
                if (nearby.length() > 0) {
                    nearby.append('|');
                }
                nearby.append(index).append(':').append(describeVector(nodes.get(index)));
            }
            return nodes.size() + "[nearest=" + nearest
                    + ",nodes=" + nearby
                    + ",end=" + describeVector(nodes.get(nodes.size() - 1)) + "]";
        } catch (RuntimeException exception) {
            return "error:" + exception.getClass().getSimpleName();
        }
    }

    private String describeTerrain(Player player, Player target) {
        if (player == null || target == null) {
            return "unknown";
        }
        Location location = player.getLocation();
        Block feet = location.getBlock();
        Block ground = feet.getRelative(0, -1, 0);
        Vector toward = horizontalDirection(location, target.getLocation());
        Block front = toward == null ? feet : location.clone().add(toward.multiply(0.75D)).getBlock();
        return "feet:" + feet.getType()
                + ",ground:" + ground.getType()
                + ",front:" + front.getType()
                + ",rawOnGround:" + player.isOnGround()
                + ",supportSamples:" + getSupportSampleCount(player)
                + ",stableSupport:" + hasStableSupport(player)
                + ",unsafeDirect:" + requiresSafeRoute(player, target);
    }

    private String diagnoseMovement(Player player, Player target, PathStrategy strategy) {
        if (player == null || target == null) {
            return "NO_PLAYER_OR_TARGET";
        }
        StringBuilder diagnosis = new StringBuilder();
        int supportSamples = getSupportSampleCount(player);
        boolean stableSupport = hasStableSupport(player);
        if (!player.isOnGround() && !stableSupport && supportSamples > 0) {
            appendDiagnosis(diagnosis, "EDGE_CLING");
        }
        if (!player.isOnGround() && supportSamples == 0
                && Math.abs(player.getVelocity().getY()) < 0.02D) {
            appendDiagnosis(diagnosis, "AIRBORNE_ZERO_Y_NO_SUPPORT");
        }
        double horizontal = horizontalDistance(player.getLocation(), target.getLocation());
        double yDelta = target.getLocation().getY() - player.getLocation().getY();
        if ("empty-path-safe-hold".equals(movementDecision)) {
            appendDiagnosis(diagnosis, Math.abs(horizontal) < 0.75D && Math.abs(yDelta) > 1.35D
                    ? "VERTICAL_TARGET_EMPTY_PATH" : "EMPTY_PATH_NO_SAFE_DETOUR");
        }
        if (strategy == null && movementController.isUsingPathfinder()) {
            appendDiagnosis(diagnosis, "PATH_REQUEST_WITHOUT_STRATEGY");
        } else if (strategy != null && !hasPathNodes(strategy)) {
            appendDiagnosis(diagnosis, "PATH_STRATEGY_EMPTY");
        }
        if (isActivelyFalling(player)) {
            appendDiagnosis(diagnosis, "ACTIVE_FALL");
        }
        if (stuckDetector.getNoProgressTicks() > 0) {
            appendDiagnosis(diagnosis, "NO_TARGET_PROGRESS_" + stuckDetector.getNoProgressTicks());
        }
        return diagnosis.length() == 0 ? "OK" : diagnosis.toString();
    }

    private void appendDiagnosis(StringBuilder diagnosis, String value) {
        if (diagnosis.length() > 0) {
            diagnosis.append('+');
        }
        diagnosis.append(value);
    }

    private boolean hasPathNodes(PathStrategy strategy) {
        if (strategy == null) {
            return false;
        }
        try {
            Iterable<Vector> path = strategy.getPath();
            if (path == null) {
                return false;
            }
            for (Vector node : path) {
                if (node != null) {
                    return true;
                }
            }
        } catch (RuntimeException ignored) {
            return false;
        }
        return false;
    }

    private String describeExactLocation(Location location) {
        if (location == null) {
            return "none";
        }
        return String.format(java.util.Locale.US, "%.3f,%.3f,%.3f",
                location.getX(), location.getY(), location.getZ());
    }

    private String describeBlockFraction(Location location) {
        if (location == null) {
            return "none";
        }
        return String.format(java.util.Locale.US, "%.3f,%.3f,%.3f",
                location.getX() - Math.floor(location.getX()),
                location.getY() - Math.floor(location.getY()),
                location.getZ() - Math.floor(location.getZ()));
    }

    private String describeSupportMap(Player player) {
        if (player == null) {
            return "none";
        }
        StringBuilder map = new StringBuilder();
        double[] offsets = new double[] {-0.28D, 0.0D, 0.28D};
        for (double z : offsets) {
            if (map.length() > 0) {
                map.append('/');
            }
            for (double x : offsets) {
                Location sample = player.getLocation().clone().add(x, -0.08D, z);
                if (isValidSupportSample(player, sample)) {
                    map.append('S');
                } else if (isSupportBlock(sample.getBlock().getType())) {
                    map.append('W');
                } else {
                    map.append('.');
                }
            }
        }
        return map.toString();
    }

    private Vector getSupportCentroidDirection(Player player) {
        if (player == null) {
            return null;
        }
        double sumX = 0.0D;
        double sumZ = 0.0D;
        int samples = 0;
        double[] offsets = new double[] {-0.28D, 0.0D, 0.28D};
        for (double x : offsets) {
            for (double z : offsets) {
                Location sample = player.getLocation().clone().add(x, -0.08D, z);
                if (!isValidSupportSample(player, sample)) {
                    continue;
                }
                Block block = sample.getBlock();
                sumX += block.getX() + 0.5D;
                sumZ += block.getZ() + 0.5D;
                samples++;
            }
        }
        if (samples <= 0) {
            return null;
        }
        Vector direction = new Vector(sumX / samples - player.getLocation().getX(), 0.0D,
                sumZ / samples - player.getLocation().getZ());
        return direction.lengthSquared() < 0.0001D ? null : direction.normalize();
    }

    private String describeVerticalColumn(Location location) {
        if (location == null || location.getWorld() == null) {
            return "none";
        }
        StringBuilder column = new StringBuilder();
        Block center = location.getBlock();
        for (int y = 2; y >= -3; y--) {
            if (column.length() > 0) {
                column.append('|');
            }
            column.append(y >= 0 ? "+" : "").append(y).append(':')
                    .append(center.getRelative(0, y, 0).getType());
        }
        return column.toString();
    }

    private String describeDetourScan(Player player, Player target) {
        if (player == null || target == null) {
            return "none";
        }
        Vector forward = horizontalDirection(player.getLocation(), target.getLocation());
        if (forward == null) {
            return "no-horizontal-target";
        }
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        double preview = plugin == null ? 1.05D : Math.max(0.70D, plugin.getConfig()
                .getDouble("fight.navigation.safety.edge-detour-distance", 1.05D));
        int safe = 0;
        int blocked = 0;
        int noLanding = 0;
        int weakFootprint = 0;
        int corridorRejected = 0;
        for (int index = 0; index < 16; index++) {
            double angle = Math.PI * 2.0D * index / 16.0D;
            double cos = Math.cos(angle);
            double sin = Math.sin(angle);
            Vector candidate = new Vector(
                    forward.getX() * cos - forward.getZ() * sin,
                    0.0D,
                    forward.getX() * sin + forward.getZ() * cos).normalize();
            if (hasSafeDetourPath(player, candidate)) {
                safe++;
                continue;
            }
            Location endpoint = player.getLocation().clone().add(candidate.multiply(preview));
            Block feet = endpoint.getBlock();
            if (isPathBlockingMaterial(feet.getType())
                    || isPathBlockingMaterial(feet.getRelative(0, 1, 0).getType())) {
                blocked++;
            } else if (findSafeLandingDrop(endpoint, getControlledDropBlocks(), false) < 0) {
                noLanding++;
            } else if (findSafeLandingDrop(endpoint, getControlledDropBlocks(), true) < 0) {
                weakFootprint++;
            } else {
                corridorRejected++;
            }
        }
        return "safe:" + safe + ",blocked:" + blocked + ",noLanding:" + noLanding
                + ",weakFootprint:" + weakFootprint + ",corridorRejected:" + corridorRejected;
    }

    private String describeNeighborScan(Player player, Player target) {
        LocalStepCandidate candidate = findBestLocalStep(player, target);
        if (candidate == null) {
            return "none";
        }
        return "recenterNeeded:" + needsLocalRecentering(player)
                + ",best:" + describeLocation(candidate.location)
                + ",score:" + String.format(java.util.Locale.US, "%.2f", candidate.score)
                + ",drop:" + candidate.drop
                + ",recent:" + recentLocalStepBlocks.contains(blockKey(candidate.location));
    }

    private boolean startLocalStep(Player player, Player target, String reason) {
        if (player == null || target == null || localStepDestination != null) {
            return false;
        }
        LocalStepCandidate candidate = findBestLocalStep(player, target);
        if (candidate == null) {
            return false;
        }
        localStepDestination = candidate.location.clone();
        localStepTicks = Math.max(8, AllianceBotsPlugin.getInstance().getConfig()
                .getInt("fight.navigation.navigator.local-step-timeout-ticks", 24));
        localStepReason = reason == null ? "local-step" : reason;
        rememberLocalStep(player.getLocation());
        if (candidate.drop > 0) {
            controlledLandingLocation = candidate.location.clone();
            controlledLandingDrop = candidate.drop;
            controlledLandingTicks = Math.max(controlledLandingTicks, 12);
        }
        return continueLocalStep(player);
    }

    private boolean continueLocalStep(Player player) {
        if (player == null || localStepDestination == null || localStepTicks <= 0
                || localStepDestination.getWorld() == null
                || !localStepDestination.getWorld().equals(player.getWorld())) {
            return false;
        }
        boolean stepable = isStepableLandingTerrain(localStepDestination);
        if (!isSafeLandingLocation(localStepDestination)
                || (!stepable && !hasStableLandingFootprint(localStepDestination))) {
            clearLocalStep("destination-invalid");
            return false;
        }
        Vector direction = localStepDestination.toVector().subtract(player.getLocation().toVector());
        direction.setY(0.0D);
        if (direction.lengthSquared() <= 0.04D) {
            rememberLocalStep(localStepDestination);
            dampUnsafeHorizontalVelocity(player);
            clearLocalStep("reached");
            movementDecision = "local-step-complete";
            return false;
        }
        double speed = AllianceBotsPlugin.getInstance().getConfig()
                .getDouble("fight.navigation.navigator.local-step-speed", 0.16D);
        movementController.applyManual(player, new MovementIntent(direction, speed, true, false, false,
                MovementPriority.CHASE));
        movementDecision = "empty-path-local-step-active";
        return true;
    }

    private LocalStepCandidate findBestLocalStep(Player player, Player target) {
        if (player == null || target == null || !player.getWorld().equals(target.getWorld())) {
            return null;
        }
        Location origin = player.getLocation();
        double currentTargetDistance = horizontalDistance(origin, target.getLocation());
        boolean recenterNeeded = needsLocalRecentering(player);
        LocalStepCandidate best = null;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                boolean recenter = dx == 0 && dz == 0;
                if (recenter && !recenterNeeded) {
                    continue;
                }
                Location candidate = new Location(player.getWorld(),
                        origin.getBlockX() + dx + 0.5D,
                        origin.getY(),
                        origin.getBlockZ() + dz + 0.5D);
                if (recenter && horizontalDistance(origin, candidate) <= 0.20D) {
                    continue;
                }
                boolean stepable = isStepableLandingTerrain(candidate);
                int drop = findSafeLandingDrop(candidate, getControlledDropBlocks(), !stepable);
                if (drop < 0) {
                    continue;
                }
                Location landing = drop == 0 ? candidate : candidate.clone().subtract(0.0D, drop, 0.0D);
                if (!hasSafeLocalStepCorridor(player, landing)) {
                    continue;
                }
                if (dx != 0 && dz != 0 && !hasConnectedDiagonalStep(player, dx, dz)) {
                    continue;
                }
                double targetProgress = currentTargetDistance
                        - horizontalDistance(landing, target.getLocation());
                double score = targetProgress * 2.0D + (recenter ? 1.75D : 0.0D);
                if (target.getLocation().getY() < origin.getY() - 0.5D) {
                    score += drop * 0.60D;
                } else {
                    score -= drop * 0.30D;
                }
                if (!recenter && recentLocalStepBlocks.contains(blockKey(landing))) {
                    score -= 2.50D;
                }
                if (dx == 0 || dz == 0) {
                    score += 0.10D;
                }
                if (best == null || score > best.score) {
                    best = new LocalStepCandidate(landing, drop, score);
                }
            }
        }
        return best;
    }

    private boolean needsLocalRecentering(Player player) {
        if (player == null) {
            return false;
        }
        return !hasStableSupport(player)
                || getLandingSupportSamples(player.getLocation()) < getMinimumLandingSupportSamples();
    }

    private boolean hasSafeLocalStepCorridor(Player player, Location landing) {
        Vector horizontal = landing.toVector().subtract(player.getLocation().toVector());
        horizontal.setY(0.0D);
        double distance = horizontal.length();
        if (distance < 0.0001D) {
            return true;
        }
        Vector direction = horizontal.normalize();
        double[] samples = new double[] {distance * 0.25D, distance * 0.50D, distance * 0.75D};
        for (double sampleDistance : samples) {
            Location sample = player.getLocation().clone().add(direction.clone().multiply(sampleDistance));
            if (findSafeLandingDrop(sample, getControlledDropBlocks(), false) < 0) {
                return false;
            }
        }
        return true;
    }

    private boolean hasConnectedDiagonalStep(Player player, int dx, int dz) {
        Location origin = player.getLocation();
        Location xStep = new Location(player.getWorld(), origin.getBlockX() + dx + 0.5D,
                origin.getY(), origin.getBlockZ() + 0.5D);
        Location zStep = new Location(player.getWorld(), origin.getBlockX() + 0.5D,
                origin.getY(), origin.getBlockZ() + dz + 0.5D);
        return findSafeLandingDrop(xStep, getControlledDropBlocks(), false) >= 0
                || findSafeLandingDrop(zStep, getControlledDropBlocks(), false) >= 0;
    }

    private void rememberLocalStep(Location location) {
        if (location == null) {
            return;
        }
        String key = blockKey(location);
        recentLocalStepBlocks.remove(key);
        recentLocalStepBlocks.add(key);
        int maximum = Math.max(4, AllianceBotsPlugin.getInstance().getConfig()
                .getInt("fight.navigation.navigator.local-step-recent-memory", 16));
        while (recentLocalStepBlocks.size() > maximum) {
            recentLocalStepBlocks.remove(0);
        }
    }

    private String blockKey(Location location) {
        if (location == null || location.getWorld() == null) {
            return "none";
        }
        return location.getWorld().getName() + ':' + location.getBlockX() + ':'
                + location.getBlockY() + ':' + location.getBlockZ();
    }

    private void clearLocalStep(String reason) {
        localStepDestination = null;
        localStepTicks = 0;
        localStepReason = reason == null ? "none" : reason;
    }

    private boolean hasNavigatorPathNodes() {
        if (bot.getNPC() == null || !bot.getNPC().isSpawned()) {
            return false;
        }
        PathStrategy strategy = bot.getNPC().getNavigator().getPathStrategy();
        if (strategy == null) {
            return false;
        }
        try {
            Iterable<Vector> path = strategy.getPath();
            if (path == null) {
                return false;
            }
            for (Vector node : path) {
                if (node != null) {
                    return true;
                }
            }
        } catch (RuntimeException ignored) {
            return false;
        }
        return false;
    }

    private String describeLocation(Location location) {
        if (location == null) {
            return "none";
        }
        return String.format(java.util.Locale.US, "%.1f,%.1f,%.1f",
                location.getX(), location.getY(), location.getZ());
    }

    private String describeVector(Vector vector) {
        if (vector == null) {
            return "none";
        }
        return String.format(java.util.Locale.US, "%.1f,%.1f,%.1f",
                vector.getX(), vector.getY(), vector.getZ());
    }

    private String describeItem(ItemStack item) {
        return item == null || item.getType() == Material.AIR || item.getAmount() <= 0
                ? "AIR" : item.getType() + "x" + item.getAmount();
    }

    private boolean sameItem(ItemStack first, ItemStack second) {
        boolean firstEmpty = first == null || first.getType() == Material.AIR || first.getAmount() <= 0;
        boolean secondEmpty = second == null || second.getType() == Material.AIR || second.getAmount() <= 0;
        if (firstEmpty || secondEmpty) {
            return firstEmpty == secondEmpty;
        }
        return first.getType() == second.getType() && first.getAmount() == second.getAmount()
                && first.getDurability() == second.getDurability();
    }

    private void applyStrafe(Player target) {
        Entity entity = bot.getNPC().getEntity();
        if (entity == null || !AllianceBotsPlugin.getInstance().getConfig().getBoolean("fight.strafe.enabled", true)) {
            return;
        }
        if (entity instanceof Player && !((Player) entity).isOnGround()) {
            return;
        }
        double maximumYDifference = AllianceBotsPlugin.getInstance().getConfig()
                .getDouble("fight.strafe.maximum-target-y-difference", 0.75D);
        if (Math.abs(target.getLocation().getY() - entity.getLocation().getY()) > maximumYDifference) {
            return;
        }
        if (strafeTicks-- <= 0) {
            strafeDirection = random.nextBoolean() ? 1 : -1;
            int min = AllianceBotsPlugin.getInstance().getConfig().getInt("fight.strafe.minimum-duration-ticks", 8);
            int max = AllianceBotsPlugin.getInstance().getConfig().getInt("fight.strafe.maximum-duration-ticks", 24);
            strafeTicks = min + random.nextInt(Math.max(1, max - min + 1));
        }
        Vector toTarget = target.getLocation().toVector().subtract(entity.getLocation().toVector());
        toTarget.setY(0.0);
        if (toTarget.lengthSquared() < 0.0001) {
            return;
        }
        Vector side = new Vector(-toTarget.getZ(), 0.0, toTarget.getX()).normalize().multiply(strafeDirection);
        if (!(entity instanceof Player) || !hasSafeStrafePath((Player) entity, side)) {
            strafeDirection *= -1;
            side.multiply(-1.0D);
            if (!(entity instanceof Player) || !hasSafeStrafePath((Player) entity, side)) {
                strafeTicks = 0;
                dampUnsafeHorizontalVelocity(entity);
                return;
            }
        }
        double speed = Math.min(AllianceBotsPlugin.getInstance().getConfig()
                .getDouble("fight.strafe.speed-multiplier", 0.11), 0.11D);
        movementController.applyManual(entity, new MovementIntent(side, speed, true, false, false,
                MovementPriority.COMBAT_MOVEMENT));
    }

    private boolean hasSafeStrafePath(Player player, Vector direction) {
        if (player == null || direction == null || direction.lengthSquared() < 0.0001D) {
            return false;
        }
        Vector normalized = direction.clone().normalize();
        double[] samples = new double[] {0.35D, 0.70D, 1.05D};
        for (double distance : samples) {
            Location candidate = player.getLocation().clone().add(normalized.clone().multiply(distance));
            Block feet = candidate.getBlock();
            if (!isSafeGround(candidate) || isPathBlockingBlock(feet)
                    || isPathBlockingBlock(feet.getRelative(0, 1, 0))) {
                return false;
            }
        }
        return true;
    }

    private void dampUnsafeHorizontalVelocity(Entity entity) {
        if (entity == null) {
            return;
        }
        Vector velocity = entity.getVelocity();
        velocity.setX(velocity.getX() * 0.20D);
        velocity.setZ(velocity.getZ() * 0.20D);
        entity.setVelocity(velocity);
    }

    private boolean applyAirborneEdgeSafety(Player player) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (player == null || plugin == null
                || !plugin.getConfig().getBoolean("fight.navigation.safety.airborne-recovery-enabled", true)) {
            return false;
        }
        if (applyEdgeClingRecovery(player)) {
            return true;
        }
        if ("safe-stepable".equals(fallOriginPathSafety)) {
            return false;
        }
        if (controlledLandingLocation != null && controlledLandingTicks > 0
                && controlledLandingLocation.getWorld().equals(player.getWorld())
                && player.getLocation().getY() >= controlledLandingLocation.getY() - 0.35D) {
            double speed = plugin.getConfig()
                    .getDouble("fight.navigation.safety.controlled-descent-air-speed", 0.14D);
            steerAirborneHorizontally(player, controlledLandingLocation, speed);
            movementDecision = "airborne-controlled-descent";
            return true;
        }
        int recoveryTicks = Math.max(1, plugin.getConfig()
                .getInt("fight.navigation.safety.airborne-recovery-ticks", 8));
        double maximumRecoveryDrop = Math.max(0.25D, plugin.getConfig()
                .getDouble("fight.navigation.safety.airborne-recovery-maximum-drop", 1.25D));
        if (lastStableGroundLocation == null || lastStableGroundTick < 0L
                || currentTick - lastStableGroundTick > recoveryTicks
                || !lastStableGroundLocation.getWorld().equals(player.getWorld())
                || lastStableGroundLocation.getY() - player.getLocation().getY() > maximumRecoveryDrop
                || horizontalDistance(lastStableGroundLocation, player.getLocation()) > 1.75D) {
            return false;
        }
        double speed = plugin.getConfig()
                .getDouble("fight.navigation.safety.airborne-recovery-speed", 0.16D);
        steerAirborneHorizontally(player, lastStableGroundLocation, speed);
        movementDecision = "airborne-edge-recovery";
        return true;
    }

    private boolean applyEdgeClingRecovery(Player player) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (player == null || plugin == null || player.isOnGround() || hasStableSupport(player)
                || !plugin.getConfig().getBoolean(
                        "fight.navigation.safety.edge-cling-recovery-enabled", true)) {
            return false;
        }
        int supportSamples = getSupportSampleCount(player);
        if (supportSamples <= 0 || supportSamples >= 5) {
            return false;
        }
        Vector direction = getSupportCentroidDirection(player);
        if (direction == null || direction.lengthSquared() < 0.0001D) {
            return false;
        }
        double speed = plugin.getConfig()
                .getDouble("fight.navigation.safety.edge-cling-recovery-speed", 0.12D);
        movementController.applyManual(player, new MovementIntent(direction, speed, true, false, false,
                MovementPriority.PARKOUR));
        movementDecision = "edge-cling-recovery";
        lastActionFailure = "edge-cling";
        return true;
    }

    private void steerAirborneHorizontally(Player player, Location destination, double speed) {
        Vector direction = destination.toVector().subtract(player.getLocation().toVector());
        direction.setY(0.0D);
        if (direction.lengthSquared() < 0.01D) {
            Vector velocity = player.getVelocity();
            velocity.setX(velocity.getX() * 0.35D);
            velocity.setZ(velocity.getZ() * 0.35D);
            player.setVelocity(velocity);
            return;
        }
        movementController.applyManual(player, new MovementIntent(direction, speed, true, false, false,
                MovementPriority.PARKOUR));
    }

    private void maybeJump(Entity entity, Player target, double distance) {
        if (!(entity instanceof Player) || !AllianceBotsPlugin.getInstance().getConfig().getBoolean("fight.jump.enabled", true)) {
            return;
        }
        Player player = (Player) entity;
        if (!player.isOnGround()) {
            return;
        }
        if (tryObstacleJump(player, target)) {
            return;
        }
        if (jumpCooldown > 0) {
            return;
        }
        double chance = AllianceBotsPlugin.getInstance().getConfig().getDouble("fight.jump.combat-jump-chance", 0.04);
        boolean obstacle = hasOneBlockObstacle(entity, target);
        boolean safeCombatJump = distance <= bot.getSettings().getSwingRange()
                && random.nextDouble() < chance
                && hasSafeLandingAhead(player, target, 1);
        if ((obstacle && hasSafeLandingAhead(player, target, 1)) || safeCombatJump) {
            Vector velocity = entity.getVelocity();
            velocity.setY(0.42D);
            if (obstacle) {
                Vector direction = target.getLocation().toVector().subtract(entity.getLocation().toVector());
                lockMovement(direction, AllianceBotsPlugin.getInstance().getConfig()
                        .getInt("fight.navigation.obstacle-jump.landing-timeout-ticks", 20));
            }
            entity.setVelocity(velocity);
            jumpCooldown = AllianceBotsPlugin.getInstance().getConfig().getInt("fight.jump.cooldown-ticks", 12);
        }
    }

    private boolean tryObstacleJump(Player player, Player target) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (player == null || target == null || plugin == null
                || !plugin.getConfig().getBoolean("fight.navigation.obstacle-jump.enabled", true)
                || !player.getWorld().equals(target.getWorld())) {
            return false;
        }
        Vector direction = horizontalDirection(player.getLocation(), target.getLocation());
        if (direction == null) {
            return false;
        }
        Block obstacle = player.getLocation().clone().add(direction.clone().multiply(0.75D)).getBlock();
        if (!isPathBlockingMaterial(obstacle.getType()) || isStepableMaterial(obstacle.getType())) {
            return false;
        }
        Block landingFeet = obstacle.getRelative(0, 1, 0);
        Block landingHead = obstacle.getRelative(0, 2, 0);
        if (landingFeet.getType().isSolid() || landingHead.getType().isSolid()) {
            return false;
        }

        Vector velocity = player.getVelocity();
        double horizontalSpeed = plugin.getConfig()
                .getDouble("fight.navigation.obstacle-jump.horizontal-speed", 0.32D);
        Vector horizontal = direction.clone().normalize().multiply(horizontalSpeed);
        velocity.setX(horizontal.getX());
        velocity.setZ(horizontal.getZ());
        velocity.setY(Math.max(velocity.getY(), plugin.getConfig()
                .getDouble("fight.navigation.obstacle-jump.jump-velocity", 0.42D)));
        player.setVelocity(velocity);

        int airTicks = Math.min(8, Math.max(2, plugin.getConfig()
                .getInt("fight.navigation.obstacle-jump.landing-timeout-ticks", 8)));
        lockMovement(direction, airTicks);
        jumpCooldown = Math.max(1, plugin.getConfig().getInt("fight.jump.cooldown-ticks", 12));
        movementDecision = "obstacle-jump";
        return true;
    }

    private boolean tryPathObstacleJump(Player player) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (player == null || plugin == null || jumpCooldown > 0 || !isGrounded(player)
                || !plugin.getConfig().getBoolean("fight.navigation.obstacle-jump.enabled", true)) {
            return false;
        }
        Vector direction = getNavigatorPathDirection(player);
        if (direction == null) {
            pathJumpAssist = "no-forward-node";
            return false;
        }
        double checkDistance = plugin.getConfig()
                .getDouble("fight.navigation.obstacle-jump.path-check-distance", 0.75D);
        Block obstacle = player.getLocation().clone()
                .add(direction.clone().normalize().multiply(checkDistance)).getBlock();
        if (!isPathBlockingMaterial(obstacle.getType()) || isStepableMaterial(obstacle.getType())) {
            pathJumpAssist = "clear:" + obstacle.getType();
            return false;
        }
        Block landingFeet = obstacle.getRelative(0, 1, 0);
        Block landingHead = obstacle.getRelative(0, 2, 0);
        if (isPathBlockingMaterial(landingFeet.getType()) || isPathBlockingMaterial(landingHead.getType())) {
            pathJumpAssist = "blocked-above:" + landingFeet.getType() + "/" + landingHead.getType();
            return false;
        }

        Vector velocity = player.getVelocity();
        double horizontalSpeed = plugin.getConfig()
                .getDouble("fight.navigation.obstacle-jump.horizontal-speed", 0.32D);
        Vector horizontal = direction.clone().normalize().multiply(horizontalSpeed);
        velocity.setX(horizontal.getX());
        velocity.setZ(horizontal.getZ());
        velocity.setY(Math.max(velocity.getY(), plugin.getConfig()
                .getDouble("fight.navigation.obstacle-jump.jump-velocity", 0.42D)));
        player.setVelocity(velocity);
        jumpCooldown = Math.max(1, plugin.getConfig().getInt("fight.jump.cooldown-ticks", 12));
        pathJumpCount++;
        pathJumpAssist = "jump:" + obstacle.getType() + "@"
                + obstacle.getX() + "," + obstacle.getY() + "," + obstacle.getZ();
        movementDecision = "path-obstacle-jump";
        return true;
    }

    private Vector getNavigatorPathDirection(Player player) {
        if (player == null || bot.getNPC() == null || !bot.getNPC().isSpawned()) {
            return null;
        }
        PathStrategy strategy = bot.getNPC().getNavigator().getPathStrategy();
        if (strategy == null) {
            return null;
        }
        try {
            Iterable<Vector> path = strategy.getPath();
            if (path == null) {
                return null;
            }
            List<Vector> nodes = new ArrayList<Vector>();
            for (Vector node : path) {
                if (node != null) {
                    nodes.add(node.clone());
                }
                if (nodes.size() >= 256) {
                    break;
                }
            }
            if (nodes.isEmpty()) {
                return null;
            }
            Vector current = player.getLocation().toVector();
            int nearest = 0;
            double nearestDistance = Double.MAX_VALUE;
            for (int index = 0; index < nodes.size(); index++) {
                double distance = nodes.get(index).distanceSquared(current);
                if (distance < nearestDistance) {
                    nearestDistance = distance;
                    nearest = index;
                }
            }
            int candidate = nearest;
            Vector direction = nodes.get(candidate).clone().subtract(current);
            direction.setY(0.0D);
            if (direction.lengthSquared() < 0.36D && candidate + 1 < nodes.size()) {
                candidate++;
                direction = nodes.get(candidate).clone().subtract(current);
                direction.setY(0.0D);
            }
            if (direction.lengthSquared() < 0.0001D) {
                return null;
            }
            return direction.normalize();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private boolean requiresSafeRoute(Player player, Player target) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (player == null || target == null || plugin == null
                || !plugin.getConfig().getBoolean("fight.navigation.safety.avoid-unsafe-forward-path", true)
                || !player.isOnGround() || !player.getWorld().equals(target.getWorld())) {
            return false;
        }
        Vector direction = horizontalDirection(player.getLocation(), target.getLocation());
        if (direction == null) {
            return false;
        }
        double forwardDistance = plugin.getConfig()
                .getDouble("fight.navigation.safety.forward-check-distance", 1.05D);
        Location next = player.getLocation().clone().add(direction.multiply(forwardDistance));
        Block feet = next.getBlock();
        Block head = feet.getRelative(0, 1, 0);
        Block ground = feet.getRelative(0, -1, 0);
        // A wall is an obstacle to route around or mine, not a reason to freeze at the edge.
        if (isPathBlockingBlock(feet) || isPathBlockingBlock(head) || isSupportBlock(ground.getType())) {
            return false;
        }
        int maxSafeDrop = Math.max(0, plugin.getConfig()
                .getInt("fight.navigation.safety.maximum-safe-drop-blocks", 3));
        if (hasSafeDropLanding(next, maxSafeDrop)) {
            return false;
        }
        return true;
    }

    private boolean tryEdgeDetour(Player player, Player target) {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        if (player == null || target == null || plugin == null
                || !plugin.getConfig().getBoolean("fight.navigation.safety.edge-detour-enabled", true)) {
            return false;
        }
        Vector forward = horizontalDirection(player.getLocation(), target.getLocation());
        if (forward == null) {
            return false;
        }
        Vector best = null;
        if (edgeDetourTicks > 0 && edgeDetourDirection != null
                && hasSafeDetourPath(player, edgeDetourDirection)) {
            best = edgeDetourDirection.clone();
        } else {
            double bestScore = -Double.MAX_VALUE;
            int directionSamples = 16;
            double preview = Math.max(0.70D, plugin.getConfig()
                    .getDouble("fight.navigation.safety.edge-detour-distance", 1.05D));
            int maximumDrop = getControlledDropBlocks();
            for (int index = 0; index < directionSamples; index++) {
                double angle = Math.PI * 2.0D * index / directionSamples;
                double cos = Math.cos(angle);
                double sin = Math.sin(angle);
                Vector candidate = new Vector(
                        forward.getX() * cos - forward.getZ() * sin,
                        0.0D,
                        forward.getX() * sin + forward.getZ() * cos).normalize();
                if (!hasSafeDetourPath(player, candidate)) {
                    continue;
                }
                int landingDrop = findSafeLandingDrop(player.getLocation().clone()
                        .add(candidate.clone().multiply(preview)), maximumDrop);
                double continuity = lastEdgeDetourDirection == null ? 0.0D
                        : candidate.dot(lastEdgeDetourDirection);
                double descentPreference = target.getLocation().getY() < player.getLocation().getY() - 0.5D
                        ? Math.max(0, landingDrop) * 0.20D : -Math.max(0, landingDrop) * 0.20D;
                double score = candidate.dot(forward) * 2.0D + continuity * 0.45D + descentPreference;
                if (score > bestScore) {
                    bestScore = score;
                    best = candidate.clone();
                }
            }
        }
        if (best == null) {
            return false;
        }
        double speed = plugin.getConfig().getDouble("fight.navigation.safety.edge-avoid-speed", 0.18D);
        prepareControlledLanding(player.getLocation().clone().add(best.clone().multiply(Math.max(0.70D,
                plugin.getConfig().getDouble("fight.navigation.safety.edge-detour-distance", 1.05D)))),
                getControlledDropBlocks());
        movementController.applyManual(player, new MovementIntent(best, speed, true, false, false,
                MovementPriority.CHASE));
        edgeDetourDirection = best.clone();
        lastEdgeDetourDirection = best.clone();
        edgeDetourTicks = Math.max(edgeDetourTicks, Math.max(2, plugin.getConfig()
                .getInt("fight.navigation.safety.edge-detour-hold-ticks", 6)));
        return true;
    }

    private boolean continueEdgeDetour(Player player) {
        if (player == null || edgeDetourTicks <= 0 || edgeDetourDirection == null) {
            return false;
        }
        if (!hasSafeDetourPath(player, edgeDetourDirection)) {
            edgeDetourTicks = 0;
            edgeDetourDirection = null;
            return false;
        }
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        double speed = plugin == null ? 0.18D : plugin.getConfig()
                .getDouble("fight.navigation.safety.edge-avoid-speed", 0.18D);
        movementController.applyManual(player, new MovementIntent(edgeDetourDirection, speed, true, false, false,
                MovementPriority.CHASE));
        movementDecision = "edge-detour-active";
        return true;
    }

    private boolean hasSafeDetourPath(Player player, Vector direction) {
        if (player == null || direction == null || direction.lengthSquared() < 0.0001D) {
            return false;
        }
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        double preview = plugin == null ? 1.05D : Math.max(0.70D, plugin.getConfig()
                .getDouble("fight.navigation.safety.edge-detour-distance", 1.05D));
        Vector normalized = direction.clone().normalize();
        double[] samples = new double[] {preview * 0.35D, preview * 0.70D, preview};
        boolean reachedSupport = hasStableSupport(player);
        int maximumDrop = getControlledDropBlocks();
        for (int index = 0; index < samples.length; index++) {
            double distance = samples[index];
            Location candidate = player.getLocation().clone().add(normalized.clone().multiply(distance));
            Block feet = candidate.getBlock();
            Block head = feet.getRelative(0, 1, 0);
            if (isPathBlockingMaterial(feet.getType()) || isPathBlockingMaterial(head.getType())) {
                return false;
            }
            boolean finalSample = index == samples.length - 1;
            boolean supported = findSafeLandingDrop(candidate, maximumDrop, finalSample) >= 0;
            if (reachedSupport && !supported) {
                return false;
            }
            if (supported) {
                reachedSupport = true;
            }
            if (index == samples.length - 1 && !supported) {
                return false;
            }
        }
        return reachedSupport;
    }

    private boolean hasSafePathStep(Player player, Vector direction, boolean stepablePath) {
        if (player == null || direction == null || direction.lengthSquared() < 0.0001D) {
            return false;
        }
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        double preview = plugin == null ? 0.90D : Math.max(0.60D, plugin.getConfig()
                .getDouble("fight.navigation.safety.path-step-check-distance", 0.90D));
        Vector normalized = direction.clone().normalize();
        double[] samples = new double[] {preview * 0.35D, preview * 0.70D, preview};
        for (int index = 0; index < samples.length; index++) {
            double distance = samples[index];
            Location candidate = player.getLocation().clone().add(normalized.clone().multiply(distance));
            boolean requireStableFootprint = index == samples.length - 1 && !stepablePath;
            if (findSafeLandingDrop(candidate, getControlledDropBlocks(), requireStableFootprint) < 0) {
                return false;
            }
        }
        return true;
    }

    private boolean hasStepableTerrainAlongPath(Player player, Vector direction) {
        if (player == null || direction == null || direction.lengthSquared() < 0.0001D) {
            return false;
        }
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        double preview = plugin == null ? 0.90D : Math.max(0.60D, plugin.getConfig()
                .getDouble("fight.navigation.safety.path-step-check-distance", 0.90D));
        Vector normalized = direction.clone().normalize();
        double[] samples = new double[] {0.0D, preview * 0.50D, preview};
        for (double distance : samples) {
            Location sample = player.getLocation().clone().add(normalized.clone().multiply(distance));
            if (isStepableLandingTerrain(sample)) {
                return true;
            }
        }
        return false;
    }

    private int getControlledDropBlocks() {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        return plugin == null ? 1 : Math.max(0, plugin.getConfig()
                .getInt("fight.navigation.safety.maximum-controlled-drop-blocks", 1));
    }

    private int findSafeLandingDrop(Location location, int maximumDropBlocks) {
        return findSafeLandingDrop(location, maximumDropBlocks, false);
    }

    private int findSafeLandingDrop(Location location, int maximumDropBlocks, boolean requireStableFootprint) {
        if (location == null || location.getWorld() == null) {
            return -1;
        }
        for (int drop = 0; drop <= Math.max(0, maximumDropBlocks); drop++) {
            Location landing = drop == 0 ? location : location.clone().subtract(0.0D, drop, 0.0D);
            if (isSafeLandingLocation(landing)
                    && (!requireStableFootprint || hasStableLandingFootprint(landing))) {
                return drop;
            }
        }
        return -1;
    }

    private boolean hasStableLandingFootprint(Location landing) {
        if (landing == null || !isSafeLandingLocation(landing)) {
            return false;
        }
        return getLandingSupportSamples(landing) >= getMinimumLandingSupportSamples();
    }

    private int getMinimumLandingSupportSamples() {
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        return plugin == null ? 7 : Math.max(1, Math.min(9, plugin.getConfig()
                .getInt("fight.navigation.safety.minimum-landing-support-samples", 7)));
    }

    private int getLandingSupportSamples(Location landing) {
        if (landing == null || landing.getWorld() == null) {
            return 0;
        }
        int samples = 0;
        double[] offsets = new double[] {-0.24D, 0.0D, 0.24D};
        for (double x : offsets) {
            for (double z : offsets) {
                if (isSafeLandingLocation(landing.clone().add(x, 0.0D, z))) {
                    samples++;
                }
            }
        }
        return samples;
    }

    private void prepareControlledPathLanding(Player player, Vector direction) {
        if (player == null || direction == null || direction.lengthSquared() < 0.0001D) {
            clearControlledLanding();
            return;
        }
        AllianceBotsPlugin plugin = AllianceBotsPlugin.getInstance();
        double preview = plugin == null ? 0.90D : Math.max(0.60D, plugin.getConfig()
                .getDouble("fight.navigation.safety.path-step-check-distance", 0.90D));
        prepareControlledLanding(player.getLocation().clone()
                .add(direction.clone().normalize().multiply(preview)), getControlledDropBlocks());
    }

    private void prepareControlledLanding(Location candidate, int maximumDropBlocks) {
        int drop = findSafeLandingDrop(candidate, maximumDropBlocks, true);
        if (drop <= 0) {
            clearControlledLanding();
            return;
        }
        controlledLandingLocation = candidate.clone().subtract(0.0D, drop, 0.0D);
        controlledLandingDrop = drop;
        controlledLandingTicks = 12;
    }

    private void clearControlledLanding() {
        controlledLandingLocation = null;
        controlledLandingDrop = -1;
        controlledLandingTicks = 0;
    }

    private int findGapLandingDistance(Player player, Vector direction, int maxGapBlocks) {
        if (player == null || direction == null || direction.lengthSquared() < 0.0001D) {
            return -1;
        }
        boolean gapStarted = false;
        for (int distance = 1; distance <= maxGapBlocks + 1; distance++) {
            Location candidate = player.getLocation().clone().add(direction.clone().multiply(distance));
            if (isSafeLandingLocation(candidate)) {
                return gapStarted ? distance : -1;
            }
            gapStarted = true;
        }
        return -1;
    }

    private boolean hasSafeLandingAhead(Player player, Player target, int blocksAhead) {
        if (player == null || target == null || !player.getWorld().equals(target.getWorld())) {
            return false;
        }
        Vector direction = horizontalDirection(player.getLocation(), target.getLocation());
        if (direction == null) {
            return false;
        }
        int distance = Math.max(1, blocksAhead);
        return isSafeLandingLocation(player.getLocation().clone().add(direction.multiply(distance)));
    }

    private boolean isSafeLandingLocation(Location location) {
        if (location == null || location.getWorld() == null) {
            return false;
        }
        Block feet = location.getBlock();
        Block head = feet.getRelative(0, 1, 0);
        Block ground = feet.getRelative(0, -1, 0);
        return isSupportBlock(ground.getType())
                && !isPathBlockingMaterial(feet.getType())
                && !isPathBlockingMaterial(head.getType());
    }

    private boolean hasSafeDropLanding(Location location, int maximumDropBlocks) {
        if (location == null || maximumDropBlocks <= 0) {
            return false;
        }
        for (int drop = 1; drop <= maximumDropBlocks; drop++) {
            if (isSafeLandingLocation(location.clone().subtract(0.0D, drop, 0.0D))) {
                return true;
            }
        }
        return false;
    }

    private boolean isWallInDirection(Player player, Vector direction, double distance) {
        if (player == null || direction == null || direction.lengthSquared() < 0.0001D) {
            return false;
        }
        Vector horizontal = direction.clone();
        horizontal.setY(0.0D);
        if (horizontal.lengthSquared() < 0.0001D) {
            return false;
        }
        Location front = player.getLocation().clone().add(horizontal.normalize().multiply(distance));
        Block feet = front.getBlock();
        Block body = feet.getRelative(0, 1, 0);
        return isPathBlockingMaterial(feet.getType()) || isPathBlockingMaterial(body.getType());
    }

    private Vector horizontalDirection(Location from, Location to) {
        if (from == null || to == null || from.getWorld() == null || !from.getWorld().equals(to.getWorld())) {
            return null;
        }
        Vector direction = to.toVector().subtract(from.toVector());
        direction.setY(0.0D);
        if (direction.lengthSquared() < 0.0001D) {
            return null;
        }
        return direction.normalize();
    }

    private void lockMovement(Vector direction, int ticks) {
        if (direction == null) {
            return;
        }
        direction = direction.clone();
        direction.setY(0.0D);
        if (direction.lengthSquared() < 0.0001D) {
            return;
        }
        lockedMovementDirection = direction.normalize();
        movementLockTicks = Math.max(movementLockTicks, Math.max(1, ticks));
        stopNavigation();
    }

    private boolean hasOneBlockObstacle(Entity entity, Player target) {
        Vector direction = target.getLocation().toVector().subtract(entity.getLocation().toVector());
        direction.setY(0.0);
        if (direction.lengthSquared() < 0.0001) {
            return false;
        }
        Location front = entity.getLocation().clone().add(direction.normalize().multiply(0.75D));
        Material frontType = front.getBlock().getType();
        if (!isPathBlockingMaterial(frontType) || isStepableMaterial(frontType)) {
            return false;
        }
        return !front.clone().add(0.0, 1.0, 0.0).getBlock().getType().isSolid();
    }

    private boolean isSafeGround(Location location) {
        return isSupportBlock(location.clone().subtract(0.0, 0.08D, 0.0).getBlock().getType())
                || isSupportBlock(location.clone().subtract(0.0, 1.0D, 0.0).getBlock().getType());
    }

    private boolean isGrounded(Player player) {
        if (player == null) {
            return false;
        }
        if (player.isOnGround()) {
            return true;
        }
        return hasStableSupport(player);
    }

    private boolean hasStableSupport(Player player) {
        if (player == null) {
            return false;
        }
        Location location = player.getLocation();
        boolean centerSupport = isValidSupportSample(player,
                location.clone().subtract(0.0D, 0.08D, 0.0D));
        int supportSamples = getSupportSampleCount(player);
        return centerSupport || supportSamples >= 5
                || (player.isOnGround() && supportSamples >= 3 && hasStepableSupport(player));
    }

    private boolean hasStepableSupport(Player player) {
        return player != null && isStepableLandingTerrain(player.getLocation());
    }

    private boolean isStepableLandingTerrain(Location location) {
        if (location == null || location.getWorld() == null) {
            return false;
        }
        Block feet = location.getBlock();
        if (isStepableMaterial(feet.getType()) || isStepableMaterial(feet.getRelative(0, -1, 0).getType())) {
            return true;
        }
        double[] offsets = new double[] {-0.24D, 0.0D, 0.24D};
        for (double x : offsets) {
            for (double z : offsets) {
                Block sample = location.clone().add(x, -0.08D, z).getBlock();
                if (isStepableMaterial(sample.getType())
                        || isStepableMaterial(sample.getRelative(0, -1, 0).getType())) {
                    return true;
                }
            }
        }
        return false;
    }

    private int getSupportSampleCount(Player player) {
        if (player == null) {
            return 0;
        }
        int supportSamples = 0;
        double[] offsets = new double[] {-0.28D, 0.0D, 0.28D};
        for (double x : offsets) {
            for (double z : offsets) {
                Location sample = player.getLocation().clone().add(x, -0.08D, z);
                if (isValidSupportSample(player, sample)) {
                    supportSamples++;
                }
            }
        }
        return supportSamples;
    }

    private boolean isValidSupportSample(Player player, Location sample) {
        if (player == null || sample == null || sample.getWorld() == null) {
            return false;
        }
        Block block = sample.getBlock();
        if (!isSupportBlock(block.getType())) {
            return false;
        }
        if (isStepableMaterial(block.getType())) {
            return true;
        }
        // A full block only supports the player when its top is at or below
        // the feet. Blocks intersecting the side of the bounding box are walls.
        return block.getY() + 1.0D <= player.getLocation().getY() + 0.05D;
    }

    private boolean isActivelyFalling(Player player) {
        if (player == null || isGrounded(player)) {
            return false;
        }
        double cutoff = AllianceBotsPlugin.getInstance().getConfig()
                .getDouble("fight.navigation.safety.falling-velocity-cutoff", -0.16D);
        return player.getVelocity().getY() <= Math.min(-0.02D, cutoff);
    }

    private boolean isPathBlockingBlock(Block block) {
        return block != null && isPathBlockingMaterial(block.getType());
    }

    private boolean isPathBlockingMaterial(Material material) {
        return material != null && material != Material.AIR && material.isSolid() && !isStepableMaterial(material);
    }

    private boolean isSupportBlock(Material material) {
        return material != null && material != Material.AIR && (material.isSolid() || isStepableMaterial(material));
    }

    private boolean isStepableMaterial(Material material) {
        if (material == null) {
            return false;
        }
        String name = material.name();
        return name.contains("STEP")
                || name.contains("SLAB")
                || name.contains("STAIRS")
                || name.equals("CARPET")
                || name.equals("SNOW");
    }

    private static final class LocalStepCandidate {
        private final Location location;
        private final int drop;
        private final double score;

        private LocalStepCandidate(Location location, int drop, double score) {
            this.location = location;
            this.drop = drop;
            this.score = score;
        }
    }

    private void stopNavigation() {
        movementController.stopNavigator();
    }
}
