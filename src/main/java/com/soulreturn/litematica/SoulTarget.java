package com.soulreturn.litematica;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;

public final class SoulTarget {
    public static final int STATUS_PENDING = 0;
    public static final int STATUS_CORRECT = 1;
    public static final int STATUS_DERIVED_WARN = 2;
    public static final int STATUS_MISSING = 3;
    public static final int STATUS_TYPE_WRONG = 4;
    public static final int STATUS_PROP_WRONG = 5;
    public static final int STATUS_OCCUPIED = 6;
    public static final int STATUS_UNSUPPORTED = 7;
    public static final int STATUS_BE_PERM = 8;
    public static final int STATUS_BE_UNSUPPORTED = 9;
    public static final int STATUS_UNPLANNED = 10;
    public static final int STATUS_AUTO_MISSING = 11;
    public static final int STATUS_UNLOADED = 12;
    public static final int STATUS_OUT_OF_BOUNDS = 13;

    public final BlockPos pos;
    public final BlockState targetState;
    public final BlockState originalState;
    public final String regionName;
    public final BlockPos localPos;
    public final CompoundTag beNbt;

    public Item item = Items.AIR;
    public int itemCount = 1;
    public boolean auto;
    public boolean supported;
    public boolean protectedBe;
    public boolean plainSign;
    public String placementFailure;
    public boolean beDataMissing;
    public boolean fluidSource;
    public String reason;

    public boolean noMaterial;
    public boolean unplanned;
    public boolean optimisticDone;
    public boolean sentOnce;
    public int status = STATUS_PENDING;

    public int diagTick = -1;
    public int diagPlacements;
    public boolean diagHandMismatch;
    public boolean diagPromoted;
    public boolean diagImmediateBad;
    public String diagImmediateBadBlock = "";
    public int diagImmediateBadTick = -1;
    public String diagExpected = "";
    public String diagHand = "";
    public String diagLocalSelected = "";
    public int diagPlayerSelected = -1;
    public int diagMaterialSelected = -1;
    public String diagClick = "";
    public String diagPlayerPos = "";
    public String diagBlockBefore = "";
    public long diagTimeMillis;

    public SoulTarget(BlockPos pos, BlockState targetState, BlockState originalState,
                      String regionName, BlockPos localPos, CompoundTag beNbt) {
        this.pos = pos;
        this.targetState = targetState;
        this.originalState = originalState;
        this.regionName = regionName;
        this.localPos = localPos;
        this.beNbt = beNbt;
    }

    public boolean isDoneStatus() {
        return status == STATUS_CORRECT || status == STATUS_DERIVED_WARN;
    }
}
