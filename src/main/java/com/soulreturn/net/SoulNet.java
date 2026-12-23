package com.soulreturn.net;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

public final class SoulNet {
    private static volatile boolean active;
    private static volatile int lastAck = -1;
    private static volatile long serverTime = -1;
    private static volatile long lastAckMillis;
    private static final ThreadLocal<Boolean> BYPASS = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private SoulNet() {
    }

    public static void activate() {
        lastAck = -1;
        serverTime = -1;
        lastAckMillis = System.currentTimeMillis();
        active = true;
    }

    public static void deactivate() {
        active = false;
        BYPASS.remove();
    }

    public static boolean isActive() {
        return active;
    }

    public static boolean shouldBlockOutgoing(Packet<?> packet) {
        return active && !Boolean.TRUE.equals(BYPASS.get()) && packet instanceof ServerboundMovePlayerPacket;
    }

    public static boolean send(Packet<?> packet) {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (connection == null) {
            return false;
        }
        BYPASS.set(Boolean.TRUE);
        try {
            connection.send(packet);
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            BYPASS.remove();
        }
    }

    public static void onServerTime(long time) {
        if (active) {
            serverTime = time;
        }
    }

    public static long serverTime() {
        return serverTime;
    }

    public static void onBlockAck(int sequence) {
        if (sequence > lastAck) {
            lastAck = sequence;
            lastAckMillis = System.currentTimeMillis();
        }
    }

    public static int lastAck() {
        return lastAck;
    }

    public static long lastAckMillis() {
        return lastAckMillis;
    }
}
