package com.soulreturn.print;

import com.soulreturn.litematica.SoulTarget;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.Property;

public final class Verifier {
    private Verifier() {
    }

    public static int verify(SoulTarget target, ClientLevel level, boolean creative) {
        if (!level.hasChunkAt(target.pos)) {
            return SoulTarget.STATUS_MISSING;
        }
        BlockState state = level.getBlockState(target.pos);
        if (state.isAir()) {
            return target.auto ? SoulTarget.STATUS_AUTO_MISSING : SoulTarget.STATUS_MISSING;
        }
        if (state.getBlock() != target.targetState.getBlock()) {
            if (state.canBeReplaced()) {
                return target.auto ? SoulTarget.STATUS_AUTO_MISSING : SoulTarget.STATUS_MISSING;
            }
            return target.sentOnce ? SoulTarget.STATUS_TYPE_WRONG : SoulTarget.STATUS_OCCUPIED;
        }
        boolean derivedOnly = false;
        boolean strongMatch = true;
        for (Property<?> property : target.targetState.getProperties()) {
            boolean equal = PropertyRules.valuesEqual(state, target.targetState, property);
            if (PropertyRules.isDerived(target.targetState, property)) {
                if (!equal) {
                    derivedOnly = true;
                }
            } else if (!equal) {
                strongMatch = false;
                break;
            }
        }
        if (!strongMatch) {
            if (isQuantityUpgrade(target.targetState, state)) {
                return target.auto ? SoulTarget.STATUS_AUTO_MISSING : SoulTarget.STATUS_MISSING;
            }
            return SoulTarget.STATUS_PROP_WRONG;
        }
        if (state.hasBlockEntity()) {
            if (!creative && !target.plainSign) {
                if (target.beNbt != null) {
                    return SoulTarget.STATUS_BE_UNSUPPORTED;
                }
            } else if (target.beNbt != null) {
                boolean matches;
                try {
                    matches = BeVerifier.matches(level, target.pos, target.beNbt);
                } catch (Throwable t) {
                    matches = false;
                }
                if (!matches) {
                    return SoulTarget.STATUS_BE_UNSUPPORTED;
                }
            }
        }
        return derivedOnly ? SoulTarget.STATUS_DERIVED_WARN : SoulTarget.STATUS_CORRECT;
    }

    public static boolean strongMatch(SoulTarget target, ClientLevel level) {
        if (!level.hasChunkAt(target.pos)) {
            return false;
        }
        BlockState state = level.getBlockState(target.pos);
        if (state.getBlock() != target.targetState.getBlock()) {
            return false;
        }
        for (Property<?> property : target.targetState.getProperties()) {
            if (PropertyRules.isDerived(target.targetState, property)) {
                continue;
            }
            if (!PropertyRules.valuesEqual(state, target.targetState, property)) {
                return false;
            }
        }
        return true;
    }

    public static boolean isQuantityUpgrade(BlockState target, BlockState current) {
        if (current.getBlock() != target.getBlock()) {
            return false;
        }
        if (target.getBlock() instanceof SlabBlock
                && target.hasProperty(BlockStateProperties.SLAB_TYPE)
                && current.hasProperty(BlockStateProperties.SLAB_TYPE)
                && target.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE
                && current.getValue(BlockStateProperties.SLAB_TYPE) != SlabType.DOUBLE) {
            return true;
        }
        if (target.getBlock() instanceof LiquidBlock && current.getBlock() == target.getBlock()
                && target.hasProperty(LiquidBlock.LEVEL) && current.hasProperty(LiquidBlock.LEVEL)
                && target.getValue(LiquidBlock.LEVEL) == 0
                && current.getValue(LiquidBlock.LEVEL) != 0) {
            return true;
        }
        if (target.hasProperty(BlockStateProperties.LAYERS) && current.hasProperty(BlockStateProperties.LAYERS)
                && target.getValue(BlockStateProperties.LAYERS) > current.getValue(BlockStateProperties.LAYERS)) {
            return true;
        }
        if (target.hasProperty(BlockStateProperties.CANDLES) && current.hasProperty(BlockStateProperties.CANDLES)
                && target.getValue(BlockStateProperties.CANDLES) > current.getValue(BlockStateProperties.CANDLES)) {
            return true;
        }
        if (target.hasProperty(BlockStateProperties.PICKLES) && current.hasProperty(BlockStateProperties.PICKLES)
                && target.getValue(BlockStateProperties.PICKLES) > current.getValue(BlockStateProperties.PICKLES)) {
            return true;
        }
        if (target.hasProperty(BlockStateProperties.EGGS) && current.hasProperty(BlockStateProperties.EGGS)
                && target.getValue(BlockStateProperties.EGGS) > current.getValue(BlockStateProperties.EGGS)) {
            return true;
        }
        return target.hasProperty(BlockStateProperties.FLOWER_AMOUNT)
                && current.hasProperty(BlockStateProperties.FLOWER_AMOUNT)
                && target.getValue(BlockStateProperties.FLOWER_AMOUNT)
                > current.getValue(BlockStateProperties.FLOWER_AMOUNT);
    }
}
