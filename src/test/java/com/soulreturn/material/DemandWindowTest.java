package com.soulreturn.material;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

public final class DemandWindowTest {
    private static final class Cell {
        final int item;
        int amount;

        Cell(int item, int amount) {
            this.item = item;
            this.amount = amount;
        }
    }

    private static void check(boolean ok) {
        if (!ok) {
            throw new AssertionError();
        }
    }

    private static Map<Integer, Integer> counts(List<Cell> cells) {
        var result = new HashMap<Integer, Integer>();
        for (Cell cell : cells) {
            if (cell.amount > 0) {
                result.merge(cell.item, cell.amount, Integer::sum);
            }
        }
        return result;
    }

    public static void main(String[] args) {
        var a = new Cell(1, 3);
        var b = new Cell(1, 2);
        var c = new Cell(2, 5);
        var first = List.of(a);
        var second = List.of(b, c);
        var window = new DemandWindow<>(List.of(a, b, c), x -> x.item, x -> x.amount);
        check(window.read(1).remaining().equals(Map.of(1, 5, 2, 5)));
        window.enter(first, second, null);
        check(window.read(1).current().equals(Map.of(1, 3)));
        check(window.read(1).next().equals(Map.of(1, 2, 2, 5)));
        a.amount = 0;
        window.enter(first, second, null);
        check(window.read(2).remaining().equals(Map.of(1, 2, 2, 5)));
        a.amount = 3;
        check(window.read(3).remaining().equals(Map.of(1, 5, 2, 5)));
        window.enter(second, null, null);
        check(window.read(3).remaining().equals(Map.of(1, 2, 2, 5)));
        b.amount = c.amount = 0;
        check(window.read(4).remaining().isEmpty());
        window.enter(null, null, null);
        check(window.read(4).remaining().equals(Map.of(1, 3)));
        a.amount = b.amount = c.amount = Integer.MAX_VALUE;
        window.enter(first, second, null);
        check(window.read(5).remaining().get(1) == Integer.MAX_VALUE);
        window.enter(second, null, null);
        check(window.read(5).remaining().get(1) == Integer.MAX_VALUE);

        var random = new Random(46);
        var all = new ArrayList<Cell>();
        int layers = 128;
        int size = 64;
        for (int i = 0; i < size * layers; i++) {
            all.add(new Cell(random.nextInt(32), random.nextInt(5)));
        }
        int[] visits = {0};
        var demand = new DemandWindow<>(all, x -> x.item, x -> {
            visits[0]++;
            return x.amount;
        });
        int tick = 0;
        long referenceVisits = 0;
        for (int i = 0; i < all.size(); i += size) {
            var current = all.subList(i, i + size);
            var next = i + size < all.size() ? all.subList(i + size, i + 2 * size) : null;
            var later = i + 2 * size < all.size() ? all.subList(i + 2 * size, i + 3 * size) : null;
            for (int n = 0; n < 10; n++) {
                demand.enter(current, next, later);
                current.get(random.nextInt(size)).amount = random.nextInt(5);
                var sample = demand.read(++tick);
                check(sample == demand.read(tick));
                check(sample.current().equals(counts(current)));
                check(sample.next().equals(next == null ? Map.of() : counts(next)));
                check(sample.later().equals(later == null ? Map.of() : counts(later)));
                check(sample.remaining().equals(counts(all.subList(i, all.size()))));
                referenceVisits += all.size() - i;
            }
        }
        check(visits[0] < referenceVisits / 40);
        System.out.println("DemandWindowTest OK ticks=" + tick + " quantityVisits=" + visits[0]
                + " referenceRemainingVisits=" + referenceVisits);
    }
}
