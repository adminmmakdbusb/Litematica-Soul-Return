package com.soulreturn.material;

import java.util.HashMap;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;

public final class MaterialOrder<T> {
    public static final int LOOKAHEAD = 64;
    private final Map<T, Integer> reuse = new HashMap<>();
    private final Map<T, Integer> distance = new HashMap<>();
    private T tail;
    private int position;

    public void upcoming(T item) {
        distance.putIfAbsent(item, position++);
    }

    public void preview(T item, int index) {
        int weight = index == 0 ? LOOKAHEAD * 2 : 1;
        reuse.merge(item, weight, Integer::sum);
        upcoming(item);
    }

    public void considerTail(T item, boolean held) {
        if (!held && reuse.getOrDefault(item, 0) > reuse.getOrDefault(tail, 0)) {
            tail = item;
        }
    }

    public boolean isTail(T item) {
        return item == tail;
    }

    public int rank(T item, int readiness, boolean held, boolean inHotbar) {
        int order = held ? 0 : item == tail ? 3 : inHotbar ? 1 : 2;
        return readiness * 4 + order;
    }

    public int victim(int selected, IntFunction<T> eligible) {
        return victim(selected, eligible, slot -> 0);
    }

    public int victim(int selected, IntFunction<T> eligible, IntUnaryOperator priority) {
        int chosen = -1;
        int bestPriority = Integer.MAX_VALUE;
        int farthest = -1;
        for (int offset = 0; offset < 9; offset++) {
            int slot = (selected + offset) % 9;
            T item = eligible.apply(slot);
            if (item == null) {
                continue;
            }
            int next = distance.getOrDefault(item, Integer.MAX_VALUE);
            int rank = priority.applyAsInt(slot);
            if (rank < bestPriority || (rank == bestPriority && next > farthest)) {
                bestPriority = rank;
                chosen = slot;
                farthest = next;
            }
        }
        return chosen;
    }
}
