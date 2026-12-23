package com.soulreturn.material;

import java.util.Map;

import static com.soulreturn.material.CachePolicy.Reason.*;
import static com.soulreturn.material.SupplyLedger.Origin.*;

public final class CachePolicyTest {
    private static void check(boolean ok) {
        if (!ok) {
            throw new AssertionError();
        }
    }

    public static void main(String[] args) {
        var reserved = new SlotBudget(2, 0, 2, false);
        var free = new SlotBudget(3, 0, 2, false);
        check(CachePolicy.recycle(reserved, 3, 4, 5) == RANK);
        check(CachePolicy.recycle(reserved, 3, 4, 4) == null);
        check(CachePolicy.recycle(free, 3, 4, 5) == null);
        check(CachePolicy.recycle(free, 0, -1, 0) == FINISHED);
        for (int main = 0; main <= 27; main++) {
            for (int mask = 0; mask < 512; mask++) {
                for (int selected = 0; selected < 9; selected++) {
                    int hotbar = mask, stop = 9 + main;
                    var slots = SlotBudget.count(2, selected, i -> i < 9 ? (hotbar & 1 << i) != 0 : i < stop);
                    check(slots.main() == main && slots.hotbar() == Integer.bitCount(mask));
                    check(slots.canPull(true) == (mask != 0 || main != 0));
                    check(slots.canAssist() == (main > 2 || (main == 2 && mask != 0)));
                    boolean handNext = Integer.highestOneBit(mask) == (1 << selected);
                    check(slots.canPull(false) == (slots.canAssist() && !handNext));
                }
            }
        }

        var supplies = new SupplyLedger<String, Object>();
        Object a = new Object();
        Object b = new Object();
        supplies.receive("ice", a, N2, 64);
        check(!supplies.canReturn("ice", b, 10, 74, 0, 64));
        check(!supplies.canReturn("ice", a, 10, 73, 0, 64));
        check(!supplies.canReturn("ice", a, 10, 74, 32, 33));
        check(supplies.canReturn("ice", a, 10, 74, 32, 32));
        supplies.sentBack("ice", 32, true);
        supplies.sentBack("ice", 16, false);
        check(!supplies.canReturn("ice", a, 10, 74, 0, 17));
        var initial = Map.of("ice", 10);
        var now = Map.of("ice", 20);
        check(supplies.remaining(initial, now) == 10);
        check(supplies.summary(initial, now).contains("N2=64/6/32/16/10"));
        supplies.receive("ice", b, DIRECT, 5);
        check(!supplies.canReturn("ice", a, 10, 20, 0, 5));
        check(!supplies.canReturn("ice", b, 10, 20, 0, 5));
        check(supplies.summary(initial, now).contains("mixedSourceExtra=10"));
        check(supplies.summary(initial, now).contains("MIXED=69/11/32/16/10"));
        supplies.depleted("ice");
        supplies.receive("ice", b, DIRECT, 16);
        check(supplies.canReturn("ice", b, 0, 16, 0, 16));
        check(!supplies.canReturn("ice", a, 0, 16, 0, 16));
        check(!supplies.canReturn("ice", b, 0, 64, 0, 17));
        System.out.println("CachePolicyTest OK (129024 inventory combinations)");
    }
}
