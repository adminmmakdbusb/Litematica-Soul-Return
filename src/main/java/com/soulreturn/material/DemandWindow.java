package com.soulreturn.material;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.ToIntFunction;

final class DemandWindow<T, K> {
    private final List<T> all;
    private final Function<T, K> key;
    private final ToIntFunction<T> quantity;
    private final Map<K, Long> future = new HashMap<>();
    private List<T> layer;
    private Map<K, Integer> next = Map.of();
    private Map<K, Integer> later = Map.of();
    private Snapshot<K> snapshot;
    private int at = -1;

    record Snapshot<K>(Map<K, Integer> remaining, Map<K, Integer> current,
                       Map<K, Integer> next, Map<K, Integer> later) {}

    DemandWindow(List<T> all, Function<T, K> key, ToIntFunction<T> quantity) {
        this.all = all;
        this.key = key;
        this.quantity = quantity;
    }

    void enter(List<T> current, List<T> following, List<T> after) {
        if (current == layer) {
            return;
        }
        if (layer == null && current != null) {
            add(all, 1);
        }
        layer = current;
        if (current != null) {
            add(current, -1);
        } else {
            future.clear();
        }
        next = count(following);
        later = count(after);
        snapshot = null;
    }

    Snapshot<K> read(int tick) {
        if (snapshot != null && at == tick) {
            return snapshot;
        }
        Map<K, Integer> current = count(layer);
        Map<K, Integer> remaining;
        if (layer == null) {
            remaining = count(all);
        } else {
            remaining = new HashMap<>(current);
            future.forEach((item, n) -> remaining.put(item,
                    (int) Math.min(Integer.MAX_VALUE, n + current.getOrDefault(item, 0))));
        }
        at = tick;
        snapshot = new Snapshot<>(remaining, current, next, later);
        return snapshot;
    }

    private void add(List<T> targets, int sign) {
        for (T t : targets) {
            int amount = quantity.applyAsInt(t);
            if (amount > 0) {
                K item = key.apply(t);
                if (future.merge(item, (long) sign * amount, Long::sum) == 0) {
                    future.remove(item);
                }
            }
        }
    }

    private Map<K, Integer> count(List<T> targets) {
        if (targets == null) {
            return Map.of();
        }
        Map<K, Integer> result = new LinkedHashMap<>();
        for (T t : targets) {
            int amount = quantity.applyAsInt(t);
            if (amount > 0) {
                result.merge(key.apply(t), amount, (a, b) -> (int) Math.min(Integer.MAX_VALUE, (long) a + b));
            }
        }
        return result;
    }
}
