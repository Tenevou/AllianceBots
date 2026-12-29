package ru.alliancemc.alliancebots.bot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;

/** Bounded A* over loaded terrain. Gap edges require a clear jump arc. */
public final class RoutePlanner {
    private static final int[][] HORIZONTAL_DIRECTIONS = {
        { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 }
    };

    public Result plan(Location from, Location to, int searchRadius, int maxNodes,
            int maxSafeDrop, int waypointStep, double goalDistance, int maxGap) {
        if (from == null || to == null || from.getWorld() == null || !from.getWorld().equals(to.getWorld())) {
            return Result.empty();
        }
        World world = from.getWorld();
        Position start = findStandingPosition(world, from);
        if (start == null) {
            return Result.empty();
        }

        int radius = Math.max(8, searchRadius);
        int nodeLimit = Math.max(64, maxNodes);
        int safeDrop = Math.min(8, Math.max(0, maxSafeDrop));
        int verticalLimit = Math.max(8, Math.min(24, radius / 2));
        int goalX = to.getBlockX();
        int goalY = to.getBlockY();
        int goalZ = to.getBlockZ();

        PriorityQueue<Node> open = new PriorityQueue<Node>(64, new Comparator<Node>() {
            @Override
            public int compare(Node first, Node second) {
                return Double.compare(first.score, second.score);
            }
        });
        Map<Position, Double> bestCost = new HashMap<Position, Double>();
        Node first = new Node(start, null, 0.0D, heuristic(start, goalX, goalY, goalZ));
        open.add(first);
        bestCost.put(start, Double.valueOf(0.0D));

        int visited = 0;
        while (!open.isEmpty() && visited < nodeLimit) {
            Node current = open.poll();
            Double knownCost = bestCost.get(current.position);
            if (knownCost == null || current.cost > knownCost.doubleValue() + 0.0001D) {
                continue;
            }
            visited++;
            if (isGoal(current.position, to, goalDistance)) {
                return Result.of(buildWaypoints(world, current, Math.max(1, waypointStep)), visited);
            }

            for (int[] direction : HORIZONTAL_DIRECTIONS) {
                int nextX = current.position.x + direction[0];
                int nextZ = current.position.z + direction[1];
                if (horizontalDistanceSquared(nextX, nextZ, start.x, start.z) > radius * radius) {
                    continue;
                }
                for (int verticalOffset = 1; verticalOffset >= -safeDrop; verticalOffset--) {
                    int nextY = current.position.y + verticalOffset;
                    if (Math.abs(nextY - start.y) > verticalLimit) {
                        continue;
                    }
                    Position next = new Position(nextX, nextY, nextZ);
                    if (!canStandAt(world, next) || !clearStep(world, current.position, next)) {
                        continue;
                    }
                    double stepCost = verticalOffset > 0 ? 1.25D : verticalOffset < 0 ? 1.12D : 1.0D;
                    double nextCost = current.cost + stepCost;
                    Double previousCost = bestCost.get(next);
                    if (previousCost != null && previousCost.doubleValue() <= nextCost) {
                        break;
                    }
                    bestCost.put(next, Double.valueOf(nextCost));
                    open.add(new Node(next, current, nextCost,
                            nextCost + heuristic(next, goalX, goalY, goalZ)));
                    break;
                }
                if (maxGap <= 0 || !world.isChunkLoaded(nextX >> 4, nextZ >> 4)
                        || world.getBlockAt(nextX, current.position.y - 1, nextZ).getType() != Material.AIR) continue;
                for (int gap = 1; gap <= Math.min(2, maxGap); gap++) {
                    Position p = current.position;
                    Position landing = new Position(p.x + direction[0] * (gap + 1), p.y,
                            p.z + direction[1] * (gap + 1));
                    if (horizontalDistanceSquared(landing.x, landing.z, start.x, start.z) > radius * radius
                            || !canStandAt(world, landing) || !clearJump(world, p, landing)) continue;
                    double cost = current.cost + gap + 2.5D;
                    if (bestCost.getOrDefault(landing, Double.MAX_VALUE) <= cost) continue;
                    bestCost.put(landing, cost);
                    open.add(new Node(landing, current, cost, cost + heuristic(landing, goalX, goalY, goalZ)));
                }
            }
        }
        return Result.empty(visited);
    }

    private Position findStandingPosition(World world, Location location) {
        int baseY = location.getBlockY();
        for (int offset = 0; offset <= 3; offset++) {
            int below = baseY - offset;
            Position candidate = new Position(location.getBlockX(), below, location.getBlockZ());
            if (canStandAt(world, candidate)) {
                return candidate;
            }
            if (offset > 0) {
                Position above = new Position(location.getBlockX(), baseY + offset, location.getBlockZ());
                if (canStandAt(world, above)) {
                    return above;
                }
            }
        }
        return null;
    }

    boolean canStand(Location l) {
        return canStandAt(l.getWorld(), new Position(l.getBlockX(), l.getBlockY(), l.getBlockZ()));
    }

    boolean canJump(Location start, Location end) {
        return start.getWorld().equals(end.getWorld()) && canStand(start) && canStand(end)
                && clearJump(start.getWorld(), new Position(start.getBlockX(), start.getBlockY(), start.getBlockZ()),
                        new Position(end.getBlockX(), end.getBlockY(), end.getBlockZ()));
    }

    private boolean clearJump(World world, Position a, Position b) {
        int dx = Integer.signum(b.x - a.x), dz = Integer.signum(b.z - a.z);
        int length = Math.abs(b.x - a.x) + Math.abs(b.z - a.z);
        if (a.y != b.y || length < 2 || length > 3 || dx * dz != 0) return false;
        for (int i = 0; i <= length; i++) {
            int x = a.x + dx * i, z = a.z + dz * i;
            if (!world.isChunkLoaded(x >> 4, z >> 4)) return false;
            if (i > 0 && i < length && world.getBlockAt(x, a.y - 1, z).getType() != Material.AIR) return false;
            for (int y = a.y; y <= a.y + 3; y++) {
                if (world.getBlockAt(x, y, z).getType() != Material.AIR) return false;
            }
        }
        return true;
    }

    private boolean clearStep(World world, Position a, Position b) {
        if (b.y > a.y && world.getBlockAt(a.x, a.y + 2, a.z).getType() != Material.AIR) return false;
        for (int y = b.y + 2; y <= a.y + 1; y++) {
            if (world.getBlockAt(b.x, y, b.z).getType() != Material.AIR) return false;
        }
        return true;
    }

    private boolean canStandAt(World world, Position position) {
        if (position.y < 1 || position.y + 1 >= world.getMaxHeight()
                || !world.isChunkLoaded(position.x >> 4, position.z >> 4)) return false;
        Block feet = world.getBlockAt(position.x, position.y, position.z);
        Block head = world.getBlockAt(position.x, position.y + 1, position.z);
        Block ground = world.getBlockAt(position.x, position.y - 1, position.z);
        return !isBlocking(feet.getType()) && !isBlocking(head.getType())
                && !isHazard(head.getType()) && !isHazard(feet.getType()) && !isHazard(ground.getType())
                && isSupport(ground.getType());
    }

    private boolean isGoal(Position position, Location target, double goalDistance) {
        double x = position.x + 0.5D - target.getX();
        double z = position.z + 0.5D - target.getZ();
        return x * x + z * z <= goalDistance * goalDistance
                && Math.abs(position.y - target.getBlockY()) <= 1;
    }

    private List<Location> buildWaypoints(World world, Node goal, int step) {
        List<Position> path = new ArrayList<Position>();
        for (Node node = goal; node != null; node = node.previous) {
            path.add(node.position);
        }
        Collections.reverse(path);
        if (path.size() < 2) {
            return Collections.emptyList();
        }

        List<Location> waypoints = new ArrayList<Location>();
        int lastAdded = 0;
        for (int index = 1; index < path.size(); index++) {
            boolean finalNode = index == path.size() - 1;
            boolean verticalChange = path.get(index).y != path.get(index - 1).y;
            boolean beforeStep = !finalNode && path.get(index).y != path.get(index + 1).y;
            boolean directionChange = index < path.size() - 1
                    && changesDirection(path.get(index - 1), path.get(index), path.get(index + 1));
            if (gap(path.get(index - 1), path.get(index)) || (!finalNode && gap(path.get(index), path.get(index + 1)))
                    || finalNode || beforeStep || verticalChange || directionChange || index - lastAdded >= step) {
                Position position = path.get(index);
                waypoints.add(new Location(world, position.x + 0.5D, position.y, position.z + 0.5D));
                lastAdded = index;
            }
        }
        return waypoints;
    }

    private boolean gap(Position a, Position b) {
        return Math.abs(a.x - b.x) + Math.abs(a.z - b.z) > 1;
    }

    private boolean changesDirection(Position before, Position current, Position after) {
        return current.x - before.x != after.x - current.x
                || current.y - before.y != after.y - current.y
                || current.z - before.z != after.z - current.z;
    }

    private double heuristic(Position position, int goalX, int goalY, int goalZ) {
        double horizontal = Math.sqrt(horizontalDistanceSquared(position.x, position.z, goalX, goalZ));
        return horizontal + Math.abs(position.y - goalY) * 0.35D;
    }

    private int horizontalDistanceSquared(int firstX, int firstZ, int secondX, int secondZ) {
        int x = firstX - secondX;
        int z = firstZ - secondZ;
        return x * x + z * z;
    }

    private boolean isBlocking(Material material) {
        return material != null && material != Material.AIR && material.isSolid() && material != Material.CARPET;
    }

    private boolean isSupport(Material material) {
        return material != null && material.isSolid() && !material.name().contains("FENCE")
                && !material.name().contains("WALL") && material != Material.CARPET;
    }

    private boolean isHazard(Material material) {
        if (material == null) {
            return false;
        }
        String name = material.name();
        return name.contains("LAVA") || name.contains("WATER") || name.equals("FIRE") || name.equals("CACTUS");
    }

    private static final class Position {
        private final int x;
        private final int y;
        private final int z;

        private Position(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        @Override
        public boolean equals(Object object) {
            if (this == object) {
                return true;
            }
            if (!(object instanceof Position)) {
                return false;
            }
            Position other = (Position) object;
            return x == other.x && y == other.y && z == other.z;
        }

        @Override
        public int hashCode() {
            int result = x;
            result = 31 * result + y;
            return 31 * result + z;
        }
    }

    private static final class Node {
        private final Position position;
        private final Node previous;
        private final double cost;
        private final double score;

        private Node(Position position, Node previous, double cost, double score) {
            this.position = position;
            this.previous = previous;
            this.cost = cost;
            this.score = score;
        }
    }

    public static final class Result {
        private final List<Location> waypoints;
        private final int visitedNodes;

        private Result(List<Location> waypoints, int visitedNodes) {
            this.waypoints = waypoints;
            this.visitedNodes = visitedNodes;
        }

        public static Result of(List<Location> waypoints, int visitedNodes) {
            return new Result(waypoints, visitedNodes);
        }

        public static Result empty() {
            return empty(0);
        }

        public static Result empty(int visitedNodes) {
            return new Result(Collections.<Location>emptyList(), visitedNodes);
        }

        public boolean hasRoute() {
            return !waypoints.isEmpty();
        }

        public List<Location> getWaypoints() {
            return waypoints;
        }

        public int getVisitedNodes() {
            return visitedNodes;
        }
    }
}
