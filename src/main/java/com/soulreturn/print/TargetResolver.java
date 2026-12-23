package com.soulreturn.print;

import com.soulreturn.litematica.SoulTarget;
import com.soulreturn.path.PathFinder;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.AmethystClusterBlock;
import net.minecraft.world.level.block.BannerBlock;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.BaseCoralWallFanBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.CeilingHangingSignBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DiodeBlock;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DropperBlock;
import net.minecraft.world.level.block.EndRodBlock;
import net.minecraft.world.level.block.FaceAttachedHorizontalDirectionalBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.LightningRodBlock;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.RedstoneTorchBlock;
import net.minecraft.world.level.block.RedstoneWallTorchBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.SkullBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.TorchBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.WallBannerBlock;
import net.minecraft.world.level.block.WallHangingSignBlock;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.WallSkullBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.ArrayList;
import java.util.List;

public final class TargetResolver {
    private TargetResolver() {
    }

    public static final class Action {
        public final BlockPos clickPos;
        public final Direction face;
        public final Vec3 hitVec;
        public final float yaw;
        public final float pitch;
        public final int uses;
        public final boolean needsRotation;
        public final boolean bucketUse;

        Action(BlockPos clickPos, Direction face, Vec3 hitVec, float yaw, float pitch, int uses,
               boolean needsRotation) {
            this(clickPos, face, hitVec, yaw, pitch, uses, needsRotation, false);
        }

        Action(BlockPos clickPos, Direction face, Vec3 hitVec, float yaw, float pitch, int uses,
               boolean needsRotation, boolean bucketUse) {
            this.clickPos = clickPos;
            this.face = face;
            this.hitVec = hitVec;
            this.yaw = yaw;
            this.pitch = pitch;
            this.uses = uses;
            this.needsRotation = needsRotation;
            this.bucketUse = bucketUse;
        }
    }

    public static Action resolve(SoulTarget target, ClientLevel level, boolean creative, BlockState current) {
        if (target.fluidSource) {
            return null;
        }
        BlockState state = target.targetState;
        BlockPos pos = target.pos;
        Block block = state.getBlock();
        int uses = creative ? 1 : Math.max(1, target.itemCount);
        Direction facing = state.hasProperty(BlockStateProperties.FACING)
                ? state.getValue(BlockStateProperties.FACING) : null;
        Direction horizontalFacing = state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                ? state.getValue(BlockStateProperties.HORIZONTAL_FACING) : null;
        if (facing == null && horizontalFacing != null) {
            facing = horizontalFacing;
        }

        if (target.plainSign) {
            BlockPos support = clickPosition(target);
            if (!current.isAir() || !validSupport(level, support) || !state.canSurvive(level, pos)) {
                return null;
            }
            Direction face = horizontalFacing == null ? Direction.UP : horizontalFacing;
            float yaw = horizontalFacing == null ? state.getValue(BlockStateProperties.ROTATION_16) * 22.5F - 180.0F
                    : face.getOpposite().toYRot();
            float pitch = horizontalFacing == null ? 90.0F : 0.0F;
            Block backing = level.getBlockState(support).getBlock();
            if (backing.getClass() == Block.class || backing.getClass() == LeavesBlock.class) {
                return new Action(support, face, faceCenter(support, face), yaw, pitch, 1, true);
            }
            return new Action(pos, face, center(pos), yaw, pitch, 1, true);
        }
        if (isWallSupport(block) && facing != null && facing.getAxis().isHorizontal()) {
            BlockPos support = pos.relative(facing.getOpposite());
            if (!validSupport(level, support)) {
                return null;
            }
            return new Action(support, facing, center(support), facing.toYRot(), 0.0F, uses, false);
        }
        if (block instanceof FaceAttachedHorizontalDirectionalBlock && facing != null) {
            AttachFace attachFace = state.getValue(BlockStateProperties.ATTACH_FACE);
            if (attachFace == AttachFace.FLOOR) {
                BlockPos support = pos.below();
                if (!validSupport(level, support)) {
                    return null;
                }
                return new Action(support, Direction.UP, center(support), facing.toYRot(), 0.0F, uses, true);
            }
            if (attachFace == AttachFace.CEILING) {
                BlockPos support = pos.above();
                if (!validSupport(level, support)) {
                    return null;
                }
                return new Action(support, Direction.DOWN, center(support), facing.toYRot(), 0.0F, uses, true);
            }
            BlockPos support = pos.relative(facing.getOpposite());
            if (!validSupport(level, support)) {
                return null;
            }
            return new Action(support, facing, center(support), facing.toYRot(), 0.0F, uses, false);
        }
        if (block instanceof StandingSignBlock || block instanceof BannerBlock
                || block instanceof SkullBlock || block instanceof CeilingHangingSignBlock) {
            boolean above = block instanceof CeilingHangingSignBlock;
            BlockPos support = above ? pos.above() : pos.below();
            if (!validSupport(level, support)) {
                return null;
            }
            float yaw = state.hasProperty(BlockStateProperties.ROTATION_16)
                    ? state.getValue(BlockStateProperties.ROTATION_16) * 22.5F - 180.0F : 0.0F;
            return new Action(support, above ? Direction.DOWN : Direction.UP, center(support), yaw, 0.0F, uses,
                    state.hasProperty(BlockStateProperties.ROTATION_16));
        }
        if (block instanceof LanternBlock) {
            boolean hanging = state.hasProperty(BlockStateProperties.HANGING)
                    && state.getValue(BlockStateProperties.HANGING);
            BlockPos support = hanging ? pos.above() : pos.below();
            if (!validSupport(level, support)) {
                return null;
            }
            return new Action(support, hanging ? Direction.DOWN : Direction.UP, center(support), 0.0F, 0.0F, uses,
                    false);
        }
        if (block instanceof TorchBlock || block instanceof RedstoneTorchBlock) {
            BlockPos support = pos.below();
            if (!validSupport(level, support)) {
                return null;
            }
            return new Action(support, Direction.UP, center(support), 0.0F, 0.0F, uses, false);
        }
        if (block instanceof WallTorchBlock || block instanceof RedstoneWallTorchBlock) {
            return null;
        }
        if (block instanceof DoorBlock) {
            float yaw = facing != null ? facing.toYRot() : 0.0F;
            return new Action(pos, Direction.UP, center(pos), yaw, 0.0F, uses, true);
        }
        if (block instanceof BedBlock) {
            float yaw = facing != null ? facing.toYRot() : 0.0F;
            return new Action(pos, Direction.UP, center(pos), yaw, 0.0F, uses, true);
        }
        if (block instanceof FenceGateBlock) {
            float yaw = facing != null ? facing.toYRot() : 0.0F;
            return new Action(pos, Direction.UP, center(pos), yaw, 0.0F, uses, true);
        }
        if (block instanceof StairBlock) {
            boolean top = state.getValue(BlockStateProperties.HALF) == Half.TOP;
            float yaw = facing != null ? facing.toYRot() : 0.0F;
            return new Action(pos, top ? Direction.DOWN : Direction.UP, center(pos), yaw, 0.0F, uses, true);
        }
        if (block instanceof SlabBlock) {
            SlabType type = state.getValue(BlockStateProperties.SLAB_TYPE);
            Direction face = type == SlabType.TOP ? Direction.DOWN : Direction.UP;
            if (type == SlabType.DOUBLE && current != null && current.getBlock() == block
                    && current.hasProperty(BlockStateProperties.SLAB_TYPE)
                    && current.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.TOP) {
                face = Direction.DOWN;
            }
            return new Action(pos, face, center(pos), 0.0F, 0.0F, uses, false);
        }
        if (block instanceof TrapDoorBlock) {
            boolean top = state.getValue(BlockStateProperties.HALF) == Half.TOP;
            float yaw = facing != null ? facing.getOpposite().toYRot() : 0.0F;
            return new Action(pos, top ? Direction.DOWN : Direction.UP, center(pos), yaw, 0.0F, uses, true);
        }
        if (block instanceof ChestBlock || block instanceof AbstractFurnaceBlock) {
            float yaw = facing != null ? facing.getOpposite().toYRot() : 0.0F;
            return new Action(pos, Direction.UP, center(pos), yaw, 0.0F, uses, true);
        }
        if (block instanceof HopperBlock) {
            Direction face = facing == null || facing == Direction.DOWN ? Direction.UP : facing.getOpposite();
            return new Action(pos, face, center(pos), 0.0F, 0.0F, uses, false);
        }
        if (block instanceof EndRodBlock || block instanceof LightningRodBlock
                || block instanceof AmethystClusterBlock || block instanceof ShulkerBoxBlock) {
            Direction face = facing == null ? Direction.UP : facing;
            return new Action(pos, face, center(pos), 0.0F, 0.0F, uses, false);
        }
        if (block instanceof BarrelBlock || block instanceof DispenserBlock || block instanceof DropperBlock
                || block instanceof ObserverBlock) {
            Direction nearest = facing;
            if (facing != null) {
                if (block instanceof BarrelBlock || block instanceof DispenserBlock || block instanceof DropperBlock) {
                    nearest = facing.getOpposite();
                }
                float[] look = lookFor(nearest);
                return new Action(pos, Direction.UP, center(pos), look[0], look[1], uses, true);
            }
        }
        if (block instanceof CampfireBlock) {
            float yaw = facing != null ? facing.toYRot() : 0.0F;
            return new Action(pos, Direction.UP, center(pos), yaw, 0.0F, uses, true);
        }
        if (block instanceof DiodeBlock) {
            float yaw = facing != null ? facing.getOpposite().toYRot() : 0.0F;
            return new Action(pos, Direction.UP, center(pos), yaw, 0.0F, uses, true);
        }
        if (state.hasProperty(BlockStateProperties.AXIS)) {
            Direction.Axis axis = state.getValue(BlockStateProperties.AXIS);
            Direction face = axis == Direction.Axis.X ? Direction.EAST
                    : axis == Direction.Axis.Y ? Direction.UP : Direction.SOUTH;
            return new Action(pos, face, center(pos), 0.0F, 0.0F, uses, false);
        }
        if (facing != null) {
            if (facing.getAxis().isHorizontal()) {
                float yaw = facing.getOpposite().toYRot();
                return new Action(pos, Direction.UP, center(pos), yaw, 0.0F, uses, true);
            }
            return new Action(pos, facing, center(pos), 0.0F, 0.0F, uses, false);
        }
        return new Action(pos, Direction.UP, center(pos), 0.0F, 0.0F, uses, false);
    }

    private static boolean validSupport(ClientLevel level, BlockPos support) {
        if (!level.hasChunkAt(support)) {
            return false;
        }
        BlockState state = level.getBlockState(support);
        if (state.isAir() || state.canBeReplaced()) {
            return false;
        }
        if (state.hasProperty(BlockStateProperties.LAYERS)
                && state.getValue(BlockStateProperties.LAYERS) == 1) {
            return false;
        }
        return true;
    }

    public static Action resolveFluid(SoulTarget target, ClientLevel level, PathFinder.Cell foot,
                                      LocalPlayer player) {
        BlockPos pos = target.pos;
        Vec3 eye = new Vec3(foot.x + 0.5, foot.y + player.getEyeHeight(), foot.z + 0.5);
        double range = player.blockInteractionRange();
        List<Support> supports = new ArrayList<>();
        addFluidSupport(level, pos.below(), Direction.UP, supports);
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            addFluidSupport(level, pos.relative(dir), dir.getOpposite(), supports);
        }
        addFluidSupport(level, pos.above(), Direction.DOWN, supports);
        for (Support support : supports) {
            Vec3 faceCenter = faceCenter(support.pos, support.face);
            Vec3 delta = faceCenter.subtract(eye);
            double dist = delta.length();
            if (dist < 0.05 || dist > range - 0.02) {
                continue;
            }
            Vec3 look = delta.scale(1.0 / dist);
            Vec3 end = eye.add(look.scale(range));
            BlockHitResult hit = level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE,
                    ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.BLOCK
                    || !hit.getBlockPos().equals(support.pos)
                    || hit.getDirection() != support.face
                    || !hit.getBlockPos().relative(hit.getDirection()).equals(pos)) {
                continue;
            }
            float yaw = (float) Math.toDegrees(Math.atan2(-look.x, look.z));
            float pitch = (float) Math.toDegrees(-Math.atan2(look.y,
                    Math.sqrt(look.x * look.x + look.z * look.z)));
            return new Action(support.pos, support.face, faceCenter, yaw, pitch, 1, true, true);
        }
        return null;
    }

    private static void addFluidSupport(ClientLevel level, BlockPos support, Direction face, List<Support> out) {
        if (!level.hasChunkAt(support)) {
            return;
        }
        BlockState state = level.getBlockState(support);
        if (state.isAir() || !state.getFluidState().isEmpty() || state.canBeReplaced()) {
            return;
        }
        out.add(new Support(support, face));
    }

    private static Vec3 faceCenter(BlockPos pos, Direction face) {
        double x = pos.getX() + 0.5;
        double y = pos.getY() + 0.5;
        double z = pos.getZ() + 0.5;
        return switch (face) {
            case UP -> new Vec3(x, pos.getY() + 1.0, z);
            case DOWN -> new Vec3(x, pos.getY(), z);
            case NORTH -> new Vec3(x, y, pos.getZ());
            case SOUTH -> new Vec3(x, y, pos.getZ() + 1.0);
            case WEST -> new Vec3(pos.getX(), y, z);
            case EAST -> new Vec3(pos.getX() + 1.0, y, z);
        };
    }

    private static final class Support {
        final BlockPos pos;
        final Direction face;

        Support(BlockPos pos, Direction face) {
            this.pos = pos;
            this.face = face;
        }
    }

    public static BlockPos clickPosition(SoulTarget target) {
        BlockState state = target.targetState;
        BlockPos pos = target.pos;
        Block block = state.getBlock();
        Direction facing = state.hasProperty(BlockStateProperties.FACING)
                ? state.getValue(BlockStateProperties.FACING) : null;
        if (facing == null && state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        }
        if (isWallSupport(block) && facing != null && facing.getAxis().isHorizontal()) {
            return pos.relative(facing.getOpposite());
        }
        if (block instanceof FaceAttachedHorizontalDirectionalBlock && facing != null) {
            AttachFace attachFace = state.getValue(BlockStateProperties.ATTACH_FACE);
            if (attachFace == AttachFace.FLOOR) {
                return pos.below();
            }
            if (attachFace == AttachFace.CEILING) {
                return pos.above();
            }
            return pos.relative(facing.getOpposite());
        }
        if (block instanceof StandingSignBlock || block instanceof BannerBlock || block instanceof SkullBlock) {
            return pos.below();
        }
        if (block instanceof CeilingHangingSignBlock) {
            return pos.above();
        }
        if (block instanceof LanternBlock) {
            boolean hanging = state.hasProperty(BlockStateProperties.HANGING)
                    && state.getValue(BlockStateProperties.HANGING);
            return hanging ? pos.above() : pos.below();
        }
        if (block instanceof TorchBlock || block instanceof RedstoneTorchBlock) {
            return pos.below();
        }
        return pos;
    }

    private static boolean isWallSupport(Block block) {
        return block instanceof WallTorchBlock
                || block instanceof RedstoneWallTorchBlock
                || block instanceof WallSignBlock
                || block instanceof WallBannerBlock
                || block instanceof WallSkullBlock
                || block instanceof WallHangingSignBlock
                || block instanceof LadderBlock
                || block instanceof BaseCoralWallFanBlock;
    }

    private static float[] lookFor(Direction nearest) {
        if (nearest == Direction.DOWN) {
            return new float[]{0.0F, 90.0F};
        }
        if (nearest == Direction.UP) {
            return new float[]{0.0F, -90.0F};
        }
        return new float[]{nearest.toYRot(), 0.0F};
    }

    private static Vec3 center(BlockPos pos) {
        return new Vec3(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
    }
}
