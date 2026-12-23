package com.soulreturn.print;

final class LayerSettle {
    enum Result { WAIT, READY, TIMEOUT }
    private static final int ACK_TIMEOUT_TICKS = 100;
    private static final int POST_ACK_TICKS = 2;
    private int waiting;
    private int settled;

    void reset() {
        waiting = 0;
        settled = 0;
    }

    Result poll(int sent, int ack) {
        return poll(sent, ack, false);
    }

    Result poll(int sent, int ack, boolean recount) {
        if (sent >= 0 && ack < sent && !recount) {
            settled = 0;
            return ++waiting > ACK_TIMEOUT_TICKS ? Result.TIMEOUT : Result.WAIT;
        }
        return settled++ < POST_ACK_TICKS ? Result.WAIT : Result.READY;
    }
}
