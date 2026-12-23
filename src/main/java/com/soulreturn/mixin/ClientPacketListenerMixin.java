package com.soulreturn.mixin;

import com.soulreturn.material.TssBridge;
import com.soulreturn.net.SoulNet;
import com.soulreturn.print.SoulReturnController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundOpenSignEditorPacket;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ClientPacketListener.class, remap = false)
public abstract class ClientPacketListenerMixin {
    @Inject(method = "handleOpenSignEditor", at = @At("HEAD"), cancellable = true, remap = false)
    private void soulreturn$signEditor(ClientboundOpenSignEditorPacket packet, CallbackInfo ci) {
        if (Minecraft.getInstance().isSameThread() && packet.isFrontText()
                && SoulReturnController.get().consumeSignEditor(packet.getPos())) {
            ci.cancel();
        }
    }

    @Inject(method = "handleContainerSetSlot", at = @At("RETURN"), remap = false)
    private void soulreturn$inventorySlot(ClientboundContainerSetSlotPacket packet, CallbackInfo ci) {
        if (packet.getContainerId() == ClientboundContainerSetSlotPacket.PLAYER_INVENTORY) {
            SoulReturnController.get().onInventorySlot(packet.getSlot(), packet.getItem());
        } else if (packet.getContainerId() > 0) {
            TssBridge.onMenuSlot(packet.getContainerId(), packet.getSlot(), packet.getItem());
        }
    }

    @Inject(method = "handleSetCarriedItem", at = @At("RETURN"), remap = false)
    private void soulreturn$carried(ClientboundSetCarriedItemPacket packet, CallbackInfo ci) {
        SoulReturnController.get().onCarried(packet.getSlot());
    }

    @Inject(method = "handleMovePlayer", at = @At("HEAD"), remap = false)
    private void soulreturn$observeServerTeleport(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        SoulReturnController.get().onServerTeleport();
    }

    @Inject(method = "handleSetTime", at = @At("RETURN"), remap = false)
    private void soulreturn$observeTime(ClientboundSetTimePacket packet, CallbackInfo ci) {
        SoulNet.onServerTime(packet.getGameTime());
    }

    @Inject(method = "handleBlockChangedAck", at = @At("RETURN"), remap = false)
    private void soulreturn$observeBlockAck(ClientboundBlockChangedAckPacket packet, CallbackInfo ci) {
        SoulNet.onBlockAck(packet.sequence());
    }
}
