package com.soulreturn.material;

import java.util.function.IntPredicate;

final class SurvivalHand<T> {
    enum Action { READY, WAIT, SELECT, PICK }
    private enum Phase { IDLE, HOTBAR, MAIN, CARRIED, VERIFY, DRAIN }
    static final int TIMEOUT = 60;

    private Phase phase = Phase.IDLE;
    private T wanted;
    private int main;
    private int requested;
    private int received;
    private int started;
    private int useTick = -1;
    private int usedSlot;
    private T usedItem;
    private String failure;
    private int selects;
    private int picks;
    private int confirmed;
    private int redirected;
    private int batches;
    private int boundaryTicks;
    private int waitTicks;
    private int maxPickTicks;
    private int lastSequence;
    private int ackTick = -1;
    private int drainTicks;
    private long timeAtUse;
    private long firstTime;
    private long observedTime;
    private int firstTimeTick;
    private int observedCount;
    private int recoveredSequence = -1;
    private int recoveries;
    private int emptySelects;
    private int emptyRetries;
    private boolean canRecount;

    Action acquire(int tick, T item, int source, int dest, int selected) {
        if (blocked()) {
            return Action.WAIT;
        }
        if (source == selected && source == dest) {
            return Action.READY;
        }
        if (useTick == tick) {
            boundaryTicks++;
            return Action.WAIT;
        }
        wanted = item;
        started = tick;
        requested = dest;
        main = source >= 9 ? source : -1;
        waitTicks++;
        if (main >= 0) {
            picks++;
            received = -1;
            phase = Phase.HOTBAR;
            return Action.PICK;
        }
        selects++;
        received = dest;
        phase = Phase.VERIFY;
        return Action.SELECT;
    }

    void inventorySlot(int slot, T item) {
        if (phase == Phase.HOTBAR && slot >= 0 && slot < 9 && item == wanted) {
            received = slot;
            phase = Phase.MAIN;
        } else if (phase == Phase.MAIN && slot == main) {
            phase = Phase.CARRIED;
        }
    }

    void carried(int slot) {
        if (phase == Phase.CARRIED && slot == received) {
            phase = Phase.VERIFY;
        }
    }

    void exhausted(int tick, int sequence, long serverTime, boolean stackable) {
        timeAtUse = serverTime;
        observedTime = serverTime;
        firstTime = -1;
        firstTimeTick = -1;
        observedCount = -1;
        canRecount = stackable;
        phase = Phase.DRAIN;
        started = tick;
        lastSequence = sequence;
        ackTick = -1;
    }

    boolean retryEmptySelection(int tick, int selected, boolean empty) {
        if (!empty || failure != null || phase != Phase.VERIFY || main >= 0
                || tick <= started || selected != received || emptyRetries >= 3) {
            return false;
        }
        emptySelects++;
        emptyRetries++;
        phase = Phase.IDLE;
        return true;
    }

    void poll(int tick, int selected, T held, int lastAck) {
        poll(tick, selected, held, lastAck, -1, 0);
    }

    void poll(int tick, int selected, T held, int lastAck, long serverTime, int count) {
        if (failure != null || phase == Phase.IDLE || tick <= started) {
            return;
        }
        if (phase == Phase.DRAIN) {
            if (lastAck >= lastSequence && ackTick < 0) {
                ackTick = tick;
            }
            if (selected == usedSlot && (held != usedItem || (ackTick >= 0 && tick - ackTick >= 2))) {
                phase = Phase.IDLE;
            } else if (canRecount && selected == usedSlot && held == usedItem && ackTick < 0
                    && lastAck >= 0 && lastAck >= recoveredSequence && stableRemainder(tick, serverTime, count)) {
                recoveredSequence = lastSequence;
                recoveries++;
                phase = Phase.IDLE;
            } else if (tick - started >= TIMEOUT && (ackTick < 0 || tick - ackTick >= 2)) {
                fail("等待用尽槽同步超时");
            } else {
                if (selected != usedSlot || held != usedItem) {
                    canRecount = false;
                }
                drainTicks++;
            }
        } else if (phase == Phase.VERIFY) {
            if (selected != received || held != wanted) {
                fail("换手后选中槽或材料不符");
                return;
            }
            if (main >= 0) {
                confirmed++;
                maxPickTicks = Math.max(maxPickTicks, tick - started);
                if (received != requested) {
                    redirected++;
                }
            }
            phase = Phase.IDLE;
        } else if (tick - started >= TIMEOUT) {
            fail("等待换手回包超时");
        } else {
            waitTicks++;
        }
    }

    private boolean stableRemainder(int tick, long serverTime, int count) {
        if (count <= 0 || count != observedCount) {
            observedCount = count;
            firstTime = -1;
        }
        if (serverTime <= observedTime) {
            return false;
        }
        observedTime = serverTime;
        if (count <= 0 || serverTime <= timeAtUse) {
            return false;
        }
        if (firstTime < 0) {
            firstTime = serverTime;
            firstTimeTick = tick;
        }
        return serverTime - firstTime >= 20 && tick - firstTimeTick >= 10;
    }

    boolean recounted(int sequence) {
        return sequence >= 0 && recoveredSequence == sequence;
    }

    String drainState() {
        return "sequence=" + lastSequence + " slot=" + usedSlot + " count=" + observedCount
                + " timeAtUse=" + timeAtUse + " firstTime=" + firstTime + " canRecount=" + canRecount;
    }

    boolean permitUse(int tick, T item, int selected, T local, int actual, T held, IntPredicate reselect) {
        if (blocked()) {
            return false;
        }
        if (selected != actual || item == null || item != local || item != held) {
            fail("放置前手持材料不符");
            return false;
        }
        if (useTick != tick) {
            if (!reselect.test(selected)) {
                fail("选中槽发送失败");
                return false;
            }
            emptyRetries = 0;
            batches++;
            useTick = tick;
            usedSlot = selected;
            usedItem = item;
        } else if (selected != usedSlot || usedItem != item) {
            fail("同 tick 手持材料变化");
            return false;
        }
        return true;
    }

    void fail(String reason) {
        if (failure == null) {
            failure = reason;
        }
    }

    boolean draining() {
        return phase == Phase.DRAIN;
    }

    boolean blocked() {
        return phase != Phase.IDLE || failure != null;
    }

    String failure() {
        return failure;
    }

    String summary() {
        return "[DIAG] HAND_SYNC select=" + selects + " pick=" + picks + " confirmed=" + confirmed
                + " redirected=" + redirected + " batches=" + batches + " waitTicks=" + waitTicks
                + " drainTicks=" + drainTicks + " boundaryTicks=" + boundaryTicks + " maxPickTicks=" + maxPickTicks
                + " recounts=" + recoveries + " emptySelects=" + emptySelects + " phase=" + phase + " failure=" + (failure == null ? "-" : failure);
    }
}
