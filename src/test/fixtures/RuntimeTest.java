package com.soulreturn.material;

import com.soulreturn.litematica.SoulTarget;
import com.soulreturn.net.SoulNet;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.*;
import net.minecraft.network.protocol.game.*;
import java.util.*;
import com.soulreturn.net.SbScreenGuard;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.p3pp3rf1y.sophisticatedbackpacks.client.gui.BackpackScreen;
import static com.soulreturn.material.MaterialRuntime.Acquire.*;

public class RuntimeTest {
    static class Source implements StorageSource {
        final String name;
        boolean open, reject, direct;
        int returns, pulls, prefetches, sessions, failures, delay, reserve;
        List<Result> results = new ArrayList<>();
        Map<Item, Integer> known = new HashMap<>();
        Item queued;
        int count, localBefore;
        int arrivalDelay, reportedExtra;
        int arrivalSlot;
        ItemStack delayed;
        boolean failPrefetch, dispatched, disconnect, noReport;
        public boolean pullDispatched() { return dispatched; }

        Source(String name) { this.name = name; }
        public String name() { return name; }
        public boolean present(LocalPlayer p) { return true; }
        public boolean begin(LocalPlayer p) {
            assert !sb.open && !tss.open;
            if (failures > 0) {
                failures--;
                return false;
            }
            open = true;
            sessions++;
            return true;
        }

        public void tick(LocalPlayer p, boolean allow) {
            if (delayed != null && --arrivalDelay <= 0) {
                assert p.slots[arrivalSlot].isEmpty();
                p.slots[arrivalSlot] = delayed;
                delayed = null;
            }
            if (!allow || queued == null || delay-- > 0) {
                return;
            }
            if (!direct && failPrefetch) {
                results.add(new Result(queued, count, 0, false, "整组取料失败"));
                queued = null;
                return;
            }
            if (!StorageSource.canPull(p, reserve, direct, queued, localBefore)) {
                results.add(new Result(queued, count, 0, false, "落点已变化"));
                queued = null;
                return;
            }
            int slot = 8;
            while (slot >= 0 && !p.slots[slot].isEmpty()) {
                slot--;
            }
            if (slot < 0) {
                slot = 35;
                while (slot >= 9 && !p.slots[slot].isEmpty()) {
                    slot--;
                }
                assert slot >= 9;
            }
            if (!direct) {
                assert slot != player.selected;
                prefetches++;
            }
            assert known.getOrDefault(queued, 0) > 0;
            dispatched = true;
            int amount = Math.min(known.get(queued), count);
            known.merge(queued, -amount, Integer::sum);
            if (arrivalDelay > 0) {
                assert delayed == null;
                delayed = new ItemStack(queued, amount);
                arrivalSlot = slot;
            } else {
                p.slots[slot] = new ItemStack(queued, amount);
            }
            assert direct || emptyMain() >= reserve;
            if (!noReport) {
                results.add(new Result(queued, count, amount + reportedExtra, false, null));
            } else if (!disconnect) {
                results.add(new Result(queued, count, 0, false, "取料超时"));
            }
            if (disconnect) {
                open = false;
            }
            pulls++;
            queued = null;
        }

        public boolean returnStack(int i) {
            ItemStack stack = player.slots[i];
            assert open && queued == null && stack.getItem() instanceof BlockItem;
            assert i != player.selected || runtime.waitingForSpace() || runtime.isCleaning();
            returns++;
            if (!reject) {
                known.merge(stack.getItem(), stack.getCount(), Integer::sum);
                player.slots[i] = ItemStack.EMPTY;
            }
            return true;
        }

        public boolean isReady() { return open; }
        public boolean isOpening() { return false; }
        public boolean isOpen() { return open; }
        public boolean isClosed() { return !open; }
        public boolean hasFailed() { return false; }
        public boolean hasQueuedOrBusy() { return queued != null; }
        public boolean hasCursorOp() { return false; }
        public String failureReason() { return "offline"; }
        public Map<Item, Integer> contents() { return Map.copyOf(known); }
        public boolean submit(Item item, int amount, boolean direct, int reserve, int before) {
            assert queued == null && open && delayed == null;
            assert StorageSource.canPull(player, reserve, direct, item, before);
            localBefore = before;
            dispatched = false;
            queued = item;
            this.direct = direct;
            this.reserve = reserve;
            count = amount;
            delay = 2;
            return true;
        }

        public List<Result> drainResults() {
            var copy = List.copyOf(results);
            results.clear();
            return copy;
        }

        public void close(LocalPlayer p) { assert queued == null; open = false; }
        public void abort(LocalPlayer p) { open = false; queued = null; results.clear(); }
    }

    static Source sb, tss;
    static LocalPlayer player;
    static MaterialRuntime runtime;
    static List<SoulTarget> all;

    static int emptyMain() {
        int n = 0;
        for (int i = 9; i < 36; i++) {
            if (player.slots[i].isEmpty()) {
                n++;
            }
        }
        return n;
    }

    static void setup(int empty, int types, int perType) {
        sb = new Source("SB");
        tss = new Source("TSS");
        player = new LocalPlayer();
        player.selected = 2;
        Arrays.fill(player.slots, new ItemStack(Items.TOOL));
        player.slots[0] = new ItemStack(Items.STICK);
        for (int i = 0; i < empty; i++) {
            player.slots[35 - i] = ItemStack.EMPTY;
        }
        all = new ArrayList<>();
        for (int i = 0; i < types; i++) {
            var target = new SoulTarget(new BlockItem());
            target.itemCount = perType;
            all.add(target);
            (i % 2 == 0 ? sb : tss).known.put(target.item, 100000);
        }
    }

    static void begin() {
        runtime = new MaterialRuntime();
        runtime.init(player, all, false);
        view(0);
    }

    static void view(int pos) {
        runtime.updateView(all, pos, List.of(), null, all, null, 0, 0, 0);
    }

    static void packets() {
        for (Object packet : SoulNet.packets) {
            if (packet instanceof ServerboundSetCarriedItemPacket sel) {
                player.selected = sel.slot();
                assert sel.slot() >= 2;
            } else if (packet instanceof ServerboundPickItemPacket pick) {
                int a = player.selected, b = pick.slot();
                ItemStack tmp = player.slots[a];
                player.slots[a] = player.slots[b];
                player.slots[b] = tmp;
                runtime.onInventorySlot(a, player.slots[a]);
                runtime.onInventorySlot(b, player.slots[b]);
                runtime.onCarried(a);
            }
        }
        SoulNet.packets.clear();
    }

    static void use(int pos) {
        SoulTarget target = all.get(pos);
        view(pos);
        use(target, true);
    }

    record Waits(int hand, int supply) {
        int total() { return hand + supply; }
    }

    static Waits use(SoulTarget target, boolean unrestricted) {
        boolean mutate = unrestricted;
        int hand = 0;
        for (int i = 0; i < 260; i++) {
            runtime.tick(mutate);
            var acq = runtime.acquire(target);
            assert acq != FAILED && acq != UNCONFIRMED && runtime.spaceFailure() == null && runtime.handFailure() == null
                    : runtime.debugState() + runtime.summary();
            mutate = unrestricted || acq == WAITING;
            if (acq == READY) {
                assert player.slots[player.selected].is(target.item);
                assert player.slots[0].is(Items.STICK) && player.slots[1].is(Items.TOOL);
                assert runtime.permitUse(target.item);
                runtime.usedSelected(false, 1);
                player.slots[player.selected].shrink(1);
                packets();
                return new Waits(hand, i - hand);
            }
            if (acq == HAND_WAIT) {
                hand++;
            }
            packets();
        }
        throw new AssertionError(runtime.debugState());
    }

    static void advance(int count) {
        for (int i = 0; i < count; i++) {
            runtime.tick(true);
        }
    }

    static void fullInventory() {
        System.setProperty("soul_return.sameSourceOnly", "true");
        setup(0, 3, 100);
        player.slots[2] = new ItemStack(all.get(2).item, 32);
        begin();
        advance(60);
        assert !runtime.cacheEnabled() && sb.sessions + tss.sessions == 0;
        for (int i = 0; i < 1000; i++) {
            use(i % 2);
            assert emptyMain() == 0;
        }
        assert sb.prefetches + tss.prefetches == 0 && sb.returns + tss.returns == 1000;
        assert sb.known.get(all.get(2).item) == 100032;
        assert sb.known.get(all.get(1).item) == null && tss.known.get(all.get(0).item) == null;
        System.clearProperty("soul_return.sameSourceOnly");
        cleanup();
        checkBalance();
        System.out.println("Full inventory, 1000 hand replacements OK " + runtime.handSummary());
    }

    static void localFirst() {
        setup(0, 2, 1);
        Item food = new Item();
        player.slots[2] = new ItemStack(food, 12);
        player.slots[3] = new ItemStack(all.get(1).item, 32);
        player.slots[20] = new ItemStack(all.get(0).item, 48);
        begin();
        use(0);
        assert player.slots[2].is(food) && player.slots[3].is(all.get(0).item)
                && player.slots[20].is(all.get(1).item) && player.slots[3].getCount() == 47;
        assert sb.sessions + tss.sessions == 0;
    }

    static void protectedInventory() {
        setup(0, 2, 1);
        player.slots[2] = new ItemStack(new BlockItem());
        begin();
        for (int i = 0; i <= 240; i++) {
            runtime.tick(true);
            assert runtime.acquire(all.get(0)) == WAITING;
        }
        assert runtime.spaceFailure() != null && sb.returns + tss.returns == 0;
        setup(0, 2, 1);
        player.slots[15] = new ItemStack(all.get(0).item, 4);
        begin();
        for (int i = 0; i < 50; i++) {
            runtime.tick(true);
            assert runtime.acquire(all.get(0)) == WAITING && runtime.waitingForSpace();
        }
        assert sb.returns + tss.returns == 0 && SoulNet.packets.isEmpty();
        player.slots[7] = ItemStack.EMPTY;
        use(0);
    }

    static void sources() {
        setup(0, 2, 1);
        player.slots[2] = new ItemStack(all.get(1).item);
        sb.known.clear();
        begin();
        for (int i = 0; i < 50; i++) {
            runtime.tick(true);
            if (runtime.acquire(all.get(0)) == FAILED) {
                break;
            }
        }
        assert runtime.isItemUnavailable(all.get(0).item) && sb.returns + tss.returns == 0;
        setup(0, 2, 1);
        player.slots[2] = new ItemStack(all.get(1).item);
        sb.reject = true;
        begin();
        for (int i = 0; i < 50 && runtime.spaceFailure() == null; i++) {
            runtime.tick(true);
            assert runtime.acquire(all.get(0)) == WAITING;
        }
        assert sb.returns == 1 && runtime.spaceFailure() != null && sb.pulls == 0;
        setup(0, 2, 1);
        player.slots[2] = ItemStack.EMPTY;
        sb.failures = 2;
        begin();
        use(0);
        assert sb.pulls == 1 && !runtime.isItemUnavailable(all.get(0).item);
    }

    static void reserve() {
        setup(4, 10, 25);
        player.slots[2] = new ItemStack(all.get(9).item);
        begin();
        advance(140);
        assert runtime.cacheEnabled() && emptyMain() == 2 && sb.prefetches + tss.prefetches == 2;
        player.slots[33] = new ItemStack(Items.TOOL);
        advance(60);
        assert emptyMain() == 2 && sb.returns + tss.returns == 1 : runtime.debugState();
        player.slots[10] = ItemStack.EMPTY;
        advance(60);
        assert emptyMain() == 2 && sb.prefetches + tss.prefetches == 3;
        setup(3, 4, 10);
        begin();
        advance(2);
        assert sb.queued != null;
        player.slots[35] = new ItemStack(Items.TOOL);
        advance(30);
        assert sb.pulls + tss.pulls == 0 && emptyMain() == 2;
        setup(3, 4, 10);
        player.selected = 8;
        player.slots[8] = ItemStack.EMPTY;
        begin();
        advance(40);
        assert player.slots[8].isEmpty() && sb.sessions + tss.sessions == 0;
        use(0);
        assert player.selected == 8 && sb.prefetches == 0;
    }

    static void stress(boolean directOnly) {
        System.setProperty("soul_return.directOnly", Boolean.toString(directOnly));
        setup(7, 31, 1000);
        player.selected = 0;
        for (int i = 2; i < 9; i++) {
            player.slots[i] = ItemStack.EMPTY;
        }
        begin();
        assert runtime.cacheEnabled() != directOnly;
        advance(180);
        assert directOnly ? sb.sessions + tss.sessions == 0 : emptyMain() == 2;
        for (int i = 0; i < 4593; i++) {
            use((i * 7) % all.size());
            if (i % 7 == 0) {
                advance(3);
            }
        }
        assert !directOnly || sb.prefetches + tss.prefetches == 0;
        assert directOnly || (runtime.handSummary().contains("episodes=0 ")
                && runtime.handSummary().contains("minMain=1 ")) : runtime.handSummary() + runtime.summary();
        cleanup();
        checkBalance();
        System.out.println("4593 uses OK " + runtime.handSummary());
        System.clearProperty("soul_return.directOnly");
    }

    static void remainder() {
        setup(0, 1, 1);
        Item logs = all.getFirst().item;
        player.slots[2] = new ItemStack(logs, 9);
        SoulNet.ack = 99;
        SoulNet.time = 200;
        begin();
        runtime.tick(true);
        for (int i = 0; i < 9; i++) {
            assert runtime.permitUse(logs);
            runtime.usedSelected(false, 100 + i);
        }
        for (int i = 1; i <= 40; i++) {
            if (i % 20 == 0) {
                SoulNet.time += 20;
            }
            runtime.tick(true);
            assert runtime.handBlocked() == (i < 40);
        }
        assert runtime.recounted(108) && runtime.selectedHolds(logs);
        assert runtime.acquire(all.getFirst()) == READY && player.slots[2].getCount() == 9;
        assert sb.sessions + tss.sessions == 0 && SoulNet.ack == 99;
        packets();
        SoulNet.ack = 999999;
        SoulNet.time = -1;
        System.out.println("Stalled use sequence, same hand with nine items, resync OK");
    }

    static void latePackets() {
        setup(0, 2, 1);
        player.slots[2] = ItemStack.EMPTY;
        sb.arrivalDelay = 12;
        begin();
        use(0);
        assert sb.pulls == 1 && player.slots[2].getCount() == 63;
        setup(0, 2, 1);
        player.slots[2] = ItemStack.EMPTY;
        sb.arrivalDelay = 80;
        begin();
        use(0);
        assert sb.pulls == 1 && sb.sessions == 2 && runtime.ioSummary().contains("resynced=1");
        setup(0, 2, 1);
        player.slots[2] = ItemStack.EMPTY;
        player.slots[3] = new ItemStack(all.get(1).item, 5);
        sb.arrivalDelay = 200;
        begin();
        for (int i = 0; i < 145; i++) {
            runtime.tick(true);
            var result = runtime.acquire(all.get(0));
            assert result == WAITING || result == UNCONFIRMED;
        }
        assert runtime.acquire(all.get(0)) == UNCONFIRMED;
        assert runtime.spaceFailure() == null && sb.pulls == 1 && sb.sessions == 2;
        use(1);
        advance(75);
        use(0);
        assert sb.pulls == 1 && runtime.ioSummary().contains("unconfirmed=1");
        setup(4, 2, 10);
        player.slots[2] = ItemStack.EMPTY;
        sb.failPrefetch = true;
        player.selected = 0;
        begin();
        advance(60);
        use(0);
        assert sb.prefetches == 0 && sb.pulls == 1;
    }

    static void cleanup() {
        assert runtime.beginCleanup() : runtime.debugState();
        for (int i = 0; i < 410 && runtime.isCleaning(); i++) {
            runtime.tick(true);
            packets();
        }
        assert !runtime.isCleaning() && !sb.open && !tss.open : runtime.debugState();
        assert player.slots[0].is(Items.STICK) && player.slots[1].is(Items.TOOL);
    }

    static void checkBalance() {
        var audit = runtime.reportBalance();
        assert audit.differences() == 0 && audit.unknown() == 0 && audit.outsideUses() == 0 : audit;
    }

    static void auditFaults() {
        setup(1, 1, 1);
        player.slots[2] = ItemStack.EMPTY;
        begin();
        use(0);
        sb.known.merge(all.getFirst().item, -3, Integer::sum);
        player.slots[2].shrink(1);
        cleanup();
        var audit = runtime.reportBalance();
        assert audit.checked() == 1 && audit.differences() == 1 && audit.outsideUses() == 1 : audit;
        System.out.println("Independent storage and inventory discrepancy detection OK");
    }

    static void stabilization() {
        setup(0, 1, 1);
        player.slots[3] = new ItemStack(all.getFirst().item, 37);
        begin();
        runtime.tick(true);
        assert runtime.acquire(all.getFirst()) == HAND_WAIT;
        packets();
        player.slots[3] = ItemStack.EMPTY;
        use(0);
        assert sb.pulls == 1 && runtime.handFailure() == null;

        setup(0, 1, 1);
        player.slots[2] = ItemStack.EMPTY;
        begin();
        use(0);
        advance(210);
        assert !sb.open;
        cleanup();
        assert sb.sessions == 2 && player.slots[player.selected].isEmpty();
        assert sb.known.get(all.getFirst().item) == 99999;

        setup(0, 1, 1);
        player.slots[2] = ItemStack.EMPTY;
        sb.known.put(all.getFirst().item, 17);
        sb.reportedExtra = 47;
        begin();
        use(0);
        assert sb.pulls == 1 && player.slots[2].getCount() == 16 && runtime.ioSummary().contains("partial=1");
        cleanup();
        checkBalance();
        assert sb.known.get(all.getFirst().item) == 16 && runtime.ioSummary().contains("handReturned=16");

        for (boolean reject : new boolean[]{false, true}) {
            setup(2, 2, 1);
            player.slots[2] = ItemStack.EMPTY;
            begin();
            use(0);
            use(1);
            tss.reject = reject;
            cleanup();
            checkBalance();
            assert sb.returns == 1 && tss.returns == 1 : runtime.ioSummary();
            assert sb.known.get(all.get(0).item) == 99999;
            assert tss.known.get(all.get(1).item) == (reject ? 99936 : 99999);
            assert player.slots[player.selected].getCount() == (reject ? 63 : 0);
            assert emptyMain() == 2;
        }

        setup(0, 1, 1);
        player.slots[2] = new ItemStack(all.getFirst().item, 37);
        begin();
        use(0);
        cleanup();
        assert player.slots[2].getCount() == 36 && sb.returns == 0;
        System.out.println("Empty selection, partial receipt and multi-source cleanup OK");
    }

    static void menuOwnership() {
        var screen = new BackpackScreen();
        screen.menu = new AbstractContainerMenu();
        assert !SbScreenGuard.shouldSuppress(screen);
        SbScreenGuard.setSuppressing(true);
        assert !SbScreenGuard.shouldSuppress(new net.minecraft.client.gui.screens.Screen());
        assert SbScreenGuard.shouldSuppress(screen) && SbScreenGuard.owns(screen.menu);
        assert !SbScreenGuard.owns(new AbstractContainerMenu());
        SbScreenGuard.setSuppressing(false);
        assert !SbScreenGuard.owns(screen.menu) && !SbScreenGuard.shouldSuppress(screen);
        System.out.println("Backpack cancellation menu identity OK");
    }

    static void terminalRecovery() {
        setup(2, 2, 1);
        player.slots[2] = ItemStack.EMPTY;
        begin();
        tss.noReport = true;
        use(1);
        assert runtime.unconfirmedCount() == 0 && runtime.ioSummary().contains("resynced=1");
        assert tss.pulls == 1 && tss.sessions == 1;
        cleanup();
        assert tss.known.get(all.get(1).item) == 99999;
        checkBalance();

        setup(2, 2, 1);
        player.slots[2] = ItemStack.EMPTY;
        begin();
        tss.noReport = true;
        tss.disconnect = true;
        use(1);
        assert runtime.unconfirmedCount() == 1 && tss.pulls == 1;
        cleanup();
        assert tss.returns == 0 && player.slots[2].getCount() == 63;
        System.out.println("Same-menu terminal credit and disconnected ownership protection OK");
    }

    static void interruption() {
        for (boolean disconnect : new boolean[]{false, true}) {
            setup(0, 2, 1);
            player.slots[2] = ItemStack.EMPTY;
            player.slots[3] = new ItemStack(all.get(1).item, 4);
            begin();
            sb.disconnect = disconnect;
            sb.noReport = true;
            sb.arrivalDelay = 200;
            for (int i = 0; i < 150; i++) {
                runtime.tick(true);
                var result = runtime.acquire(all.getFirst());
                assert result == WAITING || result == UNCONFIRMED : runtime.debugState();
            }
            assert sb.pulls == 1 && sb.sessions == 2 && runtime.unconfirmedCount() == 1
                    && runtime.spaceFailure() == null : runtime.debugState();
            use(1);
            assert sb.known.get(all.getFirst().item) == 99936;
            runtime.abort(player);
            assert !runtime.isActive() && !sb.open && !tss.open;
        }

        setup(0, 1, 1);
        player.slots[2] = ItemStack.EMPTY;
        begin();
        sb.disconnect = true;
        sb.arrivalDelay = 32;
        use(0);
        assert sb.pulls == 1 && sb.sessions == 2 && runtime.ioSummary().contains("resynced=1");
        cleanup();
        checkBalance();

        for (int stage = 0; stage < 4; stage++) {
            setup(2, 1, 1);
            player.slots[2] = ItemStack.EMPTY;
            var target = all.getFirst();
            begin();
            for (int tick = 0; tick < 40 && sb.queued == null; tick++) {
                assert runtime.acquire(target) == WAITING;
                runtime.tick(true);
                assert runtime.spaceFailure() == null;
            }
            assert sb.queued != null;
            if (stage == 0) {
                cleanup();
                assert sb.pulls == 0 && sb.known.get(target.item) == 100000;
            } else {
                if (stage > 1) {
                    use(0);
                    if (stage == 3) {
                        assert runtime.beginCleanup();
                        runtime.tick(true);
                        assert sb.returns == 1;
                    }
                }
                runtime.abort(player);
                runtime.abort(player);
                assert !runtime.isActive() && !runtime.isCleaning() && !sb.open && sb.queued == null;
                assert !runtime.permitUse(target.item) && runtime.acquire(target) == FAILED;
                assert sb.pulls == (stage > 1 ? 1 : 0);
                assert sb.returns == (stage == 3 ? 1 : 0);
            }
            int pulls = sb.pulls;
            advance(10);
            assert sb.pulls == pulls && SoulNet.packets.isEmpty();
            begin();
            use(0);
            cleanup();
            int remaining = player.slots[2].getCount();
            assert sb.known.get(target.item) + remaining == 100000 - (stage > 1 ? 2 : 1);
            assert stage != 2 || remaining == 62;
        }
        System.out.println("Lost reply, disconnect, unsent queue, cancel and restart OK");
    }

    static void hotbarApproach() {
        setup(5, 2, 1);
        player.slots[4] = new ItemStack(all.getFirst().item, 3);
        player.slots[18] = new ItemStack(all.get(1).item, 2);
        begin();
        runtime.tick(true);
        runtime.prepareHotbar(all.get(1));
        assert SoulNet.packets.isEmpty() && !runtime.handBlocked();
        runtime.prepareHotbar(all.getFirst());
        assert runtime.handBlocked() && player.selected == 4;
        packets();
        runtime.tick(true);
        assert !runtime.handBlocked() && runtime.selectedHolds(all.getFirst().item);
        assert runtime.ioSummary().contains("earlySelects=1");
        assert sb.sessions + tss.sessions == 0;
        System.out.println("Travel selects hotbar only OK");
    }

    static void crossParking() {
        for (boolean reject : new boolean[]{false, true}) {
            setup(0, 2, 1);
            player.slots[2] = ItemStack.EMPTY;
            Item old = all.getFirst().item;
            tss.reject = reject;
            begin();
            use(0);
            use(1);
            assert tss.returns == 1 && sb.returns == (reject ? 1 : 0);
            assert sb.known.get(old) + tss.known.getOrDefault(old, 0) == 99999;
            assert player.slots[2].is(all.get(1).item);
            assert runtime.ioSummary().contains(reject ? "cross=0" : "cross=1");
            if (!reject) {
                assert sb.sessions == 1 && tss.sessions == 1;
                use(0);
                assert sb.sessions == 1 && tss.sessions == 1;
            }
        }
        System.out.println("Cross parking and refused deposit fallback OK");
    }

    static void lastFreeSlot() {
        setup(3, 3, 1);
        all.getFirst().itemCount = 12;
        player.slots[2] = new ItemStack(all.get(2).item, 4);
        begin();
        advance(30);
        assert sb.pulls == 1 && emptyMain() == 2;
        player.slots[33] = new ItemStack(Items.TOOL);
        view(1);
        assert runtime.acquire(all.get(1)) == WAITING;
        for (int i = 0; i < 40 && tss.pulls == 0; i++) {
            runtime.tick(true);
        }
        assert tss.pulls == 1 && emptyMain() == 0 && sb.returns + tss.returns == 0;
        use(1);
        advance(60);
        assert emptyMain() == 1 && player.slots[33].is(Items.TOOL);
        assert Arrays.stream(player.slots).anyMatch(s -> s.is(all.get(2).item) && s.getCount() == 4);
        assert runtime.ioSummary().contains("cross=1") : runtime.ioSummary();
        player.slots[33] = ItemStack.EMPTY;
        advance(20);
        assert emptyMain() == 2;
        System.out.println("Urgent pull before reserve repair and protected residue OK");
    }

    static void secondStack() {
        setup(6, 1, 130);
        Item item = all.getFirst().item;
        begin();
        runtime.updateView(null, 0, List.of(), null, all, null, 0, 0, 0);
        advance(50);
        assert sb.pulls == 2 && emptyMain() == 4 && runtime.ioSummary().contains("secondStacks=1");
        assert !StorageSource.canPull(player, 2, false, item, 64);
        player.slots[34] = ItemStack.EMPTY;
        assert StorageSource.canPull(player, 2, false, item, 64);
        player.slots[35].shrink(1);
        assert !StorageSource.canPull(player, 2, false, item, 64);

        setup(6, 1, 130);
        begin();
        runtime.updateView(null, 0, List.of(), null, all, null, 0, 0, 0);
        for (int i = 0; i < 20 && sb.pulls < 1; i++) {
            advance(1);
        }
        sb.arrivalDelay = 12;
        advance(8);
        assert sb.pulls == 2 && sb.delayed != null && runtime.ioSummary().contains("secondStacks=0");
        advance(20);
        assert sb.pulls == 2 && runtime.ioSummary().contains("secondStacks=1");
        for (int amount : new int[]{41, 63}) {
            setup(6, 1, 130);
            item = all.getFirst().item;
            sb.known.put(item, 64 + amount);
            begin();
            runtime.updateView(null, 0, List.of(), null, all, null, 0, 0, 0);
            for (int i = 0; i < 20 && sb.pulls < 1; i++) {
                advance(1);
            }
            sb.reportedExtra = 64 - amount;
            advance(40);
            assert sb.pulls == 2 && runtime.ioSummary().contains("partial=1");
            cleanup();
            checkBalance();
            assert sb.known.get(item) == 64 + amount && emptyMain() == 6;
        }
        System.out.println("Second stack, landing recheck and delayed delivery OK");
    }

    static void sourceChange() {
        System.setProperty("soul_return.sameSourceOnly", "true");
        setup(0, 3, 1);
        player.slots[2] = new ItemStack(all.get(2).item, 5);
        sb.known.put(all.get(0).item, 1);
        tss.known.put(all.get(0).item, 64);
        begin();
        use(0);
        use(0);
        use(1);
        assert tss.returns == 1 && tss.known.get(all.get(0).item) == 63;
        use(2);
        use(1);
        assert sb.known.get(all.get(2).item) == 100004;
        setup(0, 2, 20);
        player.slots[3] = new ItemStack(all.get(0).item, 12);
        sb = tss = null;
        begin();
        use(0);
        assert !runtime.cacheEnabled() && runtime.acquire(all.get(1)) == FAILED;
        System.clearProperty("soul_return.sameSourceOnly");
    }

    static void approach(SoulTarget first, int leadTicks) {
        for (int left = 2; left > 0; left--) {
            runtime.tick(true);
            if (leadTicks == -1 && left == 1) {
                runtime.prepareHotbar(first);
                packets();
            } else if (left <= leadTicks && !runtime.handBlocked()) {
                var state = runtime.acquire(first);
                assert state != FAILED && runtime.spaceFailure() == null && runtime.handFailure() == null;
                packets();
            }
        }
    }

    static void replay(String path, boolean directOnly, int leadTicks) throws Exception {
        System.setProperty("soul_return.directOnly", Boolean.toString(directOnly));
        setup(24, 0, 0);
        player.selected = 0;
        for (int i = 2; i < 9; i++) {
            player.slots[i] = ItemStack.EMPTY;
        }
        Map<String, Item> types = new LinkedHashMap<>();
        var layers = new ArrayList<List<SoulTarget>>();
        var work = new LinkedHashMap<Integer, List<SoulTarget>>();
        Map<Integer, Integer> layerOf = new HashMap<>();
        for (String line : java.nio.file.Files.readAllLines(java.nio.file.Path.of(path))) {
            String[] cols = line.split("\t");
            int layer = Integer.parseInt(cols[0]), point = Integer.parseInt(cols[1]);
            Item item = types.computeIfAbsent(cols[2], key -> new BlockItem());
            SoulTarget target = new SoulTarget(item);
            if (layers.size() == layer) {
                layers.add(new ArrayList<>());
            }
            layers.get(layer).add(target);
            work.computeIfAbsent(point, k -> new ArrayList<>()).add(target);
            layerOf.put(point, layer);
            all.add(target);
        }
        int index = 0;
        for (Item item : types.values()) {
            (index++ % 2 == 0 ? sb : tss).known.put(item, 100000);
        }
        runtime = new MaterialRuntime();
        runtime.init(player, all, false);
        int used = 0, ready = 0, firstWait = 0, handWait = 0, supplyWait = 0;
        for (var entry : work.entrySet()) {
            int layer = layerOf.get(entry.getKey());
            var current = layers.get(layer);
            var next = layer + 1 < layers.size() ? layers.get(layer + 1) : null;
            var later = layer + 2 < layers.size() ? layers.get(layer + 2) : null;
            var group = entry.getValue();
            int end = current.indexOf(group.getLast()) + 1;
            var pending = current.subList(end, current.size());
            for (int pos = 0; pos < group.size(); pos++) {
                runtime.updateView(group, pos, pending, next, current, later, 0, 0, 0);
                if (used == 0 && runtime.cacheEnabled()) {
                    for (int tick = 0; tick < 200 && runtime.hasPrefetchRoom() && !runtime.isLayerPrefetched(); tick++) {
                        runtime.tick(true);
                    }
                }
                var target = group.get(pos);
                if (pos == 0) {
                    approach(target, leadTicks);
                }
                Waits waited = use(target, false);
                handWait += waited.hand();
                supplyWait += waited.supply();
                if (pos == 0) {
                    firstWait += waited.total();
                    if (waited.total() == 0) {
                        ready++;
                    }
                }
                target.optimisticDone = true;
                used++;
            }
        }
        assert used == all.size() && runtime.handFailure() == null && runtime.spaceFailure() == null;
        System.out.printf("%s directOnly=%s lead=%d ready=%d/%d firstWait=%d handWait=%d supplyWait=%d totalWait=%d "
                        + "uses=%d types=%d pulls=%d prefetch=%d %s%n",
                java.nio.file.Path.of(path).getFileName(), directOnly, leadTicks, ready, work.size(), firstWait,
                handWait, supplyWait, handWait + supplyWait, used, types.size(), sb.pulls + tss.pulls,
                sb.prefetches + tss.prefetches, runtime.handSummary() + " " + runtime.ioSummary());
        var consumed = new HashMap<Item, Integer>();
        for (SoulTarget target : all) {
            consumed.merge(target.item, 1, Integer::sum);
        }
        cleanup();
        checkBalance();
        for (Item item : types.values()) {
            int total = sb.known.getOrDefault(item, 0) + tss.known.getOrDefault(item, 0);
            for (ItemStack stack : player.slots) {
                if (stack.is(item)) {
                    total += stack.getCount();
                }
            }
            assert total + consumed.get(item) == 100000 : path + " " + total + " " + consumed.get(item);
        }
        System.out.println("Replay per-item conservation OK " + types.size() + " items");
        System.clearProperty("soul_return.directOnly");
    }

    public static void main(String[] args) throws Exception {
        for (String path : args) {
            replay(path, true, 0);
            for (int lead = -1; lead <= 2; lead++) {
                replay(path, false, lead);
            }
        }
        remainder();
        latePackets();
        stabilization();
        menuOwnership();
        interruption();
        terminalRecovery();
        auditFaults();
        sourceChange();
        crossParking();
        hotbarApproach();
        secondStack();
        lastFreeSlot();
        localFirst();
        protectedInventory();
        sources();
        reserve();
        fullInventory();
        stress(true);
        stress(false);
        System.out.println("RuntimeTest OK");
    }
}
