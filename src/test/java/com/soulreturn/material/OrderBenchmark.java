package com.soulreturn.material;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

// Open-air, one region, one use per non-air block
public final class OrderBenchmark {
    private record Cell(int x, int z, String item) {}
    private record Point(int layer, List<Cell> work, List<Cell> pending, List<Cell> next) {}

    private static List<List<Cell>> read(Path file) throws IOException {
        var root = NbtIo.readCompressed(file, NbtAccounter.create(128L << 20));
        var regions = root.getCompound("Regions");
        if (regions.size() != 1) {
            throw new IllegalArgumentException("Expected one region");
        }
        CompoundTag region = regions.getCompound(regions.getAllKeys().iterator().next());
        var size = region.getCompound("Size");
        int sx = Math.abs(size.getInt("x"));
        int sy = Math.abs(size.getInt("y"));
        int sz = Math.abs(size.getInt("z"));
        var palette = region.getList("BlockStatePalette", 10);
        int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(palette.size() - 1));
        long[] words = region.getLongArray("BlockStates");
        List<List<Cell>> layers = new ArrayList<>();
        int count = 0;
        for (int y = 0; y < sy; y++) {
            List<Cell> layer = new ArrayList<>();
            boolean reverseZ = false;
            for (int xi = 0; xi < sx; xi++) {
                int x = layers.size() % 2 == 0 ? xi : sx - xi - 1;
                int before = layer.size();
                for (int zi = 0; zi < sz; zi++) {
                    int z = reverseZ ? sz - zi - 1 : zi;
                    long bit = ((long) y * sz * sx + (long) z * sx + x) * bits;
                    int word = (int) (bit >>> 6);
                    int shift = (int) (bit % 64);
                    long value = words[word] >>> shift;
                    if (shift + bits > 64) {
                        value |= words[word + 1] << (64 - shift);
                    }
                    int state = (int) (value & ((1L << bits) - 1));
                    String name = palette.getCompound(state).getString("Name").intern();
                    if (!name.equals("minecraft:air")) {
                        layer.add(new Cell(x, z, name));
                        count++;
                    }
                }
                if (layer.size() != before) {
                    reverseZ = !reverseZ;
                }
            }
            if (!layer.isEmpty()) {
                layers.add(layer);
            }
        }
        if (count != root.getCompound("Metadata").getInt("TotalBlocks")) {
            throw new AssertionError("Unexpected block count: " + count);
        }
        return layers;
    }

    private static boolean covers(Cell cell, int x, int z) {
        double dx = Math.max(0, Math.abs(cell.x - x) - 0.5);
        double dz = Math.max(0, Math.abs(cell.z - z) - 0.5);
        return dx * dx + dz * dz + 2.62 * 2.62 < 4.75 * 4.75;
    }

    private static List<Cell> preview(List<Cell> list) {
        return List.copyOf(list.subList(0, Math.min(list.size(), MaterialOrder.LOOKAHEAD)));
    }

    private static List<Point> plan(List<List<Cell>> layers) {
        List<Point> points = new ArrayList<>();
        int px = 0, pz = 0;
        for (int i = 0; i < layers.size(); i++) {
            List<Cell> left = new ArrayList<>(layers.get(i));
            List<Cell> next = i + 1 < layers.size() ? preview(layers.get(i + 1)) : List.of();
            while (!left.isEmpty()) {
                Cell first = left.getFirst();
                List<Cell> best = List.of();
                int bx = 0, bz = 0;
                int bestDistance = Integer.MAX_VALUE;
                for (int x = first.x - 4; x <= first.x + 4; x++) {
                    for (int z = first.z - 4; z <= first.z + 4; z++) {
                        if (!covers(first, x, z)) {
                            continue;
                        }
                        List<Cell> group = new ArrayList<>();
                        for (Cell c : left) {
                            if (covers(c, x, z)) {
                                group.add(c);
                            }
                        }
                        int distance = (px - x) * (px - x) + (pz - z) * (pz - z);
                        if (group.size() > best.size() || (group.size() == best.size() && distance < bestDistance)) {
                            best = group;
                            bestDistance = distance;
                            bx = x;
                            bz = z;
                        }
                    }
                }
                px = bx;
                pz = bz;
                left.removeAll(best);
                points.add(new Point(i, best, preview(left), next));
            }
        }
        return points;
    }

    private static void run(List<Point> points, int slots, boolean optimized, List<String> replay) {
        int pointId = 0;
        String[] hotbar = new String[slots];
        int selected = 0, picks = 0, switches = 0, uses = 0;
        for (Point point : points) {
            pointId++;
            List<Cell> work = new ArrayList<>(point.work);
            String held = hotbar[selected];
            var order = new MaterialOrder<String>();
            var preview = point.pending.isEmpty() ? point.next : point.pending;
            for (int i = 0; i < preview.size(); i++) {
                order.preview(preview.get(i).item, i);
            }
            for (Cell c : work) {
                order.considerTail(c.item, held == c.item);
            }
            work.sort(Comparator.<Cell>comparingInt(c -> optimized
                    ? order.rank(c.item, 0, c.item == held, Arrays.asList(hotbar).contains(c.item))
                    : c.item == held ? 0 : 1).thenComparing(Cell::item));
            for (int i = 0; i < work.size(); i++) {
                String item = work.get(i).item;
                uses++;
                if (optimized && slots == 5) {
                    replay.add(point.layer + "\t" + pointId + "\t" + item);
                }
                if (hotbar[selected] == item) {
                    continue;
                }
                switches++;
                int dest = Arrays.asList(hotbar).indexOf(item);
                if (dest < 0) {
                    picks++;
                    dest = Arrays.asList(hotbar).indexOf(null);
                    if (dest < 0 && optimized) {
                        var demand = new MaterialOrder<String>();
                        for (int k = i + 1; k < work.size(); k++) {
                            demand.upcoming(work.get(k).item);
                        }
                        point.pending.forEach(c -> demand.upcoming(c.item));
                        point.next.forEach(c -> demand.upcoming(c.item));
                        dest = demand.victim(selected, slot -> slot < slots ? hotbar[slot] : null);
                    }
                    dest = dest < 0 ? selected : dest;
                    hotbar[dest] = item;
                }
                selected = dest;
            }
        }
        System.out.printf("slots=%d optimized=%s blocks=%d switches=%d select=%d pick=%d%n",
                slots, optimized, uses, switches, switches - picks, picks);
    }

    public static void main(String[] args) throws IOException {
        int index = 0;
        for (String file : args) {
            List<String> replay = new ArrayList<>();
            var layers = read(Path.of(file));
            var points = plan(layers);
            System.out.printf("%s layers=%d points=%d%n", Path.of(file).getFileName(), layers.size(), points.size());
            for (int slots : new int[]{3, 5, 9}) {
                run(points, slots, false, replay);
                run(points, slots, true, replay);
            }
            if (Boolean.getBoolean("soul_return.replay")) {
                Files.write(Path.of("replay-" + index++ + ".tsv"), replay);
            }
        }
    }
}
