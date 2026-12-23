package com.soulreturn.material;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.Item;

import java.util.List;
import java.util.Map;

public interface StorageSource {
    String name();

    boolean present(LocalPlayer player);

    default boolean presentAt(LocalPlayer player, double x, double y, double z) {
        return present(player);
    }

    default String presentDetail() {
        return "不可用";
    }

    default boolean returnStack(int invIndex) {
        return false;
    }

    default boolean canReturnNow() {
        return isReady();
    }

    boolean begin(LocalPlayer player);

    void tick(LocalPlayer player, boolean allowMutate);

    boolean isReady();

    boolean isOpening();

    boolean isOpen();

    boolean hasFailed();

    String failureReason();

    // Immutable inventory snapshot
    Map<Item, Integer> contents();

    boolean submit(Item item, int amount, boolean direct, int reserve, int before);

    static boolean canPull(LocalPlayer player, int reserve, boolean direct, Item item, int before) {
        var inv = player.getInventory();
        int count = 0;
        for (int i = 0; i < 36; i++) {
            var stack = inv.getItem(i);
            if (!stack.isEmpty() && stack.is(item) && stack.getComponentsPatch().isEmpty()) {
                if (direct || before == 0 || i == inv.selected || stack.getCount() != stack.getMaxStackSize()) {
                    return false;
                }
                count += stack.getCount();
            }
        }
        return count == before && SlotBudget.count(reserve, inv.selected, i -> inv.getItem(i).isEmpty()).canPull(direct);
    }

    boolean pullDispatched();

    boolean hasQueuedOrBusy();

    boolean hasCursorOp();

    default boolean predictingTransfer(Item item) {
        return false;
    }

    List<Result> drainResults();

    void close(LocalPlayer player);

    void abort(LocalPlayer player);

    boolean isClosed();

    record Result(Item item, int requested, int moved, boolean exact, String failure) {
    }
}
