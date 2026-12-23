package com.soulreturn.material;

import static com.soulreturn.material.SlotPressure.Event.*;
import static com.soulreturn.material.SlotPressure.Need.*;
import static com.soulreturn.material.SupplyLedger.Origin.DIRECT;

public final class SlotPressureTest {
    private static void check(boolean result) {
        if (!result) {
            throw new AssertionError();
        }
    }

    public static void main(String[] args) {
        check(CachePolicy.protectedStack(true, false, false, false));
        check(CachePolicy.protectedStack(true, false, true, true));
        check(CachePolicy.protectedStack(false, true, true, true));
        check(CachePolicy.protectedStack(false, false, true, false));
        check(!CachePolicy.protectedStack(false, false, true, true));
        check(!CachePolicy.protectedStack(false, false, false, false));

        var space = new SlotPressure<String>();
        Object sb = new Object();
        Object tss = new Object();
        check(space.block("stone", HOTBAR, 10) == START);
        check(space.consider(null, sb, sb, 9, 0, "lamp", 0) == null);
        check(space.consider(null, sb, sb, 0, 0, "lamp", 0) == null);
        check(space.consider(null, sb, sb, 1, 0, "stone", 0) == null);
        check(space.consider(null, sb, null, 2, 0, "mixed", 0) == null);
        var pick = space.consider(null, sb, tss, 3, 0, "lamp", 1);
        check(pick.slot() == 3 && pick.owner() == tss);
        pick = space.consider(pick, sb, sb, 4, 0, "oak", 10);
        check(pick.slot() == 4 && pick.owner() == sb);
        pick = space.consider(pick, sb, sb, 5, 0, "ice", 3);
        check(pick.slot() == 5 && pick.owner() == sb);
        check(space.consider(pick, sb, tss, 6, 0, "gold", -1) == pick);
        check(space.block("stone", HOTBAR, 11) == WAIT);
        check(space.block("stone", HOTBAR, 50) == NOTICE);
        check(space.block("stone", HOTBAR, 51) == WAIT);
        check(space.block("stone", HOTBAR, 250) == TIMEOUT);
        space.clear(false);
        check(!space.active());

        var ledger = new SupplyLedger<String, Object>();
        ledger.receive("lamp", sb, DIRECT, 64);
        ledger.receive("mixed", tss, DIRECT, 64);
        ledger.receive("mixed", sb, DIRECT, 64);
        check(ledger.received("mixed") && ledger.owner("mixed") == null);
        check(ledger.owner("lamp") == sb && !ledger.received("tool"));
        check(space.block("stone", INVENTORY, 300) == START);
        pick = space.consider(null, tss, ledger.owner("lamp"), 31, 1, "lamp", -1);
        check(pick.slot() == 31 && pick.owner() == sb);
        check(!ledger.canReturn("lamp", tss, 0, 63, 0, 63));
        check(!ledger.canReturn("lamp", sb, 0, 63, 1, 63));
        check(!ledger.canReturn("lamp", sb, 1, 63, 0, 63));
        check(ledger.canReturn("lamp", pick.owner(), 0, 63, 0, 63));
        ledger.sentBack("lamp", 63, true);
        space.clear(true);
        check(!space.active() && space.summary().contains("resolved=1"));
        System.out.println("SlotPressureTest OK");
    }
}
