package com.soulreturn.print;

import com.soulreturn.litematica.SoulTarget;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.StandingAndWallBlockItem;
import net.minecraft.world.level.block.AttachedStemBlock;
import net.minecraft.world.level.block.BaseCoralPlantTypeBlock;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.CandleCakeBlock;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CommandBlock;
import net.minecraft.world.level.block.CoralBlock;
import net.minecraft.world.level.block.EndGatewayBlock;
import net.minecraft.world.level.block.EndPortalBlock;
import net.minecraft.world.level.block.FlowerPotBlock;
import net.minecraft.world.level.block.FrostedIceBlock;
import net.minecraft.world.level.block.KelpBlock;
import net.minecraft.world.level.block.KelpPlantBlock;
import net.minecraft.world.level.block.LecternBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.WaterlilyBlock;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.SeagrassBlock;
import net.minecraft.world.level.block.SeaPickleBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.SpawnerBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TallSeagrassBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.TrialSpawnerBlock;
import net.minecraft.world.level.block.TripWireBlock;
import net.minecraft.world.level.block.TripWireHookBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.WallBannerBlock;
import net.minecraft.world.level.block.WallHangingSignBlock;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.WallSkullBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.BaseCoralWallFanBlock;
import net.minecraft.world.level.block.RedstoneWallTorchBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.LevelReader;
import net.minecraft.core.BlockPos;

import java.util.List;

public final class TargetClassifier {
    private TargetClassifier() {
    }

    public static void classifyAll(List<SoulTarget> targets, LevelReader level, boolean creative) {
        for (SoulTarget target : targets) {
            classify(target, level, creative);
        }
    }

    public static void classify(SoulTarget target, LevelReader level, boolean creative) {
        BlockState state = target.targetState;
        if (isAuto(state)) {
            target.auto = true;
            target.reason = "AUTO";
            return;
        }
        if (isSourceFluid(state)) {
            target.item = state.is(Blocks.WATER) ? Items.WATER_BUCKET : Items.LAVA_BUCKET;
            target.itemCount = 1;
            target.fluidSource = true;
            target.supported = true;
            return;
        }
        if (state.getBlock() instanceof LiquidBlock) {
            target.auto = true;
            target.reason = "流动流体(随水源生成)";
            return;
        }
        if (state.hasProperty(BlockStateProperties.WATERLOGGED)
                && state.getValue(BlockStateProperties.WATERLOGGED)) {
            reject(target, "含水");
            return;
        }
        if (isFluidLike(state)) {
            reject(target, "流体");
            return;
        }
        String unsupported = unsupportedReason(state);
        if (unsupported != null) {
            reject(target, unsupported);
            return;
        }
        ItemStack clone = state.getBlock().getCloneItemStack(level, target.pos, state);
        if (clone == null) {
            reject(target, "无物品");
            return;
        }
        Item item = clone.getItem();
        if (item == Items.AIR || clone.isEmpty()) {
            reject(target, "无物品");
            return;
        }
        if (!itemMatchesBlock(clone, state)) {
            reject(target, "无物品/变体");
            return;
        }
        target.plainSign = !creative && (state.getBlock().getClass() == WallSignBlock.class
                || state.getBlock().getClass() == StandingSignBlock.class)
                && BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace().equals("minecraft");
        if (state.hasBlockEntity() && isProtectedBe(state) && !target.plainSign) {
            target.protectedBe = true;
            target.reason = "BE权限";
            target.status = SoulTarget.STATUS_BE_PERM;
            return;
        }
        target.item = item;
        target.itemCount = quantity(state);
        target.supported = true;
        if (!creative && !target.plainSign && target.beNbt != null && state.hasBlockEntity()) {
            target.beDataMissing = true;
        }
    }

    private static void reject(SoulTarget target, String reason) {
        target.supported = false;
        target.reason = reason;
        target.status = SoulTarget.STATUS_UNSUPPORTED;
    }

    public static boolean isAuto(BlockState state) {
        if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                && state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER) {
            return true;
        }
        return state.hasProperty(BlockStateProperties.BED_PART)
                && state.getValue(BlockStateProperties.BED_PART) == BedPart.HEAD;
    }

    private static boolean isFluidLike(BlockState state) {
        return !state.getFluidState().isEmpty() && state.getFluidState().isSource();
    }

    private static boolean isSourceFluid(BlockState state) {
        if (!(state.getBlock() instanceof LiquidBlock) || !state.hasProperty(LiquidBlock.LEVEL)) {
            return false;
        }
        return state.getValue(LiquidBlock.LEVEL) == 0 && state.getFluidState().isSource();
    }

    public static boolean isProtectedBe(BlockState state) {
        if (!state.hasBlockEntity()) {
            return false;
        }
        return state.getBlock() instanceof CommandBlock
                || state.getBlock() instanceof SignBlock
                || state.getBlock() instanceof LecternBlock
                || state.getBlock() instanceof SpawnerBlock
                || state.getBlock() instanceof TrialSpawnerBlock;
    }

    private static String unsupportedReason(BlockState state) {
        if (state.getBlock() instanceof CandleCakeBlock) {
            return "蜡烛蛋糕";
        }
        if (state.getBlock() instanceof FlowerPotBlock && state.getBlock() != Blocks.FLOWER_POT) {
            return "花盆植物";
        }
        if (state.getBlock() instanceof PistonHeadBlock || state.getBlock() instanceof MovingPistonBlock) {
            return "活塞头";
        }
        if (state.getBlock() instanceof NetherPortalBlock || state.getBlock() instanceof EndPortalBlock
                || state.getBlock() instanceof EndGatewayBlock) {
            return "传送门/折跃门";
        }
        if (state.getBlock() instanceof BubbleColumnBlock || state.getBlock() instanceof FrostedIceBlock) {
            return "机制方块";
        }
        if (state.getBlock() instanceof BaseFireBlock) {
            return "火焰";
        }
        if (state.getBlock() instanceof TallSeagrassBlock) {
            return "高海草";
        }
        if (state.getBlock() instanceof MultifaceBlock) {
            return "多面附着";
        }
        if (state.getBlock() instanceof VineBlock) {
            return "藤蔓";
        }
        if (state.getBlock() instanceof CocoaBlock) {
            return "可可";
        }
        if (state.getBlock() instanceof TripWireBlock || state.getBlock() instanceof TripWireHookBlock) {
            return "绊线";
        }
        if (state.getBlock() instanceof BaseCoralPlantTypeBlock || state.getBlock() instanceof CoralBlock) {
            return "珊瑚(需水)";
        }
        if (state.getBlock() instanceof SeagrassBlock || state.getBlock() instanceof KelpBlock
                || state.getBlock() instanceof KelpPlantBlock || state.getBlock() instanceof SeaPickleBlock) {
            return "水生植物";
        }
        if (state.getBlock() instanceof WaterlilyBlock) {
            return "睡莲(需水)";
        }
        if (state.getBlock() instanceof AttachedStemBlock) {
            return "附着茎";
        }
        return null;
    }

    private static boolean itemMatchesBlock(ItemStack clone, BlockState state) {
        Item item = clone.getItem();
        if (!(item instanceof BlockItem blockItem)) {
            return false;
        }
        if (blockItem.getBlock() == state.getBlock()) {
            return true;
        }
        if (item instanceof StandingAndWallBlockItem) {
            return isWallVariant(state.getBlock());
        }
        return false;
    }

    private static boolean isWallVariant(net.minecraft.world.level.block.Block block) {
        return block instanceof WallTorchBlock
                || block instanceof RedstoneWallTorchBlock
                || block instanceof WallSignBlock
                || block instanceof WallBannerBlock
                || block instanceof WallSkullBlock
                || block instanceof WallHangingSignBlock
                || block instanceof BaseCoralWallFanBlock;
    }

    public static int quantity(BlockState state) {
        if (state.getBlock() instanceof SlabBlock
                && state.hasProperty(BlockStateProperties.SLAB_TYPE)
                && state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE) {
            return 2;
        }
        if (state.getBlock() instanceof SnowLayerBlock
                && state.hasProperty(BlockStateProperties.LAYERS)) {
            return Math.max(1, state.getValue(BlockStateProperties.LAYERS));
        }
        if (state.hasProperty(BlockStateProperties.CANDLES)) {
            return Math.max(1, state.getValue(BlockStateProperties.CANDLES));
        }
        if (state.hasProperty(BlockStateProperties.PICKLES)) {
            return Math.max(1, state.getValue(BlockStateProperties.PICKLES));
        }
        if (state.hasProperty(BlockStateProperties.EGGS)) {
            return Math.max(1, state.getValue(BlockStateProperties.EGGS));
        }
        if (state.hasProperty(BlockStateProperties.FLOWER_AMOUNT)) {
            return Math.max(1, state.getValue(BlockStateProperties.FLOWER_AMOUNT));
        }
        return 1;
    }
}
