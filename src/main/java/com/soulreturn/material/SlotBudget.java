package com.soulreturn.material;

import java.util.function.IntPredicate;

record SlotBudget(int main, int hotbar, int reserve, boolean handNext) {
    static SlotBudget count(int reserve, int selected, IntPredicate empty) {
        int main = 0;
        int hotbar = 0;
        int next = -1;
        for (int i = 0; i < 36; i++) {
            if (empty.test(i)) {
                if (i < 9) {
                    next = i;
                    hotbar++;
                } else {
                    main++;
                }
            }
        }
        return new SlotBudget(main, hotbar, reserve, next == selected);
    }

    int total() {
        return main + hotbar;
    }

    int publicSlots() {
        return hotbar + Math.max(0, main - reserve);
    }

    boolean shortMain() {
        return main < reserve;
    }

    boolean canPull(boolean direct) {
        return direct ? total() > 0 : publicSlots() > 0 && !shortMain() && !handNext;
    }

    boolean canAssist() {
        return main >= 2 && publicSlots() > 0;
    }
}
