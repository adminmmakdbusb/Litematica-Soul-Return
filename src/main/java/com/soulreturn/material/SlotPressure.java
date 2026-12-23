package com.soulreturn.material;

final class SlotPressure<T> {
    enum Need { HOTBAR, INVENTORY }
    enum Event { START, WAIT, NOTICE, TIMEOUT }

    private T item;
    private Need need;
    private int since;
    private int notice;
    private int episodes;
    private int waits;
    private int resolved;

    Event block(T item, Need need, int tick) {
        waits++;
        if (this.item != item || this.need != need) {
            this.item = item;
            this.need = need;
            since = tick;
            notice = tick + 40;
            episodes++;
            return Event.START;
        }
        if (tick - since >= 240) {
            return Event.TIMEOUT;
        }
        if (tick >= notice) {
            notice = tick + 60;
            return Event.NOTICE;
        }
        return Event.WAIT;
    }

    void clear(boolean recovered) {
        if (active() && recovered) {
            resolved++;
        }
        item = null;
        need = null;
    }

    T item() {
        return item;
    }

    boolean active() {
        return need != null;
    }

    boolean hotbar() {
        return need == Need.HOTBAR;
    }

    record Pick<S>(int slot, S owner, int score) {}

    <S> Pick<S> consider(Pick<S> best, S active, S owner, int slot, int selected, T candidate, int score) {
        if (!active() || owner == null || candidate == item
                || (hotbar() && (slot == selected || slot >= 9))) {
            return best;
        }
        if (best != null) {
            boolean sameSession = owner == active;
            if (sameSession != (best.owner == active)) {
                return sameSession ? new Pick<>(slot, owner, score) : best;
            }
            if (score >= best.score) {
                return best;
            }
        }
        return new Pick<>(slot, owner, score);
    }

    String summary() {
        return " episodes=" + episodes + " resolved=" + resolved + " blockedCalls=" + waits;
    }
}
