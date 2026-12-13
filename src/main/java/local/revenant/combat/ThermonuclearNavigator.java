package local.revenant.combat;

import local.revenant.config.RevenantConfig;
import local.revenant.core.RevenantFightTracker.ThermoStage;
import local.revenant.core.RevenantFightTracker.View;
import local.revenant.core.RevenantFrame.Position;

/**
 * Coordinates the 5-second (100-tick) Atoned Horror Thermonuclear ("Boom!" + Bedrock ring) phase.
 * Supports greedy burst during the initial freeze window followed by mandatory evacuation past 9.5m.
 */
public final class ThermonuclearNavigator {
    public enum Decision {
        INACTIVE,
        GREEDY_BURST,
        EVACUATE,
        HOLD_OUTSIDE
    }

    private static final long GREEDY_BURST_MAX_TICKS = 50L; // First 2.5s of 5.0s charge
    private static final long EMERGENCY_CLOAK_TICKS = 22L;

    private double smoothedDps;
    private Long prevHp;
    private long prevHpTick = -1;

    public void reset() {
        smoothedDps = 0.0;
        prevHp = null;
        prevHpTick = -1;
    }

    public void sampleBossHp(Long hp, long tick) {
        if (hp == null) return;
        if (prevHp != null && tick > prevHpTick && tick - prevHpTick <= 40L && hp < prevHp) {
            double dtSec = (tick - prevHpTick) / 20.0;
            double instDps = (prevHp - hp) / Math.max(0.05, dtSec);
            smoothedDps = smoothedDps <= 0.0 ? instDps : (smoothedDps * 0.7 + instDps * 0.3);
        }
        prevHp = hp;
        prevHpTick = tick;
    }

    public Decision decide(View view, Position playerPos, Position bossPos, double healthRatio,
                           RevenantConfig.ThermoStrategy strategy, double safeDist) {
        RevenantConfig.ThermoStrategy mode = strategy == null
                ? RevenantConfig.ThermoStrategy.FACETANK_MELEE : strategy;
        if (mode == RevenantConfig.ThermoStrategy.FACETANK_MELEE) {
            return Decision.INACTIVE;
        }
        if (view == null || (view.thermoStage() != ThermoStage.CHARGING && view.thermoStage() != ThermoStage.DETONATING)) {
            return Decision.INACTIVE;
        }
        Position center = view.thermoCenter() != null ? view.thermoCenter() : bossPos;
        double distFromCenter = (playerPos != null && center != null) ? playerPos.horizontalDistance(center) : 0.0;
        long elapsed = view.thermoStartedTick() == null ? 60L : Math.max(0L, view.tick() - view.thermoStartedTick());
        long remaining = view.thermoDeadlineTick() == null
                ? Math.max(0L, 100L - elapsed)
                : Math.max(0L, view.thermoDeadlineTick() - view.tick());

        boolean canKillBeforeBlast = view.hp() != null && smoothedDps > 150_000.0
                && remaining >= 18L
                && (view.hp() / smoothedDps) * 20.0 <= Math.max(0.0, remaining - 16.0);

        if (mode == RevenantConfig.ThermoStrategy.FINISH_IF_KILLABLE && canKillBeforeBlast && healthRatio >= 0.45) {
            return Decision.GREEDY_BURST;
        }
        if (mode == RevenantConfig.ThermoStrategy.GREEDY_THEN_EVACUATE) {
            if ((elapsed < GREEDY_BURST_MAX_TICKS && healthRatio >= 0.52)
                    || (canKillBeforeBlast && healthRatio >= 0.48)) {
                return Decision.GREEDY_BURST;
            }
        }
        if (distFromCenter >= safeDist) {
            return Decision.HOLD_OUTSIDE;
        }
        return Decision.EVACUATE;
    }

    public boolean needsEmergencyCloak(View view, Position playerPos, Position bossPos, double safeDist) {
        if (view == null || (view.thermoStage() != ThermoStage.CHARGING && view.thermoStage() != ThermoStage.DETONATING)) {
            return false;
        }
        Position center = view.thermoCenter() != null ? view.thermoCenter() : bossPos;
        double dist = (playerPos != null && center != null) ? playerPos.horizontalDistance(center) : 0.0;
        if (dist >= safeDist - 1.0) return false;
        long remaining = view.thermoDeadlineTick() == null
                ? 0L
                : Math.max(0L, view.thermoDeadlineTick() - view.tick());
        return view.thermoStage() == ThermoStage.DETONATING || remaining <= EMERGENCY_CLOAK_TICKS;
    }
}
