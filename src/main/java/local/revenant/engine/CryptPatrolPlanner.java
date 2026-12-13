package local.revenant.engine;

import local.revenant.fabric.CryptGridPathfinder;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Random;

/**
 * Calm Hub Crypts corridor patrol planner incorporating V39 anti-oscillation guarantees:
 *  - Initializes roam heading from current player yaw (never arbitrary 0 rad snap).
 *  - Favors forward corridor continuity, avoids IRON_BARS dead-end alcoves.
 *  - Applies a cooldown and calm suspend when no reachable patrol goal exists so the player
 *    stands peacefully instead of jittering left/right or spinning in place.
 */
public final class CryptPatrolPlanner {
    private static final double TWO_PI = Math.PI * 2.0;

    private final Random random;
    private double exploreAngle;
    private boolean angleInitialized;
    private long nextSearchAllowedTick;
    private int consecutiveFailures;
    private BlockPos activeGoal;
    private List<BlockPos> activeRoute = List.of();
    private long goalChosenTick;
    private BlockPos lastGoal;

    public CryptPatrolPlanner() {
        this(new Random());
    }

    public CryptPatrolPlanner(Random random) {
        this.random = random;
    }

    public void reset() {
        angleInitialized = false;
        nextSearchAllowedTick = 0L;
        consecutiveFailures = 0;
        activeGoal = null;
        activeRoute = List.of();
        goalChosenTick = 0L;
        lastGoal = null;
    }

    public BlockPos activeGoal() { return activeGoal; }
    public List<BlockPos> activeRoute() { return activeRoute; }
    public boolean isSuspended(long tick) { return tick < nextSearchAllowedTick; }
    public int consecutiveFailures() { return consecutiveFailures; }

    public void clearRoute() {
        activeGoal = null;
        activeRoute = List.of();
    }

    public void noteRouteBlocked(long tick) {
        clearRoute();
        consecutiveFailures++;
        long backoff = consecutiveFailures >= 3 ? 60L : 25L;
        nextSearchAllowedTick = Math.max(nextSearchAllowedTick, tick + backoff);
    }

    /**
     * Returns an active patrol route through Hub Crypts, or an empty list if standing calmly on cooldown
     * or no open corridor destination was found.
     */
    public List<BlockPos> update(Level level, BlockPos playerPos, float playerYawDeg, long tick) {
        if (level == null || playerPos == null) return List.of();
        if (!angleInitialized) {
            double yawRad = Math.toRadians(playerYawDeg);
            // Minecraft forward unit vector is (-sin(yaw), cos(yaw))
            exploreAngle = Math.atan2(Math.cos(yawRad), -Math.sin(yawRad));
            angleInitialized = true;
        }

        if (activeGoal != null && !activeRoute.isEmpty()) {
            double dist = Math.hypot(playerPos.getX() - activeGoal.getX(), playerPos.getZ() - activeGoal.getZ());
            if (dist <= 3.4 || tick - goalChosenTick > 150L) {
                lastGoal = activeGoal;
                clearRoute();
                // Gentle natural turn drift ahead so patrol flows continuously around corners.
                exploreAngle = normalizeAngle(exploreAngle + (random.nextDouble() - 0.5) * 0.55);
            } else {
                return activeRoute;
            }
        }

        if (tick < nextSearchAllowedTick) {
            return List.of();
        }

        BlockPos start = CryptGridPathfinder.groundedStart(level, playerPos);
        BlockPos bestGoal = null;
        List<BlockPos> bestPath = List.of();
        double bestScore = Double.NEGATIVE_INFINITY;

        double[] offsets = { 0.0, 0.40, -0.40, 0.90, -0.90, 1.50, -1.50, Math.PI };
        int[] radii = { 12, 8 };
        int pathAttempts = 0;

        for (double off : offsets) {
            if (pathAttempts >= 4) break;
            double angle = normalizeAngle(exploreAngle + off);
            double ux = Math.cos(angle);
            double uz = Math.sin(angle);
            for (int r : radii) {
                if (pathAttempts >= 4) break;
                int gx = start.getX() + (int) Math.round(ux * r);
                int gz = start.getZ() + (int) Math.round(uz * r);
                BlockPos rawCand = new BlockPos(gx, start.getY(), gz);
                BlockPos cand = CryptGridPathfinder.nearestStandableGoal(level, rawCand, 2);
                if (cand == null || !CryptGridPathfinder.isStandable(level, cand)) continue;
                if (Math.hypot(cand.getX() - start.getX(), cand.getZ() - start.getZ()) < 4.5) continue;
                if (lastGoal != null && cand.distSqr(lastGoal) <= 9.0) continue;
                if (CryptGridPathfinder.isAlcoveTile(level, cand)) continue;

                pathAttempts++;
                List<BlockPos> path = CryptGridPathfinder.findPath(level, start, cand, 2, 360, false);
                if (path.size() < 3) continue;

                double alignment = Math.cos(off); // +1 straight ahead, -1 behind
                int openNeighbors = CryptGridPathfinder.countOpenNeighbors(level, cand);
                double score = alignment * 45.0 + openNeighbors * 10.0 + Math.min(16.0, path.size()) * 1.4
                        - Math.abs(cand.getY() - start.getY()) * 4.0;
                if (score > bestScore) {
                    bestScore = score;
                    bestGoal = cand;
                    bestPath = path;
                }
                break; // Found valid radius along this ray
            }
            if (bestScore >= 60.0) break;
        }

        if (bestGoal != null && !bestPath.isEmpty()) {
            activeGoal = bestGoal;
            activeRoute = CryptGridPathfinder.smoothPath(level, bestPath);
            goalChosenTick = tick;
            consecutiveFailures = 0;
            exploreAngle = Math.atan2(bestGoal.getZ() - start.getZ(), bestGoal.getX() - start.getX());
            return activeRoute;
        }

        consecutiveFailures++;
        long backoff = consecutiveFailures >= 3 ? 60L : 25L;
        nextSearchAllowedTick = tick + backoff;
        exploreAngle = normalizeAngle(exploreAngle + (random.nextBoolean() ? 1.15 : -1.15));
        return List.of();
    }

    private static double normalizeAngle(double a) {
        double r = a % TWO_PI;
        if (r > Math.PI) r -= TWO_PI;
        if (r < -Math.PI) r += TWO_PI;
        return r;
    }
}
