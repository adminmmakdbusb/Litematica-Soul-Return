package com.soulreturn.material;

import com.soulreturn.SoulReturn;
import com.tom.storagemod.Config;
import com.tom.storagemod.Content;
import com.tom.storagemod.StorageTags;
import com.tom.storagemod.components.WorldPos;
import com.tom.storagemod.inventory.StoredItemStack;
import com.tom.storagemod.item.AdvWirelessTerminalItem;
import com.tom.storagemod.item.WirelessTerminal;
import com.tom.storagemod.menu.StorageTerminalMenu;
import com.tom.storagemod.network.DataPacket;
import com.tom.storagemod.network.NetworkHandler;
import com.tom.storagemod.util.PlayerInvUtil;
import com.tom.storagemod.util.TerminalSyncManager.SlotAction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class TssSource implements StorageSource, TssHook {
    private enum State {
        IDLE, OPENING, SYNCING, READY, PLAN, BULK_WAIT,
        EXACT_PULL_WAIT, EXACT_TOPUP_WAIT, EXACT_PLACE_WAIT,
        RECOVER, CLOSING, CLOSED
    }

    private enum PullMode {
        HALF_EXACT, HALF_THEN_TOPUP, SINGLE
    }

    private enum RecoverGoal {
        READY, FINISH
    }

    private static final String NAME = "TSS";
    private static final String SCREEN_STORAGE = "com.tom.storagemod.screen.StorageTerminalScreen";
    private static final String SCREEN_CRAFTING = "com.tom.storagemod.screen.CraftingTerminalScreen";
    private static final ResourceLocation DATA_ID = ResourceLocation.fromNamespaceAndPath("toms_storage", "data");
    private static final String OVERFLOW_LORE_KEY = "tooltip.toms_storage.nbt_overflow";

    private static final int OPEN_TIMEOUT_TICKS = 40;
    private static final int SYNC_QUIET_TICKS = 5;
    private static final int SYNC_EMPTY_SLOT_TICKS = 4;
    private static final int SYNC_NO_DATA_TICKS = 20;
    private static final int SYNC_TIMEOUT_TICKS = 40;
    private static final int PULL_TIMEOUT_TICKS = 30;
    private static final int TOPUP_RESPONSE_TICKS = 16;
    private static final int PLACE_SETTLE_TICKS = 4;
    private static final int RECOVER_PUSH_TICKS = 6;
    private static final int RECOVER_PLACE_TICKS = 3;
    private static final int RECOVER_MAX_ATTEMPTS = 1;
    private static final int REQUEST_TIMEOUT_TICKS = 400;
    private static final int CLOSE_PHASE_TICKS = 4;
    private static final int CLOSE_MAX_TICKS = 8;
    private static final long LATE_CLOSE_NANOS = 2_000_000_000L;

    private State state = State.IDLE;
    private LocalPlayer player;
    private StorageTerminalMenu menu;
    private boolean synced;
    private boolean closed = true;
    private boolean failed;
    private String failureReason = "";
    private boolean closeRequested;
    private boolean tickAllowMutate;
    private int tickCounter;
    private int stateTicks;
    private int syncingTicks;
    private boolean dataSeen;
    private int lastDataTick;
    private Request queued;
    private boolean pullDispatched;
    private Request current;
    private final List<Result> results = new ArrayList<>();
    private boolean snapshotDirty;
    private int snapshotTick;
    private final Map<Item, Integer> plainSlots = new HashMap<>();
    private Map<Item, Integer> snapshot = Collections.emptyMap();

    private StoredItemStack opStored;
    private int opK;
    private int opHalf;
    private PullMode opPullMode;
    private int opDestInv = -1;
    private int opBeforeDest;
    private int opExpectedDest;
    private int opPlacedThisChunk;
    private int opPhaseTicks;
    private int opQuietTicks;
    private TerminalPull bulk;
    private int opLastCarry;
    private int opTopUpTarget;
    private boolean opPredictedOk;

    private RecoverGoal recoverGoal = RecoverGoal.READY;
    private String recoverFailure;
    private int recoverPhase;
    private int recoverActionTick;
    private int recoverAttempts;
    private int recoveryFailures;

    private int closePhase;
    private int closeActionTick;
    private int closeTicks;
    private int closeLastTick = -1;

    private volatile boolean active;
    private volatile boolean lateCloseArmed;
    private volatile long lateCloseUntilNanos;
    private volatile long sessionId;
    private volatile String hookError;
    private long lastPresentLog;
    private String lastPresentReason = "";

    public TssSource() {
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public StorageSource source() {
        return this;
    }

    @Override
    public boolean isSessionActive() {
        return active;
    }

    @Override
    public boolean present(LocalPlayer player) {
        return presentAt(player, player == null ? 0 : player.getX(),
                player == null ? 0 : player.getY(), player == null ? 0 : player.getZ());
    }

    @Override
    public boolean presentAt(LocalPlayer player, double bodyX, double bodyY, double bodyZ) {
        if (player == null) {
            return false;
        }
        try {
            ItemStack[] rangeHolder = new ItemStack[1];
            try {
                PlayerInvUtil.findItem(player, stack -> stack != null && !stack.isEmpty()
                        && stack.getItem() instanceof WirelessTerminal, null, stack -> {
                    rangeHolder[0] = stack;
                    return stack;
                });
            } catch (Throwable ignored) {
            }
            ItemStack[] openHolder = new ItemStack[1];
            Boolean found = PlayerInvUtil.findItem(player, stack -> {
                if (stack == null || stack.isEmpty()) {
                    return false;
                }
                try {
                    return stack.getItem() instanceof WirelessTerminal terminal && terminal.canOpen(stack);
                } catch (Throwable t) {
                    return false;
                }
            }, Boolean.FALSE, stack -> {
                openHolder[0] = stack;
                return Boolean.TRUE;
            });
            if (!Boolean.TRUE.equals(found) || openHolder[0] == null) {
                presentLog("无可用高级无线终端", bodyX, bodyY, bodyZ);
                return false;
            }
            ItemStack stack = openHolder[0];
            WorldPos wp = stack.has(Content.boundPosComponent.get())
                    ? stack.get(Content.boundPosComponent.get()) : null;
            if (wp == null) {
                presentLog("高级无线终端未绑定", bodyX, bodyY, bodyZ);
                return !(stack.getItem() instanceof AdvWirelessTerminalItem);
            }
            return true;
        } catch (Throwable t) {
            return true;
        }
    }

    private void presentLog(String reason, double bx, double by, double bz) {
        lastPresentReason = reason;
        long now = System.currentTimeMillis();
        if (now - lastPresentLog < 3000) {
            return;
        }
        lastPresentLog = now;
        SoulReturn.LOGGER.info("TSS present false: {} body=({},{},{})", reason, bx, by, bz);
    }

    @Override
    public String presentDetail() {
        return lastPresentReason == null || lastPresentReason.isEmpty() ? "不可用" : lastPresentReason;
    }

    @Override
    public boolean returnStack(int invIndex) {
        if (state != State.READY || menu == null || !menuCurrent() || !menu.getCarried().isEmpty()) {
            return false;
        }
        int slot = menuSlotForInv(invIndex);
        return slot >= 0 && click(slot, 0, ClickType.QUICK_MOVE);
    }

    @Override
    public boolean canReturnNow() {
        return state == State.READY && menu != null && menuCurrent() && menu.getCarried().isEmpty();
    }

    @Override
    public boolean begin(LocalPlayer player) {
        resetForBegin();
        Minecraft mc = Minecraft.getInstance();
        if (player == null || mc == null || mc.player != player) {
            failImmediate("玩家不存在");
            return false;
        }
        if (mc.screen != null || player.containerMenu != player.inventoryMenu) {
            failImmediate("已有界面打开");
            return false;
        }
        this.player = player;
        this.closed = false;
        this.state = State.OPENING;
        this.stateTicks = 0;
        this.sessionId++;
        this.active = true;
        try {
            NetworkHandler.openTerminal();
        } catch (Throwable t) {
            SoulReturn.LOGGER.warn("TSS open terminal packet failed", t);
            this.active = false;
            failImmediate("打开终端失败");
            return false;
        }
        return true;
    }

    @Override
    public void tick(LocalPlayer player, boolean allowMutate) {
        try {
            tickInternal(player, allowMutate);
        } catch (Throwable t) {
            SoulReturn.LOGGER.warn("TSS source tick failed", t);
            try {
                fail("终端操作异常");
            } catch (Throwable ignored) {
                active = false;
                closed = true;
                state = State.CLOSED;
            }
        }
    }

    private void tickInternal(LocalPlayer player, boolean allowMutate) {
        if (state == State.IDLE || state == State.CLOSED) {
            return;
        }
        if (player != null) {
            this.player = player;
        }
        if (this.player == null) {
            fail("玩家不存在");
            return;
        }
        tickCounter++;
        tickAllowMutate = allowMutate;
        if (hookError != null) {
            String err = hookError;
            hookError = null;
            fail(err);
            return;
        }
        switch (state) {
            case OPENING -> tickOpening();
            case SYNCING -> tickSyncing();
            case READY -> tickReady();
            case PLAN, BULK_WAIT, EXACT_PULL_WAIT, EXACT_TOPUP_WAIT, EXACT_PLACE_WAIT -> tickOp();
            case RECOVER -> tickRecover();
            case CLOSING -> tickClosing();
            default -> {
            }
        }
    }

    @Override
    public boolean shouldSuppressScreen(Screen screen) {
        if (!isTssTerminalScreen(screen)) {
            return false;
        }
        if (active) {
            return true;
        }
        if (lateCloseArmed) {
            if (System.nanoTime() < lateCloseUntilNanos) {
                return true;
            }
            lateCloseArmed = false;
        }
        return false;
    }

    @Override
    public void onScreenSuppressed(Screen screen) {
        if (!isTssTerminalScreen(screen)) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc == null ? null : mc.player;
        if (p == null) {
            active = false;
            lateCloseArmed = false;
            return;
        }
        if (!(p.containerMenu instanceof StorageTerminalMenu m)) {
            return;
        }
        m.onPacket = null;
        if (active) {
            if (menu != null && menu != m) {
                String reason = "终端界面被替换";
                finishAllForFailure(reason);
                failureReason = reason;
                failed = true;
                suppressLateMenu(p, m);
                return;
            }
            if (state == State.CLOSING || closeRequested) {
                suppressLateMenu(p, m);
                return;
            }
            if (menu == null) {
                menu = m;
            }
            return;
        }
        if (lateCloseArmed) {
            suppressLateMenu(p, m);
        }
    }

    @Override
    public boolean handlePayload(CustomPacketPayload payload) {
        if (!active || hookError != null || payload == null) {
            return false;
        }
        try {
            if (!(payload instanceof DataPacket data)) {
                try {
                    if (DATA_ID.equals(payload.type().id())) {
                        if (hookError == null) {
                            hookError = "终端数据包版本不匹配";
                            SoulReturn.LOGGER.warn("TSS payload class mismatch: {}", payload.getClass().getName());
                        }
                    }
                } catch (Throwable ignored) {
                }
                return false;
            }
            try {
                if (!DATA_ID.equals(payload.type().id())) {
                    return false;
                }
            } catch (Throwable t) {
                return false;
            }
            CompoundTag tag;
            try {
                tag = data.tag();
            } catch (Throwable t) {
                if (hookError == null) {
                    hookError = "终端数据包解析失败";
                    SoulReturn.LOGGER.warn("TSS payload tag read failed", t);
                }
                return true;
            }
            if (tag == null) {
                if (hookError == null) {
                    hookError = "终端数据包为空";
                }
                return true;
            }
            long sid = sessionId;
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) {
                if (hookError == null) {
                    hookError = "客户端不可用";
                }
                return true;
            }
            try {
                mc.execute(() -> deliverData(sid, tag));
            } catch (Throwable t) {
                if (hookError == null) {
                    hookError = "终端数据处理失败";
                    SoulReturn.LOGGER.warn("TSS payload scheduling failed", t);
                }
            }
            return true;
        } catch (Throwable t) {
            if (hookError == null) {
                hookError = "终端数据包协议不匹配";
                SoulReturn.LOGGER.warn("TSS payload handling failed", t);
            }
            return false;
        }
    }

    private void deliverData(long sid, CompoundTag tag) {
        if (sid != sessionId || !active || closed || failed || state == State.CLOSED || state == State.IDLE) {
            return;
        }
        if (hookError != null || tag == null) {
            return;
        }
        LocalPlayer p = player;
        if (p == null) {
            Minecraft mc = Minecraft.getInstance();
            p = mc == null ? null : mc.player;
        }
        if (p == null) {
            return;
        }
        if (!(p.containerMenu instanceof StorageTerminalMenu tss) || (menu != null && menu != tss)) {
            return;
        }
        if (menu == null) {
            menu = tss;
        }
        receiveTag(tss, tag);
    }

    private void receiveTag(StorageTerminalMenu m, CompoundTag tag) {
        try {
            m.onPacket = null;
            m.receiveClientNBTPacket(tag);
            dataSeen = true;
            lastDataTick = tickCounter;
            snapshotDirty = true;
        } catch (Throwable t) {
            SoulReturn.LOGGER.warn("TSS terminal sync packet failed", t);
            fail("终端数据解析失败");
        }
    }

    private void tickOpening() {
        stateTicks++;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && isTssTerminalScreen(mc.screen)) {
            fail("终端界面未被拦截");
            return;
        }
        LocalPlayer p = player;
        if (p != null && p.containerMenu instanceof StorageTerminalMenu m) {
            if (menu == null) {
                menu = m;
            }
            if (menu == m) {
                m.onPacket = null;
                state = State.SYNCING;
                stateTicks = 0;
                syncingTicks = 0;
                return;
            }
            fail("检测到其他终端界面");
            return;
        }
        if (menu != null) {
            fail("终端已关闭（超出范围或区块未加载）");
            return;
        }
        if (stateTicks > OPEN_TIMEOUT_TICKS) {
            fail("等待终端超时（终端未绑定、未加载或超出范围）");
        }
    }

    private void tickSyncing() {
        stateTicks++;
        syncingTicks++;
        if (!menuCurrent()) {
            fail("终端已关闭（超出范围或区块未加载）");
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && isTssTerminalScreen(mc.screen)) {
            fail("终端界面未被拦截");
            return;
        }
        menu.onPacket = null;
        if (closed || failed || state != State.SYNCING) {
            return;
        }
        if (dataSeen) {
            int quiet = tickCounter - lastDataTick;
            if (menu.itemsLoaded && quiet >= SYNC_QUIET_TICKS) {
                becomeReady();
                return;
            }
            if (!menu.itemsLoaded && quiet >= SYNC_QUIET_TICKS) {
                boolean slotInfo = menu.slotCount > 0 || menu.freeCount > 0;
                if (slotInfo && menu.slotCount > 0 && menu.freeCount >= menu.slotCount
                        && syncingTicks >= SYNC_EMPTY_SLOT_TICKS) {
                    becomeReady();
                    return;
                }
                if (!(slotInfo && menu.slotCount > 0 && menu.freeCount < menu.slotCount)
                        && syncingTicks >= SYNC_NO_DATA_TICKS) {
                    becomeReady();
                    return;
                }
            }
        } else {
            boolean slotInfo = menu.slotCount > 0 || menu.freeCount > 0;
            if (slotInfo && menu.slotCount > 0 && menu.freeCount >= menu.slotCount
                    && syncingTicks >= SYNC_EMPTY_SLOT_TICKS) {
                becomeReady();
                return;
            }
            if (!slotInfo && syncingTicks >= SYNC_NO_DATA_TICKS) {
                becomeReady();
                return;
            }
        }
        if (syncingTicks >= SYNC_TIMEOUT_TICKS) {
            boolean itemsExpected = menu.slotCount > 0 && menu.freeCount < menu.slotCount;
            if (itemsExpected) {
                fail("终端同步超时");
            } else {
                becomeReady();
            }
        }
    }

    private void becomeReady() {
        synced = true;
        state = State.READY;
        stateTicks = 0;
        refreshSnapshot();
    }

    private void tickReady() {
        if (!menuCurrent()) {
            fail("终端已关闭（超出范围或区块未加载）");
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && isTssTerminalScreen(mc.screen)) {
            fail("终端界面未被拦截");
            return;
        }
        menu.onPacket = null;
        if (current != null) {
            fail("终端状态异常");
            return;
        }
        if (!menu.getCarried().isEmpty()) {
            recoveryFailures++;
            if (recoveryFailures > 2) {
                fail("光标物品无法回收");
                return;
            }
            startRecovery(RecoverGoal.READY, null);
            return;
        }
        if (mc != null && mc.screen != null) {
            return;
        }
        if (!tickAllowMutate) {
            return;
        }
        Request req = queued;
        queued = null;
        if (req == null || req.item == null || req.amount <= 0) {
            return;
        }
        beginRequest(req);
    }

    private void beginRequest(Request req) {
        current = req;
        req.movedAccounted = 0;
        req.ticks = 0;
        req.bulkUsed = false;
        req.exactUsed = false;
        req.stored = findStoredForItem(req.item);
        if (req.stored == null) {
            finishCurrent(0, false, "终端中没有该材料");
            return;
        }
        req.itemMax = Math.max(1, new ItemStack(req.item).getMaxStackSize());
        req.variantMax = Math.max(1, req.stored.getMaxStackSize());
        req.startCount = countPlayer(req.stored);
        opStored = req.stored;
        opK = 0;
        opHalf = 0;
        opDestInv = -1;
        opPhaseTicks = 0;
        opQuietTicks = 0;
        advanceCurrent();
    }

    private void advanceCurrent() {
        Request req = current;
        if (req == null) {
            state = State.READY;
            stateTicks = 0;
            return;
        }
        if (!menuCurrent()) {
            fail("终端已关闭（超出范围或区块未加载）");
            return;
        }
        int remaining = req.amount - req.movedAccounted;
        if (remaining <= 0) {
            finishCurrent(currentMoved(), exactFlag(req), null);
            return;
        }
        if (!menu.getCarried().isEmpty()) {
            startRecovery(RecoverGoal.FINISH, "光标已有物品");
            return;
        }
        StoredItemStack storedNow = findStoredForItem(req.item);
        if (storedNow == null) {
            finishCurrent(currentMoved(), exactFlag(req), req.movedAccounted > 0 ? null : "终端中没有该材料");
            return;
        }
        req.stored = storedNow;
        req.variantMax = Math.max(1, storedNow.getMaxStackSize());
        opStored = storedNow;
        if (!canStartInteraction()) {
            state = State.PLAN;
            return;
        }
        if (!StorageSource.canPull(player, req.reserve, req.urgent, req.item, req.before)) {
            finishCurrent(currentMoved(), false, "落点已变化");
            return;
        }
        if (remaining >= Math.max(req.itemMax, req.variantMax)) {
            sendBulk();
            return;
        }
        if (!req.urgent) {
            finishCurrent(currentMoved(), false, "不支持预取该堆叠规格");
            return;
        }
        startExact();
    }

    private void sendBulk() {
        Request req = current;
        if (req == null || req.stored == null) {
            state = State.READY;
            return;
        }
        req.bulkUsed = true;
        int limit = Math.min(req.amount - req.movedAccounted, req.variantMax);
        long empty = 0;
        for (int i = 0; i < 36; i++) {
            if (player.getInventory().getItem(i).isEmpty()) {
                empty |= 1L << i;
            }
        }
        bulk = new TerminalPull(req.before, storageQuantity(req.item), limit, empty);
        opPhaseTicks = 0;
        if (!sendInteract(req.stored, SlotAction.SHIFT_PULL, false)) {
            finishCurrent(currentMoved(), exactFlag(req), currentMoved() > 0 ? null : "取料请求发送失败");
            return;
        }
        state = State.BULK_WAIT;
    }

    @Override
    public void onMenuSlot(int menuId, int index, ItemStack stack) {
        if (state != State.BULK_WAIT || bulk == null || current == null || !menuCurrent()
                || menu.containerId != menuId || index < 0 || index >= menu.slots.size()) {
            return;
        }
        Slot slot = menu.getSlot(index);
        if (slot.container == player.getInventory()) {
            bulk.updateSlot(slot.getContainerSlot(), matchingCount(stack, current.item));
        }
    }

    private static int matchingCount(ItemStack stack, Item item) {
        return !stack.isEmpty() && stack.is(item) && stack.getComponentsPatch().isEmpty() ? stack.getCount() : 0;
    }

    private void tickBulkWait() {
        Request req = current;
        if (req == null || req.stored == null || bulk == null) {
            fail("终端取料状态异常");
            return;
        }
        opPhaseTicks++;
        int inventory = countPlayer(req.stored);
        int stock = storageQuantity(req.item);
        int live = bulk.slot() < 0 ? 0 : matchingCount(player.getInventory().getItem(bulk.slot()), req.item);
        int moved = bulk.poll(opPhaseTicks, inventory, stock, live);
        if (moved == TerminalPull.WAIT) {
            return;
        }
        if (opPhaseTicks > 12 || moved > bulk.stockBefore - stock || moved != inventory - bulk.inventoryBefore
                || SoulReturn.TRACE) {
            SoulReturn.LOGGER.info("[DIAG] TSS_RECEIPT item={} ticks={} before={} inventory={} stockBefore={} stockNow={} reported={} slot={} live={}",
                    req.item, opPhaseTicks, bulk.inventoryBefore, inventory, bulk.stockBefore, stock, moved, bulk.slot(), live);
        }
        req.movedAccounted += moved;
        finishCurrent(req.movedAccounted, false, moved > 0 ? null : "终端整组取料未确认");
    }

    private void startExact() {
        Request req = current;
        if (req == null || req.stored == null) {
            state = State.READY;
            return;
        }
        if (!menu.getCarried().isEmpty()) {
            startRecovery(RecoverGoal.FINISH, "光标已有物品");
            return;
        }
        int remaining = req.amount - req.movedAccounted;
        int target = Math.min(remaining, req.variantMax);
        if (target <= 0) {
            finishCurrent(currentMoved(), exactFlag(req), null);
            return;
        }
        int dest = chooseExactDest(req.stored, target, !req.urgent);
        if (dest < 0) {
            finishCurrent(currentMoved(), exactFlag(req), req.movedAccounted > 0 ? null : "玩家背包没有落点");
            return;
        }
        ItemStack destStack = player.getInventory().getItem(dest);
        int room;
        if (destStack.isEmpty()) {
            room = req.variantMax;
        } else if (ItemStack.isSameItemSameComponents(destStack, req.stored.getStack())) {
            room = Math.max(0, req.variantMax - destStack.getCount());
        } else {
            room = 0;
        }
        int k = Math.min(target, room);
        if (k <= 0) {
            finishCurrent(currentMoved(), exactFlag(req), req.movedAccounted > 0 ? null : "玩家背包没有落点");
            return;
        }
        req.exactUsed = true;
        opStored = req.stored;
        opDestInv = dest;
        opK = k;
        opBeforeDest = destStack.isEmpty() ? 0 : destStack.getCount();
        opPlacedThisChunk = 0;
        opPhaseTicks = 0;
        opQuietTicks = 0;
        opPredictedOk = false;
        int half = req.variantMax / 2;
        opHalf = half;
        if (half <= 0) {
            opPullMode = PullMode.SINGLE;
            if (!sendInteract(req.stored, SlotAction.PULL_ONE, false)) {
                finishCurrent(currentMoved(), exactFlag(req), currentMoved() > 0 ? null : "取料请求发送失败");
                return;
            }
        } else if (k <= half) {
            opPullMode = PullMode.HALF_EXACT;
            StoredItemStack q = new StoredItemStack(req.stored.getStack(), 2L * k);
            if (!sendInteract(q, SlotAction.GET_HALF, false)) {
                finishCurrent(currentMoved(), exactFlag(req), currentMoved() > 0 ? null : "取料请求发送失败");
                return;
            }
        } else {
            opPullMode = PullMode.HALF_THEN_TOPUP;
            StoredItemStack q = new StoredItemStack(req.stored.getStack(), 2L * half);
            if (!sendInteract(q, SlotAction.GET_HALF, false)) {
                finishCurrent(currentMoved(), exactFlag(req), currentMoved() > 0 ? null : "取料请求发送失败");
                return;
            }
        }
        state = State.EXACT_PULL_WAIT;
    }

    private void tickExactPullWait() {
        Request req = current;
        if (req == null || req.stored == null) {
            state = State.READY;
            return;
        }
        opPhaseTicks++;
        ItemStack carried = menu.getCarried();
        if (!carried.isEmpty()) {
            if (!ItemStack.isSameItemSameComponents(carried, req.stored.getStack())) {
                startRecovery(RecoverGoal.FINISH, "取料物品不符");
                return;
            }
            int c = carried.getCount();
            if (c > opK) {
                startRecovery(RecoverGoal.FINISH, "取料数量异常");
                return;
            }
            if (opPullMode == PullMode.SINGLE || opPullMode == PullMode.HALF_EXACT) {
                beginPlacement(c);
                return;
            }
            if (c < opHalf) {
                beginPlacement(c);
                return;
            }
            if (c >= opK) {
                beginPlacement(c);
                return;
            }
            opLastCarry = c;
            opTopUpTarget = opK;
            opPhaseTicks = 0;
            if (!sendInteract(req.stored, SlotAction.PULL_ONE, false)) {
                startRecovery(RecoverGoal.FINISH, "取料请求发送失败");
                return;
            }
            state = State.EXACT_TOPUP_WAIT;
            return;
        }
        if (opPhaseTicks >= PULL_TIMEOUT_TICKS) {
            int moved = currentMoved();
            if (moved > 0) {
                finishCurrent(moved, exactFlag(req), null);
            } else {
                String reason = findStoredForItem(req.item) == null ? "终端中没有该材料" : "终端取料超时";
                finishCurrent(0, exactFlag(req), reason);
            }
        }
    }

    private void tickExactTopUpWait() {
        Request req = current;
        if (req == null || req.stored == null) {
            state = State.READY;
            return;
        }
        opPhaseTicks++;
        ItemStack carried = menu.getCarried();
        if (carried.isEmpty() || !ItemStack.isSameItemSameComponents(carried, req.stored.getStack())) {
            startRecovery(RecoverGoal.FINISH, "取料物品变化");
            return;
        }
        int c = carried.getCount();
        if (c > opK) {
            startRecovery(RecoverGoal.FINISH, "取料数量异常");
            return;
        }
        if (c > opLastCarry) {
            opLastCarry = c;
            opPhaseTicks = 0;
            if (c >= opTopUpTarget) {
                beginPlacement(c);
                return;
            }
            if (!sendInteract(req.stored, SlotAction.PULL_ONE, false)) {
                startRecovery(RecoverGoal.FINISH, "取料请求发送失败");
                return;
            }
            return;
        }
        if (opPhaseTicks >= TOPUP_RESPONSE_TICKS) {
            beginPlacement(c);
        }
    }

    private void beginPlacement(int carriedCount) {
        Request req = current;
        if (req == null || req.stored == null) {
            state = State.READY;
            return;
        }
        if (carriedCount <= 0 || carriedCount > opK) {
            startRecovery(RecoverGoal.FINISH, "取料数量异常");
            return;
        }
        if (menu.getCarried().getCount() != carriedCount) {
            startRecovery(RecoverGoal.FINISH, "光标物品变化");
            return;
        }
        int ms = menuSlotForInv(opDestInv);
        if (ms < 0) {
            startRecovery(RecoverGoal.FINISH, "无效的容器槽位");
            return;
        }
        ItemStack destStack = player.getInventory().getItem(opDestInv);
        int before;
        if (destStack.isEmpty()) {
            before = 0;
        } else if (ItemStack.isSameItemSameComponents(destStack, req.stored.getStack())) {
            before = destStack.getCount();
            if (before + carriedCount > req.variantMax) {
                startRecovery(RecoverGoal.FINISH, "落点空间不足");
                return;
            }
        } else {
            startRecovery(RecoverGoal.FINISH, "落点已被占用");
            return;
        }
        opBeforeDest = before;
        opExpectedDest = before + carriedCount;
        opPlacedThisChunk = carriedCount;
        opPredictedOk = false;
        opPhaseTicks = 0;
        opQuietTicks = 0;
        if (!click(ms, 0, ClickType.PICKUP)) {
            startRecovery(RecoverGoal.FINISH, "取料点击失败");
            return;
        }
        ItemStack after = player.getInventory().getItem(opDestInv);
        ItemStack carriedAfter = menu.getCarried();
        opPredictedOk = carriedAfter.isEmpty()
                && ItemStack.isSameItemSameComponents(after, req.stored.getStack())
                && after.getCount() == opExpectedDest;
        if (!opPredictedOk) {
            startRecovery(RecoverGoal.FINISH, "精确取料校验失败");
            return;
        }
        state = State.EXACT_PLACE_WAIT;
    }

    private void tickExactPlaceWait() {
        Request req = current;
        if (req == null || req.stored == null) {
            state = State.READY;
            return;
        }
        opPhaseTicks++;
        if (!menu.getCarried().isEmpty()) {
            if (opPhaseTicks >= 2) {
                startRecovery(RecoverGoal.FINISH, "取料后光标仍有物品");
            }
            return;
        }
        opQuietTicks++;
        if (opPhaseTicks >= PLACE_SETTLE_TICKS) {
            req.movedAccounted += opPlacedThisChunk;
            onExactChunkDone(opPlacedThisChunk, opK);
        }
    }

    private void onExactChunkDone(int placed, int requestedChunk) {
        Request req = current;
        if (req == null) {
            state = State.READY;
            return;
        }
        boolean exact = exactFlag(req);
        int remaining = req.amount - req.movedAccounted;
        if (remaining <= 0) {
            finishCurrent(currentMoved(), exact, null);
            return;
        }
        if (placed < requestedChunk) {
            finishCurrent(currentMoved(), exact, req.movedAccounted > 0 ? null : "终端中没有该材料");
            return;
        }
        advanceCurrent();
    }

    private void tickRecover() {
        if (!menuCurrent()) {
            fail("终端已关闭（超出范围或区块未加载）");
            return;
        }
        if (menu.getCarried().isEmpty()) {
            completeRecovery(true);
            return;
        }
        if (recoverPhase == 0) {
            int dest = findRecoverDestination();
            int ms = dest >= 0 ? menuSlotForInv(dest) : -1;
            if (ms >= 0 && placeCarriedAt(ms, dest)) {
                recoverPhase = 2;
                recoverActionTick = tickCounter;
            } else if (sendInteract(null, SlotAction.PULL_OR_PUSH_STACK, false)) {
                recoverPhase = 1;
                recoverActionTick = tickCounter;
            } else {
                recoverPhase = 2;
                recoverActionTick = tickCounter;
            }
            return;
        }
        if (recoverPhase == 1) {
            if (menu.getCarried().isEmpty()) {
                completeRecovery(true);
                return;
            }
            if (tickCounter - recoverActionTick < RECOVER_PUSH_TICKS) {
                return;
            }
            if (recoverAttempts < RECOVER_MAX_ATTEMPTS) {
                recoverAttempts++;
                recoverActionTick = tickCounter;
                sendInteract(null, SlotAction.PULL_OR_PUSH_STACK, false);
                return;
            }
            completeRecovery(false);
            return;
        }
        if (recoverPhase == 2) {
            if (menu.getCarried().isEmpty()) {
                completeRecovery(true);
                return;
            }
            if (tickCounter - recoverActionTick >= RECOVER_PLACE_TICKS) {
                if (recoverAttempts < RECOVER_MAX_ATTEMPTS) {
                    recoverAttempts++;
                    recoverPhase = 0;
                    recoverActionTick = tickCounter;
                    return;
                }
                completeRecovery(false);
            }
            return;
        }
        completeRecovery(false);
    }

    private void completeRecovery(boolean empty) {
        RecoverGoal goal = recoverGoal;
        String failReason = recoverFailure;
        if (empty) {
            recoveryFailures = 0;
        }
        recoverGoal = RecoverGoal.READY;
        recoverFailure = null;
        recoverPhase = 0;
        recoverAttempts = 0;
        if (goal == RecoverGoal.FINISH && current != null) {
            int moved = currentMoved();
            boolean exact = exactFlag(current);
            String failure = moved > 0 ? null : (failReason == null || failReason.isEmpty() ? "取料失败" : failReason);
            finishCurrent(moved, exact, failure);
        } else {
            state = State.READY;
            stateTicks = 0;
        }
    }

    private void startRecovery(RecoverGoal goal, String failure) {
        recoverGoal = goal == null ? RecoverGoal.READY : goal;
        recoverFailure = failure;
        recoverPhase = 0;
        recoverActionTick = tickCounter;
        recoverAttempts = 0;
        state = State.RECOVER;
    }

    private void tickOp() {
        Request req = current;
        if (req == null) {
            state = State.READY;
            return;
        }
        if (!menuCurrent()) {
            fail("终端已关闭（超出范围或区块未加载）");
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && isTssTerminalScreen(mc.screen)) {
            fail("终端界面未被拦截");
            return;
        }
        req.ticks++;
        if (req.ticks > REQUEST_TIMEOUT_TICKS) {
            if (!menu.getCarried().isEmpty()) {
                startRecovery(RecoverGoal.FINISH, "取料超时");
            } else {
                int moved = currentMoved();
                finishCurrent(moved, exactFlag(req), moved > 0 ? null : "取料超时");
            }
            return;
        }
        if (state == State.PLAN) {
            if (!canStartInteraction()) {
                return;
            }
            advanceCurrent();
            return;
        }
        switch (state) {
            case BULK_WAIT -> tickBulkWait();
            case EXACT_PULL_WAIT -> tickExactPullWait();
            case EXACT_TOPUP_WAIT -> tickExactTopUpWait();
            case EXACT_PLACE_WAIT -> tickExactPlaceWait();
            default -> {
            }
        }
    }

    private void finishCurrent(int moved, boolean exact, String failure) {
        Request req = current;
        if (req == null) {
            state = State.READY;
            stateTicks = 0;
            return;
        }
        int m = Math.max(0, Math.min(req.amount, moved));
        String f = m > 0 ? null : (failure == null || failure.isEmpty() ? "取料失败" : failure);
        results.add(new Result(req.item, req.amount, m, exact, f));
        current = null;
        opStored = null;
        state = State.READY;
        stateTicks = 0;
        resetOp();
        resetRecovery();
        refreshSnapshot();
    }

    private boolean canStartInteraction() {
        if (closed || failed || !active || !menuCurrent()) {
            return false;
        }
        if (!tickAllowMutate) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        return mc != null && mc.screen == null;
    }

    private int chooseExactDest(StoredItemStack stored, int want, boolean preferMerge) {
        if (stored == null || player == null || menu == null) {
            return -1;
        }
        if (playerSlotMap() == null) {
            return -1;
        }
        int maxStack = Math.max(1, stored.getMaxStackSize());
        Inventory inv = player.getInventory();
        if (preferMerge) {
            int merge = -1;
            int bestRoom = 0;
            for (int i = 0; i < 36; i++) {
                ItemStack s = inv.getItem(i);
                if (s.isEmpty() || !ItemStack.isSameItemSameComponents(s, stored.getStack())) {
                    continue;
                }
                int room = Math.max(0, maxStack - s.getCount());
                if (room >= want && (merge < 0 || room > bestRoom)) {
                    merge = i;
                    bestRoom = room;
                }
            }
            if (merge >= 0) {
                return merge;
            }
        }
        for (int i = 0; i < 36; i++) {
            if (inv.getItem(i).isEmpty()) {
                return i;
            }
        }
        int best = -1;
        int bestRoom = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || !ItemStack.isSameItemSameComponents(s, stored.getStack())) {
                continue;
            }
            int room = Math.max(0, maxStack - s.getCount());
            if (room > 0 && (best < 0 || room > bestRoom)) {
                best = i;
                bestRoom = room;
            }
        }
        return best;
    }

    private int findRecoverDestination() {
        if (player == null || menu == null) {
            return -1;
        }
        ItemStack carried = menu.getCarried();
        if (carried.isEmpty()) {
            return -1;
        }
        Inventory inv = player.getInventory();
        int maxStack = Math.max(1, carried.getMaxStackSize());
        for (int i = 0; i < 36; i++) {
            if (inv.getItem(i).isEmpty()) {
                return i;
            }
        }
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && ItemStack.isSameItemSameComponents(s, carried)) {
                if (maxStack - s.getCount() >= carried.getCount()) {
                    return i;
                }
            }
        }
        return -1;
    }

    private boolean placeCarriedAt(int menuSlot, int invIndex) {
        if (menu == null || player == null || menuSlot < 0 || invIndex < 0 || invIndex >= 36) {
            return false;
        }
        ItemStack carried = menu.getCarried();
        if (carried.isEmpty()) {
            return true;
        }
        ItemStack dest = player.getInventory().getItem(invIndex);
        int room;
        if (dest.isEmpty()) {
            room = Math.max(1, carried.getMaxStackSize());
        } else if (ItemStack.isSameItemSameComponents(dest, carried)) {
            room = Math.max(0, carried.getMaxStackSize() - dest.getCount());
        } else {
            return false;
        }
        if (room < carried.getCount()) {
            return false;
        }
        if (!click(menuSlot, 0, ClickType.PICKUP)) {
            return false;
        }
        return menu.getCarried().isEmpty();
    }

    private void recoverCursorForAbort() {
        StorageTerminalMenu m = menu;
        if (m == null || player == null) {
            return;
        }
        ItemStack carried = m.getCarried();
        if (carried.isEmpty()) {
            return;
        }
        int dest = findRecoverDestination();
        if (dest >= 0) {
            int ms = menuSlotForInv(dest);
            if (ms >= 0) {
                click(ms, 0, ClickType.PICKUP);
                if (m.getCarried().isEmpty()) {
                    return;
                }
            }
        }
        try {
            m.sync.sendInteract(null, SlotAction.PULL_OR_PUSH_STACK, false);
        } catch (Throwable ignored) {
        }
    }

    private boolean click(int menuSlot, int button, ClickType type) {
        if (menu == null || player == null || !menuCurrent()) {
            return false;
        }
        if (menuSlot < 0 || menuSlot >= menu.slots.size()) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.gameMode == null) {
            return false;
        }
        try {
            mc.gameMode.handleInventoryMouseClick(menu.containerId, menuSlot, button, type, player);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean sendInteract(StoredItemStack stored, SlotAction action, boolean mod) {
        if (menu == null || !menuCurrent()) {
            return false;
        }
        try {
            if (menu.sync == null) {
                return false;
            }
            if (action == SlotAction.SHIFT_PULL) {
                pullDispatched = true;
            }
            menu.sync.sendInteract(stored, action, mod);
            return true;
        } catch (Throwable t) {
            SoulReturn.LOGGER.warn("TSS interact send failed", t);
            return false;
        }
    }

    private int[] playerSlotMap() {
        if (menu == null || player == null) {
            return null;
        }
        Inventory inv = player.getInventory();
        int[] map = new int[36];
        Arrays.fill(map, -1);
        int found = 0;
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot s = menu.slots.get(i);
            if (s == null || s.container != inv) {
                continue;
            }
            int idx = s.getContainerSlot();
            if (idx < 0 || idx >= 36) {
                continue;
            }
            if (map[idx] < 0) {
                map[idx] = i;
                found++;
            }
        }
        return found == 36 ? map : null;
    }

    private int menuSlotForInv(int invIndex) {
        if (invIndex < 0 || invIndex >= 36) {
            return -1;
        }
        int[] map = playerSlotMap();
        return map == null ? -1 : map[invIndex];
    }

    private int countPlayer(StoredItemStack stored) {
        if (stored == null || player == null) {
            return 0;
        }
        ItemStack target = stored.getStack();
        Inventory inv = player.getInventory();
        int n = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && ItemStack.isSameItemSameComponents(s, target)) {
                n += s.getCount();
            }
        }
        return n;
    }

    private int storageQuantity(Item item) {
        if (snapshotDirty) {
            refreshSnapshot();
        }
        return snapshot.getOrDefault(item, 0);
    }

    private int currentMoved() {
        Request req = current;
        if (req == null) {
            return 0;
        }
        int accounted = Math.max(0, Math.min(req.amount, req.movedAccounted));
        if (accounted > 0 || req.bulkUsed) {
            return accounted;
        }
        int delta = 0;
        if (req.stored != null) {
            delta = countPlayer(req.stored) - req.startCount;
            if (delta < 0) {
                delta = 0;
            }
            if (delta > req.amount) {
                delta = req.amount;
            }
        }
        return delta;
    }

    private boolean exactFlag(Request req) {
        return req != null && req.exactUsed && !req.bulkUsed;
    }

    private StoredItemStack findStoredForItem(Item item) {
        StorageTerminalMenu m = menu;
        if (item == null || m == null || m.itemList == null) {
            return null;
        }
        if (snapshotDirty) {
            refreshSnapshot();
        }
        StoredItemStack stored = indexedStack(m.itemList, item);
        if (stored == null && snapshotTick != tickCounter) {
            refreshSnapshot();
            stored = indexedStack(m.itemList, item);
        }
        return stored;
    }

    private StoredItemStack indexedStack(List<StoredItemStack> list, Item item) {
        int slot = plainSlots.getOrDefault(item, -1);
        if (slot < 0 || slot >= list.size()) {
            return null;
        }
        StoredItemStack stored = list.get(slot);
        if (stored == null || stored.getQuantity() <= 0) {
            return null;
        }
        ItemStack stack = stored.getStack();
        return stack != null && !stack.isEmpty() && stack.is(item) && stack.getComponentsPatch().isEmpty()
                && !isOverflowPlaceholder(stack) ? stored : null;
    }

    private void refreshSnapshot() {
        StorageTerminalMenu m = menu;
        if (m == null) {
            return;
        }
        Map<Item, Integer> plain = new HashMap<>();
        plainSlots.clear();
        List<StoredItemStack> list = m.itemList;
        if (list != null) {
            int slot = -1;
            for (StoredItemStack stored : list) {
                slot++;
                if (stored == null) {
                    continue;
                }
                ItemStack stack = stored.getStack();
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                long qty = stored.getQuantity();
                if (qty <= 0) {
                    continue;
                }
                Item item = stack.getItem();
                if (item == null || isOverflowPlaceholder(stack)) {
                    continue;
                }
                int q = qty > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) qty;
                if (stack.getComponentsPatch().isEmpty()) {
                    plain.merge(item, q, TssSource::capAdd);
                    Integer old = plainSlots.get(item);
                    if (old == null || list.get(old).getQuantity() < qty) {
                        plainSlots.put(item, slot);
                    }
                }
            }
        }
        snapshotTick = tickCounter;
        snapshotDirty = false;
        snapshot = plain.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(plain);
    }

    private static boolean isOverflowPlaceholder(ItemStack stack) {
        try {
            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore == null) {
                return false;
            }
            for (Component line : lore.lines()) {
                if (line != null && line.getContents() instanceof TranslatableContents tc
                        && OVERFLOW_LORE_KEY.equals(tc.getKey())) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static int capAdd(int a, int b) {
        long sum = (long) a + b;
        return sum > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) sum;
    }

    @Override
    public boolean isReady() {
        return synced && !closed && !failed && menuCurrent()
                && state != State.RECOVER && state != State.CLOSING;
    }

    @Override
    public boolean isOpening() {
        return state == State.OPENING || state == State.SYNCING;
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
        return failureReason == null ? "" : failureReason;
    }

    @Override
    public Map<Item, Integer> contents() {
        if (isReady() && (snapshotDirty || tickCounter - snapshotTick >= 20)) {
            refreshSnapshot();
        }
        return snapshot;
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
        if (state == State.OPENING || state == State.SYNCING || state == State.CLOSING) {
            return true;
        }
        if (current != null || queued != null) {
            return true;
        }
        return switch (state) {
            case PLAN, BULK_WAIT, EXACT_PULL_WAIT, EXACT_TOPUP_WAIT, EXACT_PLACE_WAIT, RECOVER -> true;
            default -> false;
        };
    }

    @Override
    public boolean hasCursorOp() {
        if (menu != null && !menu.getCarried().isEmpty()) {
            return true;
        }
        return switch (state) {
            case EXACT_PULL_WAIT, EXACT_TOPUP_WAIT, EXACT_PLACE_WAIT, RECOVER, CLOSING -> true;
            default -> false;
        };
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
        if (player != null) {
            this.player = player;
        }
        if (state == State.IDLE) {
            active = false;
            lateCloseArmed = false;
            closed = true;
            return;
        }
        if (closed || state == State.CLOSED) {
            active = false;
            return;
        }
        if (current != null || queued != null) {
            return;
        }
        if (!menuCurrent()) {
            boolean opening = menu == null && (state == State.OPENING || state == State.SYNCING);
            boolean keepLate = lateCloseArmed && System.nanoTime() < lateCloseUntilNanos;
            active = false;
            synced = false;
            closed = true;
            closeRequested = false;
            state = State.CLOSED;
            menu = null;
            resetOp();
            resetRecovery();
            resetClosing();
            if (opening) {
                armLateClose();
            } else if (!keepLate) {
                lateCloseArmed = false;
            }
            return;
        }
        if (!menu.getCarried().isEmpty()) {
            closeRequested = true;
            synced = false;
            if (state != State.CLOSING) {
                state = State.CLOSING;
                closePhase = 0;
                closeActionTick = tickCounter;
                closeTicks = 0;
                closeLastTick = -1;
            }
            if (closeLastTick != tickCounter) {
                tickClosing();
            } else if (closeTicks >= CLOSE_MAX_TICKS) {
                finishClose();
            }
            return;
        }
        finishClose();
    }

    private void tickClosing() {
        closeLastTick = tickCounter;
        if (!menuCurrent()) {
            finishClose();
            return;
        }
        closeTicks++;
        if (menu.getCarried().isEmpty()) {
            finishClose();
            return;
        }
        if (closeTicks > CLOSE_MAX_TICKS) {
            forceCloseWithCarried();
            return;
        }
        if (closePhase == 0) {
            int dest = findRecoverDestination();
            int ms = dest >= 0 ? menuSlotForInv(dest) : -1;
            if (ms >= 0 && placeCarriedAt(ms, dest)) {
                closePhase = 2;
            } else if (sendInteract(null, SlotAction.PULL_OR_PUSH_STACK, false)) {
                closePhase = 1;
            } else {
                closePhase = 2;
            }
            closeActionTick = tickCounter;
            return;
        }
        if (closePhase == 1) {
            if (menu.getCarried().isEmpty()) {
                finishClose();
                return;
            }
            if (tickCounter - closeActionTick < CLOSE_PHASE_TICKS) {
                return;
            }
            forceCloseWithCarried();
            return;
        }
        if (closePhase == 2) {
            if (menu.getCarried().isEmpty()) {
                finishClose();
                return;
            }
            if (tickCounter - closeActionTick >= CLOSE_PHASE_TICKS) {
                forceCloseWithCarried();
            }
            return;
        }
        forceCloseWithCarried();
    }

    private void forceCloseWithCarried() {
        StorageTerminalMenu m = menu;
        if (m != null && menuCurrent() && !m.getCarried().isEmpty()) {
            SoulReturn.LOGGER.warn("TSS closing with carried items");
        }
        finishClose();
    }

    private void finishClose() {
        StorageTerminalMenu m = menu;
        active = false;
        synced = false;
        closed = true;
        closeRequested = false;
        lateCloseArmed = false;
        hookError = null;
        state = State.CLOSED;
        menu = null;
        resetOp();
        resetRecovery();
        resetClosing();
        if (m != null && player != null && player.containerMenu == m) {
            try {
                player.closeContainer();
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void abort(LocalPlayer player) {
        if (player != null) {
            this.player = player;
        }
        if (state == State.IDLE && !active) {
            closed = true;
            lateCloseArmed = false;
            return;
        }
        boolean keepLate = lateCloseArmed && System.nanoTime() < lateCloseUntilNanos;
        boolean opening = menu == null && (state == State.OPENING || state == State.SYNCING || state == State.CLOSING);
        String reason = (failureReason != null && !failureReason.isEmpty()) ? failureReason : "已中止";
        if (current != null || queued != null) {
            finishAllForFailure(reason);
        }
        StorageTerminalMenu m = menu;
        if (m != null && menuCurrent()) {
            try {
                recoverCursorForAbort();
                m.onPacket = null;
                if (player != null && player.containerMenu == m) {
                    player.closeContainer();
                }
            } catch (Throwable ignored) {
            }
        }
        active = false;
        hookError = null;
        closed = true;
        synced = false;
        failed = true;
        if (failureReason == null || failureReason.isEmpty()) {
            failureReason = "已中止";
        }
        state = State.CLOSED;
        menu = null;
        closeRequested = false;
        queued = null;
        current = null;
        resetOp();
        resetRecovery();
        resetClosing();
        if (opening) {
            armLateClose();
        } else if (!keepLate) {
            lateCloseArmed = false;
        }
    }

    @Override
    public boolean isClosed() {
        return closed || state == State.CLOSED;
    }

    private boolean menuCurrent() {
        return menu != null && player != null && player.containerMenu == menu;
    }

    private void armLateClose() {
        lateCloseUntilNanos = System.nanoTime() + LATE_CLOSE_NANOS;
        lateCloseArmed = true;
    }

    private void suppressLateMenu(LocalPlayer p, StorageTerminalMenu m) {
        try {
            if (m != null) {
                m.onPacket = null;
            }
            if (p != null && m != null && p.containerMenu == m) {
                p.closeContainer();
            }
        } catch (Throwable ignored) {
        }
        active = false;
        lateCloseArmed = false;
        closed = true;
        synced = false;
        closeRequested = false;
        state = State.CLOSED;
        menu = null;
        resetOp();
        resetRecovery();
        resetClosing();
    }

    private void fail(String reason) {
        String r = (reason == null || reason.isEmpty()) ? "终端失败" : reason;
        if (failed && closed && state == State.CLOSED) {
            active = false;
            return;
        }
        boolean menuSeen = menu != null;
        boolean menuOurs = menuCurrent();
        boolean opening = state == State.OPENING || state == State.SYNCING;
        finishAllForFailure(r);
        failureReason = r;
        failed = true;
        synced = false;
        closed = true;
        closeRequested = false;
        StorageTerminalMenu m = menu;
        if (menuOurs && m != null) {
            try {
                recoverCursorForAbort();
                m.onPacket = null;
                if (player != null && player.containerMenu == m) {
                    player.closeContainer();
                }
            } catch (Throwable ignored) {
            }
        }
        active = false;
        hookError = null;
        state = State.CLOSED;
        menu = null;
        resetOp();
        resetRecovery();
        resetClosing();
        if (!menuSeen && opening) {
            armLateClose();
        } else {
            lateCloseArmed = false;
        }
    }

    private void finishAllForFailure(String reason) {
        String r = (reason == null || reason.isEmpty()) ? "取料失败" : reason;
        Request req = current;
        if (req != null) {
            int moved = currentMoved();
            boolean exact = req.exactUsed && !req.bulkUsed;
            results.add(new Result(req.item, req.amount, moved, exact, r));
            current = null;
        }
        if (queued != null) {
            Request q = queued;
            queued = null;
            if (q != null && q.item != null) {
                results.add(new Result(q.item, q.amount, 0, false, r));
            }
        }
        resetOp();
    }

    private void failImmediate(String reason) {
        failureReason = reason == null ? "" : reason;
        failed = true;
        closed = true;
        synced = false;
        closeRequested = false;
        active = false;
        lateCloseArmed = false;
        state = State.CLOSED;
        menu = null;
        resetOp();
        resetRecovery();
        resetClosing();
    }

    private void resetForBegin() {
        pullDispatched = false;
        sessionId++;
        active = false;
        lateCloseArmed = false;
        hookError = null;
        player = null;
        menu = null;
        synced = false;
        closed = false;
        failed = false;
        failureReason = "";
        closeRequested = false;
        state = State.IDLE;
        stateTicks = 0;
        syncingTicks = 0;
        tickCounter = 0;
        dataSeen = false;
        lastDataTick = 0;
        recoveryFailures = 0;
        tickAllowMutate = false;
        queued = null;
        current = null;
        results.clear();
        snapshotDirty = true;
        snapshot = Collections.emptyMap();
        plainSlots.clear();
        resetOp();
        resetRecovery();
        resetClosing();
    }

    private void resetOp() {
        opStored = null;
        opK = 0;
        opHalf = 0;
        opPullMode = null;
        opDestInv = -1;
        opBeforeDest = 0;
        opExpectedDest = 0;
        opPlacedThisChunk = 0;
        opPhaseTicks = 0;
        opQuietTicks = 0;
        bulk = null;
        opLastCarry = 0;
        opTopUpTarget = 0;
        opPredictedOk = false;
    }

    private void resetRecovery() {
        recoverGoal = RecoverGoal.READY;
        recoverFailure = null;
        recoverPhase = 0;
        recoverActionTick = 0;
        recoverAttempts = 0;
    }

    private void resetClosing() {
        closePhase = 0;
        closeActionTick = 0;
        closeTicks = 0;
        closeLastTick = -1;
    }

    private static boolean isTssTerminalScreen(Screen screen) {
        if (screen == null) {
            return false;
        }
        String name = screen.getClass().getName();
        return SCREEN_STORAGE.equals(name) || SCREEN_CRAFTING.equals(name);
    }

    private static final class Request {
        final Item item;
        final int amount;
        final boolean urgent;
        final int reserve;
        final int before;
        int movedAccounted;
        int ticks;
        int itemMax = 1;
        int variantMax = 1;
        int startCount;
        boolean bulkUsed;
        boolean exactUsed;
        StoredItemStack stored;

        Request(Item item, int amount, boolean urgent, int reserve, int before) {
            this.reserve = reserve;
            this.before = before;
            this.item = item;
            this.amount = amount;
            this.urgent = urgent;
        }
    }
}
