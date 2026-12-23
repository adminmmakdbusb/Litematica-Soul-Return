package com.soulreturn.material;

import static com.soulreturn.material.TerminalPull.WAIT;

public final class TerminalPullTest {
    private static void expect(int expected, int actual) {
        if (actual != expected) {
            throw new AssertionError("Expected " + expected + " got " + actual);
        }
    }

    public static void main(String[] args) {
        for (int tick : new int[]{13, 17, 30, 59, 60}) {
            var pull = new TerminalPull(0, 1884870, 64, 1L << 35);
            for (int i = 1; i < tick; i++) {
                expect(WAIT, pull.poll(i, 0, 1884870, 0));
            }
            expect(64, pull.poll(tick, 64, 1884394, 0));
        }
        var second = new TerminalPull(64, 962131, 64, 1L << 5);
        expect(WAIT, second.poll(1, 64, 961683, 0));
        expect(64, second.poll(2, 105, 961683, 0));
        var small = new TerminalPull(0, 63, 16, 1L);
        expect(16, small.poll(3, 9, 0, 0));
        var redstone = new TerminalPull(0, 6844, 64, 1L << 35);
        expect(WAIT, redstone.poll(2, 64, 6826, 64));
        redstone.updateSlot(34, 64);
        redstone.updateSlot(36, 64);
        expect(-1, redstone.slot());
        redstone.updateSlot(35, 64);
        expect(35, redstone.slot());
        expect(WAIT, redstone.poll(3, 64, 6826, 63));
        expect(WAIT, redstone.poll(4, 64, 6844, 64));
        expect(64, redstone.poll(5, 64, 6826, 64));
        redstone.updateSlot(35, 0);
        expect(-1, redstone.slot());
        expect(WAIT, redstone.poll(6, 64, 6826, 64));
        expect(18, redstone.poll(60, 64, 6826, 64));
        expect(0, redstone.poll(60, 0, 6844, 0));
        expect(0, redstone.poll(60, 65, 6380, 0));
        expect(0, second.poll(60, 50, 961683, 0));
        System.out.println("TerminalPullTest OK (delayed packets, partial and scaled stock, slot evidence)");
    }
}
