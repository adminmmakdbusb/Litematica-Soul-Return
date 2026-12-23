package com.soulreturn.print;

import com.soulreturn.SoulReturn;
import com.soulreturn.litematica.SoulTarget;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class PlacementDiagnostics {
    private static final int SAMPLE_LIMIT = 12;

    static void report(List<SoulTarget> all, ClientLevel level, int editors, int windows, int points) {
        int signs = 0, bodies = 0, exact = 0, missing = 0, props = 0;
        Map<String, Integer> reasons = new LinkedHashMap<>(), differences = new LinkedHashMap<>();
        for (SoulTarget target : all) {
            if (target.plainSign) {
                signs++;
                if (target.isDoneStatus() || target.status == SoulTarget.STATUS_BE_UNSUPPORTED) {
                    bodies++;
                }
                if (target.isDoneStatus()) {
                    exact++;
                }
            }
            if (target.status != SoulTarget.STATUS_MISSING && target.status != SoulTarget.STATUS_PROP_WRONG) {
                continue;
            }
            try {
                String name = name(target.targetState);
                if (target.status == SoulTarget.STATUS_MISSING) {
                    String why = target.noMaterial ? "NO_ITEM" : target.unplanned ? "NO_PATH"
                            : target.placementFailure != null ? target.placementFailure
                            : target.sentOnce ? "SENT_MISSING" : "UNSENT";
                    reasons.merge(name + "/" + why, 1, Integer::sum);
                    if (missing++ < SAMPLE_LIMIT) {
                        BlockPos support = TargetResolver.clickPosition(target);
                        boolean loaded = level.hasChunkAt(support);
                        SoulReturn.LOGGER.info("[DIAG] MISS local={} pos={} want={} why={} sent={} click={} supportPos={} support={} survives={}",
                                target.localPos, target.pos, target.targetState, why, target.sentOnce, target.diagClick,
                                support, loaded ? level.getBlockState(support) : "unloaded",
                                loaded && level.hasChunkAt(target.pos) && target.targetState.canSurvive(level, target.pos));
                    }
                } else if (level.hasChunkAt(target.pos)) {
                    BlockState actual = level.getBlockState(target.pos);
                    if (actual.getBlock() != target.targetState.getBlock()) {
                        continue;
                    }
                    for (Property<?> key : target.targetState.getProperties()) {
                        if (!PropertyRules.isDerived(target.targetState, key)
                                && !PropertyRules.valuesEqual(actual, target.targetState, key)) {
                            String diff = name + "." + key.getName() + " "
                                    + PropertyRules.valueName(target.targetState, key) + " -> "
                                    + PropertyRules.valueName(actual, key);
                            differences.merge(diff, 1, Integer::sum);
                            if (props++ < SAMPLE_LIMIT) {
                                SoulReturn.LOGGER.info("[DIAG] PROP local={} pos={} diff={} sent={} click={}",
                                        target.localPos, target.pos, diff, target.sentOnce, target.diagClick);
                            }
                        }
                    }
                }
            } catch (RuntimeException e) {
                reasons.merge("DIAG_" + e.getClass().getSimpleName(), 1, Integer::sum);
            }
        }
        SoulReturn.LOGGER.info("[DIAG] PLACEMENT signTargets={} signBodies={} signExact={} editors={} laterTick={}/{} misses={} properties={}",
                signs, bodies, exact, editors, windows, points, top(reasons), top(differences));
    }

    private static String name(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }

    private static String top(Map<String, Integer> groups) {
        return groups.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .limit(32).toList().toString();
    }
}
