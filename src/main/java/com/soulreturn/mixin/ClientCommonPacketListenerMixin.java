package com.soulreturn.mixin;

import com.soulreturn.material.TssBridge;
import com.soulreturn.net.SoulNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.neoforged.neoforge.network.payload.ClientboundCustomSetTimePayload;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ClientCommonPacketListenerImpl.class, remap = false)
public abstract class ClientCommonPacketListenerMixin {
    @Inject(method = "send", at = @At("HEAD"), cancellable = true, remap = false)
    private void soulreturn$interceptPlayerPosition(Packet<?> packet, CallbackInfo ci) {
        if (SoulNet.shouldBlockOutgoing(packet)) {
            ci.cancel();
        }
    }

    @Inject(method = "handleCustomPayload(Lnet/minecraft/network/protocol/common/ClientboundCustomPayloadPacket;)V",
            at = @At("HEAD"), cancellable = true, remap = false)
    private void soulreturn$observePayload(ClientboundCustomPayloadPacket packet, CallbackInfo ci) {
        if (packet.payload() instanceof ClientboundCustomSetTimePayload time) {
            if (SoulNet.isActive()) {
                Minecraft.getInstance().execute(() -> SoulNet.onServerTime(time.gameTime()));
            }
        } else if (TssBridge.handlePayload(packet.payload())) {
            ci.cancel();
        }
    }
}
