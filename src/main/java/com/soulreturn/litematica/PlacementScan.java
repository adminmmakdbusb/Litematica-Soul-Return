package com.soulreturn.litematica;

import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.container.LitematicaBlockStateContainer;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement;
import fi.dy.masa.litematica.util.PositionUtils;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class PlacementScan {
    private static final int SAMPLE_LIMIT = 8;

    public final List<SoulTarget> targets = new ArrayList<>();
    public final List<String> samples = new ArrayList<>();
    public final List<String> warnings = new ArrayList<>();
    public int occupied;
    public int unloaded;
    public int outOfBounds;
    public int entityCount;
    public boolean done;

    private final SchematicPlacement placement;
    private final ClientLevel level;
    private final List<RegionScan> regions = new ArrayList<>();
    private int regionIndex;
    private int x;
    private int y;
    private int z;
    private boolean initialized;

    public PlacementScan(SchematicPlacement placement, ClientLevel level) {
        this.placement = placement;
        this.level = level;
        init();
    }

    private void init() {
        initialized = true;
        LitematicaSchematic schematic = placement.getSchematic();
        if (schematic == null) {
            warnings.add("原理图数据为空");
            done = true;
            return;
        }
        Map<String, SubRegionPlacement> subs = placement.getEnabledRelativeSubRegionPlacements();
        if (subs == null || subs.isEmpty()) {
            warnings.add("没有启用的子区域");
            done = true;
            return;
        }
        for (Map.Entry<String, SubRegionPlacement> entry : subs.entrySet()) {
            String name = entry.getKey();
            SubRegionPlacement sub = entry.getValue();
            if (sub == null || !sub.isEnabled()) {
                continue;
            }
            LitematicaBlockStateContainer container = schematic.getSubRegionContainer(name);
            Vec3i areaSize = schematic.getAreaSizeAsVec3i(name);
            Vec3i containerSize = container != null ? container.getSize() : null;
            if (container == null || areaSize == null || containerSize == null) {
                warnings.add("子区域数据缺失: " + name);
                continue;
            }
            if (Math.abs(areaSize.getX()) != containerSize.getX()
                    || Math.abs(areaSize.getY()) != containerSize.getY()
                    || Math.abs(areaSize.getZ()) != containerSize.getZ()) {
                warnings.add("子区域尺寸不一致: " + name);
                continue;
            }
            if (containerSize.getX() <= 0 || containerSize.getY() <= 0 || containerSize.getZ() <= 0) {
                continue;
            }
            BlockPos regionPos = sub.getPos();
            if (regionPos == null) {
                continue;
            }
            BlockPos posEndRel = new BlockPos(PositionUtils.getRelativeEndPositionFromAreaSize(areaSize)).offset(regionPos);
            BlockPos posMinRel = PositionUtils.getMinCorner(regionPos, posEndRel);
            BlockPos regionPosTransformed = PositionUtils.getTransformedBlockPos(
                    regionPos, placement.getMirror(), placement.getRotation());
            BlockPos totalOffset = regionPosTransformed.offset(placement.getOrigin());
            BlockPos minOff = posMinRel.subtract(regionPos);

            Mirror mirrorMain = placement.getMirror();
            Mirror mirrorSub = sub.getMirror();
            if (mirrorSub != Mirror.NONE && (placement.getRotation() == Rotation.CLOCKWISE_90
                    || placement.getRotation() == Rotation.COUNTERCLOCKWISE_90)) {
                mirrorSub = mirrorSub == Mirror.FRONT_BACK ? Mirror.LEFT_RIGHT : Mirror.FRONT_BACK;
            }
            Rotation rotationCombined = placement.getRotation().getRotated(sub.getRotation());
            Map<BlockPos, CompoundTag> beMap = schematic.getBlockEntityMapForRegion(name);
            List<LitematicaSchematic.EntityInfo> entities = schematic.getEntityListForRegion(name);
            if (entities != null) {
                entityCount += entities.size();
            }

            RegionScan scan = new RegionScan();
            scan.name = name;
            scan.sub = sub;
            scan.container = container;
            scan.beMap = beMap;
            scan.sizeX = containerSize.getX();
            scan.sizeY = containerSize.getY();
            scan.sizeZ = containerSize.getZ();
            scan.minOffX = minOff.getX();
            scan.minOffY = minOff.getY();
            scan.minOffZ = minOff.getZ();
            scan.totalOffset = totalOffset;
            scan.mirrorMain = mirrorMain;
            scan.mirrorSub = mirrorSub;
            scan.rotationCombined = rotationCombined;
            regions.add(scan);
        }
    }

    public boolean scanTick(int cellBudget) {
        if (done) {
            return true;
        }
        if (!initialized) {
            init();
        }
        int visited = 0;
        while (visited < cellBudget) {
            if (regionIndex >= regions.size()) {
                done = true;
                return true;
            }
            RegionScan region = regions.get(regionIndex);
            if (y >= region.sizeY) {
                regionIndex++;
                x = 0;
                y = 0;
                z = 0;
                continue;
            }
            BlockState raw = region.container.get(x, y, z);
            visited++;
            if (raw != null && !raw.isAir() && !raw.is(Blocks.STRUCTURE_VOID)) {
                long worldX = region.minOffX + x;
                long worldY = region.minOffY + y;
                long worldZ = region.minOffZ + z;
                BlockPos local = new BlockPos((int) worldX, (int) worldY, (int) worldZ);
                BlockPos worldPos = PositionUtils.getTransformedPlacementPosition(local, placement, region.sub)
                        .offset(region.totalOffset);
                BlockState targetState = transformState(raw, region.mirrorMain, region.mirrorSub,
                        region.rotationCombined);
                CompoundTag beNbt = null;
                if (region.beMap != null) {
                    CompoundTag tag = region.beMap.get(new BlockPos(x, y, z));
                    if (tag != null) {
                        beNbt = tag.copy();
                    }
                }
                checkWorld(worldPos);
                targets.add(new SoulTarget(worldPos, targetState, raw, region.name, new BlockPos(x, y, z), beNbt));
            }
            x++;
            if (x >= region.sizeX) {
                x = 0;
                z++;
                if (z >= region.sizeZ) {
                    z = 0;
                    y++;
                }
            }
        }
        return false;
    }

    private void checkWorld(BlockPos pos) {
        if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)) {
            outOfBounds++;
            sample("越界", pos);
            return;
        }
        if (!level.hasChunkAt(pos)) {
            unloaded++;
            sample("未加载", pos);
            return;
        }
        if (!level.getBlockState(pos).isAir()) {
            occupied++;
            sample("非空气", pos);
        }
    }

    private void sample(String label, BlockPos pos) {
        if (samples.size() < SAMPLE_LIMIT) {
            samples.add(label + " " + pos.getX() + "," + pos.getY() + "," + pos.getZ());
        }
    }

    private static BlockState transformState(BlockState state, Mirror mirrorMain, Mirror mirrorSub,
                                             Rotation rotationCombined) {
        BlockState result = state;
        if (mirrorMain != Mirror.NONE) {
            result = result.mirror(mirrorMain);
        }
        if (mirrorSub != Mirror.NONE) {
            result = result.mirror(mirrorSub);
        }
        if (rotationCombined != Rotation.NONE) {
            result = result.rotate(rotationCombined);
        }
        return result;
    }

    private static final class RegionScan {
        String name;
        SubRegionPlacement sub;
        LitematicaBlockStateContainer container;
        Map<BlockPos, CompoundTag> beMap;
        int sizeX;
        int sizeY;
        int sizeZ;
        int minOffX;
        int minOffY;
        int minOffZ;
        BlockPos totalOffset;
        Mirror mirrorMain;
        Mirror mirrorSub;
        Rotation rotationCombined;
    }
}
