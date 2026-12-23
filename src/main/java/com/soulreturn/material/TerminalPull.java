package com.soulreturn.material;

// Evidence for one SHIFT_PULL in one terminal menu
final class TerminalPull {
    static final int WAIT = -1;
    static final int TIMEOUT = 60;
    final int inventoryBefore, stockBefore, limit;
    private final long emptySlots;
    private int acknowledgedSlot = -1;
    private int acknowledgedAmount;

    TerminalPull(int inventoryBefore, int stockBefore, int limit, long emptySlots) {
        this.inventoryBefore = inventoryBefore;
        this.stockBefore = stockBefore;
        this.limit = limit;
        this.emptySlots = emptySlots;
    }

    void updateSlot(int slot, int amount) {
        if (slot < 0 || slot >= 36 || (emptySlots & (1L << slot)) == 0) {
            return;
        }
        if (amount > 0 && amount <= limit) {
            acknowledgedSlot = slot;
            acknowledgedAmount = amount;
        } else if (slot == acknowledgedSlot) {
            acknowledgedSlot = -1;
            acknowledgedAmount = 0;
        }
    }

    int slot() {
        return acknowledgedSlot;
    }

    int poll(int elapsed, int inventory, int stock, int liveSlotCount) {
        int gain = inventory - inventoryBefore;
        int debit = Math.max(0, stockBefore - stock);
        if (gain > 0 && gain <= limit) {
            if (debit >= gain) {
                return Math.min(debit, limit);
            }
            if (debit > 0 && gain == acknowledgedAmount && gain == liveSlotCount) {
                return gain;
            }
        }
        if (elapsed < TIMEOUT) {
            return WAIT;
        }
        return gain < 0 || gain > limit ? 0 : Math.min(debit, limit);
    }
}
