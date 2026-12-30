package ru.alliancemc.alliancebots.bot;

import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import ru.alliancemc.alliancebots.bot.GroupPaths.Cell;

/** Run main with the server API on the classpath. No live server needed. */
public final class GroupPathsTest {
    private static final Set<Cell> solid = new HashSet<>();

    private static Block block(Material type) {
        return (Block) Proxy.newProxyInstance(Block.class.getClassLoader(), new Class[]{Block.class},
                (o, m, args) -> type);
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    public static void main(String[] args) {
        Block air = block(Material.AIR), stone = block(Material.STONE);
        World w = (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class[]{World.class},
                (o, m, a) -> {
                    if ("isChunkLoaded".equals(m.getName())) return (int)a[0] == 0;
                    if ("getBlockAt".equals(m.getName())) {
                        int x = (int)a[0];
                        check(x >= 0 && x < 16);
                        return solid.contains(new Cell(x, (int)a[1], (int)a[2])) ? stone : air;
                    }
                    throw new AssertionError(m);
                });
        GroupPaths group = new GroupPaths();
        Cell start = new Cell(0, 70, 0), jump = new Cell(3, 70, 0), end = new Cell(12, 70, 0);
        for (Cell c : new Cell[]{start, jump, end}) solid.add(new Cell(c.x, 69, c.z));
        GroupPaths.Field field = group.new Field(w, end, 0, 20, 85);
        for (int i = 0; i < 175; i++) check(field.step(start) == null);
        field.advance(Long.MAX_VALUE);
        check(jump.equals(field.step(start)));
        check(end.equals(field.step(jump)));
        solid.add(new Cell(0, 69, 1));
        solid.add(new Cell(12, 69, 1));
        field.reject(start, jump);
        field.advance(Long.MAX_VALUE);
        check(new Cell(0, 70, 1).equals(field.step(start)));
        solid.clear();
        for (int y = 69; y <= 73; y++) solid.add(new Cell(1, y, 0));
        Cell cliff = new Cell(1, 74, 0);
        field = group.new Field(w, cliff, 0, 20, 85);
        field.step(start);
        field.advance(Long.MAX_VALUE);
        check(cliff.equals(field.step(start)));
        solid.clear();
        solid.add(new Cell(0, 69, 0));
        solid.add(new Cell(1, 69, 0));
        solid.add(new Cell(1, 81, 0));
        Cell roof = new Cell(1, 82, 0);
        field = group.new Field(w, roof, 0, 20, 80);
        field.step(start);
        field.advance(Long.MAX_VALUE);
        check(roof.equals(field.step(start)));
        field = group.new Field(w, roof, 0, 20, 79);
        field.step(start);
        field.advance(Long.MAX_VALUE);
        check(field.step(start) == null);
        field = group.new Field(w, start, 0, 20, 85);
        field.step(roof);
        field.advance(Long.MAX_VALUE);
        check(start.equals(field.step(roof)));
        field = group.new Field(w, start, 0, 71, 85);
        field.step(roof);
        field.advance(Long.MAX_VALUE);
        check(field.step(roof) == null);
        solid.add(new Cell(1, 84, 0));
        field = group.new Field(w, roof, 0, 20, 85);
        check(field.reached(new Cell(0, 81, 0)));
        check(!field.reached(new Cell(0, 80, 0)));
        check(!field.reached(new Cell(0, 81, 1)));
    }
}
