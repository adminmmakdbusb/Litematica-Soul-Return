package com.soulreturn.print;

import com.mojang.serialization.DataResult;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.TypedDataComponent;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.Objects;
import java.util.Set;

public final class BeVerifier {
    private static final Set<String> VOLATILE_KEYS = Set.of(
            "CookTime", "BurnTime", "CookTimeTotal", "RecipesUsed", "TransferCooldown",
            "CookingTimes", "CookingTotalTimes", "BrewTime", "Fuel", "crafting_ticks_remaining",
            "cooldown", "page", "last_interacted_slot", "id", "x", "y", "z", "DataVersion",
            "NeoForgeData");

    private BeVerifier() {
    }

    public static boolean matches(ClientLevel level, BlockPos pos, CompoundTag expectedTag) {
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (blockEntity == null) {
            return false;
        }
        RegistryOps<Tag> ops = RegistryOps.create(NbtOps.INSTANCE, level.registryAccess());
        CompoundTag expected = expectedTag.copy();
        DataComponentMap expectedComponents = null;
        if (expected.contains("components", Tag.TAG_COMPOUND)) {
            DataResult<DataComponentMap> result = DataComponentMap.CODEC.parse(
                    ops, expected.getCompound("components"));
            expectedComponents = result.result().orElse(null);
            expected.remove("components");
        }
        if (expectedComponents != null) {
            DataComponentMap actualComponents = blockEntity.collectComponents();
            for (TypedDataComponent<?> component : expectedComponents) {
                Object actual = actualComponents.get(component.type());
                if (!Objects.equals(actual, component.value())) {
                    return false;
                }
            }
        }
        CompoundTag actual = blockEntity.saveWithoutMetadata(level.registryAccess());
        if (actual.contains("components", Tag.TAG_COMPOUND)) {
            actual.remove("components");
        }
        normalize(expected);
        normalize(actual);
        for (String key : expected.getAllKeys()) {
            if (!Objects.equals(actual.get(key), expected.get(key))) {
                return false;
            }
        }
        return true;
    }

    private static void normalize(CompoundTag tag) {
        for (String key : VOLATILE_KEYS) {
            tag.remove(key);
        }
    }
}
