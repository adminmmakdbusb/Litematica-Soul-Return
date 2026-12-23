package com.soulreturn.path;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

public final class PathFinder {
    public static final int MAX_ASTAR_NODES = 250_000;

    private PathFinder() {
    }

    public static final class Cell {
        public final int x;
        public final int y;
        public final int z;

        public Cell(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        public double centerX() {
            return x + 0.5;
        }

        public double centerZ() {
            return z + 0.5;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Cell c)) {
                return false;
            }
            return x == c.x && y == c.y && z == c.z;
        }

        @Override
        public int hashCode() {
            return (x * 31 + y) * 31 + z;
        }

        @Override
        public String toString() {
            return x + "," + y + "," + z;
        }
    }

    public static boolean bodyFree(ClientLevel level, int x, int y, int z) {
        if (y < level.getMinBuildHeight() || y + 1 >= level.getMaxBuildHeight()) {
            return false;
        }
        BlockPos foot = new BlockPos(x, y, z);
        BlockPos head = foot.above();
        if (!level.isInWorldBounds(foot) || !level.isInWorldBounds(head)) {
            return false;
        }
        if (!level.getWorldBorder().isWithinBounds(foot) || !level.getWorldBorder().isWithinBounds(head)) {
            return false;
        }
        if (!level.hasChunkAt(foot) || !level.hasChunkAt(head)) {
            return false;
        }
    if (!level.getBlockState(foot).getCollisionShape(level, foot).isEmpty()) {
        return false;
    }
    BlockPos below = foot.below();
    if (level.isInWorldBounds(below)) {
        BlockState belowState = level.getBlockState(below);
        if (!belowState.isAir()) {
            VoxelShape belowShape = belowState.getCollisionShape(level, below);
            if (!belowShape.isEmpty() && belowShape.max(Direction.Axis.Y) > 1.0) {
                return false;
            }
        }
    }
    return level.getBlockState(head).getCollisionShape(level, head).isEmpty();
    }

    public static Cell findStartCell(ClientLevel level, double px, double py, double pz) {
        int bx = (int) Math.floor(px);
        int by = (int) Math.floor(py);
        int bz = (int) Math.floor(pz);
        Cell best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    int x = bx + dx;
                    int y = by + dy;
                    int z = bz + dz;
                    if (!bodyFree(level, x, y, z)) {
                        continue;
                    }
                    double cx = x + 0.5;
                    double cz = z + 0.5;
                    double d = (cx - px) * (cx - px) + (y - py) * (y - py) + (cz - pz) * (cz - pz);
                    if (d < bestD) {
                        bestD = d;
                        best = new Cell(x, y, z);
                    }
                }
            }
        }
        return best;
    }

    public static List<Cell> findPath(ClientLevel level, Cell start, Cell goal) {
        if (start == null || goal == null) {
            return null;
        }
        if (!bodyFree(level, start.x, start.y, start.z) || !bodyFree(level, goal.x, goal.y, goal.z)) {
            return null;
        }
        if (start.equals(goal)) {
            List<Cell> single = new ArrayList<>(1);
            single.add(start);
            return single;
        }
        List<Cell> straight = straightPath(level, start, goal);
        if (straight != null) {
            return straight;
        }
        return aStar(level, start, goal);
    }

    public static List<Cell> findStraightPath(ClientLevel level, Cell start, Cell goal) {
        if (start == null || goal == null) {
            return null;
        }
        if (!bodyFree(level, start.x, start.y, start.z) || !bodyFree(level, goal.x, goal.y, goal.z)) {
            return null;
        }
        if (start.equals(goal)) {
            List<Cell> single = new ArrayList<>(1);
            single.add(start);
            return single;
        }
        return straightPath(level, start, goal);
    }

    public static final class BidirectionalSearch {
        public static final int IN_PROGRESS = 0;
        public static final int FOUND = 1;
        public static final int NO_PATH = 2;

        private final ClientLevel level;
        private final CellTest freeTest;
        private final Cell start;
        private final Cell goal;
        private final int maxNodes;
        private final PriorityQueue<Node> openF = new PriorityQueue<>(Comparator.comparingInt(n -> n.f));
        private final PriorityQueue<Node> openB = new PriorityQueue<>(Comparator.comparingInt(n -> n.f));
        private final Map<Cell, Integer> gF = new HashMap<>();
        private final Map<Cell, Integer> gB = new HashMap<>();
        private final Map<Cell, Cell> parentF = new HashMap<>();
        private final Map<Cell, Cell> parentB = new HashMap<>();
        private final Set<Cell> closedF = new HashSet<>();
        private final Set<Cell> closedB = new HashSet<>();
        private int nodes;
        private List<Cell> path;
        private boolean finished;
        private boolean dead;

        public BidirectionalSearch(ClientLevel level, Cell start, Cell goal, int maxNodes) {
            this(level, start, goal, maxNodes, null);
        }

        BidirectionalSearch(ClientLevel level, Cell start, Cell goal, int maxNodes, CellTest freeTest) {
            this.level = level;
            this.freeTest = freeTest != null ? freeTest : (x, y, z) -> bodyFree(level, x, y, z);
            this.start = start;
            this.goal = goal;
            this.maxNodes = Math.max(1, maxNodes);
            if (start == null || goal == null
                    || !isFree(start)
                    || !isFree(goal)) {
                finished = true;
                dead = true;
                return;
            }
            if (start.equals(goal)) {
                path = new ArrayList<>(1);
                path.add(start);
                finished = true;
                return;
            }
            gF.put(start, 0);
            openF.add(new Node(start, 0, heuristic(start, goal)));
            gB.put(goal, 0);
            openB.add(new Node(goal, 0, heuristic(goal, start)));
        }

        public int nodesExpanded() {
            return nodes;
        }

        public List<Cell> path() {
            return path;
        }

        public int step(int maxExpansions) {
            if (finished) {
                return dead ? NO_PATH : FOUND;
            }
            int budget = Math.max(1, maxExpansions);
            while (budget-- > 0) {
                if (openF.isEmpty() || openB.isEmpty() || nodes >= maxNodes) {
                    finished = true;
                    dead = true;
                    return NO_PATH;
                }
                boolean forward = openF.size() <= openB.size();
                if (forward) {
                    Node cur = pop(openF, closedF, gF);
                    if (cur == null) {
                        continue;
                    }
                    nodes++;
                    for (int d = 0; d < 6; d++) {
                        Cell next = neighbor(cur.cell, d);
                        if (!isFree(next)) {
                            continue;
                        }
                        if (gB.containsKey(next)) {
                            parentF.putIfAbsent(next, cur.cell);
                            if (buildPath(next)) {
                                finished = true;
                                return FOUND;
                            }
                        }
                        if (closedF.contains(next)) {
                            continue;
                        }
                        int ng = cur.g + 1;
                        Integer old = gF.get(next);
                        if (old == null || ng < old) {
                            gF.put(next, ng);
                            parentF.put(next, cur.cell);
                            openF.add(new Node(next, ng, ng + heuristic(next, goal)));
                        }
                    }
                } else {
                    Node cur = pop(openB, closedB, gB);
                    if (cur == null) {
                        continue;
                    }
                    nodes++;
                    for (int d = 0; d < 6; d++) {
                        Cell next = neighbor(cur.cell, d);
                        if (!isFree(next)) {
                            continue;
                        }
                        if (gF.containsKey(next)) {
                            parentB.putIfAbsent(next, cur.cell);
                            if (buildPath(next)) {
                                finished = true;
                                return FOUND;
                            }
                        }
                        if (closedB.contains(next)) {
                            continue;
                        }
                        int ng = cur.g + 1;
                        Integer old = gB.get(next);
                        if (old == null || ng < old) {
                            gB.put(next, ng);
                            parentB.put(next, cur.cell);
                            openB.add(new Node(next, ng, ng + heuristic(next, start)));
                        }
                    }
                }
            }
            return IN_PROGRESS;
        }

        private Node pop(PriorityQueue<Node> open, Set<Cell> closed, Map<Cell, Integer> gMap) {
            while (!open.isEmpty()) {
                Node cur = open.poll();
                Integer known = gMap.get(cur.cell);
                if (known == null || cur.g > known || closed.contains(cur.cell)) {
                    continue;
                }
                closed.add(cur.cell);
                return cur;
            }
            return null;
        }

        private boolean isFree(Cell cell) {
            return freeTest.free(cell.x, cell.y, cell.z);
        }

        private boolean buildPath(Cell meet) {
            List<Cell> forward = new ArrayList<>();
            Cell c = meet;
            while (c != null) {
                forward.add(c);
                if (c.equals(start)) {
                    break;
                }
                c = parentF.get(c);
            }
            if (forward.isEmpty() || !forward.get(forward.size() - 1).equals(start)) {
                return false;
            }
            Collections.reverse(forward);
            List<Cell> result = new ArrayList<>(forward);
            c = meet.equals(goal) ? null : parentB.get(meet);
            while (c != null) {
                result.add(c);
                if (c.equals(goal)) {
                    break;
                }
                c = parentB.get(c);
            }
            if (!result.get(result.size() - 1).equals(goal)) {
                return false;
            }
            path = result;
            return true;
        }

        private static Cell neighbor(Cell cell, int d) {
            return new Cell(cell.x + (d == 0 ? 1 : d == 1 ? -1 : 0),
                    cell.y + (d == 2 ? 1 : d == 3 ? -1 : 0),
                    cell.z + (d == 4 ? 1 : d == 5 ? -1 : 0));
        }
    }

    interface CellTest {
        boolean free(int x, int y, int z);
    }

    private static List<Cell> straightPath(ClientLevel level, Cell start, Cell goal) {
        int[][] orders = {
                {0, 1, 2}, {2, 1, 0}, {1, 0, 2}, {0, 2, 1}, {2, 0, 1}, {1, 2, 0}
        };
        for (int[] order : orders) {
            List<Cell> path = tryStraight(level, start, goal, order);
            if (path != null) {
                return path;
            }
        }
        return null;
    }

    private static List<Cell> tryStraight(ClientLevel level, Cell start, Cell goal, int[] order) {
        int cx = start.x;
        int cy = start.y;
        int cz = start.z;
        List<Cell> path = new ArrayList<>();
        path.add(start);
        for (int axis : order) {
            int target = axis == 0 ? goal.x : axis == 1 ? goal.y : goal.z;
            int current = axis == 0 ? cx : axis == 1 ? cy : cz;
            int step = Integer.compare(target, current);
            while (current != target) {
                current += step;
                if (axis == 0) {
                    cx = current;
                } else if (axis == 1) {
                    cy = current;
                } else {
                    cz = current;
                }
                if (!bodyFree(level, cx, cy, cz)) {
                    return null;
                }
                path.add(new Cell(cx, cy, cz));
            }
        }
        return path;
    }

    private static List<Cell> aStar(ClientLevel level, Cell start, Cell goal) {
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingInt(n -> n.f));
        Map<Cell, Integer> gScore = new HashMap<>();
        Map<Cell, Cell> parent = new HashMap<>();
        Set<Cell> closed = new HashSet<>();
        gScore.put(start, 0);
        open.add(new Node(start, 0, heuristic(start, goal)));
        int expanded = 0;
        while (!open.isEmpty()) {
            Node cur = open.poll();
            Integer known = gScore.get(cur.cell);
            if (known == null || cur.g > known) {
                continue;
            }
            if (!closed.add(cur.cell)) {
                continue;
            }
            if (++expanded > MAX_ASTAR_NODES) {
                return null;
            }
            if (cur.cell.equals(goal)) {
                List<Cell> path = new ArrayList<>();
                Cell p = goal;
                while (p != null) {
                    path.add(p);
                    if (p.equals(start)) {
                        break;
                    }
                    p = parent.get(p);
                }
                Collections.reverse(path);
                return path;
            }
            Cell c = cur.cell;
            for (int d = 0; d < 6; d++) {
                int nx = c.x + (d == 0 ? 1 : d == 1 ? -1 : 0);
                int ny = c.y + (d == 2 ? 1 : d == 3 ? -1 : 0);
                int nz = c.z + (d == 4 ? 1 : d == 5 ? -1 : 0);
                Cell next = new Cell(nx, ny, nz);
                if (closed.contains(next) || !bodyFree(level, nx, ny, nz)) {
                    continue;
                }
                int ng = cur.g + 1;
                Integer old = gScore.get(next);
                if (old == null || ng < old) {
                    gScore.put(next, ng);
                    parent.put(next, c);
                    open.add(new Node(next, ng, ng + heuristic(next, goal)));
                }
            }
        }
        return null;
    }

    private static int heuristic(Cell a, Cell b) {
        return Math.abs(a.x - b.x) + Math.abs(a.y - b.y) + Math.abs(a.z - b.z);
    }

    private static final class Node {
        final Cell cell;
        final int g;
        final int f;

        Node(Cell cell, int g, int f) {
            this.cell = cell;
            this.g = g;
            this.f = f;
        }
    }
}
