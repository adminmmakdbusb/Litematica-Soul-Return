package com.soulreturn.print;

import com.mojang.serialization.DataResult;
import com.soulreturn.litematica.SoulTarget;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.CeilingHangingSignBlock;
import net.minecraft.world.level.block.WallHangingSignBlock;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class CreativeItems {
    private CreativeItems() {
    }

    public static ItemStack build(SoulTarget target, ClientLevel level) {
        ItemStack stack = new ItemStack(target.item);
        BlockState state = target.targetState;
        if (stack.getItem() instanceof BlockItem) {
            Map<String, String> props = PropertyRules.strongProperties(state);
            if (!props.isEmpty()) {
                stack.set(DataComponents.BLOCK_STATE, new BlockItemStateProperties(props));
            }
        }
        if (state.hasBlockEntity()) {
            if (target.beNbt != null) {
                applyBlockEntityData(stack, target, level);
            }
        }
        return stack;
    }

    private static void applyBlockEntityData(ItemStack stack, SoulTarget target, ClientLevel level) {
        CompoundTag tag = target.beNbt.copy();
        RegistryOps<Tag> ops = RegistryOps.create(NbtOps.INSTANCE, level.registryAccess());
        if (tag.contains("components", Tag.TAG_COMPOUND)) {
            CompoundTag componentsTag = tag.getCompound("components");
            DataResult<DataComponentMap> result = DataComponentMap.CODEC.parse(ops, componentsTag);
            DataComponentMap map = result.result().orElse(null);
            if (map != null) {
                stack.applyComponents(map);
            }
            tag.remove("components");
        }
        tag.remove("x");
        tag.remove("y");
        tag.remove("z");
        migrateLegacyItems(tag, stack, ops);
        String id = tag.getString("id");
        if (id.isEmpty()) {
            String inferred = beIdFor(target.targetState.getBlock());
            if (inferred != null) {
                tag.putString("id", inferred);
            }
        }
        if (!tag.isEmpty() && !tag.getString("id").isEmpty()) {
            stack.set(DataComponents.BLOCK_ENTITY_DATA, CustomData.of(tag));
        }
    }

    private static void migrateLegacyItems(CompoundTag tag, ItemStack stack, RegistryOps<Tag> ops) {
        if (!tag.contains("Items", Tag.TAG_LIST)) {
            return;
        }
        ListTag list = tag.getList("Items", Tag.TAG_COMPOUND);
        if (list.isEmpty()) {
            tag.remove("Items");
            return;
        }
        int maxSlot = 0;
        List<CompoundTag> entries = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i).copy();
            int slot = entry.getInt("Slot");
            if (slot < 0 || slot >= 256) {
                continue;
            }
            maxSlot = Math.max(maxSlot, slot);
            entries.add(entry);
        }
        List<ItemStack> items = new ArrayList<>();
        for (int i = 0; i <= maxSlot; i++) {
            items.add(ItemStack.EMPTY);
        }
        boolean any = false;
        for (CompoundTag entry : entries) {
            int slot = entry.getInt("Slot");
            entry.remove("Slot");
            DataResult<ItemStack> result = ItemStack.CODEC.parse(ops, entry);
            ItemStack parsed = result.result().orElse(ItemStack.EMPTY);
            if (!parsed.isEmpty() && slot < items.size()) {
                items.set(slot, parsed);
                any = true;
            }
        }
        if (any) {
            stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(items));
            tag.remove("Items");
        }
    }

    private static String beIdFor(net.minecraft.world.level.block.Block block) {
        if (block instanceof SignBlock) {
            BlockEntityType<?> type = (block instanceof WallHangingSignBlock
                    || block instanceof CeilingHangingSignBlock)
                    ? BlockEntityType.HANGING_SIGN : BlockEntityType.SIGN;
            return BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type).toString();
        }
        return null;
    }
}
