package com.soulreturn.material;

import com.soulreturn.SoulReturn;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;

// Read-only checks against menu snapshots
final class MaterialBalance {
    private static final class Inventory {
        int received, deposited, sent;
        boolean detail;
    }

    private static final class Stock {
        final int start;
        int end = -1;
        int reported, received, deposited;
        boolean detail;

        Stock(int start) {
            this.start = start;
        }
    }

    record Summary(int items, int checked, int differences, int unknown, int outsideUses) {}

    private final Map<Item, Integer> initial;
    private final Map<Item, Inventory> inventory = new LinkedHashMap<>();
    private final Map<StorageSource, Map<Item, Stock>> sources = new IdentityHashMap<>();

    MaterialBalance(Map<Item, Integer> initial) {
        this.initial = Map.copyOf(initial);
    }

    private Inventory local(Item item) {
        return inventory.computeIfAbsent(item, key -> new Inventory());
    }

    void use(Item item) {
        local(item).sent++;
    }

    void watch(StorageSource source, Item item, Map<Item, Integer> snapshot) {
        var stocks = sources.computeIfAbsent(source, key -> new HashMap<>());
        stocks.computeIfAbsent(item, key -> new Stock(snapshot.getOrDefault(key, 0))).end = -1;
    }

    void received(StorageSource source, Item item, int reported, int observed, int credited) {
        Stock stock = sources.get(source).get(item);
        stock.reported += reported;
        stock.received += credited;
        stock.detail |= reported != observed || credited == 0;
        local(item).received += credited;
    }

    void deposited(StorageSource source, Item item, int amount) {
        sources.get(source).get(item).deposited += amount;
        local(item).deposited += amount;
    }

    void sample(StorageSource source) {
        var stocks = sources.get(source);
        if (stocks == null || !source.isReady() || source.hasQueuedOrBusy()) {
            return;
        }
        Map<Item, Integer> snapshot = source.contents();
        stocks.forEach((item, stock) -> stock.end = snapshot.getOrDefault(item, 0));
    }

    Summary report(Map<Item, Integer> now, boolean pending) {
        int checked = 0, differences = 0, unknown = 0, outside = 0;
        int index = 0;
        for (var source : sources.entrySet()) {
            index++;
            for (var entry : source.getValue().entrySet()) {
                Stock stock = entry.getValue();
                boolean valid = stock.start >= 0 && stock.end >= 0
                        && stock.start != Integer.MAX_VALUE && stock.end != Integer.MAX_VALUE;
                long diff = (long) stock.start - stock.end - stock.received + stock.deposited;
                if (valid) {
                    checked++;
                    if (diff != 0) {
                        differences++;
                    }
                } else {
                    unknown++;
                }
                if (!valid || diff != 0 || stock.detail || SoulReturn.TRACE) {
                    Item item = entry.getKey();
                    local(item).detail = true;
                    SoulReturn.LOGGER.info("[DIAG] MATERIAL_SOURCE src={}#{} item={} start={} end={} reported={} in={} out={} diff={}",
                            source.getKey().name(), index, BuiltInRegistries.ITEM.getKey(item), stock.start, stock.end,
                            stock.reported, stock.received, stock.deposited, valid ? Long.toString(diff) : "?");
                }
            }
        }
        for (var entry : inventory.entrySet()) {
            Inventory inv = entry.getValue();
            Item item = entry.getKey();
            int start = initial.getOrDefault(item, 0), end = now.getOrDefault(item, 0);
            long net = (long) start + inv.received - inv.deposited - end;
            boolean unusual = net < 0 || net > inv.sent;
            if (unusual) {
                outside++;
            }
            if (unusual || inv.detail || SoulReturn.TRACE) {
                SoulReturn.LOGGER.info("[DIAG] MATERIAL_ITEM item={} start={} end={} in={} out={} net={} sent={}",
                        BuiltInRegistries.ITEM.getKey(item), start, end, inv.received, inv.deposited, net, inv.sent);
            }
        }
        SoulReturn.LOGGER.info("[DIAG] MATERIAL_BALANCE items={} checked={} differences={} unknown={} outsideUses={} pending={}",
                inventory.size(), checked, differences, unknown, outside, pending);
        return new Summary(inventory.size(), checked, differences, unknown, outside);
    }
}
