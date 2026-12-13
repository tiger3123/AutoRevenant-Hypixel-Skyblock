package local.revenant.combat;

import java.util.Objects;
import java.util.Random;
import java.util.UUID;

import local.revenant.combat.SurvivalController.Item;
import local.revenant.config.RevenantConfig;
import local.revenant.core.RevenantFightTracker.Observation;
import local.revenant.core.RevenantFightTracker.Status;
import local.revenant.core.RevenantFrame.Position;

/**
 * Deterministic boss combat FSM for Revenant Horror T4 and Atoned Horror T5.
 *  - T4 Blitz: stays aggressively locked in melee reach without needless strafing/retreating,
 *    firing Katana Soulcry (+400 Ferocity) + Fire Veil Wand for 2-4s kills.
 *  - T5 Atoned Horror: TNT circle-kiting, Thermonuclear burst & >9.5m evacuation,
 *    hard T5 Magic Immunity gate, AOTS/Halberd throw weave, Reaper Armor shift-tap Enrage,
 *    and Daedalus Magic Find swap.
 */
public final class RevenantStateMachine {
    public enum State {
        THERMONUCLEAR_EVACUATE,
        TNT_DODGE_KITE,
        THERMONUCLEAR_BURST,
        BOSS_APPROACH,
        BOSS_DPS_MELEE,
        WAIT
    }

    public record Context(
            Position player,
            Position eye,
            Position boss,
            float yaw,
            float pitch,
            double healthRatio,
            double manaRatio,
            boolean wearingReaperArmor,
            boolean hasAots,
            boolean hasDaedalus,
            boolean hasKatana) {
        public Context(Position player, Position eye, Position boss, float yaw, float pitch,
                       double healthRatio, double manaRatio,
                       boolean wearingReaperArmor, boolean hasAots, boolean hasDaedalus) {
            this(player, eye, boss, yaw, pitch, healthRatio, manaRatio, wearingReaperArmor, hasAots, hasDaedalus, false);
        }
    }

    public interface Actions extends SurvivalController.Actions {
        double aim(Position target);
        void move(boolean forward, boolean retreat, boolean orbit, boolean jump);
        void orbitDirection(int direction);
        void attack(boolean useMagicFindSwap);
        void pathTo(Position target);
        void evadeThermonuclear(Position blastCenter, double safeDistance);
        void cancelPath();
        void pulseReaperEnrageShift();
        boolean clearSight(Position target);
        boolean bossPathBlocked(Position boss);
        boolean isStepClear(double dx, double dz);
    }

    private final SurvivalController survival;
    private final TntDodgeCalculator tntDodge = new TntDodgeCalculator();
    private final ThermonuclearNavigator thermoNav = new ThermonuclearNavigator();
    private final Random random;

    private State state = State.WAIT;
    private UUID boss;
    private long lastTick = Long.MIN_VALUE;
    private long nextFireVeil;
    private long nextAotsThrow;
    private long nextReaperEnrageTick;
    private int orbitDir = -1;
    private long nextOrbitSwitchTick;
    private long lastMotionTick;
    private Position lastMotionPos;
    private TntDodgeCalculator.DangerLevel lastTntDanger = TntDodgeCalculator.DangerLevel.SAFE;

    public RevenantStateMachine(SurvivalController survival) {
        this(survival, new Random());
    }

    public RevenantStateMachine(SurvivalController survival, Random random) {
        this.survival = Objects.requireNonNull(survival);
        this.random = Objects.requireNonNull(random);
    }

    public State state() { return state; }
    public TntDodgeCalculator.DangerLevel lastTntDanger() { return lastTntDanger; }
    public long nextReaperEnrageTick() { return nextReaperEnrageTick; }

    public void update(Observation observation, Context context, Actions actions) {
        var view = observation.view();
        if (observation.pendingBoss() || view.status() != Status.TRACKING || context.boss() == null) {
            state = State.WAIT;
            lastTntDanger = TntDodgeCalculator.DangerLevel.SAFE;
            actions.cancelPath();
            actions.move(false, false, false, false);
            return;
        }
        if (Objects.equals(boss, view.boss()) && view.tick() <= lastTick) return;
        lastTick = view.tick();
        long tick = view.tick();

        if (!Objects.equals(boss, view.boss())) {
            boss = view.boss();
            nextFireVeil = 0L;
            nextAotsThrow = 0L;
            nextReaperEnrageTick = 0L;
            orbitDir = random.nextBoolean() ? -1 : 1;
            nextOrbitSwitchTick = tick + 60L + random.nextInt(40);
            lastMotionTick = tick;
            lastMotionPos = context.player();
            survival.resetHealthHistory();
            thermoNav.reset();
        }

        RevenantConfig cfg = RevenantConfig.getInstance();
        boolean isT5 = view.tier() >= 5;
        thermoNav.sampleBossHp(view.hp(), tick);

        if (lastMotionPos == null || context.player().horizontalDistance(lastMotionPos) >= 0.45) {
            lastMotionPos = context.player();
            lastMotionTick = tick;
        }
        boolean antiStuckPulse = tick - lastMotionTick >= 35L;

        ThermonuclearNavigator.Decision thermoDecision = isT5
                ? thermoNav.decide(view, context.player(), context.boss(), context.healthRatio(),
                        cfg.thermoStrategy, cfg.thermoSafeDistance)
                : ThermonuclearNavigator.Decision.INACTIVE;

        TntDodgeCalculator.Plan tntPlan = (isT5 && cfg.dodgeTnt && !view.tntHazards().isEmpty())
                ? tntDodge.computePlan(context.player(), context.yaw(), context.boss(), view.tntHazards(),
                        cfg.bossCombatDistance, orbitDir, actions::isStepClear)
                : new TntDodgeCalculator.Plan(TntDodgeCalculator.DangerLevel.SAFE, false, false, 0, context.player());
        lastTntDanger = tntPlan.currentDanger();

        boolean bossObstructed = actions.bossPathBlocked(context.boss());
        double horizDist = context.player().horizontalDistance(context.boss());
        boolean inMeleeRange = horizDist <= Math.max(3.9, cfg.bossCombatDistance + 1.0) && !bossObstructed;

        if (thermoDecision == ThermonuclearNavigator.Decision.EVACUATE
                || thermoDecision == ThermonuclearNavigator.Decision.HOLD_OUTSIDE) {
            state = State.THERMONUCLEAR_EVACUATE;
        } else if (thermoDecision == ThermonuclearNavigator.Decision.GREEDY_BURST) {
            state = State.THERMONUCLEAR_BURST;
        } else if (isT5 && cfg.dodgeTnt && tntPlan.currentDanger() != TntDodgeCalculator.DangerLevel.SAFE) {
            state = State.TNT_DODGE_KITE;
        } else if (bossObstructed || horizDist > Math.max(4.1, cfg.bossCombatDistance + 1.2)) {
            state = State.BOSS_APPROACH;
        } else {
            state = State.BOSS_DPS_MELEE;
        }

        // Streamlined healing: Florid/Zombie Sword bursts whenever HP drops below threshold (or rapid drop),
        // Wand ticks when HP is below wandHpThreshold, and Wither Cloak only if explicitly enabled.
        boolean cloakDanger = isT5 && cfg.useWitherCloak
                && cfg.thermoStrategy != RevenantConfig.ThermoStrategy.FACETANK_MELEE
                && thermoNav.needsEmergencyCloak(view, context.player(), context.boss(), cfg.thermoSafeDistance);
        boolean needHealCheck = cloakDanger || isT5 || context.healthRatio() < Math.min(0.65, cfg.wandHpThreshold);
        boolean usedUtility = needHealCheck
                && survival.update(tick, context.healthRatio(), isT5 && context.healthRatio() < cfg.wandHpThreshold,
                        cloakDanger, actions);

        if (isT5 && cfg.useReaperEnrageShift && context.wearingReaperArmor()
                && state != State.THERMONUCLEAR_EVACUATE
                && tick >= nextReaperEnrageTick) {
            actions.pulseReaperEnrageShift();
            nextReaperEnrageTick = tick + 510L;
        }

        if (state != State.BOSS_APPROACH && state != State.THERMONUCLEAR_EVACUATE) {
            actions.cancelPath();
        }

        boolean mfSwapNow = cfg.useMagicFindSwap && context.hasDaedalus()
                && view.hp() != null && view.maxHp() > 0
                && (view.hp() / (double) view.maxHp()) <= cfg.mfSwapHpPercent;

        switch (state) {
            case THERMONUCLEAR_EVACUATE -> {
                Position blastCenter = view.thermoCenter() != null ? view.thermoCenter() : context.boss();
                if (thermoDecision == ThermonuclearNavigator.Decision.HOLD_OUTSIDE) {
                    actions.cancelPath();
                    actions.aim(context.boss());
                    actions.move(false, false, false, false);
                    if (!usedUtility && context.hasAots() && cfg.aotsMode != RevenantConfig.AotsMode.MELEE_ONLY
                            && context.manaRatio() >= 0.55 && tick >= nextAotsThrow
                            && actions.clearSight(context.boss()) && actions.use(Item.AOTS_THROW)) {
                        nextAotsThrow = tick + 12L + random.nextInt(4);
                    }
                } else {
                    actions.evadeThermonuclear(blastCenter, cfg.thermoSafeDistance);
                }
            }
            case THERMONUCLEAR_BURST -> {
                double angle = actions.aim(context.boss());
                double targetDist = Math.clamp(cfg.bossCombatDistance, 2.0, 3.0);
                boolean adv = horizDist > targetDist && angle < 55.0;
                boolean back = !adv && horizDist < 1.25;
                actions.move(adv, back, antiStuckPulse, false);
                performOffense(tick, isT5, inMeleeRange, mfSwapNow, usedUtility, context, cfg, actions);
            }
            case TNT_DODGE_KITE -> {
                actions.aim(context.boss());
                if (tntPlan.strafeDir() != 0) {
                    orbitDir = tntPlan.strafeDir();
                    actions.orbitDirection(orbitDir);
                }
                actions.move(tntPlan.forward(), tntPlan.retreat(), tntPlan.strafeDir() != 0, false);
                performOffense(tick, isT5, inMeleeRange, mfSwapNow, usedUtility, context, cfg, actions);
            }
            case BOSS_APPROACH -> {
                actions.pathTo(context.boss());
                if (!usedUtility && context.hasAots() && cfg.aotsMode != RevenantConfig.AotsMode.MELEE_ONLY
                        && horizDist <= 14.0 && context.manaRatio() >= 0.60 && tick >= nextAotsThrow
                        && actions.clearSight(context.boss()) && actions.use(Item.AOTS_THROW)) {
                    nextAotsThrow = tick + 12L + random.nextInt(5);
                } else if (inMeleeRange) {
                    actions.attack(mfSwapNow);
                }
            }
            case BOSS_DPS_MELEE -> {
                double angle = actions.aim(context.boss());
                if (tick >= nextOrbitSwitchTick) {
                    orbitDir = -orbitDir;
                    nextOrbitSwitchTick = tick + 55L + random.nextInt(45);
                }
                double engage = Math.clamp(cfg.bossCombatDistance, 2.0, 3.2);
                boolean kiteMode = isT5 && (cfg.dodgeTnt || cfg.circleKiteBoss);
                // Default facetank (T1-T4 & T5 facetank): stay locked aggressively in melee reach for maximum DPS!
                boolean advance = horizDist > (kiteMode ? engage + 0.20 : Math.min(2.55, engage)) && angle < 58.0;
                boolean retreat = !advance && horizDist < (kiteMode ? Math.max(1.60, engage - 0.85) : 1.15);
                boolean circle = kiteMode ? (cfg.circleKiteBoss || antiStuckPulse) : antiStuckPulse;
                if (circle) {
                    double yawRad = Math.toRadians(context.yaw());
                    double leftX = Math.cos(yawRad);
                    double leftZ = Math.sin(yawRad);
                    double sign = orbitDir < 0 ? 1.0 : -1.0;
                    if (!actions.isStepClear(leftX * sign * 1.15, leftZ * sign * 1.15)
                            && actions.isStepClear(-leftX * sign * 1.15, -leftZ * sign * 1.15)) {
                        orbitDir = -orbitDir;
                    }
                    actions.orbitDirection(orbitDir);
                }
                actions.move(advance, retreat, circle, false);
                performOffense(tick, isT5, inMeleeRange, mfSwapNow, usedUtility, context, cfg, actions);
            }
            case WAIT -> { }
        }
    }

    private void performOffense(long tick, boolean isT5, boolean inMeleeRange, boolean mfSwapNow,
                                boolean usedUtility, Context context, RevenantConfig cfg, Actions actions) {
        boolean abilityFired = usedUtility;
        // Fire Veil Wand weave on both T4 & T5 (user-preferred Melee + Zombie Sword + Fire Veil setup).
        if (!abilityFired && cfg.useFireVeilOnT4 && context.healthRatio() >= 0.45
                && context.manaRatio() >= 0.30 && tick >= nextFireVeil && inMeleeRange
                && actions.use(Item.FIRE_VEIL)) {
            nextFireVeil = tick + 102L + random.nextInt(8);
            abilityFired = true;
        }
        // Optional AOTS / Halberd right-click throw weave (melee-scaled, works on T5!).
        if (!abilityFired && !mfSwapNow && context.hasAots() && cfg.aotsMode != RevenantConfig.AotsMode.MELEE_ONLY
                && tick >= nextAotsThrow && actions.clearSight(context.boss())) {
            double manaFloor = cfg.aotsMode == RevenantConfig.AotsMode.AGGRESSIVE_WEAVE ? 0.35 : 0.55;
            long cd = cfg.aotsMode == RevenantConfig.AotsMode.AGGRESSIVE_WEAVE
                    ? (6L + random.nextInt(3))
                    : (10L + random.nextInt(5));
            if (context.manaRatio() >= manaFloor && actions.use(Item.AOTS_THROW)) {
                nextAotsThrow = tick + cd;
                abilityFired = true;
            }
        }
        // Never combine a hotbar item switch/use and a melee attack on the same tick (matches autoVoidgloom).
        if (!abilityFired && inMeleeRange) {
            actions.attack(mfSwapNow);
        }
    }
}
