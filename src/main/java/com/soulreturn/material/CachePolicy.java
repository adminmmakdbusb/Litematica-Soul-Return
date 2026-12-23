package com.soulreturn.material;

final class CachePolicy {
    enum Reason {
        FINISHED, RESERVE, RANK, PARK, CROSS, CROSS_RESERVE, INITIAL;

        boolean cross() {
            return this == CROSS || this == CROSS_RESERVE;
        }

        boolean printer() {
            return this == PARK || this == CROSS || this == INITIAL;
        }
    }

    static boolean protectedStack(boolean tool, boolean special, boolean sensitiveBlock, boolean cachedBlock) {
        return tool || special || (sensitiveBlock && !cachedBlock);
    }

    static Reason recycle(SlotBudget slots, int remaining, int score, int highScore) {
        if (remaining <= 0) {
            return Reason.FINISHED;
        }
        return slots.publicSlots() == 0 && highScore > score ? Reason.RANK : null;
    }
}
