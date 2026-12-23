package com.soulreturn.material;

import com.soulreturn.net.SbScreenGuard;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.EntityBlock;
import net.neoforged.neoforge.network.PacketDistributor;
import net.p3pp3rf1y.sophisticatedbackpacks.common.gui.BackpackContainer;
import net.p3pp3rf1y.sophisticatedbackpacks.network.BackpackOpenPayload;
import net.p3pp3rf1y.sophisticatedbackpacks.util.PlayerInventoryProvider;
import net.p3pp3rf1y.sophisticatedcore.upgrades.IOverflowResponseUpgrade;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class SbSource implements StorageSource {
    private enum State {
        IDLE, OPENING, WAIT_SYNC, READY, QUICK_SEND, QUICK_WAIT, EXACT_SEND, EXACT_WAIT, CLOSED
    }

    private enum StepType {
        QUICK, PICKUP_LEFT, PICKUP_RIGHT
    }

    private static final int OPEN_TIMEOUT = 80;
    private static final int SYNC_TIMEOUT = 80;
    private static final int QUICK_SETTLE = 8;
    private static final int EXACT_SETTLE = 3;
    private static final int CLICK_GAP = 2;
    private static final int EXACT_ACK_MIN_QUIET = 3;
    private static final int EXACT_ACK_TIMEOUT = 40;
    private static final int CLOSE_WAIT = 2;

    private final String handlerName;
    private final String identifier;
    private final int backpackSlot;

    private State state = State.IDLE;
    private LocalPlayer player;
    private BackpackContainer menu;
    private int containerId = -1;
    private int storageSlots;
    private int[] playerSlot = new int[36];
    private Map<Item, Integer> known = Map.of();
    private Request queued;
    private boolean pullDispatched;
    private Request current;
    private Request quickRequest;
    private int quickMoved;
    private long quickBefore;
    private int lastClickTick;
    private int contentsState;
    private int contentsTick;
    private List<ClickStep> steps = Collections.emptyList();
    private int stepIndex;
    private int stepTicks;
    private int exactTicks;
    private int exactDestSlot = -1;
    private int exactSourceSlot = -1;
    private int exactBeforeSource;
    private int exactMove;
    private boolean exactWhole;
    private int exactAckBase;
    private int exactAckLast;
    private int exactAckQuiet;
    private int exactQuietNeed = EXACT_ACK_MIN_QUIET;
    private int exactAckTimeout = EXACT_ACK_TIMEOUT;
    private final List<Result> results = new ArrayList<>();
    private int ticks;
    private int stateTicks;
    private int previousTab = -1;
    private boolean tabClosed;
    private boolean restrictedVoid;
    private boolean failed;
    private String failureReason = "";
    private boolean closed = true;

    private SbSource(String handlerName, String identifier, int backpackSlot) {
        this.handlerName = handlerName;
        this.identifier = identifier;
        this.backpackSlot = backpackSlot;
    }

    public static List<StorageSource> enumerate(LocalPlayer player) {
        List<StorageSource> out = new ArrayList<>();
        try {
            PlayerInventoryProvider.get().runOnBackpacks(player, (stack, name, id, slot) -> {
                out.add(new SbSource(name, id, slot));
                return false;
            });
        } catch (Throwable ignored) {
        }
        return out;
    }

    @Override
    public String name() {
        return "SB";
    }

    @Override
    public boolean present(LocalPlayer player) {
        if (player == null) {
            return false;
        }
        boolean[] found = {false};
        try {
            PlayerInventoryProvider.get().runOnBackpacks(player, (stack, name, id, slot) -> {
                if (name.equals(handlerName) && id.equals(identifier) && slot == backpackSlot) {
                    found[0] = true;
                    return true;
                }
                return false;
            });
        } catch (Throwable ignored) {
        }
        return found[0];
    }

    @Override
    public boolean begin(LocalPlayer player) {
        reset();
        this.player = player;
        Minecraft mc = Minecraft.getInstance();
        if (player == null) {
            fail("玩家不存在");
            return false;
        }
        if (mc.screen != null || player.containerMenu != player.inventoryMenu) {
            fail("已有界面打开");
            return false;
        }
        this.closed = false;
        this.state = State.OPENING;
        this.stateTicks = 0;
        this.ticks = 0;
        SbScreenGuard.setSuppressing(true);
        try {
            PacketDistributor.sendToServer(new BackpackOpenPayload(backpackSlot, identifier, handlerName));
        } catch (Throwable t) {
            fail("打开背包失败");
            SbScreenGuard.setSuppressing(false);
            return false;
        }
        return true;
    }

    @Override
    public void tick(LocalPlayer player, boolean allowMutate) {
        if (closed || failed || state == State.IDLE) {
            return;
        }
        this.player = player;
        ticks++;
        stateTicks++;
        switch (state) {
            case OPENING -> tickOpening();
            case WAIT_SYNC -> tickWaitSync();
            case READY -> tickReady(allowMutate);
            case QUICK_SEND -> tickQuickSend(allowMutate);
            case QUICK_WAIT -> tickQuickWait();
            case EXACT_SEND -> tickExactSend(allowMutate);
            case EXACT_WAIT -> tickExactWait();
            case CLOSED -> {
            }
            default -> {
            }
        }
    }

    private void tickOpening() {
        if (stateTicks > OPEN_TIMEOUT) {
            fail("等待背包容器超时");
            return;
        }
        if (player.containerMenu instanceof BackpackContainer container) {
            menu = container;
            containerId = container.containerId;
            storageSlots = container.getNumberOfStorageInventorySlots();
            state = State.WAIT_SYNC;
            stateTicks = 0;
        }
    }

    private void tickWaitSync() {
        if (!menuCurrent()) {
            fail("背包容器已变化");
            return;
        }
        if (stateTicks > SYNC_TIMEOUT) {
            fail("背包同步超时");
            return;
        }
        if (!buildPlayerSlots()) {
            return;
        }
        if (stateTicks < 3) {
            return;
        }
        if (stateTicks < 5) {
            return;
        }
        try {
            previousTab = menu.getStorageWrapper().getOpenTabId().orElse(-1);
        } catch (Throwable ignored) {
            previousTab = -1;
        }
        if (stateTicks == 5) {
            try {
                if (previousTab >= 0) {
                    menu.setOpenTabId(-1);
                    tabClosed = true;
                }
            } catch (Throwable ignored) {
            }
            return;
        }
        if (stateTicks < 9) {
            return;
        }
        if (menu.getStateId() == 0 && stateTicks < 20 && hasAnyStack()) {
            return;
        }
        try {
            restrictedVoid = !menu.getStorageWrapper().getUpgradeHandler()
                    .getWrappersThatImplement(IOverflowResponseUpgrade.class).stream()
                    .filter(IOverflowResponseUpgrade::worksInGui).toList().isEmpty();
        } catch (Throwable ignored) {
            restrictedVoid = true;
        }
        state = State.READY;
        stateTicks = 0;
        refreshContents();
    }

    private boolean hasAnyStack() {
        if (menu == null) {
            return false;
        }
        for (Slot slot : menu.slots) {
            if (slot != null && !slot.getItem().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private boolean buildPlayerSlots() {
        int[] map = new int[36];
        java.util.Arrays.fill(map, -1);
        int found = 0;
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.getSlot(i);
            if (slot.container != player.getInventory()) {
                continue;
            }
            int invIndex = slot.getContainerSlot();
            if (invIndex < 0 || invIndex >= 36) {
                continue;
            }
            if (map[invIndex] < 0) {
                map[invIndex] = i;
                found++;
            }
        }
        if (found != 36) {
            return false;
        }
        playerSlot = map;
        return true;
    }

    private boolean menuCurrent() {
        return menu != null && player != null && player.containerMenu == menu;
    }

    private void tickReady(boolean allowMutate) {
        if (!menuCurrent()) {
            fail("背包已关闭");
            return;
        }
        if (menu.getStateId() != contentsState || ticks - contentsTick >= 10) {
            refreshContents();
        }
        if (!allowMutate || failed || closed) {
            return;
        }
        if (!menu.getCarried().isEmpty()) {
            if (stateTicks < 2) {
                return;
            }
            if (stateTicks > 40) {
                fail("光标物品无法回收");
                return;
            }
            recoverDirtyCursor();
            return;
        }
        if (current == null) {
            current = queued;
            queued = null;
            if (current == null) {
                return;
            }
            startRequest(current);
        }
    }

    private void startRequest(Request request) {
        if (request == null || request.amount <= 0) {
            current = null;
            return;
        }
        Item item = request.item;
        int itemMax = new ItemStack(item).getMaxStackSize();
        if (request.amount >= itemMax) {
            quickRequest = request;
            quickMoved = 0;
            state = State.QUICK_SEND;
            stateTicks = 0;
            tickQuickSend(true);
            return;
        }
        int source = findSourceSlot(item, itemMax);
        if (source < 0) {
            finish(request, 0, false, "背包中没有该材料");
            return;
        }
        ItemStack sourceStack = menu.getSlot(source).getItem();
        int sourceCount = sourceStack.getCount();
        if (restrictedVoid) {
            finish(request, 0, false, "Void升级限制");
            return;
        }
        int drive = findDestination(item, request.amount, !request.urgent);
        if (drive < 0) {
            finish(request, 0, false, "玩家背包没有落点");
            return;
        }
        int destInv = destinationInventoryIndex(drive);
        if (destInv < 0) {
            finish(request, 0, false, "无效落点");
            return;
        }
        int move = Math.min(request.amount, sourceCount);
        if (move <= 0) {
            finish(request, 0, false, "背包中没有该材料");
            return;
        }
        ItemStack destStack = player.getInventory().getItem(destInv);
        if (!destStack.isEmpty() && (!ItemStack.isSameItemSameComponents(destStack, sourceStack)
                || destStack.getCount() + move > destStack.getMaxStackSize())) {
            finish(request, 0, false, "落点不可用");
            return;
        }
        exactSourceSlot = source;
        exactDestSlot = drive;
        exactBeforeSource = sourceCount;
        exactMove = move;
        exactWhole = move == sourceCount;
        List<ClickStep> plan = new ArrayList<>();
        if (exactWhole) {
            plan.add(new ClickStep(source, 0, StepType.PICKUP_LEFT));
            plan.add(new ClickStep(drive, 0, StepType.PICKUP_LEFT));
        } else {
            plan.add(new ClickStep(source, 0, StepType.PICKUP_LEFT));
            for (int i = 0; i < move; i++) {
                plan.add(new ClickStep(drive, 1, StepType.PICKUP_RIGHT));
            }
            plan.add(new ClickStep(source, 0, StepType.PICKUP_LEFT));
        }
        steps = plan;
        stepIndex = 0;
        stepTicks = 0;
        exactTicks = 0;
        state = State.EXACT_SEND;
        stateTicks = 0;
    }

    private void tickQuickSend(boolean allowMutate) {
        if (!menuCurrent()) {
            quickFail("背包已关闭");
            return;
        }
        if (!allowMutate) {
            return;
        }
        if (!menu.getCarried().isEmpty()) {
            recoverDirtyCursor();
            return;
        }
        if (ticks - lastClickTick < CLICK_GAP) {
            return;
        }
        Item item = quickRequest.item;
        int itemMax = new ItemStack(item).getMaxStackSize();
        int remaining = quickRequest.amount - quickMoved;
        if (remaining >= itemMax) {
            QuickSlot pick = findQuickSource(item, itemMax);
            if (pick.slot < 0) {
                quickFail(pick.total == 0 ? "背包中没有该材料" : "Void升级限制");
                return;
            }
            if (!StorageSource.canPull(player, quickRequest.reserve, quickRequest.urgent, item, quickRequest.before)) {
                quickFail("落点已变化");
                return;
            }
            int expected = Math.min(itemMax, menu.getSlot(pick.slot).getItem().getCount());
            if (!canLand(item, expected)) {
                quickFail("玩家背包没有落点");
                return;
            }
            quickBefore = pick.total;
            pullDispatched = true;
            click(pick.slot, 0, ClickType.QUICK_MOVE);
            state = State.QUICK_WAIT;
            stateTicks = 0;
        } else {
            quickFinish();
        }
    }

    private void tickQuickWait() {
        if (!menuCurrent()) {
            quickFail("背包已关闭");
            return;
        }
        if (!menu.getCarried().isEmpty()) {
            recoverDirtyCursor();
            return;
        }
        if (stateTicks < QUICK_SETTLE) {
            return;
        }
        long after = countStorage(quickRequest.item);
        int itemMax = new ItemStack(quickRequest.item).getMaxStackSize();
        int delta = (int) Math.min(Math.max(0L, quickBefore - after), Math.min(itemMax, quickRequest.amount - quickMoved));
        if (delta > 0) {
            quickMoved += delta;
        } else {
            quickFinish();
            return;
        }
        int remaining = quickRequest.amount - quickMoved;
        if (remaining >= itemMax && quickMoved < quickRequest.amount) {
            state = State.QUICK_SEND;
            stateTicks = 0;
        } else {
            quickFinish();
        }
    }

    private record QuickSlot(int slot, long total) {}

    private QuickSlot findQuickSource(Item item, int itemMax) {
        long total = 0;
        int best = -1, largest = 0;
        for (int i = 0; i < storageSlots && i < menu.slots.size(); i++) {
            if (menu.isInaccessibleSlot(i) || menu.isInfiniteSlot(i)) {
                continue;
            }
            ItemStack stack = menu.getSlot(i).getItem();
            if (!matches(stack, item)) {
                continue;
            }
            int count = stack.getCount();
            total += count;
            if (count > largest && (!restrictedVoid || count <= itemMax && canLand(item, count))) {
                best = i;
                largest = count;
            }
        }
        return new QuickSlot(best, total);
    }

    private void quickFinish() {
        int moved = Math.min(quickMoved, quickRequest.amount);
        finish(quickRequest, moved, false, moved <= 0 ? "整组取料失败" : null);
    }

    private void quickFail(String reason) {
        if (quickRequest != null) {
            finish(quickRequest, quickMoved, false, reason);
        } else {
            fail(reason);
        }
    }

    private void tickExactSend(boolean allowMutate) {
        if (!menuCurrent()) {
            finish(current, 0, true, "背包已关闭");
            return;
        }
        if (!allowMutate) {
            return;
        }
        stepTicks++;
        if (stepTicks < CLICK_GAP) {
            return;
        }
        stepTicks = 0;
        if (stepIndex >= steps.size()) {
            exactAckBase = menu.getStateId();
            exactAckLast = exactAckBase;
            exactAckQuiet = 0;
            exactQuietNeed = exactQuietTicks();
            exactAckTimeout = Math.max(EXACT_ACK_TIMEOUT, exactQuietNeed + 20);
            state = State.EXACT_WAIT;
            stateTicks = 0;
            return;
        }
        if (stepIndex == 0 && !menu.getCarried().isEmpty()) {
            recoverDirtyCursor();
            finish(current, 0, true, "光标已有物品");
            return;
        }
        ClickStep step = steps.get(stepIndex++);
        click(step.slot, step.button, ClickType.PICKUP);
        if (stepIndex >= steps.size()) {
            exactAckBase = menu.getStateId();
            exactAckLast = exactAckBase;
            exactAckQuiet = 0;
            exactQuietNeed = exactQuietTicks();
            exactAckTimeout = Math.max(EXACT_ACK_TIMEOUT, exactQuietNeed + 20);
            state = State.EXACT_WAIT;
            stateTicks = 0;
        }
    }

    private void tickExactWait() {
        if (!menuCurrent()) {
            finish(current, 0, true, "背包已关闭");
            return;
        }
        int sid = menu.getStateId();
        if (sid != exactAckLast) {
            exactAckLast = sid;
            exactAckQuiet = 0;
        } else {
            exactAckQuiet++;
        }
        if (stateTicks < EXACT_SETTLE) {
            return;
        }
        boolean acked = exactAckLast != exactAckBase;
        if (stateTicks >= exactAckTimeout) {
            if (menu.getCarried().isEmpty() && exactSourceOk()) {
                finish(current, exactMove, true, null);
            } else {
                if (!menu.getCarried().isEmpty() && acked) {
                    rollbackCursor();
                }
                finish(current, 0, true, "精确取料未确认");
            }
            return;
        }
        if (!menu.getCarried().isEmpty()) {
            if (acked && exactAckQuiet >= exactQuietNeed) {
                rollbackCursor();
                finish(current, 0, true, "取料后光标仍有物品");
            }
            return;
        }
        if (!acked) {
            return;
        }
        if (exactAckQuiet < exactQuietNeed) {
            return;
        }
        if (!exactSourceOk()) {
            finish(current, 0, true, "精确取料校验失败");
            return;
        }
        finish(current, exactMove, true, null);
    }

    private boolean exactSourceOk() {
        if (current == null) {
            return false;
        }
        int sourceExpected = exactBeforeSource - exactMove;
        ItemStack source = menu.getSlot(exactSourceSlot).getItem();
        return sourceExpected <= 0 ? source.isEmpty()
                : source.is(current.item) && source.getCount() == sourceExpected;
    }

    private int exactQuietTicks() {
        int latency = 100;
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getConnection() != null && player != null) {
                var info = mc.getConnection().getPlayerInfo(player.getUUID());
                if (info != null) {
                    latency = info.getLatency();
                }
            }
        } catch (Throwable ignored) {
        }
        return Math.max(EXACT_ACK_MIN_QUIET, Math.min(12, latency / 50 + 2));
    }

    private void finish(Request request, int moved, boolean exact, String failure) {
        if (request == null) {
            current = null;
            state = State.READY;
            stateTicks = 0;
            return;
        }
        results.add(new Result(request.item, request.amount, moved, exact, failure));
        if (request == current) {
            current = null;
        }
        quickRequest = null;
        steps = Collections.emptyList();
        state = State.READY;
        stateTicks = 0;
        refreshContents();
    }

    private void rollbackCursor() {
        try {
            if (menuCurrent() && !menu.getCarried().isEmpty()) {
                if (exactSourceSlot >= 0 && exactSourceSlot < menu.slots.size()) {
                    ItemStack sourceStack = menu.getSlot(exactSourceSlot).getItem();
                    if (sourceStack.isEmpty()
                            || ItemStack.isSameItemSameComponents(sourceStack, menu.getCarried())) {
                        click(exactSourceSlot, 0, ClickType.PICKUP);
                        return;
                    }
                }
                int rollback = findAnyEmptyPlayerSlot();
                if (rollback >= 0) {
                    click(rollback, 0, ClickType.PICKUP);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void recoverDirtyCursor() {
        try {
            if (!menuCurrent() || menu.getCarried().isEmpty()) {
                return;
            }
            int rollback = findAnyEmptyPlayerSlot();
            if (rollback >= 0) {
                click(rollback, 0, ClickType.PICKUP);
                return;
            }
            if (exactSourceSlot >= 0 && exactSourceSlot < menu.slots.size()
                    && menu.getSlot(exactSourceSlot).getItem().isEmpty()) {
                click(exactSourceSlot, 0, ClickType.PICKUP);
            }
        } catch (Throwable ignored) {
        }
    }

    private void click(int slot, int button, ClickType type) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gameMode == null || menu == null || player == null) {
            return;
        }
        lastClickTick = ticks;
        mc.gameMode.handleInventoryMouseClick(containerId, slot, button, type, player);
    }

    private int findSourceSlot(Item item, int itemMax) {
        int best = -1;
        int bestCount = -1;
        for (int i = 0; i < storageSlots && i < menu.slots.size(); i++) {
            if (menu.isInaccessibleSlot(i) || menu.isInfiniteSlot(i)) {
                continue;
            }
            ItemStack stack = menu.getSlot(i).getItem();
            if (!matches(stack, item)) {
                continue;
            }
            if (restrictedVoid && stack.getCount() > itemMax) {
                continue;
            }
            if (stack.getCount() > bestCount) {
                best = i;
                bestCount = stack.getCount();
            }
        }
        return best;
    }

    private int findDestination(Item item, int amount, boolean preferMerge) {
        if (preferMerge) {
            for (int pass = 0; pass < 2; pass++) {
                int start = pass == 0 ? 0 : 9;
                int end = pass == 0 ? 9 : 36;
                for (int inv = start; inv < end; inv++) {
                    int menuSlot = playerSlot[inv];
                    if (menuSlot < 0 || !menu.getSlot(menuSlot).mayPickup(player)) {
                        continue;
                    }
                    ItemStack stack = player.getInventory().getItem(inv);
                    if (matches(stack, item)
                            && stack.getCount() + amount <= stack.getMaxStackSize()) {
                        return menuSlot;
                    }
                }
            }
        }
        for (int pass = 0; pass < 2; pass++) {
            int start = pass == 0 ? 0 : 9;
            int end = pass == 0 ? 9 : 36;
            for (int inv = start; inv < end; inv++) {
                int menuSlot = playerSlot[inv];
                if (menuSlot < 0 || !menu.getSlot(menuSlot).mayPickup(player)) {
                    continue;
                }
                ItemStack stack = player.getInventory().getItem(inv);
                if (stack.isEmpty()) {
                    return menuSlot;
                }
                if (matches(stack, item)
                        && stack.getCount() + amount <= stack.getMaxStackSize()) {
                    return menuSlot;
                }
            }
        }
        return -1;
    }

    private int destinationInventoryIndex(int menuSlot) {
        for (int i = 0; i < 36; i++) {
            if (playerSlot[i] == menuSlot) {
                return i;
            }
        }
        return -1;
    }

    private int findAnyEmptyPlayerSlot() {
        for (int pass = 0; pass < 2; pass++) {
            int start = pass == 0 ? 0 : 9;
            int end = pass == 0 ? 9 : 36;
            for (int inv = start; inv < end; inv++) {
                int menuSlot = playerSlot[inv];
                if (menuSlot >= 0 && player.getInventory().getItem(inv).isEmpty()) {
                    return menuSlot;
                }
            }
        }
        return -1;
    }

    private int countPlayer(Item item) {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = player.getInventory().getItem(i);
            if (matches(s, item)) {
                n += s.getCount();
            }
        }
        return n;
    }

    private long countStorage(Item item) {
        long n = 0;
        if (menu == null) {
            return 0;
        }
        for (int i = 0; i < storageSlots && i < menu.slots.size(); i++) {
            try {
                if (menu.isInaccessibleSlot(i) || menu.isInfiniteSlot(i)) {
                    continue;
                }
            } catch (Throwable ignored) {
            }
            ItemStack s = menu.getSlot(i).getItem();
            if (matches(s, item)) {
                n += s.getCount();
            }
        }
        return n;
    }

    private boolean canLand(Item item, int amount) {
        if (amount <= 0) {
            return true;
        }
        int itemMax = new ItemStack(item).getMaxStackSize();
        int capacity = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = player.getInventory().getItem(i);
            if (s.isEmpty()) {
                capacity += itemMax;
            } else if (matches(s, item)) {
                capacity += Math.max(0, s.getMaxStackSize() - s.getCount());
            }
        }
        return capacity >= amount;
    }

    private void refreshContents() {
        Map<Item, Integer> next = new HashMap<>();
        if (menu == null) {
            known = Map.of();
            return;
        }
        for (int i = 0; i < storageSlots && i < menu.slots.size(); i++) {
            try {
                if (menu.isInaccessibleSlot(i) || menu.isInfiniteSlot(i)) {
                    continue;
                }
            } catch (Throwable ignored) {
            }
            ItemStack stack = menu.getSlot(i).getItem();
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty()) {
                continue;
            }
            next.merge(stack.getItem(), stack.getCount(), SbSource::capAdd);
        }
        contentsState = menu.getStateId();
        contentsTick = ticks;
        known = Collections.unmodifiableMap(next);
    }

    private static int capAdd(int a, int b) {
        long sum = (long) a + b;
        return sum > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) sum;
    }

    private static boolean matches(ItemStack stack, Item item) {
        return !stack.isEmpty() && stack.is(item) && stack.getComponentsPatch().isEmpty();
    }

    @Override
    public boolean isReady() {
        return state == State.READY || state == State.QUICK_SEND || state == State.QUICK_WAIT
                || state == State.EXACT_SEND || state == State.EXACT_WAIT;
    }

    @Override
    public boolean returnStack(int invIndex) {
        if (restrictedVoid || state != State.READY || menu == null || !menuCurrent() || !menu.getCarried().isEmpty()
                || invIndex < 0 || invIndex >= 36) {
            return false;
        }
        int slot = playerSlot[invIndex];
        if (slot < 0) {
            return false;
        }
        click(slot, 0, ClickType.QUICK_MOVE);
        contentsTick = ticks - 10;
        return true;
    }

    @Override
    public boolean canReturnNow() {
        return state == State.READY && menu != null && menuCurrent() && menu.getCarried().isEmpty();
    }

    @Override
    public boolean isOpening() {
        return state == State.OPENING || state == State.WAIT_SYNC;
    }

    @Override
    public boolean isOpen() {
        return menuCurrent();
    }

    @Override
    public boolean hasFailed() {
        return failed;
    }

    @Override
    public String failureReason() {
        return failureReason;
    }

    @Override
    public Map<Item, Integer> contents() {
        return known;
    }

    @Override
    public boolean submit(Item item, int amount, boolean direct, int reserve, int before) {
        if (item == null || amount <= 0 || !isReady() || hasQueuedOrBusy() || closed || failed) {
            return false;
        }
        pullDispatched = false;
        queued = new Request(item, amount, direct, reserve, before);
        return true;
    }

    @Override
    public boolean pullDispatched() {
        return pullDispatched;
    }

    @Override
    public boolean hasQueuedOrBusy() {
        return state == State.OPENING || state == State.WAIT_SYNC
                || state == State.QUICK_SEND || state == State.QUICK_WAIT
                || state == State.EXACT_SEND || state == State.EXACT_WAIT
                || current != null || queued != null;
    }

    @Override
    public boolean predictingTransfer(Item item) {
        return state == State.QUICK_WAIT && quickRequest != null && quickRequest.item == item;
    }

    @Override
    public boolean hasCursorOp() {
        return state == State.EXACT_SEND || state == State.EXACT_WAIT
                || (menu != null && !menu.getCarried().isEmpty());
    }

    @Override
    public List<Result> drainResults() {
        if (results.isEmpty()) {
            return List.of();
        }
        List<Result> out = new ArrayList<>(results);
        results.clear();
        return out;
    }

    @Override
    public void close(LocalPlayer player) {
        this.player = player;
        if (closed) {
            SbScreenGuard.setSuppressing(false);
            return;
        }
        if (queued != null || current != null) {
            return;
        }
        if (menuCurrent()) {
            if (!menu.getCarried().isEmpty()) {
                recoverDirtyCursor();
            }
            restoreTab();
            try {
                player.closeContainer();
            } catch (Throwable ignored) {
            }
        }
        state = State.CLOSED;
        closed = true;
        menu = null;
        SbScreenGuard.setSuppressing(false);
    }

    @Override
    public void abort(LocalPlayer player) {
        this.player = player;
        try {
            if (state == State.OPENING && player != null && SbScreenGuard.owns(player.containerMenu)) {
                player.closeContainer();
            } else if (menuCurrent()) {
                if (!menu.getCarried().isEmpty()) {
                    recoverDirtyCursor();
                }
                restoreTab();
                player.closeContainer();
            }
        } catch (Throwable ignored) {
        }
        state = State.CLOSED;
        closed = true;
        failed = false;
        queued = null;
        current = null;
        quickRequest = null;
        menu = null;
        SbScreenGuard.setSuppressing(false);
    }

    @Override
    public boolean isClosed() {
        return closed || state == State.CLOSED;
    }

    private void fail(String reason) {
        failed = true;
        failureReason = reason == null ? "" : reason;
        closed = true;
        state = State.CLOSED;
        SbScreenGuard.setSuppressing(false);
        if (menuCurrent()) {
            try {
                if (!menu.getCarried().isEmpty()) {
                    recoverDirtyCursor();
                }
                restoreTab();
                player.closeContainer();
            } catch (Throwable ignored) {
            }
        }
        menu = null;
    }

    private void restoreTab() {
        try {
            if (tabClosed && previousTab >= 0 && menu != null) {
                menu.setOpenTabId(previousTab);
                tabClosed = false;
            }
        } catch (Throwable ignored) {
        }
    }

    private void reset() {
        pullDispatched = false;
        state = State.IDLE;
        player = null;
        menu = null;
        containerId = -1;
        storageSlots = 0;
        known = Map.of();
        queued = null;
        current = null;
        quickRequest = null;
        quickMoved = 0;
        quickBefore = 0;
        steps = Collections.emptyList();
        stepIndex = 0;
        stepTicks = 0;
        exactTicks = 0;
        exactDestSlot = -1;
        exactSourceSlot = -1;
        results.clear();
        ticks = 0;
        lastClickTick = -CLICK_GAP;
        stateTicks = 0;
        previousTab = -1;
        tabClosed = false;
        restrictedVoid = false;
        failed = false;
        failureReason = "";
        closed = false;
    }

    private record Request(Item item, int amount, boolean urgent, int reserve, int before) {
    }

    private record ClickStep(int slot, int button, StepType type) {
    }
}
