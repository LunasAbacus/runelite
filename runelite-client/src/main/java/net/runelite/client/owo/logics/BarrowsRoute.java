package net.runelite.client.owo.logics;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import net.runelite.api.Point;
import static net.runelite.api.CollisionDataFlag.*;

// Cardinal flood fill. Each unlocked wall adds one traversable edge.
// Return the first door on the shortest path, or the destination if no door intervenes.
final class BarrowsRoute {
    private static final int[] DX = {-1, 0, 1, 0};
    private static final int[] DY = {0, 1, 0, -1};
    private static final int[] BLOCK = {BLOCK_MOVEMENT_WEST, BLOCK_MOVEMENT_NORTH,
        BLOCK_MOVEMENT_EAST, BLOCK_MOVEMENT_SOUTH};

    private final int[][] flags;
    private final Map<Point, Map<Point, Point>> doors = new HashMap<>();

    BarrowsRoute(int[][] flags) {
        this.flags = flags;
    }

    void addDoor(Point tile, int orientation) {
        for (int d = 0; d < 4; d++) {
            if (orientation == (1 << d)) {
                Point other = neighbour(tile, d);
                doors.computeIfAbsent(tile, k -> new HashMap<>()).put(other, tile);
                doors.computeIfAbsent(other, k -> new HashMap<>()).put(tile, tile);
            }
        }
    }

    private static Point neighbour(Point p, int d) {
        return new Point(p.getX() + DX[d], p.getY() + DY[d]);
    }

    Point next(Point start, Map<Point, ?> targets) {
        ArrayDeque<Point> queue = new ArrayDeque<>();
        Map<Point, Point> firstDoor = new HashMap<>();
        queue.add(start);
        firstDoor.put(start, null);
        while (!queue.isEmpty()) {
            Point here = queue.remove();
            Point first = firstDoor.get(here);
            for (int d = 0; d < 4; d++) {
                Point to = neighbour(here, d);
                int x = to.getX();
                int y = to.getY();
                if (x < 0 || y < 0 || x >= flags.length || y >= flags[x].length || firstDoor.containsKey(to)) {
                    continue;
                }
                Point door = doors.containsKey(here) ? doors.get(here).get(to) : null;
                if (door == null && (flags[here.getX()][here.getY()] & BLOCK[d]) != 0) {
                    continue;
                }
                Point step = first == null ? door : first;
                if (targets.containsKey(to)) {
                    return step == null ? to : step;
                }
                if ((flags[x][y] & BLOCK_MOVEMENT_FULL) == 0) {
                    firstDoor.put(to, step);
                    queue.add(to);
                }
            }
        }
        return null;
    }
}
