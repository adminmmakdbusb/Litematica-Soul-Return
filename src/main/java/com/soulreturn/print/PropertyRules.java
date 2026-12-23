package com.soulreturn.print;

import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class PropertyRules {
    private PropertyRules() {
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public static String valueName(Property property, Comparable value) {
        return property.getName(value);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public static String valueName(BlockState state, Property<?> property) {
        return valueName(property, (Comparable) state.getValue((Property) property));
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public static boolean valuesEqual(BlockState actual, BlockState expected, Property<?> property) {
        return Objects.equals(actual.getValue((Property) property), expected.getValue((Property) property));
    }

    public static boolean isDerived(BlockState state, Property<?> property) {
        String name = property.getName();
        switch (name) {
            case "shape", "powered", "power", "lit", "enabled", "triggered", "extended",
                    "north", "south", "east", "west", "up", "down", "snowy", "moisture",
                    "age", "stage", "distance", "in_wall", "attached", "locked", "hatch",
                    "bottom", "disarmed", "eye", "has_book", "has_record", "signal_fire",
                    "instrument", "tilt", "berries", "unstable", "short", "ominous",
                    "phase", "crafting",
                    "waterlogged", "trial_spawner_state", "vault_state" -> {
                return true;
            }
            default -> {
            }
        }
        if (state.getBlock() instanceof ChestBlock && property == BlockStateProperties.CHEST_TYPE) {
            return true;
        }
        if (name.equals("level")) {
            if (state.getBlock() instanceof LightBlock) {
                return false;
            }
            if (state.getBlock() instanceof LiquidBlock) {
                return state.hasProperty(LiquidBlock.LEVEL) && state.getValue(LiquidBlock.LEVEL) != 0;
            }
            return true;
        }
        return false;
    }

    public static Map<String, String> strongProperties(BlockState state) {
        Map<String, String> map = new LinkedHashMap<>();
        for (Property<?> property : state.getProperties()) {
            if (isDerived(state, property)) {
                continue;
            }
            map.put(property.getName(), valueName(state, property));
        }
        return map;
    }
}
