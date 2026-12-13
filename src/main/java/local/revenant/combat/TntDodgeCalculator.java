package local.revenant.combat;

import java.util.List;
import java.util.function.BiPredicate;

import local.revenant.core.RevenantFightTracker.TntHazard;
import local.revenant.core.RevenantFrame.Position;

/**
 * Pure hazard-field solver for T5 Atoned Horror Explosive Assault (TNT red/white terracotta zones).
 * Scores 8 horizontal movement directions so the player smoothly circles out of lethal red centers
 * and outer white splash rings while maintaining melee reach and avoiding walls/alcoves.
 */
public final class TntDodgeCalculator {
    public enum DangerLevel { SAFE, WHITE_RING, RED_CENTER }

    public record Plan(
            DangerLevel currentDanger,
            boolean forward,
            boolean retreat,
            int strafeDir, // -1 left, 0 none, +1 right
            Position safeDestination) { }

    public TntDodgeCalculator() { }

    public DangerLevel evaluateDanger(Position pos, List<TntHazard> hazards) {
        if (pos == null || hazards == null || hazards.isEmpty()) return DangerLevel.SAFE;
        DangerLevel worst = DangerLevel.SAFE;
        for (TntHazard h : hazards) {
            if (Math.abs(pos.y() - h.center().y()) > 3.5) continue;
            double d = pos.horizontalDistance(h.center());
            if (d <= h.lethalRadius()) {
                return DangerLevel.RED_CENTER;
            }
            if (d <= h.outerRadius()) {
                worst = DangerLevel.WHITE_RING;
            }
        }
        return worst;
    }

    /**
     * Evaluates movement inputs relative to the player's current facing yaw.
     * {@code isStepClear(dx, dz)} returns true when the player can walk along (dx, dz) without hitting a wall/alcove.
     */
    public Plan computePlan(
            Position player,
            float playerYawDeg,
            Position boss,
            List<TntHazard> hazards,
            double desiredRange,
            int preferredOrbitDir,
            BiPredicate<Double, Double> isStepClear) {

        DangerLevel hereDanger = evaluateDanger(player, hazards);
        double yawRad = Math.toRadians(playerYawDeg);
        double fwdX = -Math.sin(yawRad);
        double fwdZ = Math.cos(yawRad);
        // Minecraft left vector relative to heading (fwdX, fwdZ) is (+fwdZ, -fwdX)
        double leftX = fwdZ;
        double leftZ = -fwdX;

        int[][] candidates = {
                { 1, 0 },   // W
                { -1, 0 },  // S
                { 0, -1 },  // A (left)
                { 0, 1 },   // D (right)
                { 1, -1 },  // W+A
                { 1, 1 },   // W+D
                { -1, -1 }, // S+A
                { -1, 1 },  // S+D
                { 0, 0 }    // stand still
        };

        double bestScore = Double.NEGATIVE_INFINITY;
        int bestFwd = 0;
        int bestStrafe = 0;
        Position bestDest = player;
        int orbitPref = preferredOrbitDir == 0 ? -1 : (preferredOrbitDir < 0 ? -1 : 1);

        for (int[] cand : candidates) {
            int f = cand[0];
            int s = cand[1];
            double vx = fwdX * f + leftX * (s < 0 ? 1 : (s > 0 ? -1 : 0));
            double vz = fwdZ * f + leftZ * (s < 0 ? 1 : (s > 0 ? -1 : 0));
            double len = Math.hypot(vx, vz);
            double nx = len > 1e-6 ? vx / len : 0.0;
            double nz = len > 1e-6 ? vz / len : 0.0;

            boolean step1Clear = len < 1e-6 || isStepClear == null || isStepClear.test(nx * 1.15, nz * 1.15);
            boolean step2Clear = len < 1e-6 || isStepClear == null || isStepClear.test(nx * 2.25, nz * 2.25);
            if (!step1Clear && len > 1e-6) continue;

            Position p1 = new Position(player.x() + nx * 1.25, player.y(), player.z() + nz * 1.25);
            Position p2 = step2Clear
                    ? new Position(player.x() + nx * 2.35, player.y(), player.z() + nz * 2.35)
                    : p1;

            double score = 0.0;
            score += hazardScore(p1, hazards) * 0.45 + hazardScore(p2, hazards) * 0.55;
            if (!step2Clear && len > 1e-6) {
                score -= 90.0; // Avoid stepping into shallow alcoves / walls
            }

            if (boss != null) {
                double distP2 = p2.horizontalDistance(boss);
                if (distP2 >= Math.max(1.8, desiredRange - 0.8) && distP2 <= desiredRange + 0.8) {
                    score += 40.0;
                } else if (distP2 < 1.6) {
                    score -= 35.0; // Too tight inside boss hitbox
                } else if (distP2 > desiredRange + 1.2) {
                    score -= (distP2 - (desiredRange + 1.2)) * 18.0;
                }
            }

            // Favor committed circle direction to prevent A-D jitter.
            if (s != 0 && s == orbitPref) {
                score += 18.0;
            } else if (s != 0 && s == -orbitPref) {
                score -= 8.0;
            }
            // Penalize standing completely still during active TNT assault.
            if (f == 0 && s == 0) {
                score -= (hereDanger != DangerLevel.SAFE ? 500.0 : (hazards != null && !hazards.isEmpty() ? 45.0 : 12.0));
            }

            if (score > bestScore) {
                bestScore = score;
                bestFwd = f;
                bestStrafe = s;
                bestDest = p2;
            }
        }

        return new Plan(hereDanger, bestFwd > 0, bestFwd < 0, bestStrafe, bestDest);
    }

    private static double hazardScore(Position pos, List<TntHazard> hazards) {
        if (hazards == null || hazards.isEmpty()) return 0.0;
        double total = 0.0;
        for (TntHazard h : hazards) {
            if (Math.abs(pos.y() - h.center().y()) > 3.5) continue;
            double d = pos.horizontalDistance(h.center());
            if (d <= h.lethalRadius()) {
                total -= 1200.0 + (h.lethalRadius() - d) * 300.0;
            } else if (d <= h.outerRadius()) {
                total -= 260.0 + (h.outerRadius() - d) * 90.0;
            } else if (d < h.outerRadius() + 1.0) {
                total -= 30.0 * (h.outerRadius() + 1.0 - d);
            } else {
                total += Math.min(25.0, (d - h.outerRadius()) * 8.0);
            }
        }
        return total;
    }
}
