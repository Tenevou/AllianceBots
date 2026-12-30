package ru.alliancemc.alliancebots.bot;

import java.util.*;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/** Main-thread incremental A*. Every completed path is also a set of reusable suffixes. */
final class GroupPaths {
    // The highest approaches on Pumpkin need over 30 wool from a 64-block kit.
    static final int CLIMB = 40;
    static final int DROP = 24;
    private static final int[] DX = {1, -1, 0, 0}, DZ = {0, 0, 1, -1};
    private final Map<UUID, Field> fields = new LinkedHashMap<>();
    private long tick;
    private int cursor;

    void advance(long now) {
        tick = now;
        fields.values().removeIf(f -> now - f.used > 60 || now - f.created > 300);
        if (fields.isEmpty()) return;
        long deadline = System.nanoTime() + 2000000L;
        Field[] active = fields.values().toArray(new Field[0]);
        for (int i = 0; i < active.length && System.nanoTime() < deadline; i++) {
            active[(cursor++ & Integer.MAX_VALUE) % active.length].advance(deadline);
        }
    }

    Field request(Player target) {
        Location goal = target.getLocation();
        UUID id = target.getUniqueId();
        Field field = fields.get(id);
        if (field == null || goal.getWorld() != field.world ||
                (tick - field.created > 15 && field.goal.distanceSquared(goal) > 6)) {
            if (field == null && fields.size() >= 12) return null;
            int y = (int) Math.ceil(goal.getY() - 0.001);
            for (int drop = 0; drop <= DROP; drop++, y--) {
                if (solid(goal.getWorld(), goal.getBlockX(), y - 1, goal.getBlockZ())) {
                    ru.alliancemc.alliancebots.service.BuildFfaIntegration ffa =
                            ru.alliancemc.alliancebots.AllianceBotsPlugin.getInstance().getBuildFfaIntegration();
                    field = new Field(goal.getWorld(), new Cell(goal.getBlockX(), y, goal.getBlockZ()), tick,
                            ffa.getVoidHeight(goal.getWorld()), ffa.getMaxBuildY(goal.getWorld()));
                    fields.put(id, field);
                    break;
                }
            }
        }
        if (field != null && field.world == goal.getWorld()) {
            field.used = tick;
            return field;
        }
        return null;
    }

    static boolean solid(World w, int x, int y, int z) {
        return y >= 0 && y < 256 && w.isChunkLoaded(x >> 4, z >> 4)
                && w.getBlockAt(x, y, z).getType().isSolid();
    }

    static final class Cell {
        final int x, y, z;
        Cell(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
        Cell(Location p) { this(p.getBlockX(), p.getBlockY(), p.getBlockZ()); }
        int range(Cell b) { return Math.abs(x-b.x) + Math.abs(z-b.z); }
        double distanceSquared(Location p) {
            double a = x + .5 - p.getX(), b = y - p.getY(), c = z + .5 - p.getZ();
            return a*a + b*b + c*c;
        }
        @Override public int hashCode() { return (x*1009 + z)*257 + y; }
        @Override public boolean equals(Object o) {
            if (!(o instanceof Cell)) return false;
            Cell c = (Cell)o;
            return x == c.x && y == c.y && z == c.z;
        }
    }

    private static final class Node implements Comparable<Node> {
        final Cell at;
        final Node prev;
        final int cost, score;
        Node(Cell at, Node prev, int cost, Cell goal) {
            this.at = at;
            this.prev = prev;
            this.cost = cost;
            score = cost + 14 * at.range(goal) + 10 * Math.abs(at.y - goal.y);
        }
        public int compareTo(Node b) { return Integer.compare(score, b.score); }
    }

    final class Field {
        final World world;
        final Cell goal;
        final long created;
        final int minFeet, maxBuild;
        long used;
        private final Map<Cell, Cell> next = new HashMap<>();
        private final Map<Cell, Long> retry = new HashMap<>();
        private final Map<Cell, Cell> blocked = new HashMap<>();
        private final Set<Cell> waiting = new LinkedHashSet<>();
        private final PriorityQueue<Node> open = new PriorityQueue<>();
        private final Map<Cell, Integer> costs = new HashMap<>();
        private Cell start;

        Field(World w, Cell goal, long now, int minFeet, int maxBuild) {
            this.minFeet = minFeet;
            this.maxBuild = maxBuild;
            this.world = w;
            this.goal = goal;
            created = now;
        }

        // A two-block ceiling can prevent jumping onto the exact target cell.
        // Leave the final hit and its line-of-sight check to AttackController.
        boolean reached(Cell at) {
            if (at.equals(goal)) return true;
            return at.range(goal) == 1 && Math.abs(at.y-goal.y) <= 1
                    && floor(goal.x,goal.y+2,goal.z)
                    && !floor(at.x,Math.max(at.y,goal.y)+1,at.z);
        }

        Cell step(Cell from) {
            Cell to = next.get(from);
            if (to == null && !reached(from) && !from.equals(start)
                    && retry.getOrDefault(from, 0L) <= tick && waiting.size() < 200) waiting.add(from);
            return to;
        }

        boolean uphill(Cell landing) {
            Cell after = next.get(landing);
            return after != null && after.range(landing) == 1 && after.y > landing.y + 1;
        }

        void reject(Cell from, Cell to) {
            if (to.equals(next.get(from))) {
                blocked.put(from, to);

                // Discard suffixes leading back to the failed edge to prevent loops.
                next.clear();
                open.clear();
                costs.clear();
                start = null;
                waiting.add(from);
            }
        }

        void advance(long deadline) {
            for (int count = 0; count < 320 && System.nanoTime() < deadline; count++) {
                if (open.isEmpty() || costs.size() >= 12000) {
                    if (start != null) retry.put(start, tick + 60);
                    start = null;
                    open.clear();
                    costs.clear();
                    if (waiting.isEmpty()) return;
                    Iterator<Cell> it = waiting.iterator();
                    Cell origin = it.next();
                    it.remove();
                    if (next.containsKey(origin)) continue;
                    start = origin;
                    costs.put(start, 0);
                    open.add(new Node(start, null, 0, goal));
                }
                Node n = open.poll();
                if (n.cost != costs.get(n.at)) continue;
                if (reached(n.at) || next.containsKey(n.at)) {
                    for (; n.prev != null; n = n.prev) next.put(n.prev.at, n.at);
                    start = null;
                    open.clear();
                    continue;
                }
                for (int dir = 0; dir < 4; dir++) expand(n, DX[dir], DZ[dir]);
            }
        }

        private boolean floor(int x, int y, int z) { return solid(world, x, y, z); }

        private void expand(Node n, int dx, int dz) {
            Cell a = n.at;
            int y = a.y;
            for (int d = 1; d <= 12; d++) {
                int x = a.x + dx*d, z = a.z + dz*d;
                if (!world.isChunkLoaded(x >> 4, z >> 4)) return;
                // A ledge may have air underneath it. Look at the goal level
                // separately so a walkable lower floor does not hide a roof.
                if (d == 1 && goal.y > y+1 && goal.y <= y+CLIMB+2) {
                    int highest = Math.min(Math.min(goal.y+2, maxBuild+2), y+CLIMB);
                    for (int level = Math.max(y+2,goal.y-2); level <= highest; level++) {
                        if (!floor(x,level-1,z) || floor(x,level,z) || floor(x,level+1,z)
                                || floor(x,level+2,z)) continue;
                        int j = y+2;
                        while (j <= level+2 && !floor(a.x,j,a.z)) j++;
                        if (j > level+2) offer(n, new Cell(x,level,z), 1);
                    }
                }
                int h = y;
                if (floor(x, y, z)) {
                    while (h <= y + CLIMB && floor(x, h, z)) h++;
                    if (h > y + CLIMB || (d > 1 && h > y + 1)) return;
                } else {
                    int lowest = Math.max(minFeet, y - (d == 1 ? DROP : 3));
                    while (h >= lowest && !floor(x, h - 1, z)) h--;
                    if (h >= lowest && h < y-3 && !floor(x,y,z) && !floor(x,y+1,z)) {
                        offer(n, new Cell(x,h,z), d);
                    }
                    if (h < lowest || h < y - 3) {
                        if (floor(x, y+1, z) || floor(x, y+2, z)) return;
                        continue;
                    }
                }
                if (h < minFeet || (d > 3 && y-1 > maxBuild)
                        || (h > y+1 && h-2 > maxBuild) || floor(x, h+1, z)) return;
                for (int j = h+2; j <= y+1; j++) if (floor(x, j, z)) return;
                if (d <= 3 && (h > y || d > 1)) {
                    for (int j = y+2; j <= Math.max(y+3, h+2); j++) if (floor(a.x, j, a.z)) return;
                    if (floor(x, h+2, z)) return;
                }
                offer(n, new Cell(x,h,z), d);
                return;
            }
        }

        private void offer(Node n, Cell to, int d) {
            if (to.equals(blocked.get(n.at))) return;
            int rise = to.y - n.at.y;
            int cost = n.cost + 10*d + Math.abs(rise)*3 + Math.max(0, rise-1)*32
                    + (d > 3 ? 18*(d-1) : d > 1 ? 6 : 0);
            if (cost < costs.getOrDefault(to, Integer.MAX_VALUE)) {
                costs.put(to, cost);
                open.add(new Node(to, n, cost, goal));
            }
        }
    }
}
