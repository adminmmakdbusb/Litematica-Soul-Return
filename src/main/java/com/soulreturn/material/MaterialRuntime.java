package com.soulreturn.material;

import com.soulreturn.SoulReturn;
import com.soulreturn.litematica.SoulTarget;
import com.soulreturn.net.SoulNet;
import fi.dy.masa.litematica.data.DataManager;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundPickItemPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.EntityBlock;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class MaterialRuntime {
    public enum Acquire {
        READY, WAITING, HAND_WAIT, UNCONFIRMED, FAILED
    }

    private static final int PREFETCH_MIN_USES = 8;
    private static final int MAX_IDLE_TICKS = 200;
    private static final int MAX_WAIT_TICKS = 240;
    private static final int CLOSE_WAIT_TICKS = 8;
    private static final int TEMP_RETRY_TICKS = 20;
    private static final int CLEANUP_MAX_TICKS = 400;
    private static final int CLEANUP_BATCH = 8;
    private static final int CLEANUP_ACK_WAIT = 12;
    private static final int TRANSFER_WAIT_TICKS = 8;

    private boolean active;
    private LocalPlayer player;
    private final ItemStack[] stacks = new ItemStack[36];
    private int selected;
    private SurvivalHand<Item> hand = new SurvivalHand<>();
    private List<SoulTarget> allTargets = List.of();
    private DemandWindow<SoulTarget, Item> demand;
    private List<SoulTarget> workTargets;
    private int workPos;
    private Collection<SoulTarget> pendingTargets;
    private List<SoulTarget> nextLayerTargets;
    private List<SoulTarget> currentLayerTargets;
    private double bodyX;
    private double bodyY;
    private double bodyZ;

    private final List<StorageSource> candidates = new ArrayList<>();
    private final Map<StorageSource, Map<Item, Integer>> known = new IdentityHashMap<>();
    private final Map<StorageSource, Integer> readyAt = new IdentityHashMap<>();
    private final Map<StorageSource, Integer> tempRetryAt = new IdentityHashMap<>();
    private final Set<StorageSource> opened = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<StorageSource> probed = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<StorageSource, String> sourceFailures = new IdentityHashMap<>();
    private final Map<Item, Set<StorageSource>> badForItem = new HashMap<>();
    private final Map<Item, String> failureReasons = new HashMap<>();
    private final Set<Item> unavailable = new HashSet<>();
    private final Map<Item, Integer> retryAt = new HashMap<>();
    private final Map<Item, Integer> absentRetries = new HashMap<>();
    private Request inFlight;
    private StorageSource.Result awaitingDelivery;
    private int deliveryDeadline;
    private final Set<Item> uncertain = new HashSet<>();
    private ReceiptCheck receipt;
    private boolean reopening, reopenAttempted;
    private int partialReceipts, recoveredReceipts, missingReceipts;
    private int stableArrival, arrivalTick;
    private record ReceiptCheck(Request request, StorageSource source, int reported, boolean exact, int deadline) {}
    private final Set<Item> prefetchFailed = new HashSet<>();
    private Item exhaustedItem;
    private int lastUseSequence;
    private boolean cacheEnabled;
    private int minMain;
    private Transfer transfer;
    private int parkedStacks;
    private int personalStacks;

    private StorageSource activeSource;
    private int activeIdleTicks;
    private int closingTicks;
    private Item urgentItem;
    private int waitTicks;
    private int ticks;

    private int sessionsOpened;
    private int sbSessions;
    private int tssSessions;
    private int probesDone;
    private int itemsPulled;
    private int bulkPulls;
    private int exactPulls;
    private int sourceFailuresCount;
    private int prefetchRequests;
    private int directRequests;
    private int prefetchItems;
    private int directItems;
    private int prefetchOps;
    private int directOps;
    private int minEmptySlots = Integer.MAX_VALUE;
    private int maxEmptySlots;
    private int cacheHits;
    private int cacheMisses;
    private MaterialBalance balance;
    private final Map<Item, Integer> initialPlain = new HashMap<>();
    private SupplyLedger<Item, StorageSource> supplies = new SupplyLedger<>();
    private final Map<CachePolicy.Reason, Integer> recycleReasons = new EnumMap<>(CachePolicy.Reason.class);
    private boolean[] initialEmpty = new boolean[36];
    private final Item[] initialItems = new Item[36];
    private final Set<Item> plannedItems = new HashSet<>();
    private int unrelatedSwaps;
    private boolean cleanupMode;
    private final Set<StorageSource> cleanupVisited = Collections.newSetFromMap(new IdentityHashMap<>());
    private int cleanupHand;
    private int cleanupMisses;
    private int cleanupTicks;
    private int returnedItems;
    private final Map<Integer, Item> cleanupPendingItems = new HashMap<>();
    private final Map<Integer, Integer> cleanupPendingBefore = new HashMap<>();
    private final Set<Integer> cleanupFailedSlots = new HashSet<>();
    private final Map<Integer, Item> reservedReturnItems = new HashMap<>();
    private final Map<Integer, Integer> reservedReturnAmounts = new HashMap<>();
    private boolean cleanupAckPhase;
    private int cleanupAckWait;
    private int mainReserve;
    private Item toolItem;
    private SlotPressure<Item> pressure;
    private String spaceFailure;
    private int ownerSwitches;
    private StorageQueue<Item, StorageSource> io;
    private int batched, secondStacks, crossStacks, sameSession, sessionOps, earlySelects;
    private final Set<Integer> refusedCross = new HashSet<>();
    private boolean allowCross;
    private int recycleOverlap;
    private int hotbarRetained;
    private int recycledItems;
    private int recycleOps;
    private int lastRecycleScan;
    private List<SoulTarget> recycleLayerRef;
    private final Set<Integer> recycleFailedSlots = new HashSet<>();
    private String lastHandOp = "-";
    private int lastHandOpTick = -1;
    private int lastHandOpMain = -1;
    private int lastHandOpDest = -1;

    public void init(LocalPlayer player, List<SoulTarget> allTargets, boolean creative) {
        this.player = player;
        this.hand = new SurvivalHand<>();
        this.active = !creative && player != null;
        this.allTargets = allTargets == null ? List.of() : allTargets;
        demand = new DemandWindow<>(this.allTargets, target -> target.item, t -> isActionable(t) ? uses(t) : 0);
        candidates.clear();
        known.clear();
        readyAt.clear();
        tempRetryAt.clear();
        probed.clear();
        opened.clear();
        sourceFailures.clear();
        badForItem.clear();
        failureReasons.clear();
        unavailable.clear();
        uncertain.clear();
        receipt = null;
        partialReceipts = recoveredReceipts = missingReceipts = 0;
        retryAt.clear();
        absentRetries.clear();
        activeSource = null;
        closingTicks = activeIdleTicks = lastUseSequence = 0;
        sessionsOpened = sbSessions = tssSessions = probesDone = sourceFailuresCount = 0;
        itemsPulled = bulkPulls = exactPulls = directRequests = prefetchRequests = 0;
        syncFromClient();
        snapshotInitial();
        balance = new MaterialBalance(initialPlain);
        toolItem = DataManager.getToolItem().getItem();
        inFlight = null;
        awaitingDelivery = null;
        exhaustedItem = null;
        prefetchFailed.clear();
        transfer = null;
        parkedStacks = personalStacks = 0;
        cacheEnabled = false;
        pressure = new SlotPressure<>();
        spaceFailure = null;
        ownerSwitches = 0;
        io = new StorageQueue<>();
        batched = secondStacks = crossStacks = sameSession = sessionOps = earlySelects = 0;
        refusedCross.clear();
        allowCross = !Boolean.getBoolean("soul_return.sameSourceOnly");
        int initialMainEmpty = 0;
        for (int i = 9; i < 36; i++) {
            if (initialEmpty[i]) {
                initialMainEmpty++;
            }
        }
        mainReserve = Math.min(2, initialMainEmpty);
        cleanupMode = false;
        cleanupTicks = 0;
        cleanupHand = cleanupMisses = 0;
        cleanupVisited.clear();
        returnedItems = 0;
        cleanupPendingItems.clear();
        cleanupPendingBefore.clear();
        cleanupFailedSlots.clear();
        reservedReturnItems.clear();
        reservedReturnAmounts.clear();
        cleanupAckPhase = false;
        cleanupAckWait = 0;
        recycleOverlap = 0;
        hotbarRetained = 0;
        recycledItems = 0;
        recycleOps = 0;
        lastHandOp = "-";
        lastHandOpTick = -1;
        lastHandOpMain = -1;
        lastHandOpDest = -1;
        lastRecycleScan = 0;
        recycleLayerRef = null;
        recycleFailedSlots.clear();
        this.urgentItem = null;
        this.waitTicks = 0;
        this.ticks = 0;
        this.prefetchItems = 0;
        this.directItems = 0;
        this.prefetchOps = 0;
        this.directOps = 0;
        this.minEmptySlots = Integer.MAX_VALUE;
        this.maxEmptySlots = 0;
        this.cacheHits = 0;
        this.cacheMisses = 0;
        this.currentLayerTargets = null;
        if (!active) {
            return;
        }
        try {
            candidates.addAll(SbBridge.sources(player));
        } catch (Throwable t) {
            SoulReturn.LOGGER.warn("SB source enumeration failed", t);
        }
        StorageSource tss = null;
        try {
            tss = TssBridge.source();
        } catch (Throwable t) {
            SoulReturn.LOGGER.warn("TSS source unavailable", t);
        }
        if (tss != null) {
            candidates.add(tss);
        }
        for (StorageSource s : candidates) {
            known.put(s, Map.of());
        }
        minMain = initialMainEmpty;
        cacheEnabled = !candidates.isEmpty() && budget().canAssist()
                && !Boolean.getBoolean("soul_return.directOnly");
    }

    public boolean isActive() {
        return active;
    }

    public boolean isCursorBusy() {
        return activeSource != null && activeSource.hasCursorOp();
    }

    public boolean isItemUnavailable(Item item) {
        if (item == null || !unavailable.contains(item)) {
            return false;
        }
        return bestHotbar(item) < 0 && bestMain(item) < 0;
    }

    public boolean isLayerPrefetched() {
        if (!cacheEnabled || currentLayerTargets == null || currentLayerTargets.isEmpty() || candidates.isEmpty()) {
            return true;
        }
        var window = demand.read(ticks);
        return layerCached(window.current(), plainCounts(), window.remaining());
    }

    public boolean cacheEnabled() {
        return cacheEnabled;
    }

    public boolean hasPrefetchRoom() {
        return cacheEnabled && budget().canPull(false);
    }

    private SlotBudget budget() {
        return SlotBudget.count(mainReserve, selected, i -> stacks[i].isEmpty());
    }

    private Map<Item, Integer> plainCounts() {
        Map<Item, Integer> counts = new HashMap<>();
        for (ItemStack stack : stacks) {
            if (!stack.isEmpty() && stack.getComponentsPatch().isEmpty()) {
                counts.merge(stack.getItem(), stack.getCount(), MaterialRuntime::capAdd);
            }
        }
        return counts;
    }

    private boolean layerCached(Map<Item, Integer> layer, Map<Item, Integer> counts,
                                Map<Item, Integer> remaining) {
        for (Item item : layer.keySet()) {
            if (!prefetchFailed.contains(item) && remaining.getOrDefault(item, 0) >= PREFETCH_MIN_USES
                    && counts.getOrDefault(item, 0) == 0
                    && !unavailable.contains(item) && hasUsableCandidate(item)) {
                return false;
            }
        }
        return true;
    }

    public void updateView(List<SoulTarget> workTargets, int workPos, Collection<SoulTarget> pendingTargets,
                           List<SoulTarget> nextLayerTargets, List<SoulTarget> currentLayerTargets,
                           List<SoulTarget> nextNextLayerTargets,
                           double bodyX, double bodyY, double bodyZ) {
        this.workTargets = workTargets;
        this.workPos = workPos;
        this.pendingTargets = pendingTargets;
        this.nextLayerTargets = nextLayerTargets;
        this.currentLayerTargets = currentLayerTargets;
        if (cacheEnabled) {
            demand.enter(currentLayerTargets, nextLayerTargets, nextNextLayerTargets);
        }
        this.bodyX = bodyX;
        this.bodyY = bodyY;
        this.bodyZ = bodyZ;
    }

    public void tick(boolean fullAccess) {
        if (!active) {
            return;
        }
        ticks++;
        if (recycling() && (hand.blocked() || !fullAccess) && ticks <= transfer.due) {
            recycleOverlap++;
        }
        if (hand.blocked()) {
            int actual = player.getInventory().selected;
            ItemStack held = player.getInventory().getItem(actual);
            boolean draining = hand.draining();
            boolean safe = draining && !isCursorBusy()
                    && (activeSource == null || !activeSource.predictingTransfer(exhaustedItem));
            if (hand.retryEmptySelection(ticks, actual, held.isEmpty())) {
                SoulReturn.LOGGER.warn("[DIAG] SELECT_EMPTY tick={} slot={} retry=true", ticks, actual);
            } else {
                hand.poll(ticks, actual, plainType(held), SoulNet.lastAck(), SoulNet.serverTime(),
                        safe ? held.getCount() : 0);
            }
            if (draining && !hand.blocked() && hand.recounted(lastUseSequence)) {
                SoulReturn.LOGGER.warn("[DIAG] HAND_RECOUNT {} actual={}", handDiagnostics(), diagItem(held));
            }
            if (!hand.blocked()) {
                syncFromClient();
                if (exhaustedItem != null && !plainCounts().containsKey(exhaustedItem)) {
                    initialPlain.remove(exhaustedItem);
                    supplies.depleted(exhaustedItem);
                }
                exhaustedItem = null;
            }
            return;
        }
        if (receipt != null) {
            try {
                recheckReceipt();
            } catch (RuntimeException ex) {
                SoulReturn.LOGGER.warn("Receipt check failed", ex);
                endActive(true);
                reopenAttempted = true;
            }
            return;
        }
        if (transfer != null) {
            if (fullAccess) {
                tickTransfer();
            }
            return;
        }
        if (cleanupMode) {
            tickCleanup();
            return;
        }
        if (!tempRetryAt.isEmpty()) {
            java.util.Iterator<Map.Entry<StorageSource, Integer>> it = tempRetryAt.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<StorageSource, Integer> e = it.next();
                StorageSource s = e.getKey();
                int retryTick = e.getValue();
                if (ticks < retryTick) {
                    continue;
                }
                it.remove();
                probed.remove(s);
                readyAt.remove(s);
            }
        }
        if (fullAccess) {
            syncFromClient();
            releaseChangedSlots();
            SlotBudget slots = budget();
            minEmptySlots = Math.min(minEmptySlots, slots.total());
            maxEmptySlots = Math.max(maxEmptySlots, slots.total());
            minMain = Math.min(minMain, slots.main());
            if (urgentItem != null && ++waitTicks > MAX_WAIT_TICKS) {
                spaceFailure = "存储取料超时，请检查背包或终端连接后重试";
                return;
            }
        }
        if (activeSource != null) {
            drainResults();
            if (activeSource.hasFailed() || activeSource.isClosed()) {
                endActive(activeSource.hasFailed() || inFlight != null);
            } else if (activeSource.isReady()) {
                refreshKnown(activeSource);
            }
        }
        if (receipt != null) {
            return;
        }
        if (!fullAccess && canRestoreWhilePlacing()) {
            restoreReserve(true);
        }
        if (fullAccess && spaceFailure == null && inFlight == null) {
            if (closingTicks > 0) {
                closeActive();
            } else if (activeSource == null || (activeSource.isReady() && !activeSource.hasQueuedOrBusy())) {
                schedule();
            }
        }
        if (activeSource != null && transfer == null && spaceFailure == null) {
            try {
                activeSource.tick(player, fullAccess);
            } catch (Throwable t) {
                SoulReturn.LOGGER.warn("Storage source tick failed", t);
                endActive(true);
            }
            drainResults();
            if (fullAccess) {
                syncFromClient();
            }
        }
    }

    private boolean canRestoreWhilePlacing() {
        if (!cacheEnabled || spaceFailure != null || inFlight != null || activeSource == null || closingTicks > 0
                || urgentItem != null || pressure.active() || !activeSource.canReturnNow() || activeSource.hasQueuedOrBusy()
                || workTargets == null || workPos < 0 || workPos >= workTargets.size()
                || bestHotbar(workTargets.get(workPos).item) < 0 || !budget().shortMain()) {
            return false;
        }
        for (int i = 0; i < stacks.length; i++) {
            if (!ItemStack.matches(stacks[i], player.getInventory().getItem(i))) {
                return false;
            }
        }
        return true;
    }

    private void schedule() {
        if (currentLayerTargets != recycleLayerRef) {
            recycleLayerRef = currentLayerTargets;
            recycleFailedSlots.clear();
            refusedCross.clear();
        }
        if (pressure.active()) {
            relievePressure();
            return;
        }
        if (urgentItem != null) {
            if (bestHotbar(urgentItem) < 0 && bestMain(urgentItem) < 0) {
                request(urgentItem, SupplyLedger.Origin.DIRECT, provider(urgentItem), 0);
            }
            return;
        }
        if (cacheEnabled) {
            SlotBudget slots = budget();
            if (slots.shortMain()) {
                if (restoreReserve(false)) {
                    return;
                }
            } else if (slots.canPull(false) && prefetch()) {
                return;
            } else if (activeSource != null && maybeStartRecycle(slots)) {
                return;
            }
        }
        if (activeSource != null && ++activeIdleTicks >= MAX_IDLE_TICKS) {
            closeActive();
        }
    }

    public void prepareHotbar(SoulTarget target) {
        if (!active || hand.blocked() || receipt != null || spaceFailure != null || transfer != null || inFlight != null
                || pressure.active() || urgentItem != null || cleanupMode || closingTicks > 0
                || (activeSource != null && (!activeSource.isReady() || activeSource.hasQueuedOrBusy() || isCursorBusy()))
                || !isActionable(target) || selectedHolds(target.item) || bestHotbar(target.item) < 0) {
            return;
        }
        int previous = selected;
        if (acquire(target) == Acquire.HAND_WAIT && previous != selected) {
            earlySelects++;
        }
    }

    public Acquire acquire(SoulTarget target) {
        if (spaceFailure != null) {
            return Acquire.WAITING;
        }
        if (!active || cleanupMode || target == null || target.item == null || target.item == Items.AIR) {
            return Acquire.FAILED;
        }
        Item item = target.item;
        if (hand.blocked()) {
            return Acquire.HAND_WAIT;
        }
        if (receipt != null) {
            return Acquire.WAITING;
        }
        if (parking() || (transfer != null && transfer.item == item) || (inFlight != null && inFlight.item == item)
                || (activeSource != null && activeSource.predictingTransfer(item))) {
            if (inFlight != null && inFlight.item == item && urgentItem != item) {
                urgentItem = item;
                waitTicks = 0;
                cacheMisses++;
            }
            return Acquire.WAITING;
        }
        if (uncertain.contains(item)) {
            syncFromClient();
        }
        int slot = bestHotbar(item);
        if (slot < 0) {
            slot = bestMain(item);
        }
        if (slot >= 0) {
            if (slot >= 9 && transfer != null) {
                return Acquire.WAITING;
            }
            int dest = slot < 9 ? slot : chooseHotbarDestination();
            if (dest < 0) {
                return waitForSpace(item, SlotPressure.Need.HOTBAR);
            }
            pressure.clear(true);
            clearUrgent();
            if (!plainItem(player.getInventory().getItem(slot), item)
                    || (slot >= 9 && (!ItemStack.matches(stacks[dest], player.getInventory().getItem(dest))
                    || !canSwapInto(dest, player.getInventory().getItem(dest))))) {
                syncFromClient();
                return Acquire.HAND_WAIT;
            }
            SurvivalHand.Action action = hand.acquire(ticks, item, slot, dest, selected);
            if (action != SurvivalHand.Action.READY) {
                if (action != SurvivalHand.Action.WAIT) {
                    changeHand(action, slot, dest);
                }
                return Acquire.HAND_WAIT;
            }
            cacheHits++;
            clearRetry(item);
            return Acquire.READY;
        }
        if (uncertain.contains(item)) {
            clearUrgent();
            return Acquire.UNCONFIRMED;
        }
        if (unavailable.contains(item) || candidates.isEmpty()) {
            clearUrgent();
            return Acquire.FAILED;
        }
        if (!hasUsableCandidate(item) && !hasTempCandidate()) {
            unavailable.add(item);
            failureReasons.putIfAbsent(item, "存储中没有该材料");
            clearUrgent();
            return Acquire.FAILED;
        }
        SlotBudget slots = budget();
        if (slots.hotbar() == 0 && !hasSafeHotbar()) {
            return waitForSpace(item, SlotPressure.Need.HOTBAR);
        }
        if (!slots.canPull(true)) {
            return waitForSpace(item, SlotPressure.Need.INVENTORY);
        }
        pressure.clear(true);
        if (urgentItem != item) {
            urgentItem = item;
            waitTicks = 0;
            cacheMisses++;
        }
        return Acquire.WAITING;
    }

    public void onInventorySlot(int slot, ItemStack stack) {
        hand.inventorySlot(slot, plainType(stack));
    }

    public void onCarried(int slot) {
        hand.carried(slot);
    }

    public boolean recycling() {
        return transfer != null && !parking();
    }

    public boolean draining() {
        return hand.draining();
    }

    public boolean inHotbar(Item item) {
        return bestHotbar(item) >= 0;
    }

    public boolean handBlocked() {
        return hand.blocked();
    }

    public boolean recounted(int sequence) {
        return hand.recounted(sequence);
    }

    public String handDiagnostics() {
        return hand.drainState() + " ack=" + SoulNet.lastAck() + " serverTime=" + SoulNet.serverTime();
    }

    public String handFailure() {
        return hand.failure();
    }

    public String handSummary() {
        return hand.summary() + " hotbarRetained=" + hotbarRetained + " gcOverlap=" + recycleOverlap
                + " [DIAG] SPACE" + pressure.summary() + " cache=" + cacheEnabled
                + " minMain=" + minMain + " reserve=" + mainReserve
                + " parked=" + parkedStacks + " personal=" + personalStacks
                + " ownerSwitches=" + ownerSwitches + " unrelatedSwaps=" + unrelatedSwaps;
    }

    public boolean selectedHolds(Item item) {
        return active && !cleanupMode && receipt == null && !hand.blocked() && !parking() && selected != transferSlot()
                && (inFlight == null || inFlight.item != item) && plainItem(stacks[selected], item)
                && (activeSource == null || !activeSource.predictingTransfer(item));
    }

    public boolean permitUse(Item item) {
        if (!active || cleanupMode || receipt != null || (inFlight != null && inFlight.item == item)) {
            return false;
        }
        int actual = player.getInventory().selected;
        return hand.permitUse(ticks, item, selected, plainType(stacks[selected]), actual,
                plainType(player.getInventory().getItem(actual)),
                slot -> SoulNet.send(new ServerboundSetCarriedItemPacket(slot)));
    }

    public int selectedSlot() {
        return selected;
    }

    public void noteExternalSelection(int slot) {
        if (slot >= 0 && slot < 9) {
            selected = slot;
        }
    }

    public void useFailed() {
        hand.fail("放置包发送失败");
    }

    public void usedSelected(boolean bucket, int sequence) {
        Item used = stacks[selected].getItem();
        balance.use(used);
        boolean stackable = !bucket && stacks[selected].getMaxStackSize() > 1;
        if (bucket) {
            stacks[selected] = new ItemStack(Items.BUCKET);
        } else {
            stacks[selected].shrink(1);
        }
        if (bucket || stacks[selected].isEmpty()) {
            exhaustedItem = used;
            lastUseSequence = sequence;
            hand.exhausted(ticks, sequence, SoulNet.serverTime(), stackable);
        }
    }

    public String spaceFailure() {
        return spaceFailure;
    }

    public boolean waitingForSpace() {
        return pressure.active();
    }

    private Acquire waitForSpace(Item item, SlotPressure.Need need) {
        urgentItem = null;
        waitTicks = 0;
        var event = pressure.block(item, need, ticks);
        if (event == SlotPressure.Event.START) {
            SoulReturn.LOGGER.info("[DIAG] SPACE_WAIT tick={} need={} item={} hotbar={} {}", ticks, need,
                    BuiltInRegistries.ITEM.getKey(item), debugLocalHotbar(), debugState());
        }
        String hint = pressure.hotbar() ? "快捷栏没有安全换入槽，请腾出一个快捷栏格" : "背包已满，请腾出一个物品格";
        if (event == SlotPressure.Event.NOTICE) {
            player.displayClientMessage(Component.literal("[魂归来兮] " + hint + "，正在等待"), true);
        } else if (event == SlotPressure.Event.TIMEOUT) {
            spaceFailure = hint + "后重试";
        }
        return Acquire.WAITING;
    }

    public void clearUrgent() {
        pressure.clear(false);
        urgentItem = null;
        waitTicks = 0;
    }

    public void abort(LocalPlayer player) {
        if (!active) {
            return;
        }
        this.player = player;
        active = false;
        try {
            if (activeSource != null) {
                balance.sample(activeSource);
            }
            syncFromClient();
            reportBalance();
        } catch (RuntimeException ex) {
            SoulReturn.LOGGER.warn("Inventory audit unavailable", ex);
        }
        receipt = null;
        inFlight = null;
        awaitingDelivery = null;
        exhaustedItem = null;
        prefetchFailed.clear();
        transfer = null;
        try {
            if (activeSource != null) {
                activeSource.abort(player);
            }
        } catch (Throwable ignored) {
        }
        activeSource = null;
        cleanupMode = false;
        cleanupAckPhase = false;
        cleanupAckWait = 0;
        cleanupPendingItems.clear();
        cleanupPendingBefore.clear();
        reservedReturnItems.clear();
        reservedReturnAmounts.clear();
        urgentItem = null;
        waitTicks = 0;
    }

    MaterialBalance.Summary reportBalance() {
        boolean pending = player == null || hand.blocked() || transfer != null || receipt != null
                || inFlight != null || !cleanupPendingItems.isEmpty() || !uncertain.isEmpty()
                || cleanupTicks > CLEANUP_MAX_TICKS || cleanupMisses > 0;
        return balance.report(plainCounts(), pending);
    }

    public boolean isCleaning() {
        return cleanupMode;
    }

    public boolean beginCleanup() {
        if (!active || cleanupMode || parking() || hand.blocked() || spaceFailure != null) {
            return false;
        }
        cleanupPendingItems.clear();
        cleanupPendingBefore.clear();
        cleanupFailedSlots.clear();
        cleanupVisited.clear();
        cleanupAckPhase = false;
        cleanupAckWait = 0;
        clearUrgent();
        cleanupMode = true;
        cleanupTicks = 0;
        if (inFlight != null && activeSource != null && awaitingDelivery == null
                && !activeSource.pullDispatched() && !activeSource.hasCursorOp()) {
            try {
                activeSource.abort(player);
            } catch (RuntimeException ex) {
                SoulReturn.LOGGER.warn("Failed to cancel queued pull", ex);
                cleanupMode = false;
                return false;
            }
            readyAt.remove(activeSource);
            activeSource = null;
            inFlight = null;
            closingTicks = 0;
        }
        if (SoulReturn.TRACE) {
            SoulReturn.LOGGER.info("[DIAG] CLEANUP_START tick={} src={} state={}", ticks,
                    activeSource == null ? "-" : activeSource.name(), debugState());
        }
        return true;
    }

    private void tickCleanup() {
        cleanupTicks++;
        if (cleanupTicks > CLEANUP_MAX_TICKS) {
            endCleanup();
            return;
        }
        if (activeSource == null) {
            openCleanupSource();
            return;
        }
        if (closingTicks > 0) {
            closeActive();
            return;
        }
        try {
            activeSource.tick(player, true);
        } catch (Throwable t) {
            SoulReturn.LOGGER.warn("Cleanup source failed", t);
            skipCleanupSource();
            return;
        }
        drainResults();
        if (activeSource.hasFailed() || activeSource.isClosed()) {
            skipCleanupSource();
            return;
        }
        syncFromClient();
        if (receipt != null) {
            return;
        }
        if (cleanupAckPhase) {
            cleanupAckWait--;
            if (cleanupAckWait > 0) {
                return;
            }
            verifyCleanupPending();
            cleanupAckPhase = false;
            return;
        }
        if (inFlight != null || !activeSource.isReady() || activeSource.hasQueuedOrBusy() || !activeSource.canReturnNow()) {
            return;
        }
        int slot = findReturnSlot(activeSource);
        if (slot >= 0) {
            int before = stacks[slot].getCount();
            Item item = stacks[slot].getItem();
            try {
                balance.watch(activeSource, item, activeSource.contents());
            } catch (RuntimeException ex) {
                SoulReturn.LOGGER.warn("Cleanup snapshot unavailable", ex);
                balance.watch(activeSource, item, Map.of(item, -1));
            }
            if (sendReturn(slot)) {
                reserveReturn(slot, item, before);
                if (SoulReturn.TRACE) {
                    SoulReturn.LOGGER.info("[DIAG] RETURN tick={} slot={} item={} before={} actualSel={} actualHand={} state={}",
                            ticks, slot, BuiltInRegistries.ITEM.getKey(item), before, player.getInventory().selected,
                            diagItem(player.getInventory().getItem(player.getInventory().selected)), debugState());
                }
                cleanupPendingItems.put(slot, item);
                cleanupPendingBefore.put(slot, before);
                if (cleanupPendingItems.size() >= CLEANUP_BATCH) {
                    cleanupAckPhase = true;
                    cleanupAckWait = CLEANUP_ACK_WAIT;
                }
            } else {
                cleanupFailedSlots.add(slot);
            }
            return;
        }
        if (cleanupPendingItems.isEmpty()) {
            cleanupVisited.add(activeSource);
            closeActive();
            return;
        }
        cleanupAckPhase = true;
        cleanupAckWait = CLEANUP_ACK_WAIT;
    }

    private void openCleanupSource() {
        if (!canOpenSession()) {
            return;
        }
        syncFromClient();
        for (StorageSource source : candidates) {
            if (cleanupVisited.contains(source) || findReturnSlot(source) < 0) {
                continue;
            }
            cleanupVisited.add(source);
            tempRetryAt.remove(source);
            activate(source);
            return;
        }
        endCleanup();
    }

    private void skipCleanupSource() {
        cleanupVisited.add(activeSource);
        cleanupFailedSlots.addAll(cleanupPendingItems.keySet());
        cleanupPendingItems.clear();
        cleanupPendingBefore.clear();
        cleanupAckPhase = false;
        endActive(true);
    }

    private void endCleanup() {
        syncFromClient();
        cleanupMisses = cleanupFailedSlots.size();
        SoulReturn.LOGGER.info("[DIAG] CLEANUP ticks={} sources={} hand={} returned={} extra={} rejected={}",
                cleanupTicks, cleanupVisited.size(), cleanupHand, returnedItems, remainingExtra(), cleanupMisses);

        if (SoulReturn.TRACE) {
            SoulReturn.LOGGER.info("[DIAG] CLEANUP_END tick={} returned={} state={}", ticks, returnedItems, debugState());
        }
        cleanupMode = false;
        cleanupAckPhase = false;
        cleanupAckWait = 0;
        cleanupPendingItems.clear();
        cleanupPendingBefore.clear();
        cleanupFailedSlots.clear();
        reservedReturnItems.clear();
        reservedReturnAmounts.clear();
    }

    private void verifyCleanupPending() {
        for (Map.Entry<Integer, Item> e : cleanupPendingItems.entrySet()) {
            int slot = e.getKey();
            Item item = e.getValue();
            int before = cleanupPendingBefore.getOrDefault(slot, 0);
            ItemStack stack = slot >= 0 && slot < 36 ? stacks[slot] : ItemStack.EMPTY;
            boolean reduced = stack.isEmpty() || (plainItem(stack, item) && stack.getCount() < before);
            if (reduced) {
                int after = !stack.isEmpty() && stack.is(item) ? stack.getCount() : 0;
                returnedItems += before - after;
                if (slot == selected) {
                    cleanupHand += before - after;
                }
                balance.deposited(activeSource, item, before - after);
                supplies.sentBack(item, before - after, false);
                if (SoulReturn.TRACE) {
                    SoulReturn.LOGGER.info("[DIAG] RETURN_OK tick={} slot={} item={} before={} after={} state={}", ticks, slot,
                            BuiltInRegistries.ITEM.getKey(item), before, after, debugState());
                }
                clearReservedReturn(slot);
            } else {
                cleanupFailedSlots.add(slot);
            }
        }
        cleanupPendingItems.clear();
        cleanupPendingBefore.clear();
    }

    private boolean sendReturn(int invIndex) {
        return activeSource != null && invIndex >= 0 && invIndex < 36
                && cleanupMode && !hand.blocked() && selected == player.getInventory().selected
                && ItemStack.matches(stacks[invIndex], player.getInventory().getItem(invIndex))
                && activeSource.returnStack(invIndex);
    }

    private void reserveReturn(int slot, Item item, int amount) {
        if (slot < 0 || item == null || amount <= 0) {
            return;
        }
        reservedReturnItems.putIfAbsent(slot, item);
        reservedReturnAmounts.putIfAbsent(slot, amount);
    }

    private void clearReservedReturn(int slot) {
        reservedReturnItems.remove(slot);
        reservedReturnAmounts.remove(slot);
    }

    private void releaseChangedSlots() {
        if (reservedReturnItems.isEmpty()) {
            return;
        }
        for (int slot = 0; slot < stacks.length; slot++) {
            Item previous = reservedReturnItems.get(slot);
            if (previous != null && !plainItem(stacks[slot], previous)) {
                clearReservedReturn(slot);
                recycleFailedSlots.remove(slot);
            }
        }
    }

    private int reservedReturnFor(Item item) {
        int sum = 0;
        for (Map.Entry<Integer, Item> e : reservedReturnItems.entrySet()) {
            if (e.getValue() == item) {
                sum += reservedReturnAmounts.getOrDefault(e.getKey(), 0);
            }
        }
        return sum;
    }

    private int findReturnSlot(StorageSource owner) {
        Map<Item, Integer> current = plainCounts();
        int[] order = new int[36];
        int k = 0;
        for (int i = 9; i < 36; i++) {
            order[k++] = i;
        }
        for (int i = 0; i < 9; i++) {
            order[k++] = i;
        }
        for (int pass = 0; pass < 2; pass++) {
            for (int idx = 0; idx < 36; idx++) {
                int i = order[idx];
                if (cleanupPendingItems.containsKey(i) || cleanupFailedSlots.contains(i)) {
                    continue;
                }
                ItemStack stack = stacks[i];
                if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty()) {
                    continue;
                }
                if (pass == 0 && !initialEmpty[i]) {
                    continue;
                }
                Item item = stack.getItem();
                if (!safeExtra(i, item, current, owner)) {
                    continue;
                }
                return i;
            }
        }
        return -1;
    }

    private boolean canReturnStack(int slot, Item item, Map<Item, Integer> counts) {
        return canReturnStack(slot, item, counts, activeSource);
    }

    private boolean canReturnStack(int slot, Item item, Map<Item, Integer> counts, StorageSource source) {
        return slot != selected && safeExtra(slot, item, counts, source);
    }

    private boolean safeExtra(int slot, Item item, Map<Item, Integer> counts, StorageSource source) {
        if (uncertain.contains(item) || (initialItems[slot] == item && initialPlain.containsKey(item)) || reservedReturnItems.containsKey(slot)
                || protectedStack(stacks[slot])) {
            return false;
        }
        return supplies.canReturn(item, source, initialPlain.getOrDefault(item, 0),
                counts.getOrDefault(item, 0), reservedReturnFor(item), stacks[slot].getCount());
    }

    public int unconfirmedCount() {
        return uncertain.size();
    }

    public int remainingExtra() {
        return supplies.remaining(initialPlain, plainCounts());
    }

    private void relievePressure() {
        Item wanted = pressure.item();
        var counts = plainCounts();
        boolean local = counts.containsKey(wanted);
        if (!pressure.hotbar() && (budget().canPull(true) || local)) {
            return;
        }
        StorageSource provider = local ? null : provider(wanted);
        if (!local && !stocked(provider, wanted)) {
            activate(provider);
            return;
        }
        if (pressure.hotbar() && hasSafeHotbar()) {
            return;
        }
        SlotPressure.Pick<StorageSource> pick = null;
        int personal = -1;
        for (int slot = 0; slot < stacks.length; slot++) {
            ItemStack stack = stacks[slot];
            Item item = plainType(stack);
            if (item == null || item == wanted || uncertain.contains(item) || recycleFailedSlots.contains(slot)
                    || reservedReturnItems.containsKey(slot) || protectedStack(stack)) {
                continue;
            }
            StorageSource owner = supplies.owner(item);
            if (owner != null && !tempRetryAt.containsKey(owner) && safeExtra(slot, item, counts, owner)) {
                int score = slot == selected ? -1 : (slot >= 9 ? 0 : 1);
                pick = pressure.consider(pick, activeSource, owner, slot, selected, item, score);
            } else if (!pressure.hotbar() && (initialItems[slot] == item || selected == slot)
                    && plannedItems.contains(item) && item instanceof BlockItem
                    && !supplies.received(item) && initialPlain.getOrDefault(item, 0) >= stack.getCount()
                    && (personal < 0 || slot == selected)) {
                personal = slot;
            }
        }
        if (pick != null) {
            if (allowCross && provider != null && provider == activeSource && provider != pick.owner()
                    && !pressure.hotbar() && budget().total() == 0 && !refusedCross.contains(pick.slot())
                    && eligibleCross(stacks[pick.slot()]) && activeSource.canReturnNow()) {
                startTransfer(pick.slot(), CachePolicy.Reason.CROSS);
                return;
            }
            if (activate(pick.owner())) {
                startTransfer(pick.slot(), CachePolicy.Reason.PARK);
            }
        } else if (personal >= 0 && activate(provider) && stocked(provider, wanted)) {
            startTransfer(personal, CachePolicy.Reason.INITIAL);
        }
    }

    private boolean eligibleCross(ItemStack stack) {
        Item item = stack.getItem();
        return item instanceof BlockItem block && !(block.getBlock() instanceof EntityBlock)
                && stack.getMaxStackSize() > 1 && !initialPlain.containsKey(item) && !protectedStack(stack);
    }

    private boolean restoreReserve(boolean currentOnly) {
        var window = demand.read(ticks);
        var counts = plainCounts();
        RecyclePick best = null;
        for (int slot = 9; slot < stacks.length; slot++) {
            Item item = plainType(stacks[slot]);
            StorageSource owner = supplies.owner(item);
            if (item == null || owner == null || recycleFailedSlots.contains(slot)
                    || tempRetryAt.containsKey(owner) || !canReturnStack(slot, item, counts, owner)
                    || neededNow(item)) {
                continue;
            }
            int score = recycleScore(item, window.current(), window.next(), window.later());
            int remaining = window.remaining().getOrDefault(item, 0);
            if (best == null || score < best.score || (score == best.score && remaining < best.remaining)
                    || (score == best.score && remaining == best.remaining && owner == activeSource
                    && supplies.owner(stacks[best.slot].getItem()) != activeSource)) {
                best = new RecyclePick(slot, score, remaining);
            }
        }
        if (best == null) {
            return false;
        }
        StorageSource owner = supplies.owner(stacks[best.slot].getItem());
        if (allowCross && activeSource != null && owner != activeSource && !refusedCross.contains(best.slot)
                && eligibleCross(stacks[best.slot]) && activeSource.canReturnNow()) {
            startTransfer(best.slot, CachePolicy.Reason.CROSS_RESERVE);
            return true;
        }
        if (currentOnly && owner != activeSource) {
            return false;
        }
        if (activate(owner)) {
            startTransfer(best.slot, CachePolicy.Reason.RESERVE);
            return transfer != null;
        }
        return !tempRetryAt.containsKey(owner);
    }

    private boolean maybeStartRecycle(SlotBudget slots) {
        if (!activeSource.canReturnNow() || ticks - lastRecycleScan < (slots.publicSlots() == 0 ? 1 : 3)) {
            return false;
        }
        lastRecycleScan = ticks;
        var window = demand.read(ticks);
        Map<Item, Integer> remaining = window.remaining();
        Map<Item, Integer> currentUse = window.current();
        Map<Item, Integer> nextUse = window.next();
        Map<Item, Integer> nextNextUse = window.later();
        Map<Item, Integer> counts = plainCounts();
        RecyclePick pick = findRecycleCandidate(remaining, currentUse, nextUse, nextNextUse, counts);
        if (pick == null) {
            return false;
        }
        int highScore = 0;
        if (slots.publicSlots() == 0 && pick.remaining > 0) {
            Set<Item> missing = new HashSet<>(currentUse.keySet());
            missing.addAll(nextUse.keySet());
            for (Item item : missing) {
                if (remaining.getOrDefault(item, 0) >= PREFETCH_MIN_USES && !counts.containsKey(item)
                        && !unavailable.contains(item) && !prefetchFailed.contains(item)
                        && ticks >= retryAt.getOrDefault(item, 0) && stocked(provider(item), item)) {
                    highScore = Math.max(highScore, recycleScore(item, currentUse, nextUse, nextNextUse));
                }
            }
        }
        CachePolicy.Reason reason = CachePolicy.recycle(slots, pick.remaining, pick.score, highScore);
        if (reason == null) {
            return false;
        }
        startTransfer(pick.slot, reason);
        return true;
    }

    // One slot transfer at a time
    private void startTransfer(int slot, CachePolicy.Reason reason) {
        boolean direct = reason.printer();
        boolean personal = reason == CachePolicy.Reason.INITIAL;
        if (!activeSource.canReturnNow() || hand.blocked() || selected != player.getInventory().selected
                || (!direct && selected == slot) || !ItemStack.matches(stacks[slot], player.getInventory().getItem(slot))) {
            return;
        }
        int before = stacks[slot].getCount();
        Item item = stacks[slot].getItem();
        balance.watch(activeSource, item, known.get(activeSource));
        if (!activeSource.returnStack(slot)) {
            if (reason.cross()) {
                refusedCross.add(slot);
                return;
            }
            recycleFailedSlots.add(slot);
            if (personal) {
                spaceFailure = "存储拒绝接收旧料，请腾出一个物品格后重试";
            }
            return;
        }
        recordOperation();
        if (!direct) {
            recycleReasons.merge(reason, 1, Integer::sum);
        }
        if (SoulReturn.TRACE || direct) {
            SoulReturn.LOGGER.info("[DIAG] {} tick={} reason={} slot={} item={} before={} source={}",
                    direct ? "PARK_START" : "GC_START", ticks, reason, slot,
                    BuiltInRegistries.ITEM.getKey(item), before, activeSource.name());
        }
        reserveReturn(slot, item, before);
        transfer = new Transfer(slot, item, before, ticks + TRANSFER_WAIT_TICKS, reason, activeSource);
    }

    private boolean parking() {
        return transfer != null && transfer.reason.printer();
    }

    private int transferSlot() {
        return transfer == null ? -1 : transfer.slot;
    }

    private void tickTransfer() {
        Transfer op = transfer;
        try {
            activeSource.tick(player, false);
        } catch (Throwable t) {
            SoulReturn.LOGGER.warn("Storage return failed", t);
            endActive(true);
        }
        syncFromClient();
        if (activeSource == null || activeSource.hasFailed() || activeSource.isClosed()) {
            if (op.reason.printer()) {
                spaceFailure = "换料时存储连接中断，请核对旧料后重试";
            }
            recycleFailedSlots.add(op.slot);
            transfer = null;
            return;
        }
        if (ticks < op.due) {
            return;
        }
        ItemStack stack = stacks[op.slot];
        int moved = stack.isEmpty() ? op.before : plainItem(stack, op.item)
                ? op.before - stack.getCount() : 0;
        if (moved > 0) {
            balance.deposited(op.source, op.item, moved);
            if (op.reason == CachePolicy.Reason.INITIAL) {
                initialPlain.computeIfPresent(op.item, (key, value) -> value > moved ? value - moved : null);
                personalStacks++;
                String source = switch (op.source.name()) {
                    case "SB" -> "精妙背包";
                    case "TSS" -> "无线终端";
                    default -> op.source.name();
                };
                String notice = "满包换料，已将 " + new ItemStack(op.item).getHoverName().getString()
                        + " × " + moved + " 暂存到 " + source;
                player.displayClientMessage(Component.literal("[魂归来兮] " + notice), false);
                SoulReturn.LOGGER.info("[DIAG] PARK_INITIAL {}", notice);
            } else {
                if (op.reason.cross()) {
                    crossStacks++;
                    SoulReturn.LOGGER.info("[DIAG] CROSS_PARK item={} moved={} from={} to={}",
                            BuiltInRegistries.ITEM.getKey(op.item), moved, supplies.owner(op.item).name(), op.source.name());
                }
                supplies.sentBack(op.item, moved, !op.reason.printer());
            }
            if (op.reason.printer()) {
                parkedStacks++;
            } else {
                recycledItems += moved;
                recycleOps++;
            }
            if (moved == op.before && !plainCounts().containsKey(op.item)) {
                supplies.depleted(op.item);
            }
            clearReservedReturn(op.slot);
            refreshKnown(op.source);
            unavailable.remove(op.item);
            unmarkBad(op.source, op.item);
        }
        if (moved < op.before) {
            if (op.reason.cross() && plainItem(stack, op.item)) {
                refusedCross.add(op.slot);
                clearReservedReturn(op.slot);
            } else {
                recycleFailedSlots.add(op.slot);
            }
            if (op.reason == CachePolicy.Reason.INITIAL) {
                spaceFailure = "存储未完整接收旧料，请检查存储空间后重试";
            }
            SoulReturn.LOGGER.info("[DIAG] RETURN_INCOMPLETE slot={} item={} moved={}/{}", op.slot,
                    BuiltInRegistries.ITEM.getKey(op.item), moved, op.before);
        }
        transfer = null;
    }

    private int recycleScore(Item item, Map<Item, Integer> currentUse, Map<Item, Integer> nextUse,
                             Map<Item, Integer> nextNextUse) {
        return (int) Math.min(Integer.MAX_VALUE, currentUse.getOrDefault(item, 0) * 4L
                + nextUse.getOrDefault(item, 0) * 2L + nextNextUse.getOrDefault(item, 0));
    }

    private RecyclePick findRecycleCandidate(Map<Item, Integer> remaining, Map<Item, Integer> currentUse,
                                             Map<Item, Integer> nextUse, Map<Item, Integer> nextNextUse,
                                             Map<Item, Integer> counts) {
        RecyclePick best = null;
        for (int i = 0; i < stacks.length; i++) {
            if (i == selected || recycleFailedSlots.contains(i)) {
                continue;
            }
            ItemStack stack = stacks[i];
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty()) {
                continue;
            }
            Item item = stack.getItem();
            if (!canReturnStack(i, item, counts) || recycleBlocked(item)) {
                continue;
            }
            int r = remaining.getOrDefault(item, 0);
            int score = r <= 0 ? -1 : recycleScore(item, currentUse, nextUse, nextNextUse);
            if (best == null || score < best.score
                    || (score == best.score && i >= 9 && best.slot < 9)) {
                best = new RecyclePick(i, score, r);
            }
        }
        return best;
    }

    private boolean neededNow(Item item) {
        return item == urgentItem || (workTargets != null && workPos >= 0 && workPos < workTargets.size()
                && workTargets.get(workPos).item == item);
    }

    private boolean recycleBlocked(Item item) {
        if (item == null || neededNow(item)) {
            return true;
        }
        if (workTargets != null) {
            for (int i = Math.max(0, workPos); i < workTargets.size(); i++) {
                if (workTargets.get(i).item == item) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String diagItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "-";
        }
        String name = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        return name + "x" + stack.getCount();
    }

    public String debugState() {
        String actualHand = "-";
        int actualSel = -1;
        if (player != null) {
            actualSel = player.getInventory().selected;
            actualHand = diagItem(player.getInventory().getItem(actualSel));
        }
        return "tick=" + ticks + " selected=" + selected + " localSel=" + diagItem(stacks[selected])
                + " actualSel=" + actualSel + " actualHand=" + actualHand
                + " source=" + (activeSource == null ? "-" : activeSource.name())
                + " urgent=" + (urgentItem == null ? "-" : BuiltInRegistries.ITEM.getKey(urgentItem))
                + " inFlight=" + inFlight + " slots=" + budget()
                + " transfer=" + transferSlot()
                + " cleanup=" + cleanupMode + " waiting=" + materialWaitingDiag();
    }

    private String materialWaitingDiag() {
        return urgentItem != null ? (waitTicks + "t") : "-";
    }

    public String debugLocalHotbar() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 9; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(i).append('=').append(diagItem(stacks[i]));
        }
        return sb.toString();
    }

    public String debugSelected() {
        return diagItem(stacks[selected]);
    }

    public String debugSelectedItem() {
        if (selected < 0 || selected >= stacks.length || stacks[selected].isEmpty()) {
            return "-";
        }
        return BuiltInRegistries.ITEM.getKey(stacks[selected].getItem()).toString();
    }

    public int debugTicks() {
        return ticks;
    }

    public String debugLastHandOp() {
        if (lastHandOpTick < 0) {
            return "-";
        }
        return lastHandOp + "@" + lastHandOpTick + (lastHandOpMain >= 0
                ? "(main=" + lastHandOpMain + ",dest=" + lastHandOpDest + ")" : "(dest=" + lastHandOpDest + ")");
    }

    public int debugLastHandOpTick() {
        return lastHandOpTick;
    }

    public String debugLocalSlots(Item item) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < stacks.length; i++) {
            if (plainItem(stacks[i], item)) {
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(i).append('=').append(stacks[i].getCount());
            }
        }
        return sb.length() == 0 ? "-" : sb.toString();
    }

    String ioSummary() {
        return "[DIAG] IO reused=" + sameSession + " reordered=" + batched
                + " secondStacks=" + secondStacks + " cross=" + crossStacks + " earlySelects=" + earlySelects
                + " partial=" + partialReceipts + " resynced=" + recoveredReceipts + " unconfirmed=" + missingReceipts
                + " handReturned=" + cleanupHand + " cleanupRejected=" + cleanupMisses;
    }

    public String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append("预取/存储: 会话 ").append(sessionsOpened)
                .append(" (SB ").append(sbSessions).append("/TSS ").append(tssSessions).append(")")
                .append("、探测 ").append(probesDone)
                .append("、取料 ").append(itemsPulled)
                .append(" 件 (整组 ").append(bulkPulls).append("/精确 ").append(exactPulls).append(")")
                .append("、预取到 ").append(prefetchItems).append(" 件/").append(prefetchOps).append(" 次")
                .append("、直取到 ").append(directItems).append(" 件/").append(directOps).append(" 次")
                .append("、预取请求 ").append(prefetchRequests)
                .append("、直取请求 ").append(directRequests)
                .append("、空槽 ").append(minEmptySlots == Integer.MAX_VALUE ? 0 : minEmptySlots)
                .append("~").append(maxEmptySlots)
                .append("、本地命中 ").append(cacheHits).append("/等待 ").append(cacheMisses)
                .append("、源失败 ").append(sourceFailuresCount);
        int extraLeft = remainingExtra();
        if (returnedItems > 0 || extraLeft > 0) {
            sb.append("、归还 ").append(returnedItems).append(" 件、额外 ").append(extraLeft).append(" 件");
        }
        if (recycledItems > 0 || recycleOps > 0) {
            sb.append("、回收 ").append(recycledItems).append(" 件/").append(recycleOps).append(" 次");
        }
        if (!failureReasons.isEmpty()) {
            sb.append("、失败原因: ");
            int n = 0;
            for (Map.Entry<Item, String> e : failureReasons.entrySet()) {
                if (n++ > 0) {
                    sb.append("; ");
                }
                sb.append(new ItemStack(e.getKey()).getHoverName().getString()).append("=").append(e.getValue());
                if (n >= 8) {
                    break;
                }
            }
        }
        if (!sourceFailures.isEmpty()) {
            sb.append("、源失败原因: ");
            int n = 0;
            for (Map.Entry<StorageSource, String> e : sourceFailures.entrySet()) {
                if (n++ > 0) {
                    sb.append("; ");
                }
                sb.append(e.getKey().name()).append("=").append(e.getValue());
                if (n >= 3) {
                    break;
                }
            }
        }
        sb.append(' ').append(ioSummary());
        sb.append(" GC启动=").append(recycleReasons).append(' ').append(supplies.summary(initialPlain, plainCounts()));
        return sb.toString();
    }

    private void snapshotInitial() {
        initialPlain.clear();
        supplies = new SupplyLedger<>();
        recycleReasons.clear();
        plannedItems.clear();
        unrelatedSwaps = 0;
        for (SoulTarget target : allTargets) {
            if (isActionable(target)) {
                plannedItems.add(target.item);
            }
        }
        initialEmpty = new boolean[36];
        for (int i = 0; i < 36; i++) {
            ItemStack stack = stacks[i];
            initialEmpty[i] = stack.isEmpty();
            initialItems[i] = plainType(stack);
            if (!stack.isEmpty() && stack.getComponentsPatch().isEmpty()) {
                initialPlain.merge(stack.getItem(), stack.getCount(), MaterialRuntime::capAdd);
            }
        }
    }

    private void syncFromClient() {
        if (player == null) {
            java.util.Arrays.fill(stacks, ItemStack.EMPTY);
            return;
        }
        for (int i = 0; i < stacks.length; i++) {
            stacks[i] = player.getInventory().getItem(i).copy();
        }
        selected = player.getInventory().selected;
    }

    private boolean canOpenSession() {
        Minecraft mc = Minecraft.getInstance();
        return mc.screen == null && player != null && player.containerMenu == player.inventoryMenu;
    }

    private boolean activate(StorageSource source) {
        if (source == null || tempRetryAt.containsKey(source)) {
            return false;
        }
        if (activeSource == source) {
            activeIdleTicks = 0;
            return source.isReady() && !source.hasQueuedOrBusy();
        }
        if (activeSource != null) {
            ownerSwitches++;
            closeActive();
            return false;
        }
        if (!canOpenSession()) {
            return false;
        }
        try {
            if (!source.presentAt(player, bodyX, bodyY, bodyZ)) {
                if (opened.contains(source)) {
                    tempRetryAt.put(source, ticks + TEMP_RETRY_TICKS);
                }
                probed.add(source);
                known.put(source, Map.of());
                sourceFailures.put(source, source.presentDetail());
                return false;
            }
            if (source.begin(player)) {
                activeSource = source;
                opened.add(source);
                activeIdleTicks = 0;
                sessionsOpened++;
                sessionOps = 0;
                if ("SB".equals(source.name())) {
                    sbSessions++;
                } else if ("TSS".equals(source.name())) {
                    tssSessions++;
                }
                if (!probed.contains(source)) {
                    probesDone++;
                }
                return false;
            }
        } catch (Throwable t) {
            SoulReturn.LOGGER.warn("Storage source begin failed", t);
        }
        tempRetryAt.put(source, ticks + TEMP_RETRY_TICKS);
        sourceFailures.put(source, source.failureReason());
        sourceFailuresCount++;
        return false;
    }


    private int inventoryGain(Item item, int before) {
        long total = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (plainItem(stack, item)) {
                total += stack.getCount();
            }
        }
        return (int) Math.max(0, Math.min(Integer.MAX_VALUE, total - before));
    }

    private void credit(Request req, StorageSource source, int reported, int observed, boolean exact) {
        int amount = Math.min(reported, observed);
        if (amount < reported) {
            partialReceipts++;
            int stock = source.isReady() ? known.get(source).getOrDefault(req.item, 0) : -1;
            SoulReturn.LOGGER.warn("[DIAG] RECEIPT_PARTIAL item={} source={} before={} reported={} credited={} stockBefore={} stockNow={}",
                    req.item, source.name(), req.before, reported, amount, req.stockBefore, stock);
        }
        if (req.before > 0) {
            secondStacks++;
        }
        itemsPulled += amount;
        balance.received(source, req.item, reported, observed, amount);
        supplies.receive(req.item, source, req.origin, amount);
        if (req.direct()) {
            directItems += amount;
            directOps++;
        } else {
            prefetchItems += amount;
            prefetchOps++;
        }
        clearRetry(req.item);
        if (exact) {
            exactPulls++;
        } else {
            bulkPulls++;
        }
    }

    private void recheckReceipt() {
        ReceiptCheck check = receipt;
        Item item = check.request.item;
        int gain = inventoryGain(item, check.request.before);
        int reported = check.reported;
        if (reported == 0 && !reopening && activeSource == check.source && activeSource.isReady()
                && activeSource.pullDispatched() && "TSS".equals(activeSource.name()) && gain > 0
                && gain <= new ItemStack(item).getMaxStackSize()) {
            int debit = check.request.stockBefore - activeSource.contents().getOrDefault(item, 0);
            if (debit >= gain) {
                reported = gain;
            }
        }
        if (gain > 0 && reported > 0) {
            credit(check.request, check.source, reported, gain, check.exact);
            recoveredReceipts++;
            SoulReturn.LOGGER.info("[DIAG] RECEIPT_RECOVERED item={} source={} before={} reported={} observed={}",
                    item, check.source.name(), check.request.before, reported, gain);
            syncFromClient();
            receipt = null;
            return;
        }
        if (ticks >= check.deadline || cleanupMode || gain > 0) {
            missingReceipts++;
            balance.received(check.source, item, check.reported, gain, 0);
            uncertain.add(item);
            prefetchFailed.add(item);
            failureReasons.put(item, "转出未确认到账，本次暂停取该材料");
            if (urgentItem == item) {
                clearUrgent();
            }
            SoulReturn.LOGGER.warn("[DIAG] RECEIPT_UNCONFIRMED item={} source={} before={} reported={} observed={}",
                    item, check.source.name(), check.request.before, check.reported, gain);
            receipt = null;
            syncFromClient();
            return;
        }
        if (!reopening) {
            if (activeSource != null) {
                if (activeSource.hasCursorOp() || activeSource.hasQueuedOrBusy()) {
                    activeSource.tick(player, false);
                    return;
                }
                closeActive();
            }
            reopening = activeSource == null;
        } else if (activeSource == null) {
            if (!reopenAttempted && canOpenSession() && ticks >= tempRetryAt.getOrDefault(check.source, 0)) {
                tempRetryAt.remove(check.source);
                reopenAttempted = true;
                activate(check.source);
            }
        } else if (activeSource.hasFailed() || activeSource.isClosed()) {
            endActive(true);
        } else {
            activeSource.tick(player, false);
            if (activeSource.isReady()) {
                refreshKnown(activeSource);
            }
        }
    }

    private void deferReceipt(Request request, StorageSource.Result result) {
        reopening = reopenAttempted = false;
        int reported = result == null ? 0 : result.moved();
        receipt = new ReceiptCheck(request, activeSource, reported, result != null && result.exact(), ticks + 60);
        SoulReturn.LOGGER.warn("[DIAG] RECEIPT_CHECK item={} source={} before={} reported={} observed={}",
                request.item, activeSource.name(), request.before, reported, inventoryGain(request.item, request.before));
        awaitingDelivery = null;
        inFlight = null;
    }

    private void drainResults() {
        if (activeSource == null) {
            return;
        }
        List<StorageSource.Result> drained;
        try {
            drained = activeSource.drainResults();
        } catch (Throwable t) {
            return;
        }
        if (awaitingDelivery != null) {
            if (drained == null || drained.isEmpty()) {
                drained = List.of(awaitingDelivery);
            } else {
                drained = new ArrayList<>(drained);
                drained.addFirst(awaitingDelivery);
            }
        }
        if (drained == null || drained.isEmpty()) {
            return;
        }
        for (StorageSource.Result r : drained) {
            if (r == null || r.item() == null) {
                continue;
            }
            int req = Math.max(0, r.requested());
            Request matched = inFlight != null && inFlight.item == r.item() ? inFlight : null;
            if (matched == null) {
                continue;
            }
            if (r.moved() == 0 && activeSource.pullDispatched()) {
                deferReceipt(matched, r);
                continue;
            }
            if (r.moved() > 0) {
                int observed = inventoryGain(r.item(), matched.before);
                if (observed < r.moved()) {
                    if (awaitingDelivery == null) {
                        awaitingDelivery = r;
                        deliveryDeadline = ticks + 60;
                    }
                    if (observed != stableArrival) {
                        stableArrival = observed;
                        arrivalTick = ticks;
                    }
                    if (ticks < deliveryDeadline && (observed == 0 || ticks - arrivalTick < 4)) {
                        continue;
                    }
                    if (observed == 0) {
                        deferReceipt(matched, r);
                        continue;
                    }
                }
                credit(matched, activeSource, r.moved(), observed, r.exact());
            }
            inFlight = null;
            awaitingDelivery = null;
            if (SoulReturn.TRACE) {
                SoulReturn.LOGGER.info("[DIAG] RESULT tick={} src={} item={} moved={} requested={} urgent={} exact={} failure={} actualSel={} actualHand={}",
                        ticks, activeSource == null ? "-" : activeSource.name(),
                        BuiltInRegistries.ITEM.getKey(r.item()), r.moved(), req,
                        matched.direct(), r.exact(), r.failure(),
                        player == null ? -1 : player.getInventory().selected,
                        player == null ? "-" : diagItem(player.getInventory().getItem(player.getInventory().selected)));
            }
            String failure = r.failure();
            if ("落点已变化".equals(failure)) {
                continue;
            }
            if (!matched.direct() && r.moved() == 0) {
                prefetchFailed.add(r.item());
                continue;
            }
            if (failure != null && !failure.isEmpty()) {
                failureReasons.putIfAbsent(r.item(), failure);
                if (isSessionFailure(failure)) {
                    absentRetries.remove(r.item());
                } else if (isAbsentFailure(failure)) {
                    if ("TSS".equals(activeSource.name())) {
                        int n = absentRetries.merge(r.item(), 1, Integer::sum);
                        if (n >= 2) {
                            markBad(activeSource, r.item());
                        } else {
                            retryAt.put(r.item(), ticks + 12);
                        }
                    } else {
                        markBad(activeSource, r.item());
                    }
                } else if (isSourceBadFailure(failure)) {
                    markBad(activeSource, r.item());
                } else {
                    retryAt.put(r.item(), ticks + 12);
                }
            } else if (r.moved() <= 0) {
                retryAt.put(r.item(), ticks + 12);
                failureReasons.putIfAbsent(r.item(), "取料失败");
            }
            refreshKnown(activeSource);
        }
    }

    private void endActive(boolean failedSource) {
        StorageSource source = activeSource;
        if (source == null) {
            return;
        }
        drainResults();
        if (inFlight != null && (awaitingDelivery != null || source.pullDispatched())) {
            deferReceipt(inFlight, awaitingDelivery);
        }
        if (failedSource) {
            tempRetryAt.put(source, ticks + TEMP_RETRY_TICKS);
            sourceFailuresCount++;
            sourceFailures.put(source, source.failureReason());
            try {
                source.abort(player);
            } catch (Throwable ignored) {
            }
        } else {
            try {
                source.close(player);
            } catch (Throwable ignored) {
            }
        }
        inFlight = null;
        awaitingDelivery = null;
        readyAt.remove(source);
        activeSource = null;
        activeIdleTicks = 0;
        closingTicks = 0;
    }

    private void closeActive() {
        StorageSource source = activeSource;
        if (source == null) {
            return;
        }
        try {
            balance.sample(source);
        } catch (RuntimeException ex) {
            SoulReturn.LOGGER.warn("Storage snapshot unavailable", ex);
        }
        try {
            source.close(player);
        } catch (Throwable ignored) {
        }
        readyAt.remove(source);
        if (source.isClosed() || !source.isOpen()) {
            activeSource = null;
            activeIdleTicks = 0;
            closingTicks = 0;
        } else {
            closingTicks++;
            if (closingTicks > CLOSE_WAIT_TICKS) {
                endActive(false);
            }
        }
    }

    private boolean request(Item item, SupplyLedger.Origin origin, StorageSource source, int before) {
        boolean direct = origin == SupplyLedger.Origin.DIRECT;
        if (uncertain.contains(item) || ticks < retryAt.getOrDefault(item, 0) || !budget().canPull(direct)) {
            return false;
        }
        if (!activate(source) || !stocked(source, item)) {
            return false;
        }
        int amount = Math.max(1, new ItemStack(item).getMaxStackSize());
        if (!source.submit(item, amount, direct, mainReserve, before)) {
            return false;
        }
        balance.watch(source, item, known.get(source));
        stableArrival = -1;
        inFlight = new Request(item, origin, before, known.get(source).getOrDefault(item, 0));
        recordOperation();
        if (direct) {
            directRequests++;
        } else {
            prefetchRequests++;
        }
        return true;
    }

    private void recordOperation() {
        if (sessionOps++ > 0) {
            sameSession++;
        }
    }

    private Map<Item, Integer> upcoming() {
        Map<Item, Integer> soon = new LinkedHashMap<>();
        if (workTargets != null) {
            for (int i = Math.max(0, workPos); i < workTargets.size() && soon.size() < StorageQueue.WINDOW; i++) {
                SoulTarget t = workTargets.get(i);
                if (isActionable(t)) {
                    soon.putIfAbsent(t.item, soon.size());
                }
            }
        }
        return soon;
    }

    private boolean prefetch() {
        var window = demand.read(ticks);
        var counts = plainCounts();
        var soon = upcoming();
        var current = window.current();
        var next = window.next();
        Set<Item> order = new LinkedHashSet<>(current.keySet());
        order.addAll(next.keySet());
        if (layerCached(current, counts, window.remaining()) && layerCached(next, counts, window.remaining())) {
            order.addAll(window.later().keySet());
        }
        io.refresh();
        int room = budget().publicSlots();
        for (Item item : order) {
            int distance = soon.getOrDefault(item, Integer.MAX_VALUE);
            if (prefetchFailed.contains(item) || unavailable.contains(item) || ticks < retryAt.getOrDefault(item, 0)
                    || (window.remaining().getOrDefault(item, 0) < PREFETCH_MIN_USES && distance > 0)) {
                continue;
            }
            int local = counts.getOrDefault(item, 0);
            int uses = current.getOrDefault(item, 0);
            StorageQueue.Tier tier;
            StorageSource source;
            if (local > 0) {
                if (uses <= local || initialPlain.containsKey(item) || activeSource == null
                        || supplies.owner(item) != activeSource || !stocked(activeSource, item)
                        || distance <= 1 || !safeSecond(item, uses, local, room)) {
                    continue;
                }
                tier = StorageQueue.Tier.SECOND;
                source = activeSource;
            } else {
                source = provider(item);
                if (source == null) {
                    continue;
                }
                tier = distance == 0 ? StorageQueue.Tier.FIRST : uses > 0 ? StorageQueue.Tier.CURRENT
                        : next.containsKey(item) ? StorageQueue.Tier.NEXT : StorageQueue.Tier.LATER;
            }
            int score = recycleScore(item, current, next, window.later());
            io.offer(new StorageQueue.Pull<>(item, source, tier, distance, score, local));
        }
        var job = io.next(activeSource, room);
        if (job == null) {
            return false;
        }
        if (activeSource != null && job.source() != activeSource
                && (job.tier() == StorageQueue.Tier.LATER
                || (job.tier() == StorageQueue.Tier.NEXT && room < StorageQueue.WINDOW))) {
            return false;
        }
        Item item = job.item();
        var origin = current.containsKey(item) ? SupplyLedger.Origin.CURRENT
                : next.containsKey(item) ? SupplyLedger.Origin.NEXT : SupplyLedger.Origin.N2;
        if (request(item, origin, job.source(), job.before()) && io.submitted(job)) {
            batched++;
        }
        return true;
    }

    private boolean safeSecond(Item item, int uses, int local, int room) {
        if (reservedReturnFor(item) > 0 || !(item instanceof BlockItem block) || block.getBlock() instanceof EntityBlock) {
            return false;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack stack = stacks[i];
            if (plainItem(stack, item)) {
                return i != selected && stack.getCount() == local && !protectedStack(stack)
                        && StorageQueue.secondStack(uses, local, stack.getMaxStackSize(), room);
            }
        }
        return false;
    }

    private boolean isActionable(SoulTarget t) {
        if (t == null || t.item == null || t.item == Items.AIR) {
            return false;
        }
        if (!t.supported || t.auto || t.protectedBe || t.noMaterial || t.unplanned || t.isDoneStatus() || t.optimisticDone) {
            return false;
        }
        return t.status == SoulTarget.STATUS_MISSING || t.status == SoulTarget.STATUS_PENDING;
    }

    private static int uses(SoulTarget t) {
        return Math.max(1, t.itemCount);
    }

    private void clearRetry(Item item) {
        retryAt.remove(item);
        absentRetries.remove(item);
    }

    private static boolean isAbsentFailure(String failure) {
        return failure.contains("没有该材料") || failure.contains("没有可用存储源")
                || failure.contains("未找到材料");
    }

    private static boolean isSourceBadFailure(String failure) {
        return failure.contains("Void升级限制");
    }

    private static boolean isSessionFailure(String failure) {
        return failure.contains("终端已关闭") || failure.contains("背包已关闭")
                || failure.contains("终端界面未被拦截") || failure.contains("终端同步超时")
                || failure.contains("等待终端") || failure.contains("终端数据")
                || failure.contains("终端状态");
    }

    private void refreshKnown(StorageSource source) {
        if (source == null) {
            return;
        }
        known.put(source, source.contents());
        if (source.isReady()) {
            readyAt.putIfAbsent(source, ticks);
            probed.add(source);
        }
    }

    private boolean inGrace(StorageSource source) {
        if (source == null || !probed.contains(source)) {
            return false;
        }
        Integer at = readyAt.get(source);
        return at != null && ticks - at < 12;
    }

    private boolean hasTempCandidate() {
        for (StorageSource s : candidates) {
            if (tempRetryAt.getOrDefault(s, 0) > ticks) {
                return true;
            }
        }
        return false;
    }

    private boolean stocked(StorageSource source, Item item) {
        return source != null && !tempRetryAt.containsKey(source) && !isBad(source, item)
                && known.get(source).getOrDefault(item, 0) > 0;
    }

    private StorageSource provider(Item item) {
        StorageSource owner = supplies.owner(item);
        if (!supplies.outstanding(item) && stocked(activeSource, item)) {
            return activeSource;
        }
        if (stocked(owner, item)) {
            return owner;
        }
        if (stocked(activeSource, item)) {
            return activeSource;
        }
        for (StorageSource source : candidates) {
            if (stocked(source, item)) {
                return source;
            }
        }
        if (inGrace(activeSource) && !isBad(activeSource, item)) {
            return activeSource;
        }
        for (StorageSource source : candidates) {
            if (!probed.contains(source) && !tempRetryAt.containsKey(source) && !isBad(source, item)) {
                return source;
            }
        }
        return null;
    }

    private boolean hasUsableCandidate(Item item) {
        return provider(item) != null;
    }


    private boolean isBad(StorageSource source, Item item) {
        Set<StorageSource> set = badForItem.get(item);
        return set != null && set.contains(source);
    }

    private void unmarkBad(StorageSource source, Item item) {
        Set<StorageSource> bad = badForItem.get(item);
        if (bad != null) {
            bad.remove(source);
        }
    }

    private void markBad(StorageSource source, Item item) {
        badForItem.computeIfAbsent(item, k -> Collections.newSetFromMap(new IdentityHashMap<>())).add(source);
    }

    private int bestHotbar(Item item) {
        if (selectedHolds(item)) {
            return selected;
        }
        int best = -1;
        int bestCount = 0;
        for (int i = 0; i < 9; i++) {
            if (i == transferSlot()) {
                continue;
            }
            ItemStack stack = stacks[i];
            if (plainItem(stack, item) && stack.getCount() > bestCount) {
                best = i;
                bestCount = stack.getCount();
            }
        }
        return best;
    }

    private int bestMain(Item item) {
        int best = -1;
        int bestCount = 0;
        for (int i = 9; i < 36; i++) {
            if (i == transferSlot()) {
                continue;
            }
            ItemStack stack = stacks[i];
            if (plainItem(stack, item) && stack.getCount() > bestCount) {
                best = i;
                bestCount = stack.getCount();
            }
        }
        return best;
    }

    private void changeHand(SurvivalHand.Action action, int source, int dest) {
        boolean pick = action == SurvivalHand.Action.PICK;
        if (!SoulNet.send(new ServerboundSetCarriedItemPacket(dest))
                || (pick && !SoulNet.send(new ServerboundPickItemPacket(source)))) {
            hand.fail("换手包发送失败");
            return;
        }
        if (pick && swapRank(dest) == 2) {
            unrelatedSwaps++;
            if (unrelatedSwaps <= 4) {
                SoulReturn.LOGGER.info("[DIAG] HOTBAR_FALLBACK tick={} slot={} old={} main={}",
                        ticks, dest, diagItem(stacks[dest]), source);
            }
        }
        if (!pick) {
            selected = dest;
            player.getInventory().selected = dest;
        }
        lastHandOp = pick ? "PROMOTE" : "SELECT";
        lastHandOpTick = ticks;
        lastHandOpMain = pick ? source : -1;
        lastHandOpDest = dest;
        if (SoulReturn.TRACE) {
            SoulReturn.LOGGER.info("[DIAG] {} tick={} source={} dest={} target={}",
                    lastHandOp, ticks, source, dest, diagItem(stacks[source]));
        }
    }

    private boolean hasSafeHotbar() {
        for (int slot = 0; slot < 9; slot++) {
            if (slot != transferSlot() && !reservedReturnItems.containsKey(slot) && canSwapInto(slot, stacks[slot])) {
                return true;
            }
        }
        return false;
    }

    private int chooseHotbarDestination() {
        for (int i = 0; i < 9; i++) {
            if (i == transferSlot() || reservedReturnItems.containsKey(i)) {
                continue;
            }
            if (stacks[i].isEmpty()) {
                return i;
            }
        }
        MaterialOrder<Item> order = new MaterialOrder<>();
        if (workTargets != null) {
            for (int i = workPos + 1; i < workTargets.size(); i++) {
                order.upcoming(workTargets.get(i).item);
            }
        }
        addUpcoming(order, pendingTargets);
        addUpcoming(order, nextLayerTargets);
        int dest = order.victim(selected, slot -> {
            if (slot == transferSlot() || reservedReturnItems.containsKey(slot)
                    || !canSwapInto(slot, stacks[slot])) {
                return null;
            }
            return plainType(stacks[slot]);
        }, this::swapRank);
        if (dest >= 0 && dest != selected && canSwapInto(selected, stacks[selected])) {
            hotbarRetained++;
        }
        return dest;
    }

    private int swapRank(int slot) {
        Item item = stacks[slot].getItem();
        if (stacks[slot].isEmpty() || (supplies.received(item) && !initialPlain.containsKey(item))) {
            return 0;
        }
        return plannedItems.contains(item) ? 1 : 2;
    }

    private void addUpcoming(MaterialOrder<Item> order, Collection<SoulTarget> targets) {
        if (targets == null) {
            return;
        }
        int count = 0;
        for (SoulTarget t : targets) {
            if (++count > MaterialOrder.LOOKAHEAD) {
                break;
            }
            if (isActionable(t)) {
                order.upcoming(t.item);
            }
        }
    }

    private static Item plainType(ItemStack stack) {
        return !stack.isEmpty() && stack.getComponentsPatch().isEmpty() ? stack.getItem() : null;
    }

    private boolean canSwapInto(int slot, ItemStack stack) {
        return stack.isEmpty() || (!protectedStack(stack) && !stack.isNotReplaceableByPickAction(player, slot));
    }

    private boolean protectedStack(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        Item item = stack.getItem();
        boolean special = stack.isDamageableItem() || stack.isEnchanted()
                || stack.has(DataComponents.CUSTOM_NAME) || !stack.getComponentsPatch().isEmpty();
        String ns = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).getNamespace();
        String path = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).getPath();
        if (ns.equals("sophisticatedbackpacks") || ns.equals("sophisticatedcore")
                || ns.equals("toms_storage") || ns.equals("curios") || ns.equals("accessories")) {
            return true;
        }
        if (path.contains("backpack") || path.contains("wireless_terminal") || path.contains("terminal")) {
            return true;
        }
        boolean cachedBlock = item instanceof BlockItem && !initialPlain.containsKey(item) && supplies.received(item);
        boolean sensitive = stack.getMaxStackSize() <= 1
                || item instanceof BlockItem blockItem && blockItem.getBlock() instanceof EntityBlock;
        return CachePolicy.protectedStack(item == Items.STICK || item == toolItem, special, sensitive, cachedBlock);
    }

    private static boolean plainItem(ItemStack stack, Item item) {
        return stack != null && !stack.isEmpty() && stack.is(item)
                && stack.getComponentsPatch().isEmpty();
    }

    private static int capAdd(int a, int b) {
        long sum = (long) a + b;
        return sum > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) sum;
    }

    private record Transfer(int slot, Item item, int before, int due, CachePolicy.Reason reason, StorageSource source) {}

    private record RecyclePick(int slot, int score, int remaining) {
    }

    private record Request(Item item, SupplyLedger.Origin origin, int before, int stockBefore) {
        boolean direct() {
            return origin == SupplyLedger.Origin.DIRECT;
        }
    }
}
