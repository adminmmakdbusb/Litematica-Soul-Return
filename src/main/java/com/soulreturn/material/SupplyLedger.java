package com.soulreturn.material;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

final class SupplyLedger<I, S> {
    enum Origin { DIRECT, CURRENT, NEXT, N2, MIXED, UNKNOWN }

    private static final class Account<S> {
        S source;
        Origin origin;
        int available;
        int pulled;
        int recycled;
        int returned;

        int extra(int initial, int now) {
            return Math.min(Math.max(0, now - initial), available);
        }
    }

    private final Map<I, Account<S>> accounts = new HashMap<>();
    private final Map<Origin, Integer> incoming = new EnumMap<>(Origin.class);

    void receive(I item, S source, Origin origin, int amount) {
        Account<S> a = accounts.computeIfAbsent(item, key -> new Account<>());
        if (a.available == 0) {
            a.source = source;
        }
        if (a.pulled == 0) {
            a.origin = origin;
        }
        if (a.source != source) {
            a.source = null;
        }
        if (a.origin != origin) {
            a.origin = Origin.MIXED;
        }
        a.available += amount;
        a.pulled += amount;
        incoming.merge(origin, amount, Integer::sum);
    }

    void depleted(I item) {
        Account<S> account = accounts.get(item);
        if (account != null) {
            account.available = 0;
        }
    }

    void sentBack(I item, int amount, boolean recycle) {
        Account<S> a = accounts.get(item);
        a.available = Math.max(0, a.available - amount);
        if (recycle) {
            a.recycled += amount;
        } else {
            a.returned += amount;
        }
    }

    S owner(I item) {
        Account<S> account = accounts.get(item);
        return account == null ? null : account.source;
    }

    boolean outstanding(I item) {
        Account<S> a = accounts.get(item);
        return a != null && a.available > 0;
    }

    boolean received(I item) {
        return accounts.containsKey(item);
    }

    boolean canReturn(I item, S source, int initial, int now, int reserved, int stack) {
        Account<S> a = accounts.get(item);
        return source != null && a != null && source == a.source && stack > 0
                && stack <= a.extra(initial, now) - reserved;
    }

    int remaining(Map<I, Integer> initial, Map<I, Integer> now) {
        int total = 0;
        for (var e : accounts.entrySet()) {
            I item = e.getKey();
            total += e.getValue().extra(initial.getOrDefault(item, 0), now.getOrDefault(item, 0));
        }
        return total;
    }

    String summary(Map<I, Integer> initial, Map<I, Integer> now) {
        Map<Origin, Totals> groups = new EnumMap<>(Origin.class);
        int mixedSourceExtra = 0;
        for (var e : accounts.entrySet()) {
            I item = e.getKey();
            Account<S> a = e.getValue();
            int extra = a.extra(initial.getOrDefault(item, 0), now.getOrDefault(item, 0));
            Totals totals = groups.computeIfAbsent(a.origin, key -> new Totals());
            totals.pulled += a.pulled;
            totals.recycled += a.recycled;
            totals.returned += a.returned;
            totals.extra += extra;
            if (a.source == null) {
                mixedSourceExtra += extra;
            }
        }
        StringBuilder result = new StringBuilder("[DIAG] SUPPLY incoming=").append(incoming)
                .append(" mixedSourceExtra=").append(mixedSourceExtra)
                .append(" byItem(pulled/usedEstimate/gc/returned/extra)");
        groups.forEach((origin, totals) -> result.append(' ').append(origin).append('=').append(totals));
        return result.toString();
    }

    private static final class Totals {
        int pulled;
        int recycled;
        int returned;
        int extra;

        @Override
        public String toString() {
            int estimated = pulled - recycled - returned - extra;
            return pulled + "/" + estimated + "/" + recycled + "/" + returned + "/" + extra;
        }
    }
}
