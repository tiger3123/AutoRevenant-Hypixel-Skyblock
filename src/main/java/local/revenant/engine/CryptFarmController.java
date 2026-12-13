package local.revenant.engine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import local.revenant.combat.IntentArbiter;
import local.revenant.combat.RevenantStateMachine;
import local.revenant.combat.SurvivalController;
import local.revenant.combat.SurvivalController.Item;
import local.revenant.combat.TntDodgeCalculator;
import local.revenant.config.RevenantConfig;
import local.revenant.core.RevenantFightTracker;
import local.revenant.core.RevenantFightTracker.FarmTarget;
import local.revenant.core.RevenantFightTracker.Observation;
import local.revenant.core.RevenantFightTracker.Status;
import local.revenant.core.RevenantFightTracker.ThermoStage;
import local.revenant.core.RevenantFightTracker.TntHazard;
import local.revenant.core.RevenantFightTracker.View;
import local.revenant.core.RevenantFrame;
import local.revenant.core.RevenantFrame.Position;
import local.revenant.core.RevenantItemResolver;
import local.revenant.core.RevenantLabels;
import local.revenant.fabric.CryptGridPathfinder;
import local.revenant.fabric.RevenantHudTelemetry;
import local.revenant.fabric.kinematics.HumanAimEngine;
import local.revenant.fabric.kinematics.StochasticInputEngine;
import local.revenant.gui.ModNotificationHud;
import local.revenant.safety.FailsafeController;
import local.revenant.safety.WatchdogDetector;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.TeamColor;

/**
 * Main client-thread runtime engine for Auto Revenant Slayer (T4 & T5 Atoned Horror).
 * Orchestrates Hub Crypts area verification, quest lifecycle, calm empty-area patrol,
 * Crypt/Golden Ghoul & miniboss farming, pre-spawn alcove exit, T5 TNT kiting,
 * Thermonuclear evacuation, Reaper Armor shift-tap, AOTS weave, Daedalus swap, and failsafes.
 */
public final class CryptFarmController {
    private static final double MAX_WORLD_DISPLACEMENT_SQ = 100.0 * 100.0;
    private static final Pattern ACTION_BAR_HP_PATTERN = Pattern.compile("([0-9][0-9,]*)/([0-9][0-9,]*)❤");
    private static final Pattern ACTION_BAR_MANA_PATTERN = Pattern.compile("([0-9][0-9,]*)/([0-9][0-9,]*)✎");
    private static final Set<String> NON_HUB_ISLAND_TOKENS = Set.of(
            "the end", "void sepulture", "zealot bruiser", "dragon's nest",
            "crimson isle", "catacombs", "dungeon", "the garden", "garden",
            "private island", "your island", "limbo", "crystal hollows",
            "dwarven mines", "the rift", "the park", "the barn",
            "farming islands", "mushroom desert", "spider's den",
            "gold mine", "deep caverns", "jerry's workshop", "backwater bayou",
            "glacite tunnels", "kuudra");

    public enum TargetRole { NONE, FARM_MOB, MINIBOSS, BOSS, LOOT, ESCAPE, PATROL }

    private static CryptFarmController run;

    private final ClientLevel level;
    private final LocalPlayer player;
    private final WatchdogDetector watchdog = new WatchdogDetector();
    private final FailsafeController failsafe = new FailsafeController();
    private final HumanAimEngine aim = new HumanAimEngine();
    private final StochasticInputEngine inputs = new StochasticInputEngine();
    private final SurvivalController survival = new SurvivalController();
    private final RevenantStateMachine combat = new RevenantStateMachine(survival);
    private final RevenantQuestController quest = new RevenantQuestController();
    private final RevenantMenuAutomator slayerMenu = new RevenantMenuAutomator();
    private final IntentArbiter arbiter = new IntentArbiter();
    private final CryptPatrolPlanner patrol = new CryptPatrolPlanner();
    private final Random random = new Random();

    private final ArrayDeque<Long> clickTimestampsMs = new ArrayDeque<>(32);
    private final Map<UUID, Long> unreachableTargetsUntil = new HashMap<>();

    private long tick;
    private long nowMs;
    private Vec3 lastPos;
    private Connection abortConnection;

    // Action-bar derived real Skyblock HP & Mana
    private int actionBarHp = -1;
    private int actionBarMaxHp = -1;
    private long lastActionBarHpTick = -1000L;
    private int actionBarMana = -1;
    private int actionBarMaxMana = -1;
    private long lastActionBarManaTick = -1000L;

    // Movement & input state
    private boolean keyFwd, keyBack, keyLeft, keyRight, keyJump, keySprint, keyShift;
    private long reaperShiftReleaseTick = -1L;
    private long reaperEnrageEndTick = -1L;
    private long lastPowerOrbTick = -10_000L;
    private long lastTeleportTick = -10_000L;
    private long lastFarmFireVeilTick = -10_000L;
    private long lastFarmClearAbilityTick = -10_000L;
    private long lastUseTick = -1L;
    private long lastAttackTick = -1L;

    // Realistic multi-tick hotbar switch sequencer (prevents 0-tick silent packet swaps!)
    private int pendingUseSlot = -1;
    private long pendingUseAtTick = -1L;
    private int pendingRestoreSlot = -1;
    private long pendingRestoreAtTick = -1L;
    private long slotHoldUntilTick = -1L;

    // Navigation & target state
    private UUID currentTargetId;
    private TargetRole currentTargetRole = TargetRole.NONE;
    private String currentTargetLabel = "None";
    private List<BlockPos> activeRoute = List.of();
    private int routeIndex;
    private BlockPos routeGoal;
    private boolean routeIsPatrol;
    private long nextRouteComputeTick;
    private int stuckTicks;
    private Vec3 lastProgressPos;
    private Vec3 lastMoveCheckPos;
    private int snagTicks;
    private int cornerSlideDir;
    private long cornerSlideUntilTick;
    private long directChaseBlockedUntilTick;
    private int bossOrbitDir = -1;
    private Position lastFarmMobPos;
    private long lastFarmMobTick = -10_000L;

    // Smooth critically-damped 2nd-order spring camera target
    private volatile boolean smoothAimActive;
    private volatile float desiredYaw;
    private volatile float desiredPitch;
    private volatile double aimMaxDegPerSec = 420.0;
    private volatile double aimSpringOmega = 12.0;
    private double camVelYaw;
    private double camVelPitch;
    private long lastRenderFrameNs;

    // Batphone / Maddox pending clickable command
    private String pendingBatphoneCommand;
    private long pendingBatphoneAtMs;

    // Defensive idle
    private FailsafeController.Idle idleBehavior;
    private long idleUntilMs;

    // Diagnostics & HUD snapshot
    private String gearNotice = "";
    private Observation lastObservation;
    private RevenantHudTelemetry lastTelemetry;
    private long lastCombatEndTick = -10_000L;

    private CryptFarmController(Minecraft client) {
        this.level = client.level;
        this.player = client.player;
        this.lastPos = client.player != null ? client.player.position() : null;
        this.lastProgressPos = this.lastPos;
        this.abortConnection = (client.player != null && client.player.connection != null)
                ? client.player.connection.getConnection()
                : null;
        this.lastTelemetry = RevenantHudTelemetry.idle(RevenantConfig.getInstance().slayerTier);
    }

    public static boolean isActive() {
        return run != null;
    }

    public static String gearNotice() {
        return run == null ? "" : run.gearNotice;
    }

    public static UUID visualTarget() {
        return run == null ? null : run.currentTargetId;
    }

    public static TargetRole visualTargetRole() {
        return run == null ? TargetRole.NONE : run.currentTargetRole;
    }

    public static List<BlockPos> visualRoute() {
        return run == null ? List.of() : run.activeRoute;
    }

    public static RevenantHudTelemetry hudTelemetry() {
        return run != null ? run.lastTelemetry : RevenantHudTelemetry.idle(RevenantConfig.getInstance().slayerTier);
    }

    public static Observation lastObservation() {
        return run == null ? null : run.lastObservation;
    }

    public static boolean toggle(Minecraft client) {
        if (run != null) {
            stop(client);
            return false;
        }
        return start(client);
    }

    public static boolean start(Minecraft client) {
        if (client == null || client.level == null || client.player == null) return false;
        if (run != null) return true;
        if (!isHubCryptsWorld(client, readSidebarLines(client))) {
            ModNotificationHud.pushToast(ModNotificationHud.Level.WARN,
                    "Hub Crypts Required", "Switch to Hypixel Hub / Graveyard / Crypts first.");
            return false;
        }
        if (AutoSlayerBridge.pauseOtherSlayerOrFarm()) {
            ModNotificationHud.pushToast(ModNotificationHud.Level.INFO,
                    "AutoRevenant Engaged", "Paused autoVoidgloom / AutoFarm to avoid input conflicts.");
        }
        RevenantConfig cfg = RevenantConfig.getInstance();
        cfg.macroEnabled = true;
        CryptFarmController controller = new CryptFarmController(client);
        var report = RevenantGearInspector.inspect(client.player, cfg);
        controller.gearNotice = report.summary(cfg.slayerTier);
        if (!report.missingCore().isEmpty()) {
            ModNotificationHud.pushToast(ModNotificationHud.Level.WARN,
                    "Gear Warning (T" + cfg.slayerTier + ")", controller.gearNotice);
        }
        run = controller;
        return true;
    }

    public static void stop(Minecraft client) {
        CryptFarmController current = run;
        run = null;
        RevenantConfig.getInstance().macroEnabled = false;
        if (current != null) {
            current.clearAllInputs(client);
            current.smoothAimActive = false;
            current.slayerMenu.disarm();
            current.lastFarmMobPos = null;
            current.lastFarmMobTick = -10_000L;
        }
    }

    public static void emergencyAbort(Minecraft client) {
        CryptFarmController current = run;
        if (current != null) {
            long now = System.currentTimeMillis();
            current.failsafe.triggerEmergencyAbort(current.tick, now, current.failsafeActions(client),
                    mapAbortAction(RevenantConfig.getInstance().failsafeAction));
            current.clearAllInputs(client);
            current.smoothAimActive = false;
        }
        stop(client);
        ModNotificationHud.notifyActivation(false, true, "Emergency Abort (Y)");
    }

    public static void onActionBar(Component message) {
        CryptFarmController current = run;
        if (current == null || message == null) return;
        String stripped = ChatFormatting.stripFormatting(message.getString());
        if (stripped == null || stripped.isBlank()) return;
        Matcher hpMatch = ACTION_BAR_HP_PATTERN.matcher(stripped);
        if (hpMatch.find()) {
            try {
                int hp = Integer.parseInt(hpMatch.group(1).replace(",", ""));
                int maxHp = Integer.parseInt(hpMatch.group(2).replace(",", ""));
                if (maxHp > 0 && hp >= 0) {
                    current.actionBarHp = Math.min(hp, maxHp * 2);
                    current.actionBarMaxHp = maxHp;
                    current.lastActionBarHpTick = current.tick;
                }
            } catch (NumberFormatException ignored) { }
        }
        Matcher manaMatch = ACTION_BAR_MANA_PATTERN.matcher(stripped);
        if (manaMatch.find()) {
            try {
                int mana = Integer.parseInt(manaMatch.group(1).replace(",", ""));
                int maxMana = Integer.parseInt(manaMatch.group(2).replace(",", ""));
                if (maxMana > 0 && mana >= 0) {
                    current.actionBarMana = mana;
                    current.actionBarMaxMana = maxMana;
                    current.lastActionBarManaTick = current.tick;
                }
            } catch (NumberFormatException ignored) { }
        }
    }

    public static void onChatMessage(String raw) {
        CryptFarmController current = run;
        if (current == null || raw == null) return;
        current.quest.onChatMessage(raw, current.tick);
    }

    public static void onBatphoneMenuCommand(String command) {
        CryptFarmController current = run;
        if (current == null || command == null || command.isBlank()) return;
        long now = System.currentTimeMillis();
        // Only accept /cb menu callbacks when WE explicitly rang Maddox Batphone / Abiphone!
        if (!current.slayerMenu.isArmed(now)
                && current.quest.state() != RevenantQuestController.State.START_PENDING) {
            return;
        }
        String trimmed = command.startsWith("/") ? command.substring(1).trim() : command.trim();
        if (trimmed.startsWith("cb ")) {
            current.pendingBatphoneCommand = trimmed;
            current.pendingBatphoneAtMs = now;
        }
    }

    /**
     * Hub Crypts world verifier: requires Overworld dimension and rejects known non-Hub islands.
     * Deliberately permits Hub zones ("Coal Mine", "Graveyard", "Crypts", "Village") AND "None"
     * because deep Hub Crypt tunnels display "None" on the Hypixel scoreboard.
     */
    public static boolean isHubCryptsWorld(Minecraft client, List<String> sidebarLines) {
        if (client == null || client.level == null) return false;
        if (client.level.dimension() != Level.OVERWORLD) return false;
        return isHubSidebarAllowed(sidebarLines);
    }

    public static boolean isHubSidebarAllowed(List<String> sidebarLines) {
        if (sidebarLines == null || sidebarLines.isEmpty()) return true;
        for (String raw : sidebarLines) {
            if (raw == null) continue;
            String lower = ChatFormatting.stripFormatting(raw).trim().toLowerCase(Locale.ROOT);
            for (String forbidden : NON_HUB_ISLAND_TOKENS) {
                if (lower.contains(forbidden)) return false;
            }
        }
        return true;
    }

    /** Smooth per-render-frame critically-damped 2nd-order spring camera rotation with mouse GCD quantization. */
    public static void onRenderFrame(Minecraft client) {
        CryptFarmController current = run;
        if (current == null || !current.smoothAimActive || client == null || client.player == null) return;
        if (client.isPaused() || (client.gui != null && client.gui.screen() != null)) return;
        long nowNs = System.nanoTime();
        double dtSec = current.lastRenderFrameNs <= 0L
                ? 0.016
                : Math.clamp((nowNs - current.lastRenderFrameNs) / 1_000_000_000.0, 0.001, 0.04);
        current.lastRenderFrameNs = nowNs;

        float curYaw = client.player.getYRot();
        float curPitch = client.player.getXRot();
        double sens = client.options != null ? client.options.sensitivity().get() : 0.5;
        float gcd = HumanAimEngine.sensitivityGcd(sens);

        double errYaw = HumanAimEngine.wrap(current.desiredYaw - curYaw);
        double errPitch = Math.clamp(current.desiredPitch, -89.0, 89.0) - curPitch;
        if (Math.abs(errYaw) <= gcd * 0.5 && Math.abs(errPitch) <= gcd * 0.5) {
            current.camVelYaw *= 0.5;
            current.camVelPitch *= 0.5;
            return;
        }

        // Critically-damped spring: smooth ease-in, natural peak velocity, zero overshoot whip!
        double omega = current.aimSpringOmega;
        double accYaw = (omega * omega) * errYaw - (2.0 * omega) * current.camVelYaw;
        double accPitch = (omega * omega) * errPitch - (2.0 * omega) * current.camVelPitch;
        current.camVelYaw = Math.clamp(current.camVelYaw + accYaw * dtSec,
                -current.aimMaxDegPerSec, current.aimMaxDegPerSec);
        current.camVelPitch = Math.clamp(current.camVelPitch + accPitch * dtSec,
                -current.aimMaxDegPerSec * 0.65, current.aimMaxDegPerSec * 0.65);

        double stepYaw = current.camVelYaw * dtSec;
        double stepPitch = current.camVelPitch * dtSec;
        if (Math.abs(stepYaw) > Math.abs(errYaw)) stepYaw = errYaw;
        if (Math.abs(stepPitch) > Math.abs(errPitch)) stepPitch = errPitch;

        float qYaw = HumanAimEngine.quantize(stepYaw, sens);
        float qPitch = HumanAimEngine.quantize(stepPitch, sens);
        if (Math.abs(errYaw) > gcd * 0.6 && Math.abs(qYaw) < gcd * 0.5) {
            qYaw = (float) Math.copySign(gcd, errYaw);
        }
        if (Math.abs(errPitch) > gcd * 0.6 && Math.abs(qPitch) < gcd * 0.5) {
            qPitch = (float) Math.copySign(gcd, errPitch);
        }
        float nextYaw = curYaw + qYaw;
        float nextPitch = Math.clamp(curPitch + qPitch, -89.0f, 89.0f);
        client.player.setYRot(nextYaw);
        client.player.setXRot(nextPitch);
        client.player.yHeadRot = nextYaw;
    }

    public static void tick(Minecraft client, Observation observation, RevenantFrame frame, long clientTick) {
        CryptFarmController current = run;
        if (current == null) return;
        if (client == null || client.level == null || client.player == null
                || client.level != current.level || client.player != current.player) {
            stop(client);
            return;
        }
        if (AutoSlayerBridge.isOtherSlayerOrFarmActive()) {
            ModNotificationHud.pushToast(ModNotificationHud.Level.INFO,
                    "AutoRevenant Paused", "Yielded control to autoVoidgloom / AutoFarm.");
            stop(client);
            return;
        }
        current.step(client, observation, frame, clientTick);
    }

    private void step(Minecraft client, Observation observation, RevenantFrame frame, long clientTick) {
        this.tick = clientTick;
        this.nowMs = System.currentTimeMillis();
        this.lastObservation = observation;
        RevenantConfig cfg = RevenantConfig.getInstance();

        // 1. World / Teleport / Dimension safety check
        List<String> sidebarLines = readSidebarLines(client);
        if (!isHubCryptsWorld(client, sidebarLines)) {
            ModNotificationHud.pushToast(ModNotificationHud.Level.WARN,
                    "Left Hub Crypts", "AutoRevenant stopped automatically.");
            stop(client);
            return;
        }
        Vec3 curPos = player.position();
        if (cfg.stopOnWorldTeleport && lastPos != null && curPos.distanceToSqr(lastPos) > MAX_WORLD_DISPLACEMENT_SQ) {
            ModNotificationHud.pushToast(ModNotificationHud.Level.WARN,
                    "Unexpected Teleport", "Large displacement detected; AutoRevenant stopped.");
            stop(client);
            return;
        }
        lastPos = curPos;

        // Release Reaper Armor shift-tap pulse after 2 ticks!
        if (reaperShiftReleaseTick >= 0 && tick >= reaperShiftReleaseTick) {
            keyShift = false;
            reaperShiftReleaseTick = -1L;
        }

        // 2. Watchdog / Staff Failsafe check
        var threat = watchdog.update(tick, toPos(curPos), toPos(player.getEyePosition()),
                collectPlayerSamples(client), collectTabList(client),
                new WatchdogDetector.Options(cfg.watchdogOrbitDetect, cfg.spectatorGazeDetect, cfg.staffTabCheck));
        failsafe.update(threat, tick, nowMs, failsafeActions(client),
                new FailsafeController.Options(mapAbortAction(cfg.failsafeAction), cfg.suspiciousMicroGlance));

        if (failsafe.locked()) {
            clearAllInputs(client);
            smoothAimActive = false;
            updateTelemetry("ABORT", observation);
            return;
        }
        if (!failsafe.allowsCombat(nowMs)) {
            applyDefensiveIdle(client);
            updateTelemetry("SAFE", observation);
            return;
        }

        // 3. Open screen handling (Maddox / Abiphone menu automation vs user GUI pause)
        if (client.gui != null && client.gui.screen() != null) {
            var screen = client.gui.screen();
            if (slayerMenu.isHandling(screen, quest, nowMs) && screen instanceof AbstractContainerScreen<?> cs) {
                clearAllInputs(client);
                smoothAimActive = false;
                if (slayerMenu.isOngoingOnly(cs)) {
                    quest.markActiveFromMenu(tick);
                    slayerMenu.disarm();
                    player.closeContainer();
                } else {
                    slayerMenu.tick(client, cs, cfg.slayerTier, nowMs);
                }
                updateTelemetry("MENU", observation);
                return;
            }
            clearAllInputs(client);
            smoothAimActive = false;
            updateTelemetry("GUI", observation);
            return;
        }

        // Execute pending clickable batphone command (/cb ...) when menu isn't open
        if (pendingBatphoneCommand != null && nowMs - pendingBatphoneAtMs <= 8_000L) {
            String cmd = pendingBatphoneCommand;
            pendingBatphoneCommand = null;
            if (player.connection != null) {
                slayerMenu.arm(nowMs, 15_000L);
                player.connection.sendCommand(cmd);
            }
        }

        // Advance realistic multi-tick hotbar switch -> right-click -> restore sequence.
        processPendingHotbarUse(client);

        // 4. Quest Lifecycle Reconciliation
        var sidebarStatus = RevenantQuestController.parseSidebar(sidebarLines, cfg.slayerTier);
        quest.onSidebar(sidebarStatus, tick);

        View view = observation != null ? observation.view() : null;
        boolean bossTracking = view != null && view.status() == Status.TRACKING && view.boss() != null;
        boolean bossSucceeded = view != null && view.status() == Status.SUCCEEDED;
        boolean pendingBoss = observation != null && observation.pendingBoss();

        // Bulletproof direct fallback: if quest/sidebar says our boss is active (e.g. T5 Atoned Horror)
        // but RevenantFightTracker hasn't locked yet, locate our boss Zombie directly from nearby ArmorStands
        // so we NEVER ignore Atoned Horror and wander off to farm Crypt Ghouls.
        if (!bossTracking && !bossSucceeded
                && (quest.state() == RevenantQuestController.State.BOSS
                        || quest.state() == RevenantQuestController.State.SPAWN_PENDING
                        || sidebarStatus == RevenantQuestController.SidebarStatus.BOSS_READY)) {
            String myName = player.getGameProfile() != null && player.getGameProfile().name() != null
                    ? player.getGameProfile().name()
                    : "";
            Zombie directBoss = findBossEntityDirectFallback(client.level, myName, cfg.slayerTier);
            if (directBoss != null) {
                int detectedTier = cfg.slayerTier;
                View synthView = new View(
                        Status.TRACKING,
                        detectedTier,
                        directBoss.getUUID(),
                        tick,
                        null,
                        RevenantFightTracker.maxHpForTier(detectedTier),
                        null,
                        false,
                        false,
                        ThermoStage.NONE,
                        null,
                        null,
                        null,
                        List.of(),
                        0,
                        0);
                observation = new Observation(synthView, Map.of(), false);
                view = synthView;
                bossTracking = true;
                pendingBoss = false;
            }
        }

        if (bossTracking) {
            lastCombatEndTick = tick;
        }
        if (bossSucceeded) {
            lastFarmMobPos = null;
            lastFarmMobTick = -10_000L;
        }

        boolean autoDispatchAllowed = cfg.autoQuest
                && !client.isPaused()
                && (client.gui == null || client.gui.screen() == null)
                && failsafe.allowsCombat(nowMs)
                && !pendingBoss;
        int postKillGrace = switch (cfg.autoSlayerMode) {
            case HYPIXEL_AUTO_SLAYER -> 160;
            case AUTO_DETECT -> 60;
            case MANUAL_MADDOX -> 0;
        };
        boolean lootDone = quest.state() == RevenantQuestController.State.LOOT && !hasNearbyRareLoot(client, cfg);

        quest.update(tick, bossTracking, bossSucceeded, lootDone,
                () -> dispatchSlayerQuest(client, cfg),
                new RevenantQuestController.Options(cfg.autoQuest, cfg.slayerCommandCooldownTicks,
                        autoDispatchAllowed, postKillGrace));

        // 5. Critical Low-HP Emergency Abort if no healing available
        double hpRatio = healthRatio();
        double manaRatio = manaRatio();
        if (cfg.abortIfNoHealAtLowHp && hpRatio <= 0.18
                && findHotbarSlot(RevenantItemResolver::isWand) < 0
                && findHotbarSlot(RevenantItemResolver::isFlorid) < 0) {
            ModNotificationHud.pushToast(ModNotificationHud.Level.CRITICAL,
                    "Low HP Without Healing", "Stopped AutoRevenant to prevent death.");
            stop(client);
            return;
        }

        // 6. Dispatch active behavioral phase
        if (bossTracking) {
            runBossCombat(client, observation, cfg, hpRatio, manaRatio);
            updateTelemetry("BOSS", observation);
        } else if (pendingBoss || quest.state() == RevenantQuestController.State.SPAWN_PENDING) {
            runPreSpawnPrep(client, frame, cfg, hpRatio);
            updateTelemetry("SPAWN", observation);
        } else if (quest.state() == RevenantQuestController.State.LOOT) {
            runLootPickup(client, cfg);
            updateTelemetry("LOOT", observation);
        } else if (quest.state() == RevenantQuestController.State.START_PENDING
                || (quest.state() == RevenantQuestController.State.QUEST_RECONCILE && cfg.autoQuest
                        && (sidebarStatus == RevenantQuestController.SidebarStatus.NONE
                                || sidebarStatus == RevenantQuestController.SidebarStatus.BOSS_SLAIN))) {
            // Stand calmly ONLY while actively calling Maddox for a confirmed missing/completed quest.
            clearMovementKeys();
            smoothAimActive = false;
            applyKeys(client);
            updateTelemetry("QUEST", observation);
        } else if (cfg.farmCryptMobs) {
            runCryptFarm(client, observation, frame, cfg, hpRatio);
            updateTelemetry("FARM", observation);
        } else {
            clearMovementKeys();
            smoothAimActive = false;
            applyKeys(client);
            updateTelemetry("IDLE", observation);
        }
    }

    // ==================== BOSS COMBAT ====================

    private void runBossCombat(Minecraft client, Observation observation, RevenantConfig cfg,
                               double hpRatio, double manaRatio) {
        patrol.clearRoute();
        routeIsPatrol = false;
        View view = observation.view();
        Entity bossEntity = findEntityByUuid(client.level, view.boss());
        if (bossEntity == null || !bossEntity.isAlive()) {
            clearMovementKeys();
            applyKeys(client);
            return;
        }
        currentTargetId = view.boss();
        currentTargetRole = TargetRole.BOSS;
        currentTargetLabel = (view.tier() >= 5 ? "Atoned Horror T5" : "Revenant Horror T" + view.tier());

        Position playerPos = toPos(player.position());
        Position eyePos = toPos(player.getEyePosition());
        Position bossPos = toPos(bossEntity.position());
        boolean wearingReaper = RevenantItemResolver.isWearingReaperArmor(player);
        boolean hasAots = findHotbarSlot(RevenantItemResolver::isAots) >= 0;
        boolean hasDaedalus = findHotbarSlot(RevenantItemResolver::isDaedalus) >= 0;
        boolean hasKatana = findHotbarSlot(RevenantItemResolver::isKatana) >= 0;

        var ctx = new RevenantStateMachine.Context(
                playerPos, eyePos, bossPos,
                player.getYRot(), player.getXRot(),
                hpRatio, manaRatio, wearingReaper, hasAots, hasDaedalus, hasKatana);

        combat.update(observation, ctx, bossActions(client, bossEntity, view, cfg));
        applyKeys(client);
    }

    private RevenantStateMachine.Actions bossActions(Minecraft client, Entity bossEntity, View view, RevenantConfig cfg) {
        return new RevenantStateMachine.Actions() {
            @Override
            public boolean use(Item item) {
                return useSurvivalOrAbilityItem(client, item, cfg);
            }

            @Override
            public double aim(Position target) {
                return aimAtEntityOrPos(bossEntity, target, 540.0);
            }

            @Override
            public void move(boolean forward, boolean retreat, boolean orbit, boolean jump) {
                keyFwd = forward;
                keyBack = retreat;
                if (orbit) {
                    keyLeft = bossOrbitDir < 0;
                    keyRight = bossOrbitDir > 0;
                } else {
                    keyLeft = false;
                    keyRight = false;
                }
                keySprint = forward && !retreat;
                keyJump = jump || (player.onGround() && forward && isStepUpAhead());
            }

            @Override
            public void orbitDirection(int direction) {
                if (direction != 0) bossOrbitDir = direction < 0 ? -1 : 1;
            }

            @Override
            public void attack(boolean useMagicFindSwap) {
                int slot = resolveBossWeaponSlot(cfg, view.tier(), useMagicFindSwap);
                if (slot < 0) return;
                boolean urgent = combat.state() == RevenantStateMachine.State.THERMONUCLEAR_BURST;
                var click = inputs.combatClick(nowMs, true, urgent);
                if (click.press() && canReachMelee(bossEntity, 4.35)) {
                    performMeleeAttack(client, bossEntity, slot);
                }
            }

            @Override
            public void pathTo(Position target) {
                BlockPos goal = BlockPos.containing(target.x(), target.y(), target.z());
                navigateTo(client, goal, 2, false, null, 0.0, view.tntHazards(), 480.0);
            }

            @Override
            public void evadeThermonuclear(Position blastCenter, double safeDistance) {
                BlockPos escape = CryptGridPathfinder.findOpenEscapeTile(
                        client.level, player.blockPosition(), blastCenter, safeDistance + 1.0, 18);
                if (escape != null) {
                    currentTargetRole = TargetRole.ESCAPE;
                    navigateTo(client, escape, 1, false, blastCenter, safeDistance, view.tntHazards(), 620.0);
                    // Optional single AOTV/AOTE forward warp down an open corridor if still deep inside blast ring.
                    double dBlast = toPos(player.position()).horizontalDistance(blastCenter);
                    if (cfg.useAote && dBlast < safeDistance - 2.0 && tick - lastTeleportTick >= 30L) {
                        int tpSlot = findHotbarSlot(RevenantItemResolver::isTeleport);
                        if (tpSlot >= 0 && isClearEscapeCorridor(client.level, escape)) {
                            aimAtPos(new Position(escape.getX() + 0.5, escape.getY() + 1.2, escape.getZ() + 0.5), 720.0);
                            if (useHotbarSlot(client, tpSlot)) {
                                lastTeleportTick = tick;
                            }
                        }
                    }
                } else {
                    // Direct away-vector fallback
                    double dx = player.getX() - blastCenter.x();
                    double dz = player.getZ() - blastCenter.z();
                    double len = Math.hypot(dx, dz);
                    double ux = len > 1e-4 ? dx / len : 1.0;
                    double uz = len > 1e-4 ? dz / len : 0.0;
                    aimAtPos(new Position(player.getX() + ux * 8.0, player.getY() + 1.2, player.getZ() + uz * 8.0), 620.0);
                    keyFwd = true;
                    keyBack = false;
                    keyLeft = false;
                    keyRight = false;
                    keySprint = true;
                    keyJump = player.onGround() && isStepUpAhead();
                }
            }

            @Override
            public void cancelPath() {
                activeRoute = List.of();
                routeGoal = null;
                routeIndex = 0;
            }

            @Override
            public void pulseReaperEnrageShift() {
                keyShift = true;
                reaperShiftReleaseTick = tick + 2L;
                reaperEnrageEndTick = tick + 120L; // 6s Enrage buff duration
            }

            @Override
            public boolean clearSight(Position target) {
                return hasClearSight(client.level, target);
            }

            @Override
            public boolean bossPathBlocked(Position boss) {
                return !hasClearSight(client.level, new Position(boss.x(), boss.y() + 1.1, boss.z()));
            }

            @Override
            public boolean isStepClear(double dx, double dz) {
                return CryptFarmController.this.isStepClear(client.level, dx, dz);
            }
        };
    }

    // ==================== PRE-SPAWN PREP ====================

    public static Position resolvePreSpawnTarget(Position pendingBossPos, Position lastMobPos,
                                                 long lastMobAgeTicks, Position playerPos, float playerYaw) {
        if (pendingBossPos != null && playerPos != null && playerPos.horizontalDistance(pendingBossPos) <= 24.0) {
            return pendingBossPos;
        }
        if (lastMobPos != null && lastMobAgeTicks >= 0L && lastMobAgeTicks <= 160L
                && playerPos != null && playerPos.horizontalDistance(lastMobPos) <= 18.0) {
            return lastMobPos;
        }
        if (playerPos != null) {
            double rad = Math.toRadians(playerYaw);
            double fx = -Math.sin(rad);
            double fz = Math.cos(rad);
            return new Position(playerPos.x() + fx * 2.4, playerPos.y(), playerPos.z() + fz * 2.4);
        }
        return null;
    }

    private Position findPendingBossBodyPos(RevenantFrame frame) {
        if (frame == null || player == null) return null;
        String myName = player.getGameProfile() != null && player.getGameProfile().name() != null
                ? player.getGameProfile().name()
                : "";
        int tier = RevenantConfig.getInstance().slayerTier;
        Map<UUID, RevenantLabels.Evidence> labels = RevenantLabels.associate(frame);
        Position fallback = null;
        for (RevenantFrame.Body body : frame.bodies()) {
            RevenantLabels.Evidence ev = labels.get(body.id());
            if (ev == null || !ev.matchesTier(tier)) continue;
            if (!myName.isEmpty() && ev.ownedBy(myName)) {
                return body.feet();
            }
            if (fallback == null && (myName.isEmpty() || !ev.contradictsOwner(myName))) {
                fallback = body.feet();
            }
        }
        return fallback;
    }

    private Zombie findMaterializingBossNear(ClientLevel lvl, Position spawnPos, String playerName) {
        if (lvl == null || player == null || spawnPos == null) return null;
        String lowerName = playerName == null ? "" : playerName.toLowerCase(Locale.ROOT);
        List<ArmorStand> spawnStands = new ArrayList<>();
        List<Zombie> candidates = new ArrayList<>();
        for (Entity e : lvl.entitiesForRendering()) {
            if (e == null || !e.isAlive()) continue;
            if (e instanceof ArmorStand stand) {
                Component comp = stand.getCustomName();
                if (comp == null && stand.hasCustomName()) comp = stand.getName();
                if (comp == null) continue;
                String stripped = ChatFormatting.stripFormatting(comp.getString());
                if (stripped != null && stripped.toLowerCase(Locale.ROOT).contains("spawned by")) {
                    spawnStands.add(stand);
                }
            } else if (e instanceof Zombie z) {
                if (looksLikeCryptOrGoldenGhoul(z)) continue;
                double hDist = Math.hypot(z.getX() - spawnPos.x(), z.getZ() - spawnPos.z());
                if (hDist <= 2.6 && Math.abs(z.getY() - spawnPos.y()) <= 2.5) {
                    candidates.add(z);
                }
            }
        }
        Zombie best = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (Zombie z : candidates) {
            boolean ownedByOther = false;
            for (ArmorStand st : spawnStands) {
                double hDist = Math.hypot(st.getX() - z.getX(), st.getZ() - z.getZ());
                double dy = Math.abs(st.getY() - z.getY());
                if (hDist <= 3.2 && dy <= 4.5) {
                    Component comp = st.getCustomName();
                    if (comp == null && st.hasCustomName()) comp = st.getName();
                    String raw = comp == null ? "" : ChatFormatting.stripFormatting(comp.getString());
                    String lower = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
                    if (!lower.isEmpty() && (lowerName.isEmpty() || !lower.contains(lowerName))) {
                        ownedByOther = true;
                        break;
                    }
                }
            }
            if (ownedByOther) continue;
            double d = player.distanceTo(z);
            if (d < bestDist) {
                bestDist = d;
                best = z;
            }
        }
        return best;
    }

    private void runPreSpawnPrep(Minecraft client, RevenantFrame frame, RevenantConfig cfg, double hpRatio) {
        patrol.clearRoute();
        routeIsPatrol = false;
        currentTargetId = null;
        currentTargetRole = TargetRole.ESCAPE;
        currentTargetLabel = "Pre-Melee Spawn";

        int bossSlot = resolveBossWeaponSlot(cfg, cfg.slayerTier, false);
        if (!isHotbarBusy() && bossSlot >= 0 && player.getInventory().getSelectedSlot() != bossSlot) {
            player.getInventory().setSelectedSlot(bossSlot);
            slotHoldUntilTick = tick + 1L;
        }

        // Heal before engaging if HP dropped while finishing Crypt Ghouls.
        boolean needT5ArenaPrep = cfg.slayerTier >= 5
                && (cfg.usePowerOrb || cfg.dodgeTnt
                        || cfg.thermoStrategy != RevenantConfig.ThermoStrategy.FACETANK_MELEE);
        if (!needT5ArenaPrep) {
            if (hpRatio <= cfg.floridHpThreshold || hpRatio <= cfg.farmHealHpThreshold) {
                survival.update(tick, hpRatio, false, false, item -> useSurvivalOrAbilityItem(client, item, cfg));
            }
        } else {
            if (hpRatio <= cfg.wandHpThreshold) {
                survival.update(tick, hpRatio, false, false, item -> useSurvivalOrAbilityItem(client, item, cfg));
            }
            BlockPos feet = player.blockPosition();
            if (CryptGridPathfinder.isAlcoveTile(client.level, feet)) {
                BlockPos openSpot = CryptGridPathfinder.findOpenEscapeTile(
                        client.level, feet, toPos(player.position()), 3.5, 10);
                if (openSpot != null) {
                    navigateTo(client, openSpot, 1, false, null, 0.0, List.of(), 360.0);
                    applyKeys(client);
                    return;
                }
            }
            if (cfg.usePowerOrb && tick - lastPowerOrbTick >= 400L) {
                int orbSlot = findHotbarSlot(RevenantItemResolver::isPowerOrb);
                if (orbSlot >= 0 && useHotbarSlot(client, orbSlot)) {
                    lastPowerOrbTick = tick;
                }
            }
        }

        // Active boss-spawn pre-action: aim at spawn point, close to ~2.2m melee spacing, and pre-swing sword!
        Position spawnPos = resolvePreSpawnTarget(
                findPendingBossBodyPos(frame),
                lastFarmMobPos,
                tick - lastFarmMobTick,
                toPos(player.position()),
                player.getYRot());
        if (spawnPos != null) {
            Position aimTarget = new Position(spawnPos.x(), spawnPos.y() + 1.15, spawnPos.z());
            double horizDist = toPos(player.position()).horizontalDistance(spawnPos);
            if (horizDist > 2.8) {
                if (horizDist <= 10.0
                        && CryptGridPathfinder.hasDirectWalkableLine(client.level, player.position(),
                                new Vec3(spawnPos.x(), spawnPos.y(), spawnPos.z()))) {
                    activeRoute = List.of();
                    routeGoal = null;
                    double angleErr = aimAtPos(aimTarget, 420.0);
                    keyFwd = angleErr < 65.0;
                    keyBack = false;
                    keyLeft = false;
                    keyRight = false;
                    keySprint = keyFwd && horizDist > 4.0;
                    keyJump = player.onGround() && keyFwd && isStepUpAhead();
                    applyCornerSlideIfSnagged(client, false);
                } else {
                    navigateTo(client, BlockPos.containing(spawnPos.x(), spawnPos.y(), spawnPos.z()),
                            2, false, null, 0.0, List.of(), 420.0);
                }
            } else {
                activeRoute = List.of();
                routeGoal = null;
                double angleErr = aimAtPos(aimTarget, 440.0);
                keyFwd = horizDist > 2.45 && angleErr < 55.0;
                keyBack = !keyFwd && horizDist < 1.35;
                keyLeft = false;
                keyRight = false;
                keySprint = false;
                keyJump = false;
            }

            if (horizDist <= 4.1 && !isHotbarBusy() && bossSlot >= 0
                    && player.getInventory().getSelectedSlot() == bossSlot) {
                double angleErrNow = Math.abs(HumanAimEngine.wrap(desiredYaw - player.getYRot()));
                if (angleErrNow < 45.0) {
                    var click = inputs.combatClick(nowMs, true, true);
                    if (click.press()) {
                        String myName = player.getGameProfile() != null && player.getGameProfile().name() != null
                                ? player.getGameProfile().name()
                                : "";
                        Zombie spawningBoss = findMaterializingBossNear(client.level, spawnPos, myName);
                        if (spawningBoss != null && canReachMelee(spawningBoss, 4.35)) {
                            performMeleeAttack(client, spawningBoss, bossSlot);
                        } else if (tick != lastAttackTick && tick != lastUseTick) {
                            arbiter.commit(List.of(IntentArbiter.Intent.of(IntentArbiter.Priority.COMBAT_OFFENSE,
                                    "preSpawnSwing", () -> {
                                        player.swing(InteractionHand.MAIN_HAND);
                                        lastAttackTick = tick;
                                        recordClickTimestamp();
                                    })));
                        }
                    }
                }
            }
        } else {
            clearMovementKeys();
            smoothAimActive = false;
        }
        applyKeys(client);
    }

    // ==================== CRYPT FARMING & CALM PATROL ====================

    private void runCryptFarm(Minecraft client, Observation observation, RevenantFrame frame,
                              RevenantConfig cfg, double hpRatio) {
        if (hpRatio <= cfg.farmHealHpThreshold) {
            survival.update(tick, hpRatio, false, false, item -> useSurvivalOrAbilityItem(client, item, cfg));
        }

        Map<UUID, FarmTarget> farmTargets = observation != null ? observation.farmTargets() : Map.of();
        Set<UUID> namedBosses = frame != null ? RevenantFightTracker.namedRevenants(frame) : Set.of();

        Entity bestMob = selectBestFarmMob(client, farmTargets, namedBosses, cfg);
        if (bestMob != null) {
            patrol.clearRoute();
            routeIsPatrol = false;
            FarmTarget kind = farmTargets.get(bestMob.getUUID());
            boolean isMini = kind != null && kind.isMiniboss();
            currentTargetId = bestMob.getUUID();
            currentTargetRole = isMini ? TargetRole.MINIBOSS : TargetRole.FARM_MOB;
            currentTargetLabel = kind != null ? kind.name().replace('_', ' ') : "Crypt Ghoul";

            double dist = player.position().distanceTo(bestMob.position());
            if (dist <= 12.0) {
                lastFarmMobPos = toPos(bestMob.position());
                lastFarmMobTick = tick;
            }
            boolean los = hasClearSight(client.level, new Position(bestMob.getX(), bestMob.getY() + 1.1, bestMob.getZ()));
            boolean meleeReach = canReachMelee(bestMob, 4.35) && los;

            // Optional ranged clear weave (Bouquet of Lies / Flower of Truth) while closing from 4.8..10.5m
            if (!isMini && !meleeReach && los && dist >= 4.8 && dist <= 10.5
                    && manaRatio() >= 0.45 && tick - lastFarmClearAbilityTick >= 22L) {
                int clearSlot = findHotbarSlot(RevenantItemResolver::isClearWeapon);
                if (clearSlot >= 0) {
                    aimAtEntityOrPos(bestMob, toPos(bestMob.position()), 380.0, 11.5);
                    if (useHotbarSlot(client, clearSlot)) {
                        lastFarmClearAbilityTick = tick;
                    }
                }
            }

            // Miniboss DPS accelerator: Fire Veil Wand (never Soulcry, which is Enderman-only!).
            if (isMini && meleeReach && cfg.useFireVeilOnT4 && manaRatio() >= 0.35 && tick - lastFarmFireVeilTick >= 104L) {
                int fvSlot = findHotbarSlot(RevenantItemResolver::isFireVeil);
                if (fvSlot >= 0 && useHotbarSlot(client, fvSlot)) {
                    lastFarmFireVeilTick = tick;
                }
            }

            if (meleeReach) {
                // Attack immediately on the run without braking early!
                activeRoute = List.of();
                routeGoal = null;
                double angleErr = aimAtEntityOrPos(bestMob, toPos(bestMob.position()), 420.0, 12.5);
                keyFwd = dist > 2.15 && angleErr < 65.0;
                keyBack = dist < 1.15;
                keyLeft = false;
                keyRight = false;
                keySprint = keyFwd;
                keyJump = player.onGround() && keyFwd && isStepUpAhead();

                int weaponSlot = resolveFarmWeaponSlot(cfg, isMini);
                if (weaponSlot >= 0) {
                    var click = inputs.combatClick(nowMs, true, isMini);
                    if (click.press()) {
                        performMeleeAttack(client, bestMob, weaponSlot);
                    }
                }
            } else if (dist <= 12.0 && tick >= directChaseBlockedUntilTick
                    && CryptGridPathfinder.hasDirectWalkableLine(client.level, player.position(), bestMob.position())) {
                // Smooth direct human sprint-chase down open hallway (with full shoulder clearance!)
                activeRoute = List.of();
                routeGoal = null;
                double angleErr = aimAtEntityOrPos(bestMob, toPos(bestMob.position()), 340.0, 10.0);
                keyFwd = angleErr < 70.0;
                keyBack = false;
                keyLeft = false;
                keyRight = false;
                keySprint = keyFwd && angleErr < 45.0;
                keyJump = player.onGround() && keyFwd && isStepUpAhead();
                applyCornerSlideIfSnagged(client, false);
            } else {
                BlockPos goal = bestMob.blockPosition();
                boolean routed = navigateTo(client, goal, 2, false, null, 0.0, List.of(), 340.0);
                if (!routed) {
                    unreachableTargetsUntil.put(bestMob.getUUID(), tick + 80L);
                }
            }
            applyKeys(client);
            return;
        }

        // No mobs nearby -> Calm V39-style patrol (strictly zero A/D/S strafing, relaxed yaw rate)
        currentTargetId = null;
        if (!cfg.patrolWhenEmpty) {
            currentTargetRole = TargetRole.NONE;
            currentTargetLabel = "Waiting for spawns";
            clearMovementKeys();
            smoothAimActive = false;
            applyKeys(client);
            return;
        }

        List<BlockPos> patrolRoute = patrol.update(client.level, player.blockPosition(), player.getYRot(), tick);
        if (patrolRoute.isEmpty()) {
            // Stand calmly during cooldown / no open corridor — zero head shake or strafing!
            currentTargetRole = TargetRole.NONE;
            currentTargetLabel = "Patrol Pause";
            activeRoute = List.of();
            routeGoal = null;
            clearMovementKeys();
            smoothAimActive = false;
            applyKeys(client);
            return;
        }

        currentTargetRole = TargetRole.PATROL;
        currentTargetLabel = "Crypt Patrol";
        if (!patrolRoute.equals(activeRoute)) {
            activeRoute = patrolRoute;
            routeGoal = patrolRoute.getLast();
            routeIndex = patrolRoute.size() > 1 ? 1 : 0;
            routeIsPatrol = true;
            stuckTicks = 0;
        }
        steerAlongActiveRoute(client, true, 240.0);
        applyKeys(client);
    }

    private Entity selectBestFarmMob(Minecraft client, Map<UUID, FarmTarget> farmTargets,
                                     Set<UUID> namedBosses, RevenantConfig cfg) {
        if (farmTargets == null || farmTargets.isEmpty()) return null;
        Entity best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        double maxRange = cfg.maxTargetRange;

        for (var entry : farmTargets.entrySet()) {
            UUID id = entry.getKey();
            if (namedBosses.contains(id)) continue;
            Long blockedUntil = unreachableTargetsUntil.get(id);
            if (blockedUntil != null && tick < blockedUntil) continue;

            FarmTarget kind = entry.getValue();
            if (kind.isMiniboss() && !cfg.targetMinibosses) continue;
            if (!matchesAreaMode(kind, cfg.cryptAreaMode)) continue;

            Entity entity = findEntityByUuid(client.level, id);
            if (!(entity instanceof Zombie) || !entity.isAlive()) continue;
            double dist = player.position().distanceTo(entity.position());
            double dy = Math.abs(entity.getY() - player.getY());
            if (dist > maxRange || dy > 10.0) continue;

            double score = 100.0 - dist * 2.2 - dy * 3.5;
            if (kind.isMiniboss()) {
                score += switch (kind) {
                    case ATONED_REVENANT -> 140.0;
                    case ATONED_CHAMPION -> 125.0;
                    case DEFORMED_REVENANT -> 115.0;
                    case REVENANT_CHAMPION -> 100.0;
                    case REVENANT_SYCOPHANT -> 85.0;
                    default -> 0.0;
                };
            } else if (kind == FarmTarget.GOLDEN_GHOUL
                    && cfg.cryptAreaMode == RevenantConfig.CryptAreaMode.GOLDEN_GHOUL_ROOM) {
                score += 35.0;
            }
            if (hasClearSight(client.level, new Position(entity.getX(), entity.getY() + 1.0, entity.getZ()))) {
                score += 18.0;
            }
            if (score > bestScore) {
                bestScore = score;
                best = entity;
            }
        }
        return best;
    }

    private static boolean matchesAreaMode(FarmTarget kind, RevenantConfig.CryptAreaMode mode) {
        if (kind.isMiniboss()) return true;
        return switch (mode) {
            case CRYPTS_ALL, GOLDEN_GHOUL_ROOM -> kind == FarmTarget.CRYPT_GHOUL || kind == FarmTarget.GOLDEN_GHOUL;
            case CRYPT_GHOULS_ONLY -> kind == FarmTarget.CRYPT_GHOUL;
            case GRAVEYARD_SURFACE -> kind == FarmTarget.CRYPT_GHOUL || kind == FarmTarget.GOLDEN_GHOUL
                    || kind == FarmTarget.ZOMBIE;
        };
    }

    // ==================== LOOT PICKUP ====================

    private void runLootPickup(Minecraft client, RevenantConfig cfg) {
        if (!cfg.autoLoot) {
            clearMovementKeys();
            smoothAimActive = false;
            applyKeys(client);
            return;
        }
        ItemEntity rare = findNearestRareLoot(client, cfg);
        if (rare == null) {
            currentTargetId = null;
            currentTargetRole = TargetRole.NONE;
            currentTargetLabel = "Loot Complete";
            clearMovementKeys();
            smoothAimActive = false;
            applyKeys(client);
            return;
        }
        quest.noteRareLootActive();
        currentTargetId = rare.getUUID();
        currentTargetRole = TargetRole.LOOT;
        currentTargetLabel = "Rare Drop";
        navigateTo(client, rare.blockPosition(), 1, false, null, 0.0, List.of(), 360.0);
        applyKeys(client);
    }

    private boolean hasNearbyRareLoot(Minecraft client, RevenantConfig cfg) {
        return cfg.autoLoot && findNearestRareLoot(client, cfg) != null;
    }

    private ItemEntity findNearestRareLoot(Minecraft client, RevenantConfig cfg) {
        if (client == null || client.level == null || player == null) return null;
        ItemEntity best = null;
        double bestDist = cfg.lootRadius;
        for (Entity entity : client.level.entitiesForRendering()) {
            if (!(entity instanceof ItemEntity item) || !item.isAlive()) continue;
            if (!RevenantItemResolver.isRareZombieDrop(item.getItem())) continue;
            double d = player.position().distanceTo(item.position());
            if (d <= bestDist) {
                bestDist = d;
                best = item;
            }
        }
        return best;
    }

    // ==================== NAVIGATION & ROUTE STEERING ====================

    private boolean navigateTo(Minecraft client, BlockPos goal, int goalRadius, boolean patrolMode,
                               Position avoidBlastCenter, double avoidRadius, List<TntHazard> hazards,
                               double maxYawRate) {
        if (goal == null) return false;
        // Direct open-corridor sprint bypass: skip A* completely when target is in direct shoulder-clear sight!
        if (!patrolMode && tick >= directChaseBlockedUntilTick
                && avoidBlastCenter == null && (hazards == null || hazards.isEmpty())) {
            Vec3 goalVec = Vec3.atBottomCenterOf(goal);
            if (player.position().distanceTo(goalVec) <= 12.0
                    && CryptGridPathfinder.hasDirectWalkableLine(client.level, player.position(), goalVec)) {
                activeRoute = List.of();
                routeGoal = null;
                double angleErr = aimWalkingTarget(new Position(goalVec.x, goalVec.y + 1.50, goalVec.z), maxYawRate, 10.0);
                keyFwd = Math.abs(angleErr) < 75.0;
                keyBack = false;
                keyLeft = false;
                keyRight = false;
                keySprint = keyFwd && Math.abs(angleErr) < 48.0;
                keyJump = player.onGround() && keyFwd && isStepUpAhead();
                applyCornerSlideIfSnagged(client, false);
                return true;
            }
        }

        boolean offPath = false;
        if (!activeRoute.isEmpty() && routeIndex < activeRoute.size()) {
            BlockPos curWp = activeRoute.get(routeIndex);
            BlockPos prevWp = routeIndex > 0 ? activeRoute.get(routeIndex - 1) : curWp;
            double dCur = Math.hypot(player.getX() - (curWp.getX() + 0.5), player.getZ() - (curWp.getZ() + 0.5));
            double dPrev = Math.hypot(player.getX() - (prevWp.getX() + 0.5), player.getZ() - (prevWp.getZ() + 0.5));
            double segLen = Math.hypot(curWp.getX() - prevWp.getX(), curWp.getZ() - prevWp.getZ());
            offPath = dCur > segLen + 3.2 && dPrev > 3.2;
        }
        boolean goalMoved = routeGoal == null || routeGoal.distSqr(goal) > (avoidBlastCenter != null ? 4.0 : 9.0);
        boolean needRecompute = activeRoute.isEmpty()
                || goalMoved
                || offPath
                || (avoidBlastCenter != null && tick >= nextRouteComputeTick);
        if (needRecompute) {
            List<BlockPos> found = CryptGridPathfinder.findPath(
                    client.level, player.blockPosition(), goal, goalRadius, 650, true,
                    avoidBlastCenter, avoidRadius, avoidBlastCenter != null ? 24.0 : 0.0, hazards);
            if (found.size() < 2) {
                activeRoute = List.of();
                routeGoal = null;
                clearMovementKeys();
                return false;
            }
            // Collapse grid zigzags into clean straight corner waypoints!
            List<BlockPos> smoothed = (avoidBlastCenter == null && (hazards == null || hazards.isEmpty()))
                    ? CryptGridPathfinder.smoothPath(client.level, found)
                    : found;
            activeRoute = smoothed;
            routeGoal = goal;
            routeIndex = smoothed.size() > 1 ? 1 : 0;
            routeIsPatrol = patrolMode;
            nextRouteComputeTick = tick + (avoidBlastCenter != null ? 8L : 30L);
        }
        steerAlongActiveRoute(client, patrolMode, maxYawRate);
        return true;
    }

    /**
     * Smooth human corner-waypoint route steering with natural eye-level horizon pitch.
     * In patrol mode (V39 guarantee): strictly ZERO A/D/S strafing and relaxed turning.
     */
    private void steerAlongActiveRoute(Minecraft client, boolean patrolMode, double maxYawRate) {
        if (activeRoute.isEmpty()) {
            clearMovementKeys();
            return;
        }
        if (routeIndex >= activeRoute.size()) {
            routeIndex = activeRoute.size() - 1;
        }
        // Smoothly advance to the next corner waypoint when approaching within 1.75m (human corner cutting)
        // or if the next corner is already directly walkable!
        while (routeIndex < activeRoute.size() - 1) {
            BlockPos wp = activeRoute.get(routeIndex);
            double dWp = Math.hypot(player.getX() - (wp.getX() + 0.5), player.getZ() - (wp.getZ() + 0.5));
            BlockPos nextWp = activeRoute.get(routeIndex + 1);
            boolean canCutCorner = dWp <= 1.85
                    || (dWp <= 3.2 && CryptGridPathfinder.hasDirectWalkableLine(
                            client.level, player.position(), Vec3.atBottomCenterOf(nextWp)));
            if (canCutCorner) {
                routeIndex++;
            } else {
                break;
            }
        }

        BlockPos wp = activeRoute.get(routeIndex);
        double wpX = wp.getX() + 0.5;
        double wpY = wp.getY() + 1.55;
        double wpZ = wp.getZ() + 0.5;

        double angleErr = aimWalkingTarget(
                new Position(wpX, wpY, wpZ),
                patrolMode ? 220.0 : maxYawRate,
                patrolMode ? 7.5 : 10.0);
        boolean movingForward = Math.abs(angleErr) < (patrolMode ? 65.0 : 85.0);
        keyFwd = movingForward;
        keyBack = false;
        keyLeft = false;   // Strictly zero patrol strafing!
        keyRight = false;  // Strictly zero patrol strafing!
        keySprint = movingForward && Math.abs(angleErr) < 48.0;
        keyJump = player.onGround() && movingForward && isStepUpAhead();
        applyCornerSlideIfSnagged(client, patrolMode);

        // Track stuck progression
        if (lastProgressPos != null && player.position().distanceToSqr(lastProgressPos) < 0.04) {
            stuckTicks++;
            if (stuckTicks >= 16) {
                if (patrolMode) {
                    patrol.noteRouteBlocked(tick);
                }
                directChaseBlockedUntilTick = tick + 35L;
                activeRoute = List.of();
                routeGoal = null;
                stuckTicks = 0;
            }
        } else {
            lastProgressPos = player.position();
            stuckTicks = 0;
        }
    }

    /**
     * Instant human-like corner-slide recovery when walking forward and snagging a shoulder on a block corner.
     * Triggers ONLY on actual physical collision (never in open corridors, preserving calm V39 patrol).
     */
    private void applyCornerSlideIfSnagged(Minecraft client, boolean patrolMode) {
        Vec3 cur = player.position();
        double movedHoriz = lastMoveCheckPos == null ? 1.0
                : Math.hypot(cur.x - lastMoveCheckPos.x, cur.z - lastMoveCheckPos.z);
        lastMoveCheckPos = cur;

        boolean collided = keyFwd && (player.horizontalCollision || movedHoriz < 0.045);
        if (collided) {
            snagTicks++;
            int slide = CryptGridPathfinder.detectCornerSlideDirection(client.level, cur, player.getYRot());
            if (slide != 0) {
                cornerSlideDir = slide;
                cornerSlideUntilTick = tick + 6L;
            } else if (snagTicks >= 4 && !keyJump && player.onGround() && isStepUpAhead()) {
                keyJump = true;
            }
            if (snagTicks >= 10) {
                // Force A* reroute around the obstacle rather than grinding against it.
                directChaseBlockedUntilTick = tick + 35L;
                if (patrolMode) {
                    patrol.noteRouteBlocked(tick);
                }
                activeRoute = List.of();
                routeGoal = null;
                snagTicks = 0;
            }
        } else {
            snagTicks = 0;
        }

        if (keyFwd && tick < cornerSlideUntilTick && cornerSlideDir != 0) {
            keyLeft = cornerSlideDir < 0;
            keyRight = cornerSlideDir > 0;
        }
    }

    // ==================== QUEST DISPATCH ====================

    private boolean dispatchSlayerQuest(Minecraft client, RevenantConfig cfg) {
        if (!cfg.autoQuest || player == null || player.connection == null) return false;
        if (client.isPaused() || (client.gui != null && client.gui.screen() != null)) return false;

        // Re-check live sidebar right before calling: if Auto-Slayer already started a quest, do NOT call!
        var liveStatus = RevenantQuestController.parseSidebar(readSidebarLines(client), cfg.slayerTier);
        if (liveStatus == RevenantQuestController.SidebarStatus.FARMING_REVENANT
                || liveStatus == RevenantQuestController.SidebarStatus.BOSS_READY) {
            quest.markActiveFromMenu(tick);
            return false;
        }

        int abiphoneSlot = findHotbarSlot(RevenantItemResolver::isAbiphone);
        int batphoneSlot = findHotbarSlot(RevenantItemResolver::isBatphone);
        RevenantConfig.QuestMethod method = cfg.questMethod == null
                ? RevenantConfig.QuestMethod.AUTO_COOKIE_OR_BATPHONE
                : cfg.questMethod;

        boolean dispatched = switch (method) {
            case SLAYER_COMMAND_ONLY -> {
                slayerMenu.arm(nowMs, 15_000L);
                player.connection.sendCommand("call slayer");
                yield true;
            }
            case CALL_MADDOX_CMD -> {
                slayerMenu.arm(nowMs, 15_000L);
                player.connection.sendCommand("call maddox");
                yield true;
            }
            case ABIPHONE_GUI -> {
                if (abiphoneSlot >= 0) {
                    slayerMenu.arm(nowMs, 15_000L);
                    yield useHotbarSlot(client, abiphoneSlot);
                }
                if (quest.needsBatphone() && batphoneSlot >= 0) {
                    slayerMenu.arm(nowMs, 15_000L);
                    yield useHotbarSlot(client, batphoneSlot);
                }
                slayerMenu.arm(nowMs, 15_000L);
                player.connection.sendCommand("call slayer");
                yield true;
            }
            case BATPHONE_ONLY -> {
                if (batphoneSlot >= 0) {
                    slayerMenu.arm(nowMs, 15_000L);
                    yield useHotbarSlot(client, batphoneSlot);
                }
                yield false;
            }
            case AUTO_COOKIE_OR_BATPHONE -> {
                if (!quest.needsBatphone()) {
                    if (abiphoneSlot >= 0) {
                        slayerMenu.arm(nowMs, 15_000L);
                        yield useHotbarSlot(client, abiphoneSlot);
                    }
                    slayerMenu.arm(nowMs, 15_000L);
                    player.connection.sendCommand("call slayer");
                    yield true;
                }
                if (batphoneSlot >= 0) {
                    slayerMenu.arm(nowMs, 15_000L);
                    yield useHotbarSlot(client, batphoneSlot);
                }
                slayerMenu.arm(nowMs, 15_000L);
                player.connection.sendCommand("call slayer");
                yield true;
            }
        };
        if (dispatched) {
            activeRoute = List.of();
            routeGoal = null;
            clearMovementKeys();
            applyKeys(client);
        }
        return dispatched;
    }

    // ==================== ITEMS, WEAPONS & ACTIONS ====================

    private int resolveBossWeaponSlot(RevenantConfig cfg, int tier, boolean magicFindSwap) {
        if (magicFindSwap) {
            int daed = findHotbarSlot(RevenantItemResolver::isDaedalus);
            if (daed >= 0) return daed;
        }
        if (cfg.bossWeaponSlot >= 1 && cfg.bossWeaponSlot <= 9) {
            int configured = cfg.bossWeaponSlot - 1;
            ItemStack s = player.getInventory().getItem(configured);
            // Hard safety: never swing a magic-only weapon on T5 Atoned Horror!
            if (tier < 5 || !RevenantItemResolver.isMagicOnlyWeapon(s)) {
                return configured;
            }
        }
        int bestSlot = -1;
        int bestPriority = 0;
        Inventory inv = player.getInventory();
        for (int s = 0; s < 9; s++) {
            ItemStack stack = inv.getItem(s);
            if (stack == null || stack.isEmpty()) continue;
            if (tier >= 5 && RevenantItemResolver.isMagicOnlyWeapon(stack)) continue;
            int p = RevenantItemResolver.slayerSwordPriority(stack);
            if (p > bestPriority) {
                bestPriority = p;
                bestSlot = s;
            }
        }
        if (bestSlot >= 0) return bestSlot;
        // Safety fallback: never refuse to swing if player is holding a non-utility item!
        int cur = inv.getSelectedSlot();
        if (cur >= 0 && cur < 9) {
            ItemStack held = inv.getItem(cur);
            if (held != null && !held.isEmpty() && !RevenantItemResolver.isUtilityNonWeapon(held)
                    && (tier < 5 || !RevenantItemResolver.isMagicOnlyWeapon(held))) {
                return cur;
            }
        }
        return -1;
    }

    private int resolveFarmWeaponSlot(RevenantConfig cfg, boolean isMiniboss) {
        if (!isMiniboss && cfg.farmWeaponSlot >= 1 && cfg.farmWeaponSlot <= 9) {
            return cfg.farmWeaponSlot - 1;
        }
        return resolveBossWeaponSlot(cfg, cfg.slayerTier, false);
    }

    private boolean useSurvivalOrAbilityItem(Minecraft client, Item item, RevenantConfig cfg) {
        if (tick == lastUseTick) return false;
        int slot = switch (item) {
            case WAND -> findHotbarSlot(RevenantItemResolver::isWand);
            case FLORID -> findHotbarSlot(RevenantItemResolver::isFlorid);
            case POWER_ORB -> findHotbarSlot(RevenantItemResolver::isPowerOrb);
            case WITHER_CLOAK -> findHotbarSlot(RevenantItemResolver::isWitherCloak);
            case FIRE_VEIL -> findHotbarSlot(RevenantItemResolver::isFireVeil);
            case AOTS_THROW -> findHotbarSlot(RevenantItemResolver::isAots);
            case SLAYER_SWORD -> resolveBossWeaponSlot(cfg, cfg.slayerTier, false);
            case CLEAR_WEAPON -> findHotbarSlot(RevenantItemResolver::isClearWeapon);
            case DAEDALUS -> findHotbarSlot(RevenantItemResolver::isDaedalus);
            case TELEPORT -> findHotbarSlot(RevenantItemResolver::isTeleport);
        };
        if (slot < 0) return false;
        boolean keepSelected = (item == Item.AOTS_THROW);
        boolean ok = keepSelected ? useHotbarSlotKeepSelected(client, slot) : useHotbarSlot(client, slot);
        if (ok && item == Item.POWER_ORB) {
            lastPowerOrbTick = tick;
        }
        return ok;
    }

    private boolean isHotbarBusy() {
        return pendingUseSlot >= 0 || tick < slotHoldUntilTick;
    }

    private void clearPendingHotbarUse() {
        pendingUseSlot = -1;
        pendingUseAtTick = -1L;
        pendingRestoreSlot = -1;
        pendingRestoreAtTick = -1L;
        slotHoldUntilTick = -1L;
    }

    private void processPendingHotbarUse(Minecraft client) {
        if (client == null || client.gameMode == null || player == null) return;
        if (pendingUseSlot >= 0 && tick >= pendingUseAtTick) {
            int slotToUse = pendingUseSlot;
            pendingUseSlot = -1;
            pendingUseAtTick = -1L;
            arbiter.commit(List.of(IntentArbiter.Intent.of(IntentArbiter.Priority.SURVIVAL_DEFENSE, "useItem", () -> {
                if (player.getInventory().getSelectedSlot() != slotToUse) {
                    player.getInventory().setSelectedSlot(slotToUse);
                }
                client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
                if (player.isUsingItem()) {
                    client.gameMode.releaseUsingItem(player);
                    if (player.isUsingItem()) {
                        player.stopUsingItem();
                    }
                }
                player.swing(InteractionHand.MAIN_HAND);
                lastUseTick = tick;
            })));
            if (pendingRestoreSlot >= 0) {
                pendingRestoreAtTick = tick + 1L;
            }
            slotHoldUntilTick = Math.max(slotHoldUntilTick, tick + 1L);
            return;
        }
        if (pendingUseSlot < 0 && pendingRestoreSlot >= 0 && tick >= pendingRestoreAtTick) {
            int restore = pendingRestoreSlot;
            pendingRestoreSlot = -1;
            pendingRestoreAtTick = -1L;
            if (restore >= 0 && restore <= 8 && player.getInventory().getSelectedSlot() != restore) {
                player.getInventory().setSelectedSlot(restore);
            }
        }
    }

    private boolean useHotbarSlot(Minecraft client, int slot) {
        return useHotbarSlotInternal(client, slot, true);
    }

    private boolean useHotbarSlotKeepSelected(Minecraft client, int slot) {
        return useHotbarSlotInternal(client, slot, false);
    }

    private boolean useHotbarSlotInternal(Minecraft client, int slot, boolean restorePrevious) {
        if (client == null || client.gameMode == null || player == null || slot < 0 || slot > 8) return false;
        if (tick == lastUseTick || isHotbarBusy()) return false;
        int previous = player.getInventory().getSelectedSlot();
        if (previous == slot) {
            // Already visibly holding this item -> right-click cleanly and hold slot for 1 tick (no silent restore).
            arbiter.commit(List.of(IntentArbiter.Intent.of(IntentArbiter.Priority.SURVIVAL_DEFENSE, "useItem", () -> {
                client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
                if (player.isUsingItem()) {
                    client.gameMode.releaseUsingItem(player);
                    if (player.isUsingItem()) {
                        player.stopUsingItem();
                    }
                }
                player.swing(InteractionHand.MAIN_HAND);
                lastUseTick = tick;
            })));
            if (tick == lastUseTick) {
                slotHoldUntilTick = tick + 1L;
                return true;
            }
            return false;
        }
        // Realistic human-like multi-tick sequence:
        // Tick t: visibly switch hotbar to item (gameMode.tick() syncs ServerboundSetCarriedItemPacket)
        // Tick t+1 (+50ms): right-click & swing while visibly holding the item
        // Tick t+2 (+100ms): visibly switch hotbar back to previous weapon
        arbiter.commit(List.of(IntentArbiter.Intent.of(IntentArbiter.Priority.SURVIVAL_DEFENSE, "switchItem", () -> {
            player.getInventory().setSelectedSlot(slot);
            pendingUseSlot = slot;
            pendingUseAtTick = tick + 1L;
            pendingRestoreSlot = (restorePrevious && previous >= 0 && previous <= 8) ? previous : -1;
            pendingRestoreAtTick = -1L;
            slotHoldUntilTick = tick + 2L;
            lastUseTick = tick;
        })));
        return tick == lastUseTick;
    }

    private void performMeleeAttack(Minecraft client, Entity targetEntity, int slot) {
        if (client == null || client.gameMode == null || player == null || targetEntity == null) return;
        if (tick == lastAttackTick || tick == lastUseTick || isHotbarBusy()) return;
        // If switching to a different weapon slot (e.g. Daedalus swap), switch visibly first and attack on next tick.
        if (slot >= 0 && slot <= 8 && player.getInventory().getSelectedSlot() != slot) {
            player.getInventory().setSelectedSlot(slot);
            slotHoldUntilTick = tick + 1L;
            return;
        }
        arbiter.commit(List.of(IntentArbiter.Intent.of(IntentArbiter.Priority.COMBAT_OFFENSE, "attack", () -> {
            client.gameMode.attack(player, targetEntity);
            player.swing(InteractionHand.MAIN_HAND);
            lastAttackTick = tick;
            recordClickTimestamp();
        })));
    }

    private int findHotbarSlot(java.util.function.Predicate<ItemStack> matcher) {
        if (player == null) return -1;
        Inventory inv = player.getInventory();
        for (int s = 0; s < 9; s++) {
            ItemStack stack = inv.getItem(s);
            if (stack != null && !stack.isEmpty() && matcher.test(stack)) return s;
        }
        return -1;
    }

    // ==================== AIM, GEOMETRY & SENSORS ====================

    private double aimAtEntityOrPos(Entity entity, Position fallback, double maxRate) {
        return aimAtEntityOrPos(entity, fallback, maxRate, 13.0);
    }

    private double aimAtEntityOrPos(Entity entity, Position fallback, double maxRate, double springOmega) {
        if (entity != null) {
            var off = aim.organicOffset(entity.getUUID(), nowMs, entity.getBbWidth(), entity.getBbHeight());
            return aimAtPosInternal(new Position(
                    entity.getX() + off.dx(),
                    entity.getY() + off.dy(),
                    entity.getZ() + off.dz()), maxRate, springOmega, false);
        }
        return aimAtPosInternal(fallback, maxRate, springOmega, false);
    }

    private double aimWalkingTarget(Position target, double maxRate, double springOmega) {
        return aimAtPosInternal(target, maxRate, springOmega, true);
    }

    private double aimAtPos(Position target, double maxRate) {
        return aimAtPosInternal(target, maxRate, 12.0, false);
    }

    private double aimAtPosInternal(Position target, double maxRate, double springOmega, boolean clampWalkHorizon) {
        Vec3 eye = player.getEyePosition();
        double dx = target.x() - eye.x;
        double dy = target.y() - eye.y;
        double dz = target.z() - eye.z;
        double horiz = Math.hypot(dx, dz);
        float tYaw = (float) (Math.toDegrees(Math.atan2(-dx, dz)));
        double rawPitch = -Math.toDegrees(Math.atan2(dy, Math.max(1e-4, horiz)));
        float tPitch = clampWalkHorizon
                ? (float) Math.clamp(rawPitch, -14.0, 16.0)
                : (float) Math.clamp(rawPitch, -85.0, 85.0);
        this.desiredYaw = tYaw;
        this.desiredPitch = tPitch;
        double speedMult = Math.clamp(RevenantConfig.getInstance().aimSpeedMultiplier, 0.4, 2.5);
        this.aimMaxDegPerSec = maxRate * speedMult;
        this.aimSpringOmega = springOmega * Math.sqrt(speedMult);
        this.smoothAimActive = true;
        return Math.abs(HumanAimEngine.wrap(tYaw - player.getYRot()));
    }

    private boolean canReachMelee(Entity entity, double maxRange) {
        if (entity == null || player == null) return false;
        return player.getEyePosition().distanceTo(entity.position().add(0, entity.getBbHeight() * 0.5, 0)) <= maxRange;
    }

    private boolean hasClearSight(Level lvl, Position target) {
        if (lvl == null || player == null || target == null) return true;
        Vec3 from = player.getEyePosition();
        Vec3 to = new Vec3(target.x(), target.y(), target.z());
        var hit = lvl.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        return hit == null || hit.getType() == HitResult.Type.MISS;
    }

    private boolean isStepClear(Level lvl, double dx, double dz) {
        if (lvl == null || player == null) return true;
        BlockPos dest = BlockPos.containing(player.getX() + dx, player.getY(), player.getZ() + dz);
        if (CryptGridPathfinder.isAlcoveTile(lvl, dest)) return false;
        return CryptGridPathfinder.isStandable(lvl, dest)
                || CryptGridPathfinder.isStandable(lvl, dest.above())
                || CryptGridPathfinder.isStandable(lvl, dest.below());
    }

    private boolean isClearEscapeCorridor(Level lvl, BlockPos escape) {
        Vec3 eye = player.getEyePosition();
        Vec3 dest = new Vec3(escape.getX() + 0.5, escape.getY() + 1.2, escape.getZ() + 0.5);
        if (eye.distanceTo(dest) < 6.5) return false;
        var hit = lvl.clip(new ClipContext(eye, dest, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        return hit == null || hit.getType() == HitResult.Type.MISS;
    }

    private boolean isStepUpAhead() {
        return CryptGridPathfinder.needsJumpAt(level, player.position(), player.getYRot());
    }

    private double healthRatio() {
        if (actionBarMaxHp > 0 && tick - lastActionBarHpTick <= 40L) {
            return Math.clamp(actionBarHp / (double) actionBarMaxHp, 0.0, 1.0);
        }
        float max = player.getMaxHealth();
        return max <= 0.0f ? 1.0 : Math.clamp(player.getHealth() / (double) max, 0.0, 1.0);
    }

    private double manaRatio() {
        if (actionBarMaxMana > 0 && tick - lastActionBarManaTick <= 40L) {
            return Math.clamp(actionBarMana / (double) actionBarMaxMana, 0.0, 1.0);
        }
        return 1.0;
    }

    private void recordClickTimestamp() {
        clickTimestampsMs.addLast(nowMs);
        while (!clickTimestampsMs.isEmpty() && nowMs - clickTimestampsMs.getFirst() > 1500L) {
            clickTimestampsMs.removeFirst();
        }
    }

    private double recentCps() {
        while (!clickTimestampsMs.isEmpty() && nowMs - clickTimestampsMs.getFirst() > 1500L) {
            clickTimestampsMs.removeFirst();
        }
        return clickTimestampsMs.size() / 1.5;
    }

    // ==================== INPUTS & FAILSAFE ====================

    private void clearMovementKeys() {
        keyFwd = false;
        keyBack = false;
        keyLeft = false;
        keyRight = false;
        keyJump = false;
        keySprint = false;
    }

    private void clearAllInputs(Minecraft client) {
        clearMovementKeys();
        clearPendingHotbarUse();
        keyShift = false;
        reaperShiftReleaseTick = -1L;
        applyKeys(client);
    }

    private void applyKeys(Minecraft client) {
        if (client == null || client.options == null) return;
        setKey(client.options.keyUp, keyFwd);
        setKey(client.options.keyDown, keyBack);
        setKey(client.options.keyLeft, keyLeft);
        setKey(client.options.keyRight, keyRight);
        setKey(client.options.keyJump, keyJump);
        setKey(client.options.keySprint, keySprint);
        setKey(client.options.keyShift, keyShift);
    }

    private static void setKey(KeyMapping key, boolean down) {
        if (key != null) key.setDown(down);
    }

    private void applyDefensiveIdle(Minecraft client) {
        clearMovementKeys();
        if (idleBehavior != null && nowMs < idleUntilMs) {
            switch (idleBehavior) {
                case SNEAK -> keyShift = true;
                case STRAFE_LEFT -> keyLeft = true;
                case STRAFE_RIGHT -> keyRight = true;
                case LOOK -> { }
            }
        } else {
            keyShift = false;
        }
        applyKeys(client);
    }

    private FailsafeController.Actions failsafeActions(Minecraft client) {
        return new FailsafeController.Actions() {
            @Override public void halt() { clearAllInputs(client); smoothAimActive = false; }
            @Override public void clearInputs() { clearAllInputs(client); }
            @Override public void deflect(UUID entity, double degrees) {
                if (player != null) {
                    desiredYaw = (float) (player.getYRot() + degrees);
                    desiredPitch = player.getXRot();
                    aimMaxDegPerSec = 260.0;
                    smoothAimActive = true;
                }
            }
            @Override public void idle(FailsafeController.Idle behavior, long durationMs) {
                idleBehavior = behavior;
                idleUntilMs = nowMs + durationMs;
            }
            @Override public void command(String command) {
                if (player != null && player.connection != null && connected()) {
                    player.connection.sendCommand(command);
                }
            }
            @Override public boolean connected() {
                return abortConnection == null || abortConnection.isConnected();
            }
            @Override public void disconnect() {
                if (abortConnection != null && abortConnection.isConnected()) {
                    abortConnection.disconnect(Component.literal("autoRevenant safety halt"));
                }
            }
            @Override public void notifyUser(String message) {
                ModNotificationHud.pushToast(ModNotificationHud.Level.CRITICAL, "Safety Failsafe", message);
            }
        };
    }

    private static FailsafeController.Action mapAbortAction(RevenantConfig.FailsafeAction action) {
        if (action == null) return FailsafeController.Action.PAUSE_ONLY;
        return switch (action) {
            case PAUSE_ONLY -> FailsafeController.Action.PAUSE_ONLY;
            case LOBBY_ONLY -> FailsafeController.Action.LOBBY_ONLY;
            case LOBBY_AND_DISCONNECT -> FailsafeController.Action.LOBBY_AND_DISCONNECT;
        };
    }

    private List<WatchdogDetector.Sample> collectPlayerSamples(Minecraft client) {
        List<WatchdogDetector.Sample> list = new ArrayList<>();
        if (client == null || client.level == null) return list;
        for (Player other : client.level.players()) {
            if (other == null || other == player || !other.isAlive()) continue;
            Vec3 look = other.getLookAngle();
            list.add(new WatchdogDetector.Sample(
                    other.getUUID(),
                    toPos(other.position()),
                    toPos(other.getEyePosition()),
                    new Position(look.x, look.y, look.z),
                    other.isSpectator(),
                    other.isInvisible(),
                    false));
        }
        return list;
    }

    private List<String> collectTabList(Minecraft client) {
        List<String> out = new ArrayList<>();
        if (client == null || player == null || player.connection == null) return out;
        try {
            for (var info : player.connection.getOnlinePlayers()) {
                if (info == null) continue;
                Component display = info.getTabListDisplayName();
                if (display != null) {
                    out.add(ChatFormatting.stripFormatting(display.getString()));
                } else if (info.getProfile() != null && info.getProfile().name() != null) {
                    out.add(info.getProfile().name());
                }
            }
        } catch (Throwable ignored) { }
        return out;
    }

    private void updateTelemetry(String modeLabel, Observation observation) {
        View view = observation != null ? observation.view() : null;
        int tier = RevenantConfig.getInstance().slayerTier;
        int thermoLeft = -1;
        if (view != null && (view.thermoStage() == ThermoStage.CHARGING || view.thermoStage() == ThermoStage.DETONATING)
                && view.thermoDeadlineTick() != null) {
            thermoLeft = (int) Math.max(0L, view.thermoDeadlineTick() - view.tick());
        }
        String tntBadge = switch (combat.lastTntDanger()) {
            case RED_CENTER -> "RED";
            case WHITE_RING -> "WHITE";
            case SAFE -> "SAFE";
        };
        boolean reaperBuff = tick < reaperEnrageEndTick;
        int reaperCd = (int) Math.max(0L, (combat.nextReaperEnrageTick() - tick + 19L) / 20L);
        boolean orbActive = tick - lastPowerOrbTick < 600L;

        lastTelemetry = new RevenantHudTelemetry(
                true,
                modeLabel,
                combat.state().name(),
                view != null ? view.tier() : tier,
                quest.state().name(),
                failsafe.state().name(),
                tntBadge,
                healthRatio(),
                manaRatio(),
                view != null ? view.hp() : null,
                view != null ? view.maxHp() : RevenantFightTracker.maxHpForTier(tier),
                view != null && view.tntFrenzy(),
                thermoLeft,
                view != null ? view.tntHazards().size() : 0,
                view != null ? view.redemptionHeals() : 0,
                reaperBuff,
                reaperCd,
                tick < survival.wandReadyAt(),
                orbActive,
                survival.cloakActive(),
                recentCps(),
                currentTargetLabel,
                gearNotice);
    }

    private Zombie findBossEntityDirectFallback(ClientLevel lvl, String playerName, int tier) {
        if (lvl == null || player == null) return null;
        String lowerName = playerName == null ? "" : playerName.toLowerCase(Locale.ROOT);
        record StandInfo(ArmorStand stand, String lowerText) { }

        List<StandInfo> stands = new ArrayList<>();
        List<Zombie> zombies = new ArrayList<>();
        for (Entity e : lvl.entitiesForRendering()) {
            if (e == null || !e.isAlive()) continue;
            if (e.distanceToSqr(player) > 26.0 * 26.0) continue;
            if (e instanceof ArmorStand stand) {
                Component comp = stand.getCustomName();
                if (comp == null && stand.hasCustomName()) comp = stand.getName();
                if (comp == null) continue;
                String stripped = ChatFormatting.stripFormatting(comp.getString());
                if (stripped == null || stripped.isBlank()) continue;
                stands.add(new StandInfo(stand, stripped.toLowerCase(Locale.ROOT)));
            } else if (e instanceof Zombie z) {
                zombies.add(z);
            }
        }
        if (stands.isEmpty() || zombies.isEmpty()) return null;

        Zombie bestOwned = null;
        double bestOwnedDist = Double.POSITIVE_INFINITY;
        Zombie bestUnclaimed = null;
        double bestUnclaimedDist = Double.POSITIVE_INFINITY;

        for (StandInfo s : stands) {
            String t = s.lowerText();
            boolean isAtoned = t.contains("atoned horror");
            boolean isRev = t.contains("revenant horror");
            if (!isAtoned && !isRev) continue;
            if (t.contains("champion") || t.contains("sycophant")
                    || t.contains("deformed") || t.contains("atoned revenant")) continue;
            if (tier >= 5 && isRev && !isAtoned) continue;

            boolean ownedByUs = false;
            boolean ownedByOther = false;
            for (StandInfo other : stands) {
                if (other == s) continue;
                if (!other.lowerText().contains("spawned by")) continue;
                double hDist = Math.hypot(other.stand().getX() - s.stand().getX(),
                        other.stand().getZ() - s.stand().getZ());
                double dy = Math.abs(other.stand().getY() - s.stand().getY());
                if (hDist <= 3.2 && dy <= 4.5) {
                    if (!lowerName.isEmpty() && other.lowerText().contains(lowerName)) {
                        ownedByUs = true;
                    } else {
                        ownedByOther = true;
                    }
                }
            }
            if (ownedByOther) continue;

            Zombie closestZombie = null;
            double closestScore = Double.POSITIVE_INFINITY;
            for (Zombie z : zombies) {
                double hDist = Math.hypot(s.stand().getX() - z.getX(), s.stand().getZ() - z.getZ());
                double rise = s.stand().getY() - z.getY();
                if (hDist > 4.2 || rise < -1.0 || rise > 6.0) continue;
                double score = hDist + Math.abs(rise - 2.35) * 0.08
                        + (looksLikeCryptOrGoldenGhoul(z) ? 1.8 : 0.0);
                if (score < closestScore) {
                    closestScore = score;
                    closestZombie = z;
                }
            }
            if (closestZombie == null) continue;

            double playerDist = player.distanceTo(closestZombie);
            if (ownedByUs) {
                if (playerDist < bestOwnedDist) {
                    bestOwnedDist = playerDist;
                    bestOwned = closestZombie;
                }
            } else if (playerDist <= 18.0 && playerDist < bestUnclaimedDist) {
                bestUnclaimedDist = playerDist;
                bestUnclaimed = closestZombie;
            }
        }
        return bestOwned != null ? bestOwned : bestUnclaimed;
    }

    private static boolean looksLikeCryptOrGoldenGhoul(Zombie zombie) {
        ItemStack chest = zombie.getItemBySlot(EquipmentSlot.CHEST);
        ItemStack legs = zombie.getItemBySlot(EquipmentSlot.LEGS);
        ItemStack feet = zombie.getItemBySlot(EquipmentSlot.FEET);
        return isChainOrGold(chest) || isChainOrGold(legs) || isChainOrGold(feet);
    }

    private static boolean isChainOrGold(ItemStack stack) {
        return stack != null && !stack.isEmpty() && (stack.is(Items.CHAINMAIL_CHESTPLATE)
                || stack.is(Items.CHAINMAIL_LEGGINGS) || stack.is(Items.CHAINMAIL_BOOTS)
                || stack.is(Items.GOLDEN_CHESTPLATE) || stack.is(Items.GOLDEN_LEGGINGS)
                || stack.is(Items.GOLDEN_BOOTS));
    }

    private static Entity findEntityByUuid(ClientLevel level, UUID uuid) {
        if (level == null || uuid == null) return null;
        for (Entity e : level.entitiesForRendering()) {
            if (e != null && uuid.equals(e.getUUID())) return e;
        }
        return null;
    }

    private static Position toPos(Vec3 v) {
        return new Position(v.x, v.y, v.z);
    }

    public static List<String> readSidebarLines(Minecraft client) {
        if (client == null || client.level == null || client.player == null) return List.of();
        try {
            Scoreboard scoreboard = client.level.getScoreboard();
            if (scoreboard == null) return List.of();
            Objective objective = null;
            String playerName = client.player.getScoreboardName();
            PlayerTeam team = playerName == null ? null : scoreboard.getPlayersTeam(playerName);
            if (team != null) {
                objective = team.getColor()
                        .map(TeamColor::displaySlot)
                        .map(scoreboard::getDisplayObjective)
                        .orElse(null);
            }
            if (objective == null) {
                objective = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
            }
            if (objective == null) return List.of();
            List<PlayerScoreEntry> entries = new ArrayList<>();
            for (PlayerScoreEntry entry : scoreboard.listPlayerScores(objective)) {
                if (entry != null && !entry.isHidden()) entries.add(entry);
            }
            entries.sort(Comparator.comparingInt(PlayerScoreEntry::value).reversed()
                    .thenComparing(PlayerScoreEntry::owner, String.CASE_INSENSITIVE_ORDER));
            List<String> lines = new ArrayList<>(Math.min(entries.size(), 15) + 1);
            Component title = objective.getDisplayName();
            if (title != null) {
                String strippedTitle = ChatFormatting.stripFormatting(title.getString());
                if (strippedTitle != null && !strippedTitle.isBlank()) lines.add(strippedTitle);
            }
            int limit = Math.min(entries.size(), 15);
            for (int i = 0; i < limit; i++) {
                PlayerScoreEntry entry = entries.get(i);
                PlayerTeam entryTeam = scoreboard.getPlayersTeam(entry.owner());
                String formatted = null;
                Component displayComp = entry.display();
                if (displayComp != null) {
                    String candidate = PlayerTeam.formatNameForTeam(entryTeam, displayComp).getString();
                    String strippedCand = ChatFormatting.stripFormatting(candidate);
                    if (strippedCand != null && !strippedCand.isBlank()) formatted = candidate;
                }
                if (formatted == null && entryTeam != null) {
                    String combined = entryTeam.getPlayerPrefix().getString() + entryTeam.getPlayerSuffix().getString();
                    String strippedCombined = ChatFormatting.stripFormatting(combined);
                    if (strippedCombined != null && !strippedCombined.isBlank()) formatted = combined;
                }
                if (formatted == null) {
                    formatted = PlayerTeam.formatNameForTeam(entryTeam, entry.ownerName()).getString();
                }
                String stripped = ChatFormatting.stripFormatting(formatted);
                if (stripped != null && !stripped.isBlank()) lines.add(stripped);
            }
            return lines;
        } catch (Throwable ignored) {
            return List.of();
        }
    }
}
