package com.soulreturn.print;

import static com.soulreturn.print.LayerSettle.Result.*;

public final class LayerSettleTest {
    private static void check(boolean ok) {
        if (!ok) {
            throw new AssertionError();
        }
    }

    public static void main(String[] args) {
        LayerSettle settle = new LayerSettle();
        for (int i = 0; i < 100; i++) {
            check(settle.poll(101, 100) == WAIT);
        }
        check(settle.poll(101, 101) == WAIT);
        check(settle.poll(101, 102) == WAIT);
        check(settle.poll(101, 102) == READY);
        settle.reset();
        for (int i = 0; i < 100; i++) {
            check(settle.poll(102, 101) == WAIT);
        }
        check(settle.poll(102, 101) == TIMEOUT);
        settle.reset();
        check(settle.poll(103, 102, true) == WAIT);
        check(settle.poll(103, 102, true) == WAIT);
        check(settle.poll(103, 102, true) == READY);
        check(settle.poll(104, 102, false) == WAIT);
        settle.reset();
        check(settle.poll(-1, -1) == WAIT);
        check(settle.poll(-1, -1) == WAIT);
        check(settle.poll(-1, -1) == READY);
        System.out.println("LayerSettleTest OK");
    }
}
