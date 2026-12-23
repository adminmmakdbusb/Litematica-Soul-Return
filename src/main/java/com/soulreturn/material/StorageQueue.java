package com.soulreturn.material;

import java.util.ArrayList;
import java.util.List;

final class StorageQueue<I, S> {
    static final int WINDOW = 8;
    static final int MAX_SKIPS = 3;
    enum Tier { FIRST, CURRENT, NEXT, SECOND, LATER }
    record Pull<I, S>(I item, S source, Tier tier, int distance, int score, int before) {}

    private final List<Pull<I, S>> window = new ArrayList<>(WINDOW + 1);
    private int skips;

    void refresh() {
        window.clear();
    }

    void offer(Pull<I, S> job) {
        int i = 0;
        while (i < window.size() && !earlier(job, window.get(i))) {
            i++;
        }
        if (i < WINDOW) {
            window.add(i, job);
            if (window.size() > WINDOW) {
                window.removeLast();
            }
        }
    }

    private boolean earlier(Pull<I, S> a, Pull<I, S> b) {
        if (a.tier != b.tier) {
            return a.tier.ordinal() < b.tier.ordinal();
        }
        return a.distance != b.distance ? a.distance < b.distance : a.score > b.score;
    }

    Pull<I, S> next(S active, int room) {
        if (window.isEmpty()) {
            return null;
        }
        var first = window.getFirst();
        if (active != null && first.source != active && first.tier != Tier.FIRST && skips < MAX_SKIPS) {
            for (int i = 1; i < Math.min(room, window.size()); i++) {
                var candidate = window.get(i);
                if (candidate.source == active && (candidate.tier == first.tier
                        || (first.tier == Tier.CURRENT && candidate.tier == Tier.NEXT && room > 2))) {
                    return candidate;
                }
            }
        }
        return first;
    }

    boolean submitted(Pull<I, S> job) {
        boolean jumped = job != window.getFirst();
        skips = jumped ? skips + 1 : 0;
        return jumped;
    }

    static boolean secondStack(int uses, int count, int limit, int room) {
        return limit > 1 && count == limit && uses > count && room > 1;
    }
}
