package com.soulreturn.print;

import com.soulreturn.SoulReturn;
import com.soulreturn.effect.SoulParticles;
import com.soulreturn.hud.SoulReturnHud;
import com.soulreturn.litematica.PlacementScan;
import com.soulreturn.litematica.SoulTarget;
import com.soulreturn.material.MaterialOrder;
import com.soulreturn.material.MaterialRuntime;
import com.soulreturn.mixin.ClientLevelAccessor;
import com.soulreturn.net.SoulNet;
import com.soulreturn.path.PathFinder;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.tool.ToolMode;
import fi.dy.masa.litematica.util.EntityUtils;
import fi.dy.masa.malilib.hotkeys.IKeybind;
import fi.dy.masa.malilib.hotkeys.KeyAction;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.prediction.BlockStatePredictionHandler;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPickItemPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

public final class SoulReturnController {
    private static final SoulReturnController INSTANCE = new SoulReturnController();

    public static SoulReturnController get() {
        return INSTANCE;
    }

    private static final int OUTCOME_DONE = 0;
    private static final int OUTCOME_CANCELLED = 1;
    private static final int OUTCOME_FAILED = 2;

    private static final int SCAN_CELLS_PER_TICK = 32768;
    private static final int VERIFY_PER_TICK = 4096;
    private static final int CLASSIFY_PER_TICK = 4096;
    private static final int PREFLIGHT_PER_TICK = 4096;
    private static final int MOVE_PACKETS_PER_TICK = 5;
    private static final int MAX_CELLS_PER_PACKET = 4;
    private static final int PLACE_BUDGET_PER_TICK = 32;
    private static final int WARMUP_MAX_TICKS = 200;
    private static final int CREATIVE_SYNC_TIMEOUT = 40;
    private static final int RETURN_TIMEOUT_TICKS = 600;
    private static final int RETURN_FINAL_WAIT = 2;
    private static final double SPARSE_COMPLETION_THRESHOLD = 0.8;
    private static final int BULK_PATH_BUDGET = 1500;
    private static final int SPARSE_PATH_BUDGET = 300;
    private static final int BULK_SEARCH_MAX_NODES = 20000;
    private static final int SPARSE_SEARCH_MAX_NODES = 12000;
    private static final int NORMAL_CANDIDATE_ATTEMPTS = 6;
    private static final int FLUID_CANDIDATE_ATTEMPTS = 8;
    private static final int SPARSE_PAUSE_TICKS = 4;
    private static final int[] WORK_FOOT_OFFSETS = {2, 3};

    private static final int VSTAGE_SCAN = 0;
    private static final int VSTAGE_CLASSIFY = 1;
    private static final int VSTAGE_PREFLIGHT = 2;

    private static final int PREP_READY = 0;
    private static final int PREP_WAIT = 1;
    private static final int PREP_FAIL = 2;

    private enum Phase {
        IDLE, VALIDATING, WARMUP, PRINTING, LAYER_VERIFY, RETRY, FINAL_VERIFY, RETURN
    }

    private enum Stage {
        PLANNING, MOVING, PLACING, SETTLING, RETURNING
    }

    private enum Cost { WARMUP, USE, HAND, DRAIN, GC, SPACE, STORAGE, ACK, SETTLE, VERIFY, MOVEMENT, PLAN }

    private final EnumMap<Cost, Integer> costs = new EnumMap<>(Cost.class);
    private int linkedPoints;
    private int linkedLayers;
    private int carryPlans;
    private Phase phase = Phase.IDLE;
    private Stage stage = Stage.PLANNING;
    private boolean active;
    private boolean cancelRequested;
    private boolean returnFailed;
    private boolean returnAttempted;
    private boolean returnSucceeded;
    private boolean cleanupRunning;
    private int warmupTicks;
    private boolean returnForCancel;
    private String materialFailure;
    private long startMillis;

    private LocalPlayer player;
    private ClientLevel level;
    private ResourceKey<Level> dimension;
    private PlacementScan scan;
    private List<SoulTarget> allTargets;
    private TreeMap<Integer, List<SoulTarget>> layers;
    private List<Integer> layerYs;
    private int layerIndex;
    private List<SoulTarget> layerTargets;
    private LinkedHashSet<SoulTarget> pendingTargets;
    private Map<Long, SoulTarget> pendingSpatial;
    private Map<SoulTarget, Integer> pendingOrder;
    private int layerDoneBase;
    private int verifiedDone;
    private int layerOptimistic;
    private boolean layerRetried;
    private boolean singleVisitMode;
    private boolean perCellSparse;
    private boolean sparseMode;
    private boolean settleResume;
    private boolean fluidPhaseReady;
    private List<PlanChoice> planChoices;
    private int planChoiceIndex;
    private PathFinder.BidirectionalSearch planSearch;
    private PlanChoice planSearchChoice;
    private int pathBudgetThisTick;
    private int sparsePauseTicks;
    private int workPointsThisTask;
    private int pathSearchesThisTask;
    private long pathNodesThisTask;
    private int creativeWritesThisTask;
    private int creativeWaitTicksThisTask;
    private int creativeOptimisticWritesThisTask;
    private long preflightStartMillis;
    private long preflightMs;
    private long printStartMillis;
    private long returnStartMillis;
    private int retryCount;
    private int verifyPos;
    private int finalVerifyWait;
    private int totalTargets;
    private int validationStage;
    private int validationPos;
    private boolean classifyFailedLogged;
    private boolean creative;
    private int selectedSlot;

    private PathFinder.Cell bodyCell;
    private double bodyX;
    private double bodyY;
    private double bodyZ;
    private float bodyYaw;
    private float bodyPitch;
    private boolean bodySnapped;
    private double effectLastX;
    private double effectLastY;
    private double effectLastZ;
    private List<PathFinder.Cell> route;
    private int routePos;
    private List<SoulTarget> workTargets;
    private int workPos;
    private SoulTarget currentTarget;
    private TargetResolver.Action currentAction;
    private SoulTarget preparedFluidTarget;
    private TargetResolver.Action preparedFluidAction;
    private ItemStack currentWanted;
    private int currentUsesRemaining;
    private int attemptSentSeq;
    private int movePacketsThisTick;
    private int placeBudgetThisTick;
    private final LayerSettle settle = new LayerSettle();

    private boolean creativePending;
    private int creativeMode;
    private int creativeInvIndex;
    private int creativeWaitTicks;
    private ItemStack creativeWanted;
    private boolean creativeNoDraftWarned;
    private int creativeDraftSlot = -1;
    private int creativeDraftMainSlot = -1;
    private ItemStack creativeDraftOriginal = ItemStack.EMPTY;
    private ItemStack creativeDraftLastWritten = ItemStack.EMPTY;
    private ItemStack creativeDraftLastSynced = ItemStack.EMPTY;
    private boolean creativePickDraft;

    private MaterialRuntime material;
    private boolean materialWaiting;
    private static final int DIAG_MISMATCH_LOG_LIMIT = SoulReturn.TRACE ? 240 : 12;
    private static final int DIAG_SEND_VERIFY_TICKS = 6;
    private final Deque<DiagSend> diagSends = new ArrayDeque<>();
    private long diagTick;
    private final SignPass<SoulTarget> signPass = new SignPass<>();
    private int signEditors;
    private int pointWindows;
    private long planTick;
    private int diagSendsCount;
    private int diagHandMismatchAtSend;
    private int diagMismatchHandOp;
    private int diagMismatchPersistent;
    private int diagLocalActualSelMismatch;
    private int diagSendBad;
    private int diagMismatchLogged;
    private final Map<Long, Boolean> fluidTargetWater = new HashMap<>();
    private final Map<Long, Boolean> fluidContainCache = new HashMap<>();
    private final Set<Long> blueprintTargetPositions = new HashSet<>();
    private final Map<Integer, ItemStack> creativeCache = new HashMap<>();
    private final Map<Integer, ItemStack> creativeVirtual = new HashMap<>();
    private boolean hasAutoFluidTargets;
    private boolean fluidOpenBottom;

    private List<PathFinder.Cell> returnRoute;
    private int returnPos;
    private int returnTicks;
    private int returnReplans;
    private double returnGoalX;
    private double returnGoalY;
    private double returnGoalZ;
    private boolean returnFinalSent;
    private int returnFinalWait;

    private SoulReturnController() {
    }

    public boolean isHudWorking() {
        return active && (phase == Phase.WARMUP || phase == Phase.PRINTING || phase == Phase.LAYER_VERIFY || phase == Phase.RETRY
                || phase == Phase.FINAL_VERIFY);
    }

    public long getTotalTargets() {
        return totalTargets;
    }

    public long getRemainingTargets() {
        long done = (long) verifiedDone + layerOptimistic;
        return Math.max(0L, totalTargets - done);
    }

    public static boolean onHotkey(KeyAction action, IKeybind key) {
        if (action != KeyAction.PRESS) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        SoulReturnController controller = get();
        if (controller.active) {
            controller.cancelRequested = true;
            if (mc.player != null) {
                mc.player.displayClientMessage(Component.literal("[魂归来兮] 正在中止…"), true);
            }
            return true;
        }
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null || mc.getConnection() == null) {
            return true;
        }
        if (DataManager.getToolMode() != ToolMode.SCHEMATIC_PLACEMENT) {
            message(player, "请先切换到原理图放置模式");
            return true;
        }
        if (!Configs.Visuals.ENABLE_RENDERING.getBooleanValue()
                || !Configs.Generic.TOOL_ITEM_ENABLED.getBooleanValue()
                || !EntityUtils.hasToolItem(player)) {
            message(player, "请手持投影工具物品（默认小木棍）");
            return true;
        }
        if (player.isDeadOrDying() || player.isSpectator()) {
            message(player, "当前状态无法执行魂归来兮");
            return true;
        }
        if (player.isPassenger() || player.isSleeping()) {
            message(player, "请先下坐骑/起床");
            return true;
        }
        if (player.isFallFlying()) {
            message(player, "请先结束鞘翅滑翔");
            return true;
        }
        SchematicPlacement placement = DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement();
        if (placement == null) {
            List<SchematicPlacement> enabled = new ArrayList<>();
            for (SchematicPlacement candidate : DataManager.getSchematicPlacementManager().getAllSchematicsPlacements()) {
                if (candidate != null && candidate.isEnabled()) {
                    enabled.add(candidate);
                }
            }
            if (enabled.size() == 1) {
                placement = enabled.get(0);
            } else {
                message(player, "请先选中一个原理图投影");
                return true;
            }
        }
        if (!placement.isEnabled()) {
            message(player, "选中的投影已禁用");
            return true;
        }
        if (placement.getSchematic() == null) {
            message(player, "原理图数据未加载");
            return true;
        }
        controller.start(placement);
        return true;
    }

    private static void message(LocalPlayer player, String text) {
        player.displayClientMessage(Component.literal("[魂归来兮] " + text), true);
    }

    private void start(SchematicPlacement placement) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        ClientLevel lv = mc.level;
        if (p == null || lv == null) {
            return;
        }
        PathFinder.Cell startCell = PathFinder.findStartCell(lv, p.getX(), p.getY(), p.getZ());
        if (startCell == null) {
            message(p, "当前位置附近没有可站立的起点");
            return;
        }
        this.active = true;
        this.cancelRequested = false;
        this.returnFailed = false;
        this.returnAttempted = false;
        this.returnSucceeded = false;
        this.cleanupRunning = false;
        this.warmupTicks = 0;
        this.returnForCancel = false;
        this.materialFailure = null;
        costs.clear();
        linkedPoints = 0;
        linkedLayers = 0;
        carryPlans = 0;
        this.phase = Phase.VALIDATING;
        this.stage = Stage.PLANNING;
        this.player = p;
        this.level = lv;
        this.dimension = lv.dimension();
        this.creative = p.isCreative();
        this.startMillis = System.currentTimeMillis();
        this.allTargets = null;
        this.layers = null;
        this.layerYs = null;
        this.layerIndex = 0;
        this.layerTargets = null;
        this.pendingTargets = null;
        this.pendingSpatial = null;
        this.pendingOrder = null;
        this.layerDoneBase = 0;
        this.verifiedDone = 0;
        this.layerOptimistic = 0;
        this.layerRetried = false;
        this.singleVisitMode = false;
        this.perCellSparse = false;
        this.sparseMode = false;
        this.settleResume = false;
        this.fluidPhaseReady = false;
        this.planChoices = null;
        this.planChoiceIndex = 0;
        this.planSearch = null;
        this.planSearchChoice = null;
        this.pathBudgetThisTick = 0;
        this.sparsePauseTicks = 0;
        this.workPointsThisTask = 0;
        this.pathSearchesThisTask = 0;
        this.pathNodesThisTask = 0L;
        this.creativeWritesThisTask = 0;
        this.creativeWaitTicksThisTask = 0;
        this.creativeOptimisticWritesThisTask = 0;
        this.diagSends.clear();
        this.diagTick = 0;
        signPass.clear();
        signEditors = pointWindows = 0;
        this.diagSendsCount = 0;
        this.diagHandMismatchAtSend = 0;
        this.diagMismatchHandOp = 0;
        this.diagMismatchPersistent = 0;
        this.diagLocalActualSelMismatch = 0;
        this.diagSendBad = 0;
        this.diagMismatchLogged = 0;
        this.preflightStartMillis = System.currentTimeMillis();
        this.preflightMs = 0L;
        this.printStartMillis = 0L;
        this.returnStartMillis = 0L;
        this.retryCount = 0;
        this.totalTargets = 0;
        this.verifyPos = 0;
        this.finalVerifyWait = 0;
        this.validationStage = VSTAGE_SCAN;
        this.validationPos = 0;
        this.classifyFailedLogged = false;
        this.currentTarget = null;
        this.currentAction = null;
        this.preparedFluidTarget = null;
        this.preparedFluidAction = null;
        this.currentWanted = null;
        this.currentUsesRemaining = 0;
        this.workTargets = null;
        this.workPos = 0;
        this.route = null;
        this.routePos = 0;
        this.attemptSentSeq = -1;
        this.creativePending = false;
        this.creativeWanted = null;
        this.settleResume = false;
        this.fluidPhaseReady = false;
        this.creativeNoDraftWarned = false;
        this.creativeDraftSlot = -1;
        this.creativeDraftMainSlot = -1;
        this.creativeDraftOriginal = ItemStack.EMPTY;
        this.creativeDraftLastWritten = ItemStack.EMPTY;
        this.creativeDraftLastSynced = ItemStack.EMPTY;
        this.creativePickDraft = false;
        this.creativeCache.clear();
        this.creativeVirtual.clear();
        this.fluidTargetWater.clear();
        this.fluidContainCache.clear();
        this.blueprintTargetPositions.clear();
        this.hasAutoFluidTargets = false;
        this.fluidOpenBottom = false;
        this.material = null;
        this.materialWaiting = false;
        this.selectedSlot = p.getInventory().selected;
        this.bodyCell = startCell;
        this.bodyX = p.getX();
        this.bodyY = p.getY();
        this.bodyZ = p.getZ();
        this.effectLastX = this.bodyX;
        this.effectLastY = this.bodyY;
        this.effectLastZ = this.bodyZ;
        this.bodyYaw = p.getYRot();
        this.bodyPitch = p.getXRot();
        this.bodySnapped = false;
        this.returnRoute = null;
        this.returnPos = 0;
        this.returnTicks = 0;
        this.returnReplans = 0;
        this.returnFinalSent = false;
        this.returnFinalWait = 0;
        this.scan = new PlacementScan(placement, lv);
        SoulNet.activate();
        message(p, "开始魂归来兮：正在校验投影…");
    }

    public void onInventorySlot(int slot, ItemStack stack) {
        if (active && material != null && material.isActive()) {
            material.onInventorySlot(slot, stack);
        }
    }

    public void onCarried(int slot) {
        if (active && material != null && material.isActive()) {
            material.onCarried(slot);
        }
    }

    public boolean consumeSignEditor(BlockPos pos) {
        if (!active || creative || !signPass.consume(pos.asLong(), diagTick)) {
            return false;
        }
        signEditors++;
        return true;
    }

    public void onServerTeleport() {
        if (!active) {
            return;
        }
        if (phase == Phase.RETURN || phase == Phase.WARMUP || phase == Phase.PRINTING || phase == Phase.LAYER_VERIFY
                || phase == Phase.RETRY || phase == Phase.VALIDATING || phase == Phase.FINAL_VERIFY) {
            finish(OUTCOME_FAILED, "服务端传送/位置回拉");
        }
    }

    public void tick() {
        if (!active) {
            if (SoulNet.isActive()) {
                SoulNet.deactivate();
            }
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        ClientLevel lv = mc.level;
        if (p == null || lv == null || mc.getConnection() == null) {
            finish(OUTCOME_FAILED, "连接已断开");
            return;
        }
        if (p != player || lv != level) {
            finish(OUTCOME_FAILED, "玩家或世界已切换");
            return;
        }
        if (!lv.dimension().equals(dimension)) {
            finish(OUTCOME_FAILED, "维度已切换");
            return;
        }
        if (p.isDeadOrDying()) {
            finish(OUTCOME_FAILED, "玩家已死亡");
            return;
        }
        if (phase != Phase.RETURN && p.isFallFlying()) {
            finish(OUTCOME_FAILED, "魂体进入鞘翅滑翔");
            return;
        }
        diagTick++;
        flushDiagSends();
        if (selectedSlot != p.getInventory().selected) {
            selectedSlot = p.getInventory().selected;
            if (material != null) {
                material.noteExternalSelection(selectedSlot);
            }
        }
        try {
            if (cancelRequested) {
                if (phase == Phase.RETURN) {
                    finish(OUTCOME_CANCELLED, null);
                    return;
                }
                beginReturn();
                return;
            }
            if (phase == Phase.RETURN && returnStartMillis > 0
                    && System.currentTimeMillis() - returnStartMillis > (RETURN_TIMEOUT_TICKS + 600L) * 50L) {
                returnFailed = true;
                finish(returnOutcome(), "返魂失败：超时，已解除接管");
                return;
            }
            if (mc.screen != null) {
                return;
            }
            if (material != null && material.isActive()) {
                updateMaterialView();
                boolean fullAccess = stage != Stage.PLACING || materialWaiting;
                if (material.spaceFailure() == null) {
                    material.tick(fullAccess);
                }
                if (material.spaceFailure() != null) {
                    materialFailure = material.spaceFailure();
                    SoulReturn.LOGGER.warn("[DIAG] SPACE_STOP {} {}", materialFailure, material.debugState());
                    beginReturn();
                    return;
                }
                selectedSlot = material.selectedSlot();
                if (material.handFailure() != null) {
                    materialFailure = material.handFailure();
                    SoulReturn.LOGGER.warn("[DIAG] HAND_STOP {} lastOp={} {} {}", materialFailure,
                            material.debugLastHandOp(), material.handDiagnostics(), material.debugState());
                    beginReturn();
                    return;
                }
            }
            if (materialWaiting && stage != Stage.PLACING) {
                materialWaiting = false;
            }
        } catch (Throwable t) {
            SoulReturn.LOGGER.error("Soul_Return material tick failed", t);
            finish(OUTCOME_FAILED, "内部错误: " + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage()));
            return;
        }
        movePacketsThisTick = 0;
        placeBudgetThisTick = PLACE_BUDGET_PER_TICK;
        pathBudgetThisTick = perCellSparse ? SPARSE_PATH_BUDGET : BULK_PATH_BUDGET;
        Phase before = phase;
        Stage step = stage;
        boolean waitingAck = step == Stage.SETTLING && SoulNet.lastAck() < attemptSentSeq;
        try {
            switch (phase) {
                case VALIDATING -> tickValidating();
                case WARMUP -> tickWarmup();
                case PRINTING, RETRY -> {
                    if (material == null || !material.handBlocked()) {
                        tickPrinting();
                    }
                }
                case LAYER_VERIFY -> verifyAndContinue();
                case FINAL_VERIFY -> tickFinalVerify();
                case RETURN -> tickReturn();
                default -> {
                }
            }
        } catch (Throwable t) {
            SoulReturn.LOGGER.error("Soul_Return task failed", t);
            finish(OUTCOME_FAILED, "内部错误: " + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage()));
        }
        if (active && material != null && before != Phase.VALIDATING && before != Phase.RETURN) {
            recordCost(before, step, waitingAck);
        }
        if (active && creativePending) {
            creativeWaitTicksThisTask++;
        }
        if (active && phase != Phase.VALIDATING) {
            SoulParticles.emit(level, player.getRandom(), bodyX, bodyY, bodyZ,
                    effectLastX, effectLastY, effectLastZ);
            effectLastX = bodyX;
            effectLastY = bodyY;
            effectLastZ = bodyZ;
        }
    }

    private void updateMaterialView() {
        boolean sparseMaterial = perCellSparse || layerTargets == null;
        List<SoulTarget> nextLayer = !sparseMaterial && layers != null && layerYs != null
                && layerIndex + 1 < layerYs.size() ? layers.get(layerYs.get(layerIndex + 1)) : null;
        List<SoulTarget> nextNextLayer = !sparseMaterial && layers != null && layerYs != null
                && layerIndex + 2 < layerYs.size() ? layers.get(layerYs.get(layerIndex + 2)) : null;
        material.updateView(workTargets, workPos, pendingTargets, nextLayer,
                sparseMaterial ? null : layerTargets, nextNextLayer, bodyX, bodyY, bodyZ);
    }

    private void recordCost(Phase before, Stage step, boolean waitingAck) {
        Cost cost;
        if (before == Phase.WARMUP) {
            cost = Cost.WARMUP;
        } else if (placeBudgetThisTick < PLACE_BUDGET_PER_TICK) {
            cost = Cost.USE;
        } else if (material.handBlocked()) {
            cost = material.draining() ? Cost.DRAIN : Cost.HAND;
        } else if (materialWaiting || material.isCursorBusy()) {
            cost = material.recycling() ? Cost.GC : material.waitingForSpace() ? Cost.SPACE : Cost.STORAGE;
        } else if (before == Phase.LAYER_VERIFY || before == Phase.FINAL_VERIFY) {
            cost = Cost.VERIFY;
        } else if (step == Stage.SETTLING) {
            cost = waitingAck ? Cost.ACK : Cost.SETTLE;
        } else if (movePacketsThisTick > 0 || step == Stage.MOVING) {
            cost = Cost.MOVEMENT;
        } else {
            cost = Cost.PLAN;
        }
        costs.merge(cost, 1, Integer::sum);
    }

    private void tickValidating() {
        if (validationStage == VSTAGE_SCAN) {
            if (!scan.scanTick(SCAN_CELLS_PER_TICK)) {
                return;
            }
            this.allTargets = new ArrayList<>(scan.targets);
            SoulReturn.LOGGER.info("Scan complete: targets={}, occupied={}, unloaded={}, outOfBounds={}, "
                            + "entities={}, warnings={}",
                    allTargets.size(), scan.occupied, scan.unloaded, scan.outOfBounds,
                    scan.entityCount, scan.warnings);
            if (allTargets.isEmpty()) {
                String message = "投影中没有需要打印的方块";
                if (!scan.warnings.isEmpty()) {
                    message += "；" + String.join("；", scan.warnings);
                }
                finishRaw(OUTCOME_FAILED, message);
                return;
            }
            this.totalTargets = allTargets.size();
            this.validationStage = VSTAGE_CLASSIFY;
            this.validationPos = 0;
        }
        if (validationStage == VSTAGE_CLASSIFY) {
            int budget = CLASSIFY_PER_TICK;
            while (budget-- > 0 && validationPos < allTargets.size()) {
                SoulTarget target = allTargets.get(validationPos++);
            try {
                TargetClassifier.classify(target, level, creative);
            } catch (Throwable t) {
                if (!classifyFailedLogged) {
                    classifyFailedLogged = true;
                    SoulReturn.LOGGER.error("Target classify failed at " + target.pos + " state=" + target.targetState, t);
                }
                target.supported = false;
                target.reason = "分类异常";
                target.status = SoulTarget.STATUS_UNSUPPORTED;
                }
            }
            if (validationPos < allTargets.size()) {
                return;
            }
            this.validationStage = VSTAGE_PREFLIGHT;
            this.validationPos = 0;
            return;
        }
        int budget = PREFLIGHT_PER_TICK;
        while (budget-- > 0 && validationPos < allTargets.size()) {
            preflightTarget(allTargets.get(validationPos++));
        }
        if (validationPos >= allTargets.size()) {
            finishPreflight();
        }
    }

    private void preflightTarget(SoulTarget target) {
        if (target.status == SoulTarget.STATUS_UNSUPPORTED || target.status == SoulTarget.STATUS_BE_PERM) {
            return;
        }
        if (!level.isInWorldBounds(target.pos) || !level.getWorldBorder().isWithinBounds(target.pos)) {
            target.status = SoulTarget.STATUS_OUT_OF_BOUNDS;
            return;
        }
        if (!level.hasChunkAt(target.pos)) {
            target.status = SoulTarget.STATUS_UNLOADED;
            return;
        }
        int result = Verifier.verify(target, level, creative);
        if (result == SoulTarget.STATUS_MISSING && target.auto) {
            result = SoulTarget.STATUS_AUTO_MISSING;
        }
        if ((result == SoulTarget.STATUS_CORRECT || result == SoulTarget.STATUS_DERIVED_WARN)
                && target.beDataMissing) {
            result = SoulTarget.STATUS_BE_UNSUPPORTED;
        }
        target.status = result;
    }

    private void finishPreflight() {
        this.preflightMs = System.currentTimeMillis() - preflightStartMillis;
        buildLayers();
        if (layerYs.isEmpty()) {
            finishRaw(OUTCOME_FAILED, "投影中没有可打印的图层");
            return;
        }
        int done = countDone(allTargets);
        this.verifiedDone = done;
        this.layerOptimistic = 0;
        this.layerDoneBase = 0;
        double completion = totalTargets > 0 ? (double) done / (double) totalTargets : 0.0;
        List<SoulTarget> need = new ArrayList<>();
        List<SoulTarget> sparseNeed = new ArrayList<>();
        this.fluidTargetWater.clear();
        this.blueprintTargetPositions.clear();
        this.hasAutoFluidTargets = false;
        this.fluidOpenBottom = false;
        for (SoulTarget target : allTargets) {
            this.blueprintTargetPositions.add(target.pos.asLong());
            if (target.targetState.is(Blocks.WATER) || target.targetState.is(Blocks.LAVA)) {
                this.fluidTargetWater.put(target.pos.asLong(), target.targetState.is(Blocks.WATER));
                if (target.auto) {
                    this.hasAutoFluidTargets = true;
                }
            }
        }
        for (SoulTarget target : allTargets) {
            if (!target.supported || target.auto || target.status != SoulTarget.STATUS_MISSING) {
                continue;
            }
            need.add(target);
            if (isSparseMissing(target)) {
                sparseNeed.add(target);
            }
        }
        boolean sparse = completion >= SPARSE_COMPLETION_THRESHOLD;
        this.sparseMode = sparse;
        SoulReturn.LOGGER.info("Preflight: done={}/{}, completion={}%, mode={}, need={}, sparseAir={}", done,
                totalTargets, String.format(Locale.ROOT, "%.1f", completion * 100.0),
                sparse ? "sparse" : "bulk", need.size(), sparseNeed.size());
        if (sparse) {
            if (sparseNeed.isEmpty()) {
                finish(OUTCOME_DONE, "完成度已达 80%，没有需要补的空气缺失格");
                return;
            }
            sparseNeed.sort(Comparator.comparingInt(this::queueRank));
            this.singleVisitMode = true;
            this.perCellSparse = true;
            this.printStartMillis = System.currentTimeMillis();
            beginMaterialRuntime();
            startAttempt(signPass.body(sparseNeed, t -> t.plainSign));
            this.phase = Phase.PRINTING;
            return;
        }
        if (need.isEmpty()) {
            finish(OUTCOME_DONE, "没有可执行的缺失目标");
            return;
        }
        this.printStartMillis = System.currentTimeMillis();
        beginMaterialRuntime();
        if (material != null && material.cacheEnabled()) {
            beginWarmup();
        } else {
            beginLayer(0);
        }
    }

    private void beginMaterialRuntime() {
        if (creative || player == null || allTargets == null) {
            return;
        }
        this.material = new MaterialRuntime();
        this.material.init(player, allTargets, creative);
        this.materialWaiting = false;
    }

    private void abortMaterialRuntime() {
        if (material != null) {
            material.abort(player);
        }
        materialWaiting = false;
    }

    private static int countDone(List<SoulTarget> targets) {
        int done = 0;
        for (SoulTarget target : targets) {
            if (target.isDoneStatus()) {
                done++;
            }
        }
        return done;
    }

    private boolean isSparseMissing(SoulTarget target) {
        if (!level.hasChunkAt(target.pos)) {
            return false;
        }
        BlockState state = level.getBlockState(target.pos);
        if (state.isAir()) {
            return true;
        }
        return target.fluidSource && state.getBlock() == target.targetState.getBlock()
                && !state.getFluidState().isEmpty() && !state.getFluidState().isSource();
    }

    private void buildLayers() {
        TreeMap<Integer, List<SoulTarget>> grouped = new TreeMap<>();
        for (SoulTarget target : allTargets) {
            grouped.computeIfAbsent(target.pos.getY(), k -> new ArrayList<>()).add(target);
        }
        this.layers = new TreeMap<>();
        this.layerYs = new ArrayList<>(grouped.keySet());
        int layerOrdinal = 0;
        for (Map.Entry<Integer, List<SoulTarget>> entry : grouped.entrySet()) {
            List<SoulTarget> list = entry.getValue();
            TreeSet<Integer> xs = new TreeSet<>();
            for (SoulTarget target : list) {
                xs.add(target.pos.getX());
            }
            List<Integer> xList = new ArrayList<>(xs);
            Map<Integer, Integer> rankMap = new HashMap<>();
            boolean desc = (layerOrdinal % 2) == 1;
            for (int i = 0; i < xList.size(); i++) {
                int rank = desc ? xList.size() - 1 - i : i;
                rankMap.put(xList.get(i), rank);
            }
            list.sort((a, b) -> {
                int ra = rankMap.get(a.pos.getX());
                int rb = rankMap.get(b.pos.getX());
                int c = Integer.compare(ra, rb);
                if (c != 0) {
                    return c;
                }
                int zc = Integer.compare(a.pos.getZ(), b.pos.getZ());
                boolean zDesc = (ra % 2) == 1;
                if (zc != 0) {
                    return zDesc ? -zc : zc;
                }
                return Integer.compare(a.pos.getX(), b.pos.getX());
            });
            layers.put(entry.getKey(), list);
            layerOrdinal++;
        }
    }

    private void beginWarmup() {
        this.phase = Phase.WARMUP;
        this.layerIndex = 0;
        this.layerTargets = layers.get(layerYs.get(0));
        this.layerRetried = false;
        this.singleVisitMode = false;
        this.layerDoneBase = countDone(layerTargets);
        this.layerOptimistic = 0;
        for (SoulTarget target : layerTargets) {
            target.optimisticDone = false;
        }
        this.workTargets = null;
        this.workPos = 0;
        this.pendingTargets = null;
        this.pendingSpatial = null;
        this.pendingOrder = null;
        this.currentTarget = null;
        this.currentAction = null;
        this.stage = Stage.PLANNING;
        this.materialWaiting = false;
        this.warmupTicks = 0;
    }

    private void tickWarmup() {
        warmupTicks++;
        boolean ready = material == null || material.isLayerPrefetched()
                || !material.hasPrefetchRoom();
        if (ready || warmupTicks >= WARMUP_MAX_TICKS) {
            beginLayer(0);
        }
    }

    private void beginLayer(int index) {
        this.layerIndex = index;
        this.layerTargets = layers.get(layerYs.get(index));
        this.layerRetried = false;
        this.singleVisitMode = false;
        this.layerDoneBase = countDone(layerTargets);
        this.layerOptimistic = 0;
        for (SoulTarget target : layerTargets) {
            target.optimisticDone = false;
        }
        List<SoulTarget> candidates = new ArrayList<>();
        for (SoulTarget target : layerTargets) {
            if (target.supported && !target.auto && !target.protectedBe
                    && !target.fluidSource && target.status == SoulTarget.STATUS_MISSING) {
                candidates.add(target);
            }
        }
        startAttempt(signPass.body(candidates, t -> t.plainSign));
        this.phase = Phase.PRINTING;
    }

    private void startAttempt(List<SoulTarget> candidates) {
        this.fluidContainCache.clear();
        this.pendingTargets = new LinkedHashSet<>();
        for (SoulTarget target : candidates) {
            if (target != null && !target.noMaterial) {
                this.pendingTargets.add(target);
            }
        }
        this.pendingSpatial = new HashMap<>();
        this.pendingOrder = new HashMap<>();
        int order = 0;
        for (SoulTarget target : pendingTargets) {
            this.pendingOrder.put(target, order++);
            this.pendingSpatial.put(target.pos.asLong(), target);
        }
        this.workTargets = null;
        this.workPos = 0;
        this.currentTarget = null;
        this.currentAction = null;
        this.preparedFluidTarget = null;
        this.preparedFluidAction = null;
        this.currentWanted = null;
        this.currentUsesRemaining = 0;
        this.route = null;
        this.routePos = 0;
        this.attemptSentSeq = -1;
        settle.reset();
        this.finalVerifyWait = 0;
        this.stage = Stage.PLANNING;
        this.creativePending = false;
        this.creativeWanted = null;
        this.settleResume = false;
        this.fluidPhaseReady = false;
        this.planChoices = null;
        this.planChoiceIndex = 0;
        this.planSearch = null;
        this.planSearchChoice = null;
        this.sparsePauseTicks = 0;
    }

    private void tickPrinting() {
        if (creative || perCellSparse) {
            tickStage();
            return;
        }
        tickStage();
        if (!active) {
            return;
        }
        if (phase == Phase.LAYER_VERIFY) {
            verifyAndContinue();
            return;
        }
        if (stage != Stage.PLANNING || material.handBlocked() || currentTarget != null || planSearch != null) {
            return;
        }
        if (pendingTargets == null || pendingTargets.isEmpty()) {
            beginSettle();
            return;
        }
        if (!singleVisitMode && placeBudgetThisTick > 0 && placeBudgetThisTick < PLACE_BUDGET_PER_TICK
                && pathBudgetThisTick > 0 && movePacketsThisTick < MOVE_PACKETS_PER_TICK
                && material.selectedHolds(pendingTargets.iterator().next().item)) {
            linkedPoints++;
            tickPlan();
            if (stage == Stage.PLANNING && pendingTargets.isEmpty()) {
                beginSettle();
            }
        }
    }

    private void verifyAndContinue() {
        tickLayerVerify();
        if (active && !creative && !perCellSparse && (phase == Phase.PRINTING || phase == Phase.RETRY)
                && stage == Stage.PLANNING && !material.handBlocked()) {
            linkedLayers++;
            updateMaterialView();
            tickPlan();
            if (stage == Stage.PLANNING && pendingTargets.isEmpty()) {
                beginSettle();
            }
        }
    }

    private void tickStage() {
        switch (stage) {
            case PLANNING -> tickPlan();
            case MOVING -> tickMove();
            case PLACING -> tickPlace();
            case SETTLING -> tickSettle();
            default -> {
            }
        }
    }

    private void tickPlan() {
        if (pendingTargets == null || pendingTargets.isEmpty()) {
            beginSettle();
            return;
        }
        if (!creative && material != null) {
            List<SoulTarget> dead = new ArrayList<>();
            for (SoulTarget t : pendingTargets) {
                if (t.noMaterial || material.isItemUnavailable(t.item)) {
                    t.noMaterial = true;
                    dead.add(t);
                }
            }
            for (SoulTarget t : dead) {
                removePending(t);
            }
            if (pendingTargets.isEmpty()) {
                beginSettle();
                return;
            }
        }
        if (perCellSparse && sparsePauseTicks > 0) {
            sparsePauseTicks--;
            return;
        }
        SoulTarget first = pendingTargets.iterator().next();
        if (first.fluidSource && !fluidPhaseReady) {
            if (attemptSentSeq >= 0) {
                this.settleResume = true;
                beginSettle();
                this.fluidPhaseReady = true;
                return;
            }
            this.fluidPhaseReady = true;
        }
        if (planChoices == null) {
            if (first.fluidSource && !fluidContained(first)) {
                failPlan(first, "流体未封闭");
                return;
            }
            this.planChoices = buildPlanChoices(first);
            this.planChoiceIndex = 0;
            this.planSearch = null;
            this.planSearchChoice = null;
            if (planChoices.isEmpty()) {
                failPlan(first, first.fluidSource ? "流体无可见支撑/不可达" : null);
                return;
            }
        }
        while (true) {
            if (planSearch == null) {
                if (planChoiceIndex >= planChoices.size()) {
                    failPlan(first, first.fluidSource ? "流体无可见支撑/不可达" : null);
                    return;
                }
                PlanChoice nextChoice = planChoices.get(planChoiceIndex);
                List<PathFinder.Cell> straight = PathFinder.findStraightPath(level, bodyCell, nextChoice.foot);
                if (straight != null) {
                    applyChosenPlan(nextChoice, straight);
                    return;
                }
                planSearch = new PathFinder.BidirectionalSearch(level, bodyCell, nextChoice.foot,
                        perCellSparse ? SPARSE_SEARCH_MAX_NODES : BULK_SEARCH_MAX_NODES);
                planSearchChoice = nextChoice;
                pathSearchesThisTask++;
            }
            int before = planSearch.nodesExpanded();
            int result = planSearch.step(Math.max(1, pathBudgetThisTick));
            int used = planSearch.nodesExpanded() - before;
            pathNodesThisTask += used;
            pathBudgetThisTick -= used;
            if (result == PathFinder.BidirectionalSearch.IN_PROGRESS) {
                return;
            }
            if (result == PathFinder.BidirectionalSearch.FOUND) {
                PlanChoice choice = planSearchChoice;
                List<PathFinder.Cell> path = planSearch.path();
                applyChosenPlan(choice, path);
                return;
            }
            planSearch = null;
            planSearchChoice = null;
            planChoiceIndex++;
            if (pathBudgetThisTick <= 0) {
                return;
            }
        }
    }

    private List<PlanChoice> buildPlanChoices(SoulTarget first) {
        List<PlanChoice> choices = new ArrayList<>();
        if (first.fluidSource) {
            List<FluidCandidate> fluid = buildFluidCandidates(first);
            int limit = Math.min(fluid.size(), FLUID_CANDIDATE_ATTEMPTS);
            for (int i = 0; i < limit; i++) {
                FluidCandidate candidate = fluid.get(i);
                choices.add(new PlanChoice(candidate.foot, List.of(first), candidate.action, candidate.dist2));
            }
        } else {
            List<Candidate> candidates = buildCandidates(first);
            int limit = Math.min(candidates.size(), NORMAL_CANDIDATE_ATTEMPTS);
            for (int i = 0; i < limit; i++) {
                Candidate candidate = candidates.get(i);
                choices.add(new PlanChoice(candidate.foot, candidate.targets, null, candidate.dist2));
            }
        }
        return choices;
    }

    private void applyChosenPlan(PlanChoice choice, List<PathFinder.Cell> path) {
        for (SoulTarget target : choice.targets) {
            removePending(target);
        }
        List<SoulTarget> orderedTargets = new ArrayList<>(choice.targets);
        MaterialOrder<Item> order = new MaterialOrder<>();
        if (!creative && !singleVisitMode && orderedTargets.size() > 1) {
            Iterable<SoulTarget> preview = pendingTargets;
            if (pendingTargets.isEmpty() && layerIndex + 1 < layerYs.size()) {
                preview = layers.get(layerYs.get(layerIndex + 1));
            }
            int index = 0;
            for (SoulTarget t : preview) {
                if (index >= MaterialOrder.LOOKAHEAD) {
                    break;
                }
                if (t.supported && !t.auto && !t.noMaterial && !t.fluidSource
                        && t.status == SoulTarget.STATUS_MISSING && !material.isItemUnavailable(t.item)) {
                    order.preview(t.item, index);
                }
                index++;
            }
            orderedTargets.sort(Comparator.comparingInt(pendingOrder::get));
            for (SoulTarget t : orderedTargets) {
                order.considerTail(t.item, material.selectedHolds(t.item));
            }
        }
        Map<SoulTarget, String> itemKeys = new HashMap<>();
        Map<SoulTarget, Integer> ranks = new HashMap<>();
        for (SoulTarget target : orderedTargets) {
            boolean held = material != null && material.selectedHolds(target.item);
            int rank = order.rank(target.item, queueRank(target), held,
                    material != null && material.inHotbar(target.item));
            ranks.put(target, rank);
            itemKeys.put(target, itemKey(target));
        }
        orderedTargets.sort((a, b) -> {
            int c = Integer.compare(ranks.get(a), ranks.get(b));
            if (c != 0) {
                return c;
            }
            c = itemKeys.get(a).compareTo(itemKeys.get(b));
            if (c != 0) {
                return c;
            }
            return Integer.compare(pendingOrder.getOrDefault(a, Integer.MAX_VALUE),
                    pendingOrder.getOrDefault(b, Integer.MAX_VALUE));
        });
        this.workTargets = orderedTargets;
        this.workPos = 0;
        if (material != null) {
            updateMaterialView();
            if (!singleVisitMode && order.isTail(orderedTargets.getLast().item)) {
                carryPlans++;
            }
        }
        this.currentTarget = null;
        this.currentAction = null;
        this.currentUsesRemaining = 0;
        this.preparedFluidTarget = choice.fluidAction != null ? choice.targets.get(0) : null;
        this.preparedFluidAction = choice.fluidAction;
        planTick = diagTick;
        this.route = path;
        this.routePos = 1;
        this.stage = Stage.MOVING;
        this.workPointsThisTask++;
        clearPlan();
        tickMove();
    }

    private String itemKey(SoulTarget target) {
        if (!creative) {
            return String.valueOf(target.item);
        }
        return target.item + "|" + PropertyRules.strongProperties(target.targetState);
    }

    private void failPlan(SoulTarget first, String reason) {
        first.unplanned = true;
        if (reason != null && first.reason == null) {
            first.reason = reason;
        }
        preparedFluidTarget = null;
        preparedFluidAction = null;
        removePending(first);
        clearPlan();
        if (perCellSparse) {
            sparsePauseTicks = SPARSE_PAUSE_TICKS;
        }
    }

    private void clearPlan() {
        this.planChoices = null;
        this.planChoiceIndex = 0;
        this.planSearch = null;
        this.planSearchChoice = null;
    }

    private void removePending(SoulTarget target) {
        if (pendingTargets != null) {
            pendingTargets.remove(target);
        }
        if (pendingSpatial != null) {
            pendingSpatial.remove(target.pos.asLong());
        }
    }

    private int queueRank(SoulTarget target) {
        if (target.fluidSource) {
            return 2;
        }
        return actionReady(target) ? 0 : 1;
    }

    private boolean actionReady(SoulTarget target) {
        try {
            BlockState current = level.getBlockState(target.pos);
            if (!canAttempt(target, current)) {
                return false;
            }
            return TargetResolver.resolve(target, level, creative, current) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    private List<Candidate> buildCandidates(SoulTarget first) {
        double reach = Math.max(3.0, player.blockInteractionRange() + 1.0 - 0.75);
        double reach2 = reach * reach;
        int layerY = first.pos.getY();
        List<Candidate> candidates = new ArrayList<>();
        for (int footOffset : WORK_FOOT_OFFSETS) {
            int footY = layerY + footOffset;
            double eyeY = footY + 1.62;
            for (int dx = -4; dx <= 4; dx++) {
                for (int dz = -4; dz <= 4; dz++) {
                    int wx = first.pos.getX() + dx;
                    int wz = first.pos.getZ() + dz;
                    if (!PathFinder.bodyFree(level, wx, footY, wz)) {
                        continue;
                    }
                    if (!covers(first.pos, wx, eyeY, wz, reach2)) {
                        continue;
                    }
                    if (!covers(TargetResolver.clickPosition(first), wx, eyeY, wz, reach2)) {
                        continue;
                    }
                    List<SoulTarget> covered = new ArrayList<>();
                    if (singleVisitMode) {
                        covered.add(first);
                    } else {
                        for (int tx = -4; tx <= 4; tx++) {
                            for (int tz = -4; tz <= 4; tz++) {
                                SoulTarget target = pendingSpatial.get(
                                        BlockPos.asLong(wx + tx, layerY, wz + tz));
                                if (target == null || !covers(target.pos, wx, eyeY, wz, reach2)
                                        || !covers(TargetResolver.clickPosition(target), wx, eyeY, wz, reach2)) {
                                    continue;
                                }
                                if (target.noMaterial || (!creative && material != null
                                        && material.isItemUnavailable(target.item))) {
                                    continue;
                                }
                                covered.add(target);
                            }
                        }
                        if (covered.isEmpty()) {
                            continue;
                        }
                    }
                    double d2 = sq(wx + 0.5 - (bodyCell.x + 0.5)) + sq(footY - bodyCell.y)
                            + sq(wz + 0.5 - (bodyCell.z + 0.5));
                    candidates.add(new Candidate(new PathFinder.Cell(wx, footY, wz), covered, d2));
                }
            }
        }
        candidates.sort((a, b) -> {
            int c = Integer.compare(b.targets.size(), a.targets.size());
            if (c != 0) {
                return c;
            }
            c = Double.compare(a.dist2, b.dist2);
            if (c != 0) {
                return c;
            }
            c = Integer.compare(a.foot.x, b.foot.x);
            if (c != 0) {
                return c;
            }
            return Integer.compare(a.foot.z, b.foot.z);
        });
        return candidates;
    }

    private static boolean covers(BlockPos target, int wx, double eyeY, int wz, double reach2) {
        double ex = wx + 0.5;
        double ez = wz + 0.5;
        double dx = Math.max(Math.max(target.getX() - ex, ex - (target.getX() + 1.0)), 0.0);
        double dy = Math.max(Math.max(target.getY() - eyeY, eyeY - (target.getY() + 1.0)), 0.0);
        double dz = Math.max(Math.max(target.getZ() - ez, ez - (target.getZ() + 1.0)), 0.0);
        return dx * dx + dy * dy + dz * dz < reach2;
    }

    private List<FluidCandidate> buildFluidCandidates(SoulTarget first) {
        if (!fluidContained(first)) {
            return List.of();
        }
        int layerY = first.pos.getY();
        List<FluidCandidate> out = new ArrayList<>();
        for (int footOffset : WORK_FOOT_OFFSETS) {
            int footY = layerY + footOffset;
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    int wx = first.pos.getX() + dx;
                    int wz = first.pos.getZ() + dz;
                    if (!PathFinder.bodyFree(level, wx, footY, wz)) {
                        continue;
                    }
                    PathFinder.Cell foot = new PathFinder.Cell(wx, footY, wz);
                    TargetResolver.Action action;
                    try {
                        action = TargetResolver.resolveFluid(first, level, foot, player);
                    } catch (Throwable t) {
                        action = null;
                    }
                    if (action == null) {
                        continue;
                    }
                    double d2 = sq(wx + 0.5 - (bodyCell.x + 0.5)) + sq(footY - bodyCell.y)
                            + sq(wz + 0.5 - (bodyCell.z + 0.5));
                    out.add(new FluidCandidate(foot, action, d2));
                }
            }
        }
        out.sort((a, b) -> {
            int c = Double.compare(a.dist2, b.dist2);
            if (c != 0) {
                return c;
            }
            c = Integer.compare(a.foot.x, b.foot.x);
            if (c != 0) {
                return c;
            }
            return Integer.compare(a.foot.z, b.foot.z);
        });
        return out;
    }

    private boolean fluidContained(SoulTarget target) {
        Boolean cached = fluidContainCache.get(target.pos.asLong());
        if (cached != null) {
            return cached;
        }
        boolean water = target.targetState.is(Blocks.WATER);
        Set<Long> component = new HashSet<>();
        Deque<Long> queue = new ArrayDeque<>();
        long startKey = target.pos.asLong();
        component.add(startKey);
        queue.add(startKey);
        while (!queue.isEmpty()) {
            BlockPos cell = BlockPos.of(queue.poll());
            for (Direction dir : Direction.values()) {
                BlockPos next = cell.relative(dir);
                long key = next.asLong();
                Boolean kind = fluidTargetWater.get(key);
                if (kind == null || kind != water || !component.add(key)) {
                    continue;
                }
                queue.add(key);
            }
        }
        for (long key : component) {
            BlockPos cell = BlockPos.of(key);
            if (!fluidBoundaryBelowOk(water, cell.below())) {
                for (long k : component) {
                    fluidContainCache.put(k, false);
                }
                return false;
            }
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                if (!fluidBoundaryOk(water, cell.relative(dir))) {
                    for (long k : component) {
                        fluidContainCache.put(k, false);
                    }
                    return false;
                }
            }
        }
        for (long key : component) {
            fluidContainCache.put(key, true);
        }
        return true;
    }

    private boolean fluidBoundaryOk(boolean water, BlockPos cell) {
        Boolean kind = fluidTargetWater.get(cell.asLong());
        if (kind != null) {
            return kind == water;
        }
        if (!level.hasChunkAt(cell)) {
            return false;
        }
        BlockState state = level.getBlockState(cell);
        if (state.isAir()) {
            return false;
        }
        FluidState fluid = state.getFluidState();
        if (!fluid.isEmpty()) {
            return water == (fluid.getType() == Fluids.WATER);
        }
        return !state.canBeReplaced();
    }

    private boolean fluidBoundaryBelowOk(boolean water, BlockPos cell) {
        Boolean kind = fluidTargetWater.get(cell.asLong());
        if (kind != null) {
            return kind == water;
        }
        if (!level.hasChunkAt(cell)) {
            return false;
        }
        BlockState state = level.getBlockState(cell);
        if (state.isAir() || state.canBeReplaced()) {
            if (blueprintTargetPositions.contains(cell.asLong())) {
                return false;
            }
            fluidOpenBottom = true;
            return true;
        }
        FluidState fluid = state.getFluidState();
        if (!fluid.isEmpty()) {
            return water == (fluid.getType() == Fluids.WATER);
        }
        return true;
    }

    private void tickMove() {
        if (!creative && material != null && material.isCursorBusy()) {
            return;
        }
        if (route == null || routePos >= route.size()) {
            if (!bodySnapped) {
                if (movePacketsThisTick >= MOVE_PACKETS_PER_TICK) {
                    return;
                }
                sendBodyMove(bodyCell.centerX(), bodyCell.y, bodyCell.centerZ(), bodyYaw, bodyPitch);
                bodyX = bodyCell.centerX();
                bodyY = bodyCell.y;
                bodyZ = bodyCell.centerZ();
                bodySnapped = true;
                movePacketsThisTick++;
            }
            stage = Stage.PLACING;
            tickPlace();
            return;
        }
        if (!bodySnapped) {
            if (movePacketsThisTick >= MOVE_PACKETS_PER_TICK) {
                return;
            }
            sendBodyMove(bodyCell.centerX(), bodyCell.y, bodyCell.centerZ(), bodyYaw, bodyPitch);
            bodyX = bodyCell.centerX();
            bodyY = bodyCell.y;
            bodyZ = bodyCell.centerZ();
            bodySnapped = true;
            movePacketsThisTick++;
        }
        while (routePos < route.size() && movePacketsThisTick < MOVE_PACKETS_PER_TICK) {
            int advance = straightAdvance(route, routePos, MAX_CELLS_PER_PACKET);
            PathFinder.Cell dest = route.get(routePos + advance - 1);
            sendBodyMove(dest.centerX(), dest.y, dest.centerZ(), bodyYaw, bodyPitch);
            routePos += advance;
            bodyCell = dest;
            bodyX = dest.centerX();
            bodyY = dest.y;
            bodyZ = dest.centerZ();
            movePacketsThisTick++;
        }
        if (routePos >= route.size()) {
            stage = Stage.PLACING;
            tickPlace();
        } else if (!creative && material != null && workTargets != null && !workTargets.isEmpty()
                && placeBudgetThisTick == PLACE_BUDGET_PER_TICK) {
            SoulTarget first = workTargets.getFirst();
            if (material.inHotbar(first.item) && !material.selectedHolds(first.item) && actionReady(first)) {
                material.prepareHotbar(first);
                selectedSlot = material.selectedSlot();
            }
        }
    }

    private int straightAdvance(List<PathFinder.Cell> path, int pos, int limit) {
        if (path == null || pos <= 0 || pos >= path.size()) {
            return 0;
        }
        PathFinder.Cell prev = path.get(pos - 1);
        PathFinder.Cell first = path.get(pos);
        int dx = first.x - prev.x;
        int dy = first.y - prev.y;
        int dz = first.z - prev.z;
        if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) != 1) {
            return 1;
        }
        int advance = 0;
        while (advance < limit && pos + advance < path.size()) {
            PathFinder.Cell cell = path.get(pos + advance);
            if (cell.x - prev.x != dx * (advance + 1)
                    || cell.y - prev.y != dy * (advance + 1)
                    || cell.z - prev.z != dz * (advance + 1)) {
                break;
            }
            advance++;
        }
        return Math.max(1, advance);
    }

    private void tickPlace() {
        if (planTick >= 0) {
            if (diagTick > planTick) {
                pointWindows++;
            }
            planTick = -1;
        }
        if (currentTarget == null) {
            materialWaiting = false;
        }
        if (!creative && material != null && material.isCursorBusy()) {
            materialWaiting = true;
            return;
        }
        while (placeBudgetThisTick > 0 && workTargets != null && workPos < workTargets.size()) {
            if (!creative && material != null && material.handBlocked()) {
                return;
            }
            if (!creative && currentTarget != null) {
                BlockPos pos = currentTarget.pos;
                if (!level.hasChunkAt(pos) || !canAttempt(currentTarget, level.getBlockState(pos))) {
                    material.clearUrgent();
                    currentTarget = null;
                    currentAction = null;
                    materialWaiting = false;
                    workPos++;
                    continue;
                }
                currentUsesRemaining = Math.min(currentUsesRemaining,
                        computeUses(currentTarget, level.getBlockState(pos), false));
            }
            if (currentTarget == null) {
                SoulTarget target = workTargets.get(workPos);
                if (Verifier.strongMatch(target, level)) {
                    if (material != null) {
                        material.clearUrgent();
                    }
                    workPos++;
                    continue;
                }
                if (!level.hasChunkAt(target.pos)) {
                    if (material != null) {
                        material.clearUrgent();
                    }
                    workPos++;
                    continue;
                }
                BlockState current = level.getBlockState(target.pos);
                if (!canAttempt(target, current)) {
                    if (material != null) {
                        material.clearUrgent();
                    }
                    workPos++;
                    continue;
                }
                if (target.plainSign && !actionReady(target)) {
                    target.placementFailure = "SIGN_SUPPORT";
                    material.clearUrgent();
                    workPos++;
                    continue;
                }
                if (creative) {
                    ItemStack wanted;
                    try {
                        wanted = CreativeItems.build(target, level);
                    } catch (Throwable t) {
                        wanted = ItemStack.EMPTY;
                    }
                    if (wanted.isEmpty()) {
                        target.noMaterial = true;
                        workPos++;
                        continue;
                    }
                    int prep = ensureCreativeItem(wanted);
                    if (prep == PREP_WAIT) {
                        return;
                    }
                    if (prep == PREP_FAIL) {
                        target.noMaterial = true;
                        workPos++;
                        continue;
                    }
                    current = level.getBlockState(target.pos);
                }
                int uses = computeUses(target, current, creative);
                if (uses <= 0) {
                    if (material != null) {
                        material.clearUrgent();
                    }
                    workPos++;
                    continue;
                }
                if (!creative) {
                    MaterialRuntime.Acquire acq = material == null
                            ? MaterialRuntime.Acquire.FAILED : material.acquire(target);
                    if (acq == MaterialRuntime.Acquire.WAITING || acq == MaterialRuntime.Acquire.HAND_WAIT) {
                        materialWaiting = acq == MaterialRuntime.Acquire.WAITING;
                        return;
                    }
                    materialWaiting = false;
                    if (acq == MaterialRuntime.Acquire.FAILED || acq == MaterialRuntime.Acquire.UNCONFIRMED) {
                        target.noMaterial = acq == MaterialRuntime.Acquire.FAILED;
                        if (!target.noMaterial) {
                            target.placementFailure = "SUPPLY_UNCONFIRMED";
                        }
                        if (material != null) {
                            material.clearUrgent();
                        }
                        workPos++;
                        continue;
                    }
                    if (material != null) {
                        selectedSlot = material.selectedSlot();
                    }
                }
                TargetResolver.Action action;
                try {
                    if (target.fluidSource && preparedFluidTarget == target && preparedFluidAction != null) {
                        action = preparedFluidAction;
                    } else {
                        action = TargetResolver.resolve(target, level, creative, current);
                    }
                } catch (Throwable t) {
                    target.placementFailure = "RESOLVE_" + t.getClass().getSimpleName();
                    action = null;
                }
                if (action == null) {
                    if (target.placementFailure == null) {
                        target.placementFailure = "NO_ACTION";
                    }
                    workPos++;
                    continue;
                }
                currentAction = action;
                currentUsesRemaining = creative ? 1 : uses;
                currentWanted = null;
                if (creative) {
                    try {
                        currentWanted = CreativeItems.build(target, level);
                    } catch (Throwable t) {
                        currentWanted = null;
                    }
                    if (currentWanted == null) {
                        target.noMaterial = true;
                        currentAction = null;
                        workPos++;
                        continue;
                    }
                }
                currentTarget = target;
            }
            if (currentAction == null) {
                currentTarget = null;
                workPos++;
                continue;
            }
            if (currentTarget.plainSign && !actionReady(currentTarget)) {
                currentTarget.placementFailure = "SIGN_SUPPORT";
                material.clearUrgent();
                currentTarget = null;
                currentAction = null;
                workPos++;
                continue;
            }
            if (currentAction.needsRotation) {
                if (!ensureRotation(currentAction.yaw, currentAction.pitch)) {
                    return;
                }
            }
            if (creative && currentWanted != null && !handHas(currentWanted)) {
                int prep = ensureCreativeItem(currentWanted);
                if (prep == PREP_WAIT) {
                    return;
                }
                if (prep == PREP_FAIL) {
                    currentTarget.noMaterial = true;
                    currentTarget = null;
                    currentAction = null;
                    workPos++;
                    continue;
                }
            }
            if (!creative && (material == null || !material.selectedHolds(currentTarget.item))) {
                MaterialRuntime.Acquire acq = material == null
                        ? MaterialRuntime.Acquire.FAILED : material.acquire(currentTarget);
                if (acq == MaterialRuntime.Acquire.WAITING || acq == MaterialRuntime.Acquire.HAND_WAIT) {
                    materialWaiting = acq == MaterialRuntime.Acquire.WAITING;
                    return;
                }
                materialWaiting = false;
                if (acq == MaterialRuntime.Acquire.FAILED || acq == MaterialRuntime.Acquire.UNCONFIRMED) {
                    currentTarget.noMaterial = acq == MaterialRuntime.Acquire.FAILED;
                    if (!currentTarget.noMaterial) {
                        currentTarget.placementFailure = "SUPPLY_UNCONFIRMED";
                    }
                    currentTarget = null;
                    currentAction = null;
                    if (material != null) {
                        material.clearUrgent();
                    }
                    workPos++;
                    continue;
                }
                if (material != null) {
                    selectedSlot = material.selectedSlot();
                }
            }
            if (!creative && material != null && material.selectedHolds(currentTarget.item)) {
                materialWaiting = false;
                material.clearUrgent();
            }
            while (currentUsesRemaining > 0 && placeBudgetThisTick > 0) {
                if (!creative && (material == null || !material.selectedHolds(currentTarget.item))) {
                    break;
                }
                materialWaiting = false;
                if (!creative && !material.permitUse(currentTarget.item)) {
                    return;
                }
                int sequence = nextSequence(level);
                boolean sent;
                if (currentAction.bucketUse) {
                    sent = SoulNet.send(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, sequence,
                            currentAction.yaw, currentAction.pitch));
                } else {
                    BlockHitResult hit = new BlockHitResult(currentAction.hitVec, currentAction.face,
                            currentAction.clickPos, false);
                    sent = SoulNet.send(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, sequence));
                }
                if (!sent) {
                    if (!creative) {
                        material.useFailed();
                    }
                    return;
                }
                currentTarget.sentOnce = true;
                if (currentTarget.plainSign) {
                    signPass.sent(currentTarget.pos.asLong(), diagTick);
                }
                currentTarget.placementFailure = null;
                recordDiagSend(currentTarget);
                attemptSentSeq = Math.max(attemptSentSeq, sequence);
                placeBudgetThisTick--;
                currentUsesRemaining--;
                if (!creative) {
                    material.usedSelected(currentAction.bucketUse, sequence);
                }
                if (creative) {
                    currentUsesRemaining = 0;
                }
            }
            if (currentUsesRemaining > 0) {
                return;
            }
            SoulTarget done = currentTarget;
            if (!done.optimisticDone) {
                done.optimisticDone = true;
                layerOptimistic++;
            }
            currentTarget = null;
            currentAction = null;
            currentWanted = null;
            if (preparedFluidTarget == done) {
                preparedFluidTarget = null;
                preparedFluidAction = null;
            }
            workPos++;
        }
        if (workTargets == null || workPos >= workTargets.size()) {
            if (perCellSparse) {
                sparsePauseTicks = SPARSE_PAUSE_TICKS;
            }
            stage = Stage.PLANNING;
        }
    }

    private boolean canAttempt(SoulTarget target, BlockState current) {
        if (current.isAir()) {
            return true;
        }
        BlockState targetState = target.targetState;
        if (current.getBlock() == targetState.getBlock()) {
            return Verifier.isQuantityUpgrade(targetState, current);
        }
        return current.canBeReplaced();
    }

    private int computeUses(SoulTarget target, BlockState current, boolean creative) {
        if (creative) {
            return 1;
        }
        int targetCount = Math.max(1, target.itemCount);
        if (targetCount <= 1) {
            return 1;
        }
        BlockState targetState = target.targetState;
        if (current.getBlock() == targetState.getBlock()) {
            if (targetState.getBlock() instanceof SlabBlock
                    && targetState.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE
                    && current.getValue(BlockStateProperties.SLAB_TYPE) != SlabType.DOUBLE) {
                return 1;
            }
            if (targetState.hasProperty(BlockStateProperties.LAYERS)
                    && current.hasProperty(BlockStateProperties.LAYERS)) {
                return Math.max(0, targetState.getValue(BlockStateProperties.LAYERS)
                        - current.getValue(BlockStateProperties.LAYERS));
            }
            if (targetState.hasProperty(BlockStateProperties.CANDLES)
                    && current.hasProperty(BlockStateProperties.CANDLES)) {
                return Math.max(0, targetState.getValue(BlockStateProperties.CANDLES)
                        - current.getValue(BlockStateProperties.CANDLES));
            }
            if (targetState.hasProperty(BlockStateProperties.PICKLES)
                    && current.hasProperty(BlockStateProperties.PICKLES)) {
                return Math.max(0, targetState.getValue(BlockStateProperties.PICKLES)
                        - current.getValue(BlockStateProperties.PICKLES));
            }
            if (targetState.hasProperty(BlockStateProperties.EGGS)
                    && current.hasProperty(BlockStateProperties.EGGS)) {
                return Math.max(0, targetState.getValue(BlockStateProperties.EGGS)
                        - current.getValue(BlockStateProperties.EGGS));
            }
            if (targetState.hasProperty(BlockStateProperties.FLOWER_AMOUNT)
                    && current.hasProperty(BlockStateProperties.FLOWER_AMOUNT)) {
                return Math.max(0, targetState.getValue(BlockStateProperties.FLOWER_AMOUNT)
                        - current.getValue(BlockStateProperties.FLOWER_AMOUNT));
            }
        }
        return targetCount;
    }

    private void beginSettle() {
        stage = Stage.SETTLING;
        settle.reset();
    }

    private void tickSettle() {
        boolean recount = material != null && material.recounted(attemptSentSeq);
        LayerSettle.Result result = settle.poll(attemptSentSeq, SoulNet.lastAck(), recount);
        if (result == LayerSettle.Result.TIMEOUT) {
            SoulReturn.LOGGER.warn("Block ack timeout at seq {}", attemptSentSeq);
            finish(OUTCOME_FAILED, "等待服务端方块确认超时");
            return;
        }
        if (result == LayerSettle.Result.WAIT) {
            return;
        }
        if (settleResume) {
            settleResume = false;
            stage = Stage.PLANNING;
            return;
        }
        List<SoulTarget> signs = signPass.take();
        if (!signs.isEmpty()) {
            startAttempt(signs);
            return;
        }
        if (perCellSparse) {
            this.finalVerifyWait = hasAutoFluidTargets ? 20 : 0;
            phase = Phase.FINAL_VERIFY;
            verifyPos = 0;
            return;
        }
        phase = Phase.LAYER_VERIFY;
        verifyPos = 0;
    }

    private void tickLayerVerify() {
        if (layerTargets == null) {
            finish(OUTCOME_FAILED, "内部状态错误");
            return;
        }
        int budget = VERIFY_PER_TICK;
        while (budget-- > 0 && verifyPos < layerTargets.size()) {
            SoulTarget target = layerTargets.get(verifyPos++);
            verifyTarget(target);
        }
        if (verifyPos >= layerTargets.size()) {
            finishVerify();
        }
    }

    private void verifyTarget(SoulTarget target) {
        if (target.status == SoulTarget.STATUS_UNSUPPORTED || target.status == SoulTarget.STATUS_BE_PERM) {
            return;
        }
        if (!level.isInWorldBounds(target.pos) || !level.getWorldBorder().isWithinBounds(target.pos)) {
            target.status = SoulTarget.STATUS_OUT_OF_BOUNDS;
            return;
        }
        if (!level.hasChunkAt(target.pos)) {
            target.status = SoulTarget.STATUS_UNLOADED;
            return;
        }
        int result = Verifier.verify(target, level, creative);
        if (result == SoulTarget.STATUS_MISSING && target.auto) {
            result = SoulTarget.STATUS_AUTO_MISSING;
        }
        if (result == SoulTarget.STATUS_CORRECT && target.beDataMissing) {
            result = SoulTarget.STATUS_BE_UNSUPPORTED;
        }
        if (result == SoulTarget.STATUS_DERIVED_WARN && target.beDataMissing) {
            result = SoulTarget.STATUS_BE_UNSUPPORTED;
        }
        target.status = result;
    }

    private void finishVerify() {
        int correctCount = 0;
        for (SoulTarget target : layerTargets) {
            if (target.isDoneStatus()) {
                correctCount++;
            }
            target.optimisticDone = false;
        }
        verifiedDone += correctCount - layerDoneBase;
        layerDoneBase = correctCount;
        layerOptimistic = 0;
        List<SoulTarget> retry = new ArrayList<>();
        if (!layerRetried) {
            for (SoulTarget target : layerTargets) {
                if (target.status == SoulTarget.STATUS_MISSING && target.supported && !target.auto
                        && !target.noMaterial) {
                    retry.add(target);
                }
            }
        }
        if (!retry.isEmpty()) {
            layerRetried = true;
            retryCount++;
            retry.sort(Comparator.comparingInt(this::queueRank));
            this.singleVisitMode = true;
            startAttempt(retry);
            phase = Phase.RETRY;
            return;
        }
        int next = layerIndex + 1;
        if (next < layerYs.size()) {
            beginLayer(next);
        } else {
            this.singleVisitMode = false;
            this.phase = Phase.FINAL_VERIFY;
            this.verifyPos = 0;
            this.finalVerifyWait = hasAutoFluidTargets ? 40 : 0;
        }
    }

    private void tickFinalVerify() {
        if (finalVerifyWait > 0) {
            finalVerifyWait--;
            return;
        }
        int budget = VERIFY_PER_TICK;
        while (budget-- > 0 && verifyPos < allTargets.size()) {
            verifyTarget(allTargets.get(verifyPos++));
        }
        if (verifyPos >= allTargets.size()) {
            for (SoulTarget target : allTargets) {
                target.optimisticDone = false;
            }
            verifiedDone = countDone(allTargets);
            layerOptimistic = 0;
            perCellSparse = false;
            singleVisitMode = false;
            beginReturn();
        }
    }

    private void beginReturn() {
        if (phase == Phase.RETURN) {
            return;
        }
        if (returnStartMillis == 0L) {
            returnStartMillis = System.currentTimeMillis();
        }
        boolean cancel = cancelRequested;
        this.returnForCancel = cancel;
        boolean cleaning = !cancel && materialFailure == null && material != null && material.beginCleanup();
        if (!cleaning) {
            abortMaterialRuntime();
        }
        cancelRequested = false;
        this.cleanupRunning = cleaning;
        this.phase = Phase.RETURN;
        this.stage = Stage.RETURNING;
        this.currentTarget = null;
        this.currentAction = null;
        this.currentWanted = null;
        this.currentUsesRemaining = 0;
        this.workTargets = null;
        this.pendingTargets = null;
        this.pendingSpatial = null;
        this.pendingOrder = null;
        clearPlan();
        this.sparsePauseTicks = 0;
        this.singleVisitMode = false;
        this.perCellSparse = false;
        this.materialWaiting = false;
        this.creativePending = false;
        this.creativeWanted = null;
        this.returnRoute = null;
        this.returnPos = 0;
        this.returnTicks = 0;
        this.returnReplans = 0;
        this.returnFailed = false;
        this.returnAttempted = true;
        this.returnSucceeded = false;
        this.returnFinalSent = false;
        this.returnFinalWait = 0;
        if (!cleaning) {
            planReturnPath();
        }
    }

    private void planReturnPath() {
        if (player == null || level == null || bodyCell == null) {
            returnFailed = true;
            returnRoute = null;
            return;
        }
        double gx = player.getX();
        double gy = player.getY();
        double gz = player.getZ();
        PathFinder.Cell ghost = new PathFinder.Cell((int) Math.floor(gx), (int) Math.floor(gy), (int) Math.floor(gz));
        List<PathFinder.Cell> path = null;
        if (PathFinder.bodyFree(level, ghost.x, ghost.y, ghost.z)) {
            path = PathFinder.findPath(level, bodyCell, ghost);
        }
        if (path == null) {
            PathFinder.Cell near = PathFinder.findStartCell(level, gx, gy, gz);
            if (near != null) {
                path = PathFinder.findPath(level, bodyCell, near);
            }
        }
        if (path == null) {
            returnFailed = true;
            returnRoute = null;
            return;
        }
        returnFailed = false;
        returnRoute = path;
        returnPos = 1;
        returnGoalX = gx;
        returnGoalY = gy;
        returnGoalZ = gz;
        returnFinalSent = false;
        returnFinalWait = 0;
    }

    private int returnOutcome() {
        if (materialFailure != null) {
            return OUTCOME_FAILED;
        }
        return returnForCancel || cancelRequested ? OUTCOME_CANCELLED : OUTCOME_DONE;
    }

    private void tickReturn() {
        if (cleanupRunning) {
            if (material != null && material.isCleaning()) {
                return;
            }
            cleanupRunning = false;
            abortMaterialRuntime();
            planReturnPath();
            return;
        }
        returnTicks++;
        if (returnTicks > RETURN_TIMEOUT_TICKS) {
            returnFailed = true;
            finish(returnOutcome(), "返魂失败：超时，已解除接管");
            return;
        }
        if (returnFailed || returnRoute == null) {
            planReturnPath();
            if (returnRoute == null) {
                finish(returnOutcome(), "返魂失败：无法到达魂体位置，已解除接管");
                return;
            }
        }
        if (returnPos < returnRoute.size()) {
            if (!bodySnapped && movePacketsThisTick < MOVE_PACKETS_PER_TICK) {
                sendBodyMove(bodyCell.centerX(), bodyCell.y, bodyCell.centerZ(), bodyYaw, bodyPitch);
                bodySnapped = true;
                movePacketsThisTick++;
            }
            while (returnPos < returnRoute.size() && movePacketsThisTick < MOVE_PACKETS_PER_TICK) {
                int advance = straightAdvance(returnRoute, returnPos, MAX_CELLS_PER_PACKET);
                PathFinder.Cell dest = returnRoute.get(returnPos + advance - 1);
                sendBodyMove(dest.centerX(), dest.y, dest.centerZ(), bodyYaw, bodyPitch);
                returnPos += advance;
                bodyCell = dest;
                bodyX = dest.centerX();
                bodyY = dest.y;
                bodyZ = dest.centerZ();
                movePacketsThisTick++;
            }
            if (returnPos >= returnRoute.size()) {
                returnFinalSent = false;
                returnFinalWait = 0;
            }
            return;
        }
        double gx = player.getX();
        double gy = player.getY();
        double gz = player.getZ();
        if (!returnFinalSent) {
            double moved2 = sq(gx - returnGoalX) + sq(gy - returnGoalY) + sq(gz - returnGoalZ);
            if (moved2 > 9.0) {
                if (++returnReplans > 10) {
                    returnFailed = true;
                    finish(returnOutcome(), "返魂失败：魂体持续移动，已解除接管");
                    return;
                }
                planReturnPath();
                return;
            }
            if (movePacketsThisTick >= MOVE_PACKETS_PER_TICK) {
                return;
            }
            sendBodyMove(gx, gy, gz, player.getYRot(), player.getXRot());
            returnGoalX = gx;
            returnGoalY = gy;
            returnGoalZ = gz;
            bodyX = gx;
            bodyY = gy;
            bodyZ = gz;
            bodyCell = new PathFinder.Cell((int) Math.floor(gx), (int) Math.floor(gy), (int) Math.floor(gz));
            returnFinalSent = true;
            returnFinalWait = RETURN_FINAL_WAIT;
            movePacketsThisTick++;
            return;
        }
        if (returnFinalWait > 0) {
            returnFinalWait--;
            return;
        }
        double moved2 = sq(gx - returnGoalX) + sq(gy - returnGoalY) + sq(gz - returnGoalZ);
        if (moved2 > 1.0) {
            returnFinalSent = false;
            return;
        }
        returnSucceeded = true;
        finish(returnOutcome(), null);
    }

    private int ensureCreativeItem(ItemStack wanted) {
        if (creativePending) {
            if (creativeMode == 3) {
                int current = player.getInventory().selected;
                ItemStack held = player.getInventory().getItem(current);
                if (!held.isEmpty() && ItemStack.isSameItemSameComponents(held, creativeWanted)) {
                    creativePending = false;
                    selectedSlot = current;
                    creativeVirtual.remove(current);
                    creativeCache.remove(current);
                    if (creativePickDraft && creativeDraftMainSlot >= 9 && creativeDraftMainSlot < 36) {
                        creativeDraftSlot = current;
                        creativeDraftOriginal = player.getInventory().getItem(creativeDraftMainSlot).copy();
                        creativeDraftLastWritten = creativeWanted.copy();
                        creativeDraftLastSynced = creativeWanted.copy();
                    }
                    creativePickDraft = false;
                    return PREP_READY;
                }
                if (++creativeWaitTicks > CREATIVE_SYNC_TIMEOUT) {
                    creativePending = false;
                    creativePickDraft = false;
                    return PREP_FAIL;
                }
                return PREP_WAIT;
            }
            ItemStack got = player.getInventory().getItem(creativeInvIndex);
            if (!got.isEmpty() && ItemStack.isSameItemSameComponents(got, creativeWanted)) {
                if (creativeMode == 0) {
                    SoulNet.send(new ServerboundSetCarriedItemPacket(creativeInvIndex));
                    selectedSlot = creativeInvIndex;
                    player.getInventory().selected = creativeInvIndex;
                    creativeDraftLastSynced = creativeWanted.copy();
                    if (creativeDraftOriginal.isEmpty()) {
                        creativeCache.put(creativeInvIndex, creativeWanted.copy());
                    }
                    creativePending = false;
                    return PREP_READY;
                }
                if (creativeMode == 1) {
                    SoulNet.send(new ServerboundSetCarriedItemPacket(0));
                    selectedSlot = 0;
                    player.getInventory().selected = 0;
                    SoulNet.send(new ServerboundPickItemPacket(creativeInvIndex));
                    creativeMode = 3;
                    creativePickDraft = true;
                    creativeWaitTicks = 0;
                    return PREP_WAIT;
                }
            }
            if (++creativeWaitTicks > CREATIVE_SYNC_TIMEOUT) {
                creativePending = false;
                creativePickDraft = false;
                return PREP_FAIL;
            }
            return PREP_WAIT;
        }
        if (handHas(wanted)) {
            return PREP_READY;
        }
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = hotbarStack(slot);
            if (!stack.isEmpty() && ItemStack.isSameItemSameComponents(stack, wanted)) {
                selectHotbar(slot);
                return PREP_READY;
            }
        }
        if (creativeDraftSlot >= 0 && creativeDraftSlot < 9) {
            if (creativeDraftOriginal.isEmpty()) {
                for (int slot = 0; slot < 9; slot++) {
                    if (hotbarStack(slot).isEmpty() && !creativeCache.containsKey(slot)) {
                        beginHotbarDraft(slot, wanted, ItemStack.EMPTY);
                        return PREP_READY;
                    }
                }
            }
            ItemStack now = hotbarStack(creativeDraftSlot);
            boolean ours = now.isEmpty()
                    || sameStack(now, creativeDraftLastWritten)
                    || sameStack(now, creativeDraftLastSynced)
                    || sameStack(now, wanted);
            if (ours) {
                if (!now.isEmpty() && ItemStack.isSameItemSameComponents(now, wanted)) {
                    selectHotbar(creativeDraftSlot);
                    return PREP_READY;
                }
                writeHotbarDraft(creativeDraftSlot, wanted);
                return PREP_READY;
            }
            clearCreativeDraft();
        }
        for (int slot = 0; slot < 9; slot++) {
            if (hotbarStack(slot).isEmpty()) {
                beginHotbarDraft(slot, wanted, ItemStack.EMPTY);
                return PREP_READY;
            }
        }
        for (int index = 9; index < 36; index++) {
            ItemStack stack = player.getInventory().getItem(index);
            if (!stack.isEmpty() && ItemStack.isSameItemSameComponents(stack, wanted)) {
                return startCreativePick(index, wanted);
            }
        }
        for (int index = 9; index < 36; index++) {
            if (player.getInventory().getItem(index).isEmpty()) {
                creativeDraftSlot = -1;
                creativeDraftMainSlot = index;
                creativeDraftOriginal = ItemStack.EMPTY;
                creativeDraftLastWritten = wanted.copy();
                creativeDraftLastSynced = ItemStack.EMPTY;
                sendCreativeSlot(index, wanted);
                creativeMode = 1;
                creativeInvIndex = index;
                creativeWaitTicks = 0;
                creativeWanted = wanted;
                creativePending = true;
                return PREP_WAIT;
            }
        }
        if (!creativeNoDraftWarned) {
            creativeNoDraftWarned = true;
            message(player, "快捷栏没有空槽/可用生成物槽，且主背包无可用物品，跳过该物品生成");
        }
        return PREP_FAIL;
    }

    private void beginHotbarDraft(int slot, ItemStack wanted, ItemStack original) {
        creativeDraftSlot = slot;
        creativeDraftMainSlot = -1;
        creativeDraftOriginal = original.isEmpty() ? ItemStack.EMPTY : original.copy();
        creativeDraftLastWritten = wanted.copy();
        creativeDraftLastSynced = ItemStack.EMPTY;
        sendCreativeSlot(36 + slot, wanted);
        creativeVirtual.put(slot, wanted.copy());
        if (original.isEmpty()) {
            creativeCache.put(slot, wanted.copy());
        } else {
            creativeCache.remove(slot);
        }
        creativeOptimisticWritesThisTask++;
        creativeMode = 0;
        creativeInvIndex = slot;
        creativeWaitTicks = 0;
        creativeWanted = wanted.copy();
        creativePending = false;
        creativePickDraft = false;
        selectHotbar(slot);
    }

    private void writeHotbarDraft(int slot, ItemStack wanted) {
        sendCreativeSlot(36 + slot, wanted);
        creativeDraftLastWritten = wanted.copy();
        creativeVirtual.put(slot, wanted.copy());
        if (creativeDraftOriginal.isEmpty()) {
            creativeCache.put(slot, wanted.copy());
        } else {
            creativeCache.remove(slot);
        }
        creativeOptimisticWritesThisTask++;
        selectHotbar(slot);
    }

    private ItemStack hotbarStack(int slot) {
        ItemStack virtual = creativeVirtual.get(slot);
        return virtual != null ? virtual : player.getInventory().getItem(slot);
    }

    private void selectHotbar(int slot) {
        SoulNet.send(new ServerboundSetCarriedItemPacket(slot));
        selectedSlot = slot;
        player.getInventory().selected = slot;
    }

    private static boolean sameStack(ItemStack stack, ItemStack other) {
        return other != null && !other.isEmpty() && !stack.isEmpty()
                && ItemStack.isSameItemSameComponents(stack, other);
    }

    private void clearCreativeDraft() {
        creativeDraftSlot = -1;
        creativeDraftMainSlot = -1;
        creativeDraftOriginal = ItemStack.EMPTY;
        creativeDraftLastWritten = ItemStack.EMPTY;
        creativeDraftLastSynced = ItemStack.EMPTY;
        creativePickDraft = false;
    }

    private void restoreCreativeDraft() {
        Minecraft mc = Minecraft.getInstance();
        if (player == null || mc.player != player) {
            clearCreativeDraft();
            return;
        }
        if (creativeDraftSlot >= 0 && creativeDraftSlot < 9) {
            if (creativeVirtual.containsKey(creativeDraftSlot)) {
                sendCreativeStack(36 + creativeDraftSlot,
                        creativeDraftOriginal.isEmpty() ? ItemStack.EMPTY : creativeDraftOriginal.copy());
            } else {
                ItemStack now = player.getInventory().getItem(creativeDraftSlot);
                boolean ours = now.isEmpty()
                        || sameStack(now, creativeDraftLastWritten)
                        || sameStack(now, creativeDraftLastSynced);
                if (ours) {
                    sendCreativeStack(36 + creativeDraftSlot,
                            creativeDraftOriginal.isEmpty() ? ItemStack.EMPTY : creativeDraftOriginal.copy());
                }
            }
        }
        if (creativeDraftMainSlot >= 9 && creativeDraftMainSlot < 36) {
            ItemStack main = player.getInventory().getItem(creativeDraftMainSlot);
            boolean originalInMain = sameStack(main, creativeDraftOriginal);
            boolean ours = sameStack(main, creativeDraftLastWritten)
                    || sameStack(main, creativeDraftLastSynced);
            if (originalInMain || ours) {
                sendCreativeStack(creativeDraftMainSlot, ItemStack.EMPTY);
            }
        }
        clearCreativeDraft();
    }

    private int startCreativePick(int index, ItemStack wanted) {
        SoulNet.send(new ServerboundSetCarriedItemPacket(0));
        selectedSlot = 0;
        player.getInventory().selected = 0;
        SoulNet.send(new ServerboundPickItemPacket(index));
        creativeMode = 3;
        creativePickDraft = false;
        creativeInvIndex = index;
        creativeWaitTicks = 0;
        creativeWanted = wanted;
        creativePending = true;
        return PREP_WAIT;
    }

    private void sendCreativeSlot(int slotNum, ItemStack wanted) {
        creativeWritesThisTask++;
        ItemStack stack = wanted.copy();
        stack.setCount(1);
        sendCreativeStack(slotNum, stack);
    }

    private void clearCreativeCache() {
        Minecraft mc = Minecraft.getInstance();
        if (player == null || mc.player != player) {
            creativeCache.clear();
            return;
        }
        for (int slot : creativeCache.keySet()) {
            if (slot < 0 || slot > 8) {
                continue;
            }
            if (slot == creativeDraftSlot && !creativeDraftOriginal.isEmpty()) {
                continue;
            }
            sendCreativeStack(36 + slot, ItemStack.EMPTY);
            creativeVirtual.remove(slot);
        }
        creativeCache.clear();
    }

    private void sendCreativeStack(int slotNum, ItemStack stack) {
        SoulNet.send(new ServerboundSetCreativeModeSlotPacket(slotNum, stack.copy()));
    }

    private boolean handHas(ItemStack wanted) {
        if (selectedSlot < 0 || selectedSlot > 8) {
            return false;
        }
        ItemStack held = hotbarStack(selectedSlot);
        return !held.isEmpty() && ItemStack.isSameItemSameComponents(held, wanted);
    }

    private static String diagItemName(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "-";
        }
        return BuiltInRegistries.ITEM.getKey(stack.getItem()) + "x" + stack.getCount();
    }

    private static String diagBlockName(BlockState state) {
        if (state == null) {
            return "-";
        }
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }

    private String diagActualHotbar() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 9; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(i).append('=').append(diagItemName(player.getInventory().getItem(i)));
        }
        return sb.toString();
    }

    private String diagActualSlots(Item item) {
        if (item == null) {
            return "-";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (!stack.isEmpty() && stack.is(item)) {
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(i).append('=').append(stack.getCount());
            }
        }
        return sb.length() == 0 ? "-" : sb.toString();
    }

    private void recordDiagSend(SoulTarget target) {
        if (target == null || player == null || level == null || creative) {
            return;
        }
        ItemStack held = player.getInventory().getItem(player.getInventory().selected);
        int playerSel = player.getInventory().selected;
        int matSel = material == null ? -1 : material.selectedSlot();
        String localSel = material == null ? "-" : material.debugSelected();
        boolean handOp = material != null && material.debugLastHandOpTick() == material.debugTicks();
        boolean mismatch = !held.is(target.item);
        target.diagPlacements++;
        target.diagImmediateBad = false;
        target.diagImmediateBadBlock = "";
        target.diagImmediateBadTick = -1;
        target.diagExpected = BuiltInRegistries.ITEM.getKey(target.item).toString();
        target.diagHand = diagItemName(held);
        target.diagLocalSelected = localSel;
        target.diagPlayerSelected = playerSel;
        target.diagMaterialSelected = matSel;
        target.diagPromoted = handOp;
        target.diagHandMismatch = mismatch;
        target.diagTick = material == null ? (int) diagTick : material.debugTicks();
        target.diagTimeMillis = System.currentTimeMillis();
        target.diagClick = currentAction == null ? "-" : currentAction.clickPos.getX() + "," + currentAction.clickPos.getY()
                + "," + currentAction.clickPos.getZ() + "/" + currentAction.face + "/"
                + String.format(Locale.ROOT, "%.2f,%.2f,%.2f", currentAction.hitVec.x, currentAction.hitVec.y,
                currentAction.hitVec.z);
        target.diagPlayerPos = String.format(Locale.ROOT, "%.2f,%.2f,%.2f", player.getX(), player.getY(), player.getZ());
        target.diagBlockBefore = diagBlockName(level.getBlockState(target.pos));
        diagSendsCount++;
        String actualItemName = held.isEmpty() ? "-" : BuiltInRegistries.ITEM.getKey(held.getItem()).toString();
        if (matSel != playerSel || (material != null && !material.debugSelectedItem().equals(actualItemName))) {
            diagLocalActualSelMismatch++;
        }
        if (mismatch) {
            diagHandMismatchAtSend++;
            if (handOp) {
                diagMismatchHandOp++;
            } else {
                diagMismatchPersistent++;
            }
            if (diagMismatchLogged < DIAG_MISMATCH_LOG_LIMIT) {
                diagMismatchLogged++;
                SoulReturn.LOGGER.info("[DIAG] SEND_MISMATCH tick={} matTick={} time={} target={} expected={} actualHand={} handOp={} playerSel={} matSel={} localSel={} click={} playerPos={} blockBefore={} actualTargetSlots={} localTargetSlots={} actualHotbar=[{}] localHotbar=[{}] lastOp={} state={}",
                        diagTick, target.diagTick, target.diagTimeMillis,
                        target.pos.getX() + "," + target.pos.getY() + "," + target.pos.getZ(),
                        target.diagExpected, target.diagHand, handOp, playerSel, matSel, localSel, target.diagClick,
                        target.diagPlayerPos, target.diagBlockBefore, diagActualSlots(target.item),
                        material == null ? "-" : material.debugLocalSlots(target.item), diagActualHotbar(),
                        material == null ? "-" : material.debugLocalHotbar(),
                        material == null ? "-" : material.debugLastHandOp(),
                        material == null ? "-" : material.debugState());
            }
        }
        diagSends.addLast(new DiagSend((int) diagTick + DIAG_SEND_VERIFY_TICKS, target,
                target.targetState.getBlock(), target.item, target.diagHand, playerSel, matSel, localSel,
                target.diagClick, target.diagPlayerPos, handOp, target.diagTimeMillis));
        while (diagSends.size() > 512) {
            diagSends.removeFirst();
        }
    }

    private void flushDiagSends() {
        if (diagSends.isEmpty() || level == null || player == null) {
            return;
        }
        while (!diagSends.isEmpty() && diagSends.peekFirst().dueTick <= diagTick) {
            DiagSend d = diagSends.removeFirst();
            BlockState actual = level.getBlockState(d.target.pos);
            if (actual.getBlock() == d.expectedBlock) {
                continue;
            }
            diagSendBad++;
            if (d.attempt == d.target.diagPlacements) {
                d.target.diagImmediateBad = true;
                d.target.diagImmediateBadBlock = diagBlockName(actual);
                d.target.diagImmediateBadTick = (int) diagTick;
            }
            if (diagSendBad <= DIAG_MISMATCH_LOG_LIMIT) {
                SoulReturn.LOGGER.info("[DIAG] SEND_BAD dueTick={} sentAt={} pos={} expected={} actual={} item={} handAtSend={} handOp={} playerSel={} matSel={} localSel={} click={} playerPos={} nowHand={} nowSel={} nowBlock={}",
                        diagTick, d.sentAt, d.target.pos.getX() + "," + d.target.pos.getY() + "," + d.target.pos.getZ(),
                        diagBlockName(d.expectedState), diagBlockName(actual),
                        BuiltInRegistries.ITEM.getKey(d.item), d.handAtSend, d.handOp, d.playerSel, d.matSel,
                        d.localSel, d.click, d.playerPos,
                        diagItemName(player.getInventory().getItem(player.getInventory().selected)),
                        player.getInventory().selected, diagBlockName(actual));
            }
        }
    }

    private String nearestTargetBlockMatch(SoulTarget target, Block actualBlock, Map<Long, Block> targets) {
        int best = Integer.MAX_VALUE;
        String bestOffset = null;
        BlockPos pos = target.pos;
        for (BlockPos other : BlockPos.betweenClosed(pos.offset(-2, -2, -2), pos.offset(2, 2, 2))) {
            if (other.equals(pos) || targets.get(other.asLong()) != actualBlock) {
                continue;
            }
            int dx = other.getX() - pos.getX();
            int dy = other.getY() - pos.getY();
            int dz = other.getZ() - pos.getZ();
            int d = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
            if (d < best) {
                best = d;
                bestOffset = dx + "," + dy + "," + dz;
            }
        }
        return bestOffset;
    }

    private String nearestNeighborBlocks(SoulTarget target) {
        StringBuilder sb = new StringBuilder();
        for (Direction dir : Direction.values()) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(dir.getName()).append('=').append(diagBlockName(level.getBlockState(target.pos.relative(dir))));
        }
        return sb.toString();
    }

    private String logTypeErrorDiagnostics(int typeWrong) {
        if (creative || allTargets == null || level == null || material == null) {
            return "";
        }
        Map<Long, Block> nearby = new HashMap<>();
        if (typeWrong > 0) {
            for (SoulTarget t : allTargets) {
                nearby.put(t.pos.asLong(), t.targetState.getBlock());
            }
        }
        Map<String, Integer> pairs = new TreeMap<>();
        int handMismatch = 0;
        int handOp = 0;
        int persistent = 0;
        int handMatched = 0;
        int immediateBad = 0;
        int noSend = 0;
        int nearbyMatch = 0;
        int logged = 0;
        for (SoulTarget t : allTargets) {
            if (t.status != SoulTarget.STATUS_TYPE_WRONG) {
                continue;
            }
            BlockState actual = level.getBlockState(t.pos);
            String pair = diagBlockName(t.targetState) + " -> " + diagBlockName(actual);
            pairs.merge(pair, 1, Integer::sum);
            if (t.diagPromoted) {
                handOp++;
            }
            if (t.diagPlacements == 0) {
                noSend++;
            } else if (t.diagHandMismatch) {
                handMismatch++;
                if (!t.diagPromoted) {
                    persistent++;
                }
            } else {
                handMatched++;
            }
            if (t.diagImmediateBad) {
                immediateBad++;
            }
            String near = nearestTargetBlockMatch(t, actual.getBlock(), nearby);
            if (near != null) {
                nearbyMatch++;
            }
            if (logged < (SoulReturn.TRACE ? 300 : 12)) {
                logged++;
                String classification = t.diagPlacements == 0 ? "无发送记录"
                        : t.diagHandMismatch ? (t.diagPromoted ? "换手瞬态" : "持续错位")
                        : t.diagImmediateBad ? "手正确但立即错" : "手正确且未立即错";
                SoulReturn.LOGGER.info("[DIAG] TYPE_ERROR n={} pos={} expected={} expectedState={} actual={} actualState={} targetItem={} diagExpected={} handAtSend={} handMismatch={} handOp={} playerSelAtSend={} matSelAtSend={} localSelAtSend={} click={} playerPosAtSend={} blockBefore={} placements={} sentTick={} time={} immediateBad={} immediateBadBlock={} immediateBadTick={} nearbyTargetMatch={} neighbors={} nowBlock={} nowHand={} nowSel={} classification={}",
                        logged, t.pos.getX() + "," + t.pos.getY() + "," + t.pos.getZ(),
                        diagBlockName(t.targetState), t.targetState,
                        diagBlockName(actual), actual,
                        BuiltInRegistries.ITEM.getKey(t.item), t.diagExpected, t.diagHand, t.diagHandMismatch,
                        t.diagPromoted, t.diagPlayerSelected, t.diagMaterialSelected, t.diagLocalSelected,
                        t.diagClick, t.diagPlayerPos, t.diagBlockBefore, t.diagPlacements, t.diagTick,
                        t.diagTimeMillis, t.diagImmediateBad, t.diagImmediateBadBlock, t.diagImmediateBadTick,
                        near == null ? "-" : near, nearestNeighborBlocks(t),
                        diagBlockName(level.getBlockState(t.pos)),
                        diagItemName(player == null ? ItemStack.EMPTY : player.getInventory().getItem(player.getInventory().selected)),
                        player == null ? -1 : player.getInventory().selected, classification);
            }
        }
        if (!pairs.isEmpty()) {
            SoulReturn.LOGGER.info("[DIAG] TYPE_PAIRS {}", pairs);
        }
        SoulReturn.LOGGER.info("[DIAG] TYPE_SUMMARY typeWrong={} handMismatchAtSend={} handOp={} persistentMismatch={} handMatched={} immediateBad={} noSend={} nearbyTargetMatch={} sends={} persistMismatchTotal={} localActualSelMismatch={} sendBadTotal={}",
                typeWrong, handMismatch, handOp, persistent, handMatched, immediateBad, noSend, nearbyMatch,
                diagSendsCount, diagMismatchPersistent, diagLocalActualSelMismatch, diagSendBad);
        if (typeWrong <= 0) {
            return "";
        }
        return "类型错诊断：手错位 " + handMismatch + "（换手瞬态 " + (handMismatch - persistent) + "/持续 " + persistent
                + "）、发送时手正确 " + handMatched + "、立即错 " + immediateBad + "、无发送记录 " + noSend
                + "、邻近目标匹配 " + nearbyMatch + "；期望→实际 " + pairs;
    }

    private static final class DiagSend {
        final int dueTick;
        final int attempt;
        final SoulTarget target;
        final Block expectedBlock;
        final BlockState expectedState;
        final Item item;
        final String handAtSend;
        final int playerSel;
        final int matSel;
        final String localSel;
        final String click;
        final String playerPos;
        final boolean handOp;
        final long sentAt;

        DiagSend(int dueTick, SoulTarget target, Block expectedBlock, Item item, String handAtSend, int playerSel,
                 int matSel, String localSel, String click, String playerPos, boolean handOp, long sentAt) {
            this.dueTick = dueTick;
            this.attempt = target.diagPlacements;
            this.target = target;
            this.expectedBlock = expectedBlock;
            this.expectedState = target.targetState;
            this.item = item;
            this.handAtSend = handAtSend;
            this.playerSel = playerSel;
            this.matSel = matSel;
            this.localSel = localSel;
            this.click = click;
            this.playerPos = playerPos;
            this.handOp = handOp;
            this.sentAt = sentAt;
        }
    }

    private boolean ensureRotation(float yaw, float pitch) {
        float dyaw = Math.abs(wrapDegrees(bodyYaw - yaw));
        float dpitch = Math.abs(bodyPitch - pitch);
        if (dyaw < 0.1F && dpitch < 0.1F) {
            return true;
        }
        if (movePacketsThisTick >= MOVE_PACKETS_PER_TICK) {
            return false;
        }
        SoulNet.send(new ServerboundMovePlayerPacket.Rot(yaw, pitch, !player.getAbilities().mayfly));
        bodyYaw = yaw;
        bodyPitch = pitch;
        movePacketsThisTick++;
        return true;
    }

    private static float wrapDegrees(float value) {
        float v = value % 360.0F;
        if (v >= 180.0F) {
            v -= 360.0F;
        }
        if (v < -180.0F) {
            v += 360.0F;
        }
        return v;
    }

    private void sendBodyMove(double x, double y, double z, float yaw, float pitch) {
        boolean onGround = !player.getAbilities().mayfly;
        SoulNet.send(new ServerboundMovePlayerPacket.PosRot(x, y, z, yaw, pitch, onGround));
    }

    private int nextSequence(ClientLevel clientLevel) {
        BlockStatePredictionHandler handler = ((ClientLevelAccessor) (Object) clientLevel)
                .soulreturn$predictionHandler();
        handler.startPredicting();
        int sequence = handler.currentSequence();
        handler.close();
        return sequence;
    }

    private void finish(int outcome, String reason) {
        if (!active) {
            return;
        }
        if (allTargets != null) {
            quickFinalizeStatuses();
        }
        if (materialFailure != null && outcome == OUTCOME_FAILED) {
            reason = materialFailure + (reason == null ? (returnSucceeded ? "，已返魂" : "") : "；" + reason);
        }
        String report = buildReport(outcome, reason);
        String chat = buildChatReport(outcome, reason);
        cleanup();
        sendChat(chat, report, outcome);
    }

    private void finishRaw(int outcome, String message) {
        cleanup();
        SoulReturn.LOGGER.info("{}", message);
        if (player != null && Minecraft.getInstance().gui != null) {
            Minecraft.getInstance().gui.getChat().addMessage(Component.literal("[魂归来兮] ")
                    .withStyle(outcome == OUTCOME_FAILED ? ChatFormatting.RED : ChatFormatting.GOLD)
                    .append(Component.literal(message).withStyle(ChatFormatting.WHITE)));
        }
        if (player != null) {
            message(player, message);
        }
    }

    private void cleanup() {
        signPass.clear();
        active = false;
        phase = Phase.IDLE;
        stage = Stage.PLANNING;
        cancelRequested = false;
        abortMaterialRuntime();
        material = null;
        restoreCreativeDraft();
        clearCreativeCache();
        creativeVirtual.clear();
        creativePending = false;
        creativeWanted = null;
        currentTarget = null;
        currentAction = null;
        currentWanted = null;
        workTargets = null;
        pendingTargets = null;
        pendingSpatial = null;
        pendingOrder = null;
        clearPlan();
        sparsePauseTicks = 0;
        singleVisitMode = false;
        perCellSparse = false;
        preparedFluidTarget = null;
        preparedFluidAction = null;
        route = null;
        returnRoute = null;
        SoulNet.deactivate();
    }

    private void quickFinalizeStatuses() {
        if (allTargets == null || level == null) {
            return;
        }
        for (SoulTarget target : allTargets) {
            if (target.status != SoulTarget.STATUS_PENDING) {
                continue;
            }
            if (!level.isInWorldBounds(target.pos) || !level.getWorldBorder().isWithinBounds(target.pos)) {
                target.status = SoulTarget.STATUS_OUT_OF_BOUNDS;
                continue;
            }
            if (!level.hasChunkAt(target.pos)) {
                target.status = SoulTarget.STATUS_UNLOADED;
                continue;
            }
            if (level.getBlockState(target.pos).isAir()) {
                target.status = target.auto ? SoulTarget.STATUS_AUTO_MISSING : SoulTarget.STATUS_MISSING;
                continue;
            }
            int result = Verifier.verify(target, level, creative);
            if (result == SoulTarget.STATUS_MISSING && target.auto) {
                result = SoulTarget.STATUS_AUTO_MISSING;
            }
            if ((result == SoulTarget.STATUS_CORRECT || result == SoulTarget.STATUS_DERIVED_WARN)
                    && target.beDataMissing) {
                result = SoulTarget.STATUS_BE_UNSUPPORTED;
            }
            target.status = result;
        }
    }

    private String buildReport(int outcome, String reason) {
        if (allTargets == null) {
            if (reason != null) {
                return reason;
            }
            return outcome == OUTCOME_CANCELLED ? "已中止（尚未开工）" : "";
        }
        int total = allTargets.size();
        int correct = 0;
        int derived = 0;
        int missing = 0;
        int autoMissing = 0;
        int typeWrong = 0;
        int propWrong = 0;
        int occupied = 0;
        int unsupported = 0;
        int bePerm = 0;
        int beUnsupported = 0;
        int unloaded = 0;
        int outOfBounds = 0;
        int noMaterial = 0;
        int unplanned = 0;
        int sent = 0;
        Map<String, Integer> unsupportedReasons = new HashMap<>();
        List<String> samples = new ArrayList<>();
        for (SoulTarget target : allTargets) {
            if (target.sentOnce) {
                sent++;
            }
            switch (target.status) {
                case SoulTarget.STATUS_CORRECT -> correct++;
                case SoulTarget.STATUS_DERIVED_WARN -> derived++;
                case SoulTarget.STATUS_MISSING -> {
                    missing++;
                    if (target.noMaterial) {
                        noMaterial++;
                    }
                    if (target.unplanned) {
                        unplanned++;
                    }
                }
                case SoulTarget.STATUS_AUTO_MISSING -> autoMissing++;
                case SoulTarget.STATUS_TYPE_WRONG -> typeWrong++;
                case SoulTarget.STATUS_PROP_WRONG -> propWrong++;
                case SoulTarget.STATUS_OCCUPIED -> occupied++;
                case SoulTarget.STATUS_UNSUPPORTED -> {
                    unsupported++;
                    unsupportedReasons.merge(target.reason == null ? "不支持" : target.reason, 1, Integer::sum);
                }
                case SoulTarget.STATUS_BE_PERM -> bePerm++;
                case SoulTarget.STATUS_BE_UNSUPPORTED -> beUnsupported++;
                case SoulTarget.STATUS_UNLOADED -> unloaded++;
                case SoulTarget.STATUS_OUT_OF_BOUNDS -> outOfBounds++;
                default -> {
                }
            }
            if (!target.isDoneStatus() && samples.size() < 5) {
                samples.add(target.pos.getX() + "," + target.pos.getY() + "," + target.pos.getZ()
                        + " " + statusLabel(target.status) + (target.reason == null ? "" : "(" + target.reason + ")"));
            }
        }
        long elapsedMs = System.currentTimeMillis() - startMillis;
        String elapsed = String.format(Locale.ROOT, "%.1f", elapsedMs / 1000.0);
        int doneCount = correct + derived;
        int completionPercent = total > 0 ? doneCount * 100 / total : 0;
        List<String> lines = new ArrayList<>();
        String head;
        if (outcome == OUTCOME_FAILED) {
            head = "失败：" + (reason == null ? "未知原因" : reason);
        } else if (outcome == OUTCOME_CANCELLED) {
            head = "已中止";
        } else {
            head = "完成";
        }
        String line1 = "魂归来兮" + head + "：目标 " + total + " 格，正确 " + doneCount + " 格（完成度 "
                + completionPercent + "%，派生警告 "
                + derived + "，本次发送 " + sent + " 格），用时 " + elapsed + " 秒";
        if (outcome == OUTCOME_DONE && reason != null) {
            line1 += "，" + reason;
        }
        lines.add(line1);
        lines.add("分类：缺失 " + (missing + autoMissing) + "（缺料 " + noMaterial + "、不可达 " + unplanned
                + "、AUTO " + autoMissing + "）、类型错 " + typeWrong + "、属性错 " + propWrong + "、被占 "
                + occupied + "、不支持 " + unsupported + "、BE权限 " + bePerm + "、BE数据 " + beUnsupported
                + "、未加载 " + unloaded + "、越界 " + outOfBounds);
        lines.add("模式：" + (sparseMode ? "补漏（仅空气/流动流体缺失格，逐格独立寻路单次尝试，不重试）"
                : "批量（按层工作点覆盖，寻路避障，层尾逐格兜底一次，最后整体验证）"));
        if (fluidOpenBottom) {
            lines.add("警告：流体底部无实体支撑，水流可能向下流出目标区");
        }
        long now = System.currentTimeMillis();
        long printMs = printStartMillis > 0L
                ? Math.max(0L, (returnStartMillis > 0L ? returnStartMillis : now) - printStartMillis) : 0L;
        long returnMs = returnStartMillis > 0L ? Math.max(0L, now - returnStartMillis) : 0L;
        lines.add("性能：预检 " + preflightMs + "ms、打印/验证 " + printMs + "ms、返魂 " + returnMs
                + "ms、寻路 " + pathSearchesThisTask + " 次/" + pathNodesThisTask + " 节点、工作点 "
                + workPointsThisTask + "、创造槽写入 " + creativeWritesThisTask + " 次（乐观 "
                + creativeOptimisticWritesThisTask + "）/等待 " + creativeWaitTicksThisTask
                + " tick、补漏 " + retryCount + " 次");
        int entities = scan != null ? scan.entityCount : 0;
        lines.add("其他：补漏 " + retryCount + " 次、实体未生成 " + entities
                + " 个、返魂 " + (returnAttempted ? (returnFailed ? "失败" : returnSucceeded ? "成功" : "未完成") : "未触发"));
        if (material != null) {
            lines.add(material.summary());
            lines.add(material.handSummary());
            lines.add("[DIAG] PRINT_TICKS total=" + costs.values().stream().mapToInt(Integer::intValue).sum()
                    + " costs=" + costs + " linkedPoints=" + linkedPoints
                    + " linkedLayers=" + linkedLayers + " carryPlans=" + carryPlans);
        }
        if (!unsupportedReasons.isEmpty()) {
            StringBuilder sb = new StringBuilder("不支持明细：");
            int i = 0;
            for (Map.Entry<String, Integer> entry : unsupportedReasons.entrySet()) {
                if (i++ > 0) {
                    sb.append("、");
                }
                sb.append(entry.getKey()).append("×").append(entry.getValue());
            }
            lines.add(sb.toString());
        }
        if (!samples.isEmpty()) {
            lines.add("样例：" + String.join("；", samples));
        }
        if (scan != null && !scan.warnings.isEmpty()) {
            lines.add("警告：" + String.join("；", scan.warnings));
        }
        if (allTargets != null && level != null) {
            PlacementDiagnostics.report(allTargets, level, signEditors, pointWindows, workPointsThisTask);
        }
        if (diagSendsCount > 0) {
            lines.add("手发送诊断：发送 " + diagSendsCount + " 次、发送时手≠目标 " + diagHandMismatchAtSend
                    + "（换手瞬态 " + diagMismatchHandOp + "/持续 " + diagMismatchPersistent
                    + "）、local/actual 选中不一致 " + diagLocalActualSelMismatch + "、立即错 " + diagSendBad);
        }
        String typeDiag = logTypeErrorDiagnostics(typeWrong);
        if (!typeDiag.isEmpty()) {
            lines.add(typeDiag);
        }
        return String.join("\n", lines);
    }

    private static String statusLabel(int status) {
        return switch (status) {
            case SoulTarget.STATUS_MISSING -> "缺失";
            case SoulTarget.STATUS_AUTO_MISSING -> "AUTO缺失";
            case SoulTarget.STATUS_TYPE_WRONG -> "类型错";
            case SoulTarget.STATUS_PROP_WRONG -> "属性错";
            case SoulTarget.STATUS_OCCUPIED -> "被占";
            case SoulTarget.STATUS_UNSUPPORTED -> "不支持";
            case SoulTarget.STATUS_BE_PERM -> "BE权限";
            case SoulTarget.STATUS_BE_UNSUPPORTED -> "BE数据";
            case SoulTarget.STATUS_UNLOADED -> "未加载";
            case SoulTarget.STATUS_OUT_OF_BOUNDS -> "越界";
            case SoulTarget.STATUS_UNPLANNED -> "不可达";
            default -> "未完成";
        };
    }

    private String buildChatReport(int outcome, String reason) {
        if (allTargets == null) {
            if (reason != null) {
                return reason;
            }
            return outcome == OUTCOME_CANCELLED ? "已中止（尚未开工）" : "";
        }
        int signCount = 0, signBodies = 0, signExact = 0;
        int total = allTargets.size();
        int correct = 0;
        int derived = 0;
        int missing = 0;
        int autoMissing = 0;
        int noMaterial = 0;
        int unplanned = 0;
        int typeWrong = 0;
        int propWrong = 0;
        int occupied = 0;
        int unsupported = 0;
        int bePerm = 0;
        int beUnsupported = 0;
        int unloaded = 0;
        int outOfBounds = 0;
        for (SoulTarget target : allTargets) {
            if (target.plainSign) {
                signCount++;
                if (target.isDoneStatus()) {
                    signExact++;
                }
                if (target.isDoneStatus() || target.status == SoulTarget.STATUS_BE_UNSUPPORTED) {
                    signBodies++;
                }
            }
            switch (target.status) {
                case SoulTarget.STATUS_CORRECT -> correct++;
                case SoulTarget.STATUS_DERIVED_WARN -> derived++;
                case SoulTarget.STATUS_MISSING -> {
                    missing++;
                    if (target.noMaterial) {
                        noMaterial++;
                    }
                    if (target.unplanned) {
                        unplanned++;
                    }
                }
                case SoulTarget.STATUS_AUTO_MISSING -> autoMissing++;
                case SoulTarget.STATUS_TYPE_WRONG -> typeWrong++;
                case SoulTarget.STATUS_PROP_WRONG -> propWrong++;
                case SoulTarget.STATUS_OCCUPIED -> occupied++;
                case SoulTarget.STATUS_UNSUPPORTED -> unsupported++;
                case SoulTarget.STATUS_BE_PERM -> bePerm++;
                case SoulTarget.STATUS_BE_UNSUPPORTED -> beUnsupported++;
                case SoulTarget.STATUS_UNLOADED -> unloaded++;
                case SoulTarget.STATUS_OUT_OF_BOUNDS -> outOfBounds++;
                default -> {
                }
            }
        }
        long elapsedMs = System.currentTimeMillis() - startMillis;
        String elapsed = String.format(Locale.ROOT, "%.1f", elapsedMs / 1000.0);
        int doneCount = correct + derived;
        int completionPercent = total > 0 ? doneCount * 100 / total : 0;
        String head;
        if (outcome == OUTCOME_FAILED) {
            head = "失败：" + (reason == null ? "未知原因" : reason);
        } else if (outcome == OUTCOME_CANCELLED) {
            head = "已中止";
        } else {
            head = "完成";
        }
        StringBuilder line = new StringBuilder(head);
        line.append("；正确 ").append(doneCount).append("/").append(total)
                .append("（").append(completionPercent).append("%），用时 ").append(elapsed).append(" 秒");
        if (outcome != OUTCOME_FAILED && returnAttempted) {
            line.append(returnFailed ? "，返魂失败" : returnSucceeded ? "，返魂成功" : "，返魂未完成");
        }
        if (signCount > 0) {
            line.append("，普通牌体正确 ").append(signBodies).append("/").append(signCount)
                    .append("（含内容一致 ").append(signExact).append("）");
        }
        if (outcome == OUTCOME_DONE && reason != null) {
            line.append("；").append(reason);
        }
        line.append("。");
        List<String> gaps = new ArrayList<>();
        int missingAll = missing + autoMissing;
        if (missingAll > 0) {
            StringBuilder gap = new StringBuilder("缺失 ").append(missingAll);
            List<String> why = new ArrayList<>();
            if (noMaterial > 0) {
                why.add("缺料 " + noMaterial);
            }
            if (unplanned > 0) {
                why.add("不可达 " + unplanned);
            }
            if (autoMissing > 0) {
                why.add("AUTO " + autoMissing);
            }
            if (!why.isEmpty()) {
                gap.append("（").append(String.join("、", why)).append("）");
            }
            gaps.add(gap.toString());
        }
        if (typeWrong > 0) {
            gaps.add("类型错 " + typeWrong);
        }
        if (propWrong > 0) {
            gaps.add("属性错 " + propWrong);
        }
        if (occupied > 0) {
            gaps.add("被占 " + occupied);
        }
        if (unsupported > 0) {
            gaps.add("不支持 " + unsupported);
        }
        if (bePerm > 0) {
            gaps.add("BE权限 " + bePerm);
        }
        if (beUnsupported > 0) {
            gaps.add("BE数据 " + beUnsupported);
        }
        if (unloaded > 0) {
            gaps.add("未加载 " + unloaded);
        }
        if (outOfBounds > 0) {
            gaps.add("越界 " + outOfBounds);
        }
        StringBuilder out = new StringBuilder(line);
        if (!gaps.isEmpty()) {
            out.append("\n未完成：").append(String.join("、", gaps)).append("。");
        }
        if (material != null && material.unconfirmedCount() > 0) {
            out.append("\n有 ").append(material.unconfirmedCount()).append(" 种材料未确认到账，已暂停重复取料。");
        }
        if (material != null && outcome == OUTCOME_DONE && material.remainingExtra() > 0) {
            out.append("\n背包内预计还有 ").append(material.remainingExtra()).append(" 件余料，请检查。");
        }
        if (fluidOpenBottom) {
            out.append("\n注意：流体底部无实体支撑，水流可能向下流出目标区。");
        }
        return out.toString();
    }

    private void sendChat(String chat, String report, int outcome) {
        Minecraft mc = Minecraft.getInstance();
        if (report != null) {
            SoulReturn.LOGGER.info("[Soul_Return] {}", report.replace('\n', ' '));
        }
        if (mc.gui == null || chat == null) {
            return;
        }
        ChatFormatting prefixColor = outcome == OUTCOME_FAILED ? ChatFormatting.RED
                : outcome == OUTCOME_CANCELLED ? ChatFormatting.GOLD : ChatFormatting.GREEN;
        for (String line : chat.split("\n")) {
            if (line.isEmpty()) {
                continue;
            }
            Component msg = Component.literal("[魂归来兮] ").withStyle(prefixColor)
                    .append(Component.literal(line).withStyle(ChatFormatting.WHITE));
            mc.gui.getChat().addMessage(msg);
        }
    }

    private static double sq(double value) {
        return value * value;
    }

    private static final class Candidate {
        final PathFinder.Cell foot;
        final List<SoulTarget> targets;
        final double dist2;

        Candidate(PathFinder.Cell foot, List<SoulTarget> targets, double dist2) {
            this.foot = foot;
            this.targets = targets;
            this.dist2 = dist2;
        }
    }

    private static final class FluidCandidate {
        final PathFinder.Cell foot;
        final TargetResolver.Action action;
        final double dist2;

        FluidCandidate(PathFinder.Cell foot, TargetResolver.Action action, double dist2) {
            this.foot = foot;
            this.action = action;
            this.dist2 = dist2;
        }
    }

    private static final class PlanChoice {
        final PathFinder.Cell foot;
        final List<SoulTarget> targets;
        final TargetResolver.Action fluidAction;
        final double dist2;

        PlanChoice(PathFinder.Cell foot, List<SoulTarget> targets,
                   TargetResolver.Action fluidAction, double dist2) {
            this.foot = foot;
            this.targets = targets;
            this.fluidAction = fluidAction;
            this.dist2 = dist2;
        }
    }
}
