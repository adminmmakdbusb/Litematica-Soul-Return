package com.soulreturn.material;

import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import static com.soulreturn.material.SurvivalHand.Action.*;

public final class SurvivalHandTest {
    private static final Object ICE = new Object();
    private static final Object QUARTZ = new Object();

    private static void check(boolean ok) {
        if (!ok) {
            throw new AssertionError();
        }
    }

    private static boolean use(SurvivalHand<Object> hand, int tick, int slot, Object item) {
        return hand.permitUse(tick, item, slot, item, slot, item, s -> s == slot);
    }

    private static void staleSnapshot() {
        var hand = new SurvivalHand<Object>();
        check(hand.acquire(172, QUARTZ, 33, 3, 3) == PICK);
        check(!use(hand, 172, 3, QUARTZ));
        hand.poll(173, 3, ICE, 0);
        check(hand.acquire(173, ICE, 3, 3, 3) == WAIT);
        check(!use(hand, 173, 3, ICE));
        hand.carried(3);
        hand.inventorySlot(3, QUARTZ);
        hand.inventorySlot(32, ICE);
        hand.carried(3);
        hand.poll(174, 3, QUARTZ, 0);
        check(hand.blocked());
        hand.inventorySlot(33, ICE);
        hand.carried(5);
        hand.poll(175, 3, QUARTZ, 0);
        check(hand.blocked());
        hand.carried(3);
        hand.poll(176, 3, QUARTZ, 0);
        check(use(hand, 176, 3, QUARTZ));
        check(hand.acquire(176, ICE, 33, 3, 3) == WAIT);
        check(hand.acquire(177, ICE, 33, 3, 3) == PICK);
    }

    private static void batches() {
        var hand = new SurvivalHand<Object>();
        var calls = new AtomicInteger();
        check(hand.acquire(1, ICE, 2, 2, 1) == SELECT);
        hand.poll(1, 2, ICE, -1);
        check(!use(hand, 1, 2, ICE));
        hand.poll(2, 2, ICE, -1);
        for (int i = 0; i < 64; i++) {
            check(hand.acquire(2, ICE, 2, 2, 2) == READY);
            check(hand.permitUse(2, ICE, 2, ICE, 2, ICE, s -> calls.incrementAndGet() == 1));
        }
        check(calls.get() == 1);
        check(hand.acquire(2, QUARTZ, 4, 4, 2) == WAIT);
        check(!use(hand, 2, 4, QUARTZ));
        check(hand.failure() != null);
    }

    private static void faults() {
        for (int fault = 0; fault < 4; fault++) {
            var hand = new SurvivalHand<Object>();
            boolean send = fault != 3;
            check(!hand.permitUse(1, ICE, 3, fault == 0 ? null : ICE, fault == 1 ? 2 : 3,
                    fault == 2 ? QUARTZ : ICE, s -> send));
            check(hand.failure() != null);
        }
        var hand = new SurvivalHand<Object>();
        check(hand.acquire(0, ICE, 9, 0, 2) == PICK);
        check(!hand.retryEmptySelection(1, 0, true));
        hand.inventorySlot(0, QUARTZ);
        hand.inventorySlot(9, ICE);
        hand.carried(0);
        for (int t = 1; t <= SurvivalHand.TIMEOUT; t++) {
            hand.poll(t, 0, ICE, 90);
            check(!use(hand, t, 0, ICE));
        }
        check(hand.failure() != null);
        hand.inventorySlot(0, ICE);
        hand.inventorySlot(9, QUARTZ);
        hand.carried(0);
        hand.poll(100, 0, ICE, 0);
        check(!use(hand, 100, 0, ICE));
        var next = new SurvivalHand<Object>();
        next.carried(0);
        check(next.acquire(1, ICE, 1, 1, 0) == SELECT);
        check(!next.retryEmptySelection(2, 0, true));
        check(!next.retryEmptySelection(2, 1, false));
        next.poll(2, 1, QUARTZ, 0);
        check(next.failure() != null);
        var empty = new SurvivalHand<Object>();
        for (int tick = 0; tick <= 6; tick += 2) {
            check(empty.acquire(tick, ICE, 1, 1, 0) == SELECT);
            check(empty.retryEmptySelection(tick + 1, 1, true) == (tick < 6));
        }
        empty.poll(7, 1, null, 0);
        check(empty.failure() != null);
    }

    private static void depleted() {
        var hand = new SurvivalHand<Object>();
        check(use(hand, 5, 2, ICE));
        hand.exhausted(5, 17, -1, true);
        hand.poll(6, 2, ICE, 16);
        check(!use(hand, 6, 2, ICE));
        hand.poll(7, 2, null, 16);
        check(!hand.blocked());
        check(use(hand, 8, 2, ICE));
        hand.exhausted(8, 18, -1, true);
        hand.poll(9, 2, ICE, 18);
        hand.poll(10, 2, ICE, 18);
        check(hand.blocked());
        hand.poll(11, 2, ICE, 18);
        check(!hand.blocked());
    }

    private static void recount() {
        var hand = new SurvivalHand<Object>();
        check(use(hand, 5, 0, ICE));
        hand.exhausted(5, 18, 100, true);
        for (int t = 6; t < 45; t++) {
            hand.poll(t, 0, ICE, 17, t < 25 ? 100 : 120, 9);
            check(hand.blocked());
        }
        hand.poll(45, 0, ICE, 17, 140, 9);
        check(!hand.blocked() && hand.recounted(18) && !hand.recounted(19));
        check(use(hand, 46, 0, ICE));
        hand.exhausted(46, 19, 140, true);
        for (int t = 47; t <= 106; t++) {
            hand.poll(t, 0, ICE, 17, 140 + 20 * ((t - 46) / 20), 9);
        }
        check(hand.failure() != null);
        for (int mode = 0; mode < 7; mode++) {
            var stalled = new SurvivalHand<Object>();
            check(use(stalled, 1, 0, ICE));
            stalled.exhausted(1, 18, 100, mode != 1);
            for (int t = 2; t <= 61; t++) {
                long time = switch (mode) {
                    case 0 -> 100;
                    case 5 -> t == 2 ? 120 : 140;
                    default -> 100 + 20 * (t / 20);
                };
                stalled.poll(t, mode == 2 ? 1 : 0, ICE, mode == 6 ? -1 : 17, time,
                        mode == 3 ? t : mode == 4 ? 0 : 9);
            }
            check(stalled.failure() != null && !stalled.recounted(18));
        }
        var late = new SurvivalHand<Object>();
        check(use(late, 1, 0, ICE));
        late.exhausted(1, 50, 100, true);
        late.poll(60, 0, ICE, 49);
        late.poll(61, 0, ICE, 50);
        late.poll(62, 0, ICE, 50);
        check(late.blocked() && late.failure() == null);
        late.poll(63, 0, ICE, 50);
        check(!late.blocked() && !late.recounted(50));
    }

    private static void delayedReplies() {
        var random = new Random(172);
        var hand = new SurvivalHand<Object>();
        int tick = 0;
        for (int i = 0; i < 10000; i++) {
            int main = 9 + random.nextInt(27);
            int server = random.nextInt(9);
            int delay = 1 + random.nextInt(15);
            check(hand.acquire(++tick, ICE, main, 3, 3) == PICK);
            for (int dt = 0; dt < delay; dt++) {
                hand.poll(tick, 3, ICE, 0);
                check(!use(hand, tick++, 3, ICE));
            }
            hand.inventorySlot(server, ICE);
            hand.inventorySlot(main, QUARTZ);
            hand.carried(server);
            hand.poll(tick, server, ICE, 0);
            check(hand.acquire(tick, ICE, server, server, server) == READY);
            check(use(hand, tick, server, ICE));
        }
        System.out.println(hand.summary());
    }

    public static void main(String[] args) {
        staleSnapshot();
        batches();
        faults();
        depleted();
        recount();
        delayedReplies();
        System.out.println("SurvivalHandTest OK");
    }
}
