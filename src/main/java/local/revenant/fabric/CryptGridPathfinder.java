package local.revenant.fabric;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

import local.revenant.core.RevenantFightTracker.TntHazard;
import local.revenant.core.RevenantFrame.Position;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 3D grid A* pathfinder tailored for Hub Crypts & Graveyard corridors:
 *  - Handles narrow stone tunnels, stairways, wooden bridges, and low 2-block ceilings.
 *  - Penalizes IRON_BARS dead-end crypt alcoves so kiting & evacuation stay in open corridors.
 *  - Supports TNT hazard avoidance and Thermonuclear blast-radius evacuation.
 */
public final class CryptGridPathfinder {
    private static final int MAX_SEARCH_MARGIN = 24;
    private static final int[] DX = { 1, -1, 0, 0, 1, 1, -1, -1 };
    private static final int[] DZ = { 0, 0, 1, -1, 1, -1, 1, -1 };

    private CryptGridPathfinder() { }

    private record Node(BlockPos pos, double g, double f) { }

    public static BlockPos groundedStart(Level level, BlockPos rawStart) {
        if (level == null || rawStart == null) return rawStart;
        if (isStandable(level, rawStart)) return rawStart.immutable();
        if (hasSolidSupport(level, rawStart) && isStandable(level, rawStart.above())) {
            return rawStart.above().immutable();
        }
        for (int dy = -1; dy >= -5; dy--) {
            BlockPos cand = rawStart.offset(0, dy, 0);
            if (isStandable(level, cand)) return cand.immutable();
        }
        BlockPos above = rawStart.above();
        if (isStandable(level, above)) return above.immutable();
        int[] neighborDys = { 0, -1, -2, 1 };
        for (int dy : neighborDys) {
            for (int dir = 0; dir < 4; dir++) {
                BlockPos cand = rawStart.offset(DX[dir], dy, DZ[dir]);
                if (isStandable(level, cand)) return cand.immutable();
            }
        }
        return rawStart.immutable();
    }

    public static BlockPos nearestStandableGoal(Level level, BlockPos rawGoal, int searchRadius) {
        if (level == null || rawGoal == null) return rawGoal;
        if (isStandable(level, rawGoal)) return rawGoal.immutable();
        int r = Math.clamp(searchRadius, 1, 4);
        BlockPos best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        Vec3 rawCenter = Vec3.atBottomCenterOf(rawGoal).add(0, 1.0, 0);
        int[] dys = { 0, -1, 1, -2 };
        for (int ox = -r; ox <= r; ox++) {
            for (int oz = -r; oz <= r; oz++) {
                int hSq = ox * ox + oz * oz;
                if (hSq > r * r) continue;
                for (int dy : dys) {
                    BlockPos cand = rawGoal.offset(ox, dy, oz);
                    if (cand.getY() <= 1 || !isStandable(level, cand)) continue;
                    if (hSq > 1 || Math.abs(dy) > 1) {
                        Vec3 candCenter = Vec3.atBottomCenterOf(cand).add(0, 1.0, 0);
                        var hit = level.clip(new ClipContext(
                                candCenter, rawCenter, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
                        if (hit != null && hit.getType() != HitResult.Type.MISS) {
                            if (hit instanceof BlockHitResult bhr
                                    && !bhr.getBlockPos().equals(rawGoal)
                                    && !bhr.getBlockPos().equals(rawGoal.above())) {
                                continue;
                            }
                        }
                    }
                    double score = hSq + Math.abs(dy) * 1.8;
                    if (score < bestScore) {
                        bestScore = score;
                        best = cand.immutable();
                    }
                }
            }
        }
        return best != null ? best : rawGoal.immutable();
    }

    public static List<BlockPos> findPath(Level level, BlockPos start, BlockPos goal, int goalRadius, int maxExpansions) {
        return findPath(level, start, goal, goalRadius, maxExpansions, true, null, 0.0, 0.0, List.of());
    }

    public static List<BlockPos> findPath(Level level, BlockPos start, BlockPos goal, int goalRadius,
                                          int maxExpansions, boolean allowPartial) {
        return findPath(level, start, goal, goalRadius, maxExpansions, allowPartial, null, 0.0, 0.0, List.of());
    }

    public static List<BlockPos> findPath(Level level, BlockPos start, BlockPos goal, int goalRadius,
                                          int maxExpansions, boolean allowPartial,
                                          Position avoidBlastCenter, double avoidRadius, double avoidPenalty,
                                          List<TntHazard> avoidHazards) {
        if (level == null || start == null || goal == null) return List.of();
        BlockPos startNode = groundedStart(level, start);
        int radius = Math.max(1, goalRadius);
        int budget = Math.clamp(maxExpansions, 64, 4000);
        BlockPos fallbackGoal = isStandable(level, goal) ? goal : nearestStandableGoal(level, goal, 3);
        boolean goalHasFloor = goal.getY() > 2 && (hasFloorWithin(level, goal.getX(), goal.getY(), goal.getZ(), 2)
                || (fallbackGoal != null && fallbackGoal.getY() > 2
                        && hasFloorWithin(level, fallbackGoal.getX(), fallbackGoal.getY(), fallbackGoal.getZ(), 2)));
        boolean strictVerticalArrival = goalHasFloor && Math.abs(startNode.getY() - goal.getY()) >= 2;
        int maxGoalDy = strictVerticalArrival ? 1 : 2;
        if (horizDist(startNode, goal) <= radius && Math.abs(startNode.getY() - goal.getY()) <= maxGoalDy) {
            return List.of(startNode, goal);
        }

        int minX = Math.min(startNode.getX(), goal.getX()) - MAX_SEARCH_MARGIN;
        int maxX = Math.max(startNode.getX(), goal.getX()) + MAX_SEARCH_MARGIN;
        int minZ = Math.min(startNode.getZ(), goal.getZ()) - MAX_SEARCH_MARGIN;
        int maxZ = Math.max(startNode.getZ(), goal.getZ()) + MAX_SEARCH_MARGIN;
        int minY = Math.min(startNode.getY(), goal.getY()) - 10;
        int maxY = Math.max(startNode.getY(), goal.getY()) + 10;

        Map<BlockPos, BlockPos> parent = new HashMap<>(budget);
        Map<BlockPos, Double> bestG = new HashMap<>(budget);
        Map<BlockPos, Boolean> standableCache = new HashMap<>(Math.min(budget * 2, 4096));
        Map<BlockPos, Boolean> alcoveCache = new HashMap<>(Math.min(budget, 2048));
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::f));

        bestG.put(startNode, 0.0);
        double startH = heuristic(startNode, goal);
        open.add(new Node(startNode, 0.0, startH));

        BlockPos closestNode = startNode;
        double closestH = startH;
        int expanded = 0;

        while (!open.isEmpty() && expanded < budget) {
            Node current = open.poll();
            double recordedG = bestG.getOrDefault(current.pos(), Double.POSITIVE_INFINITY);
            if (current.g() > recordedG + 1e-6) continue;
            expanded++;

            BlockPos cur = current.pos();
            if (horizDist(cur, goal) <= radius && Math.abs(cur.getY() - goal.getY()) <= maxGoalDy) {
                return reconstruct(parent, cur);
            }

            double curH = heuristic(cur, goal);
            if (curH < closestH) {
                closestH = curH;
                closestNode = cur;
            }

            double curSurfaceY = surfaceY(level, cur);
            boolean curHeadroom2 = isPassable(level, cur.above(2));
            boolean descendingToLowerGoal = goalHasFloor && cur.getY() > 2
                    && (cur.getY() - goal.getY() >= 2
                            || (startNode.getY() - goal.getY() >= 2 && cur.getY() > goal.getY()));
            int dropAllowance = descendingToLowerGoal
                    ? Math.clamp(Math.max(cur.getY(), startNode.getY()) - goal.getY() + 2, 4, 12)
                    : 4;
            int minDy = -dropAllowance;

            for (int dir = 0; dir < 8; dir++) {
                int dx = DX[dir];
                int dz = DZ[dir];
                boolean diagonal = (dx != 0 && dz != 0);
                int nx = cur.getX() + dx;
                int nz = cur.getZ() + dz;
                if (nx < minX || nx > maxX || nz < minZ || nz > maxZ) continue;

                boolean queuedUpperOrFlat = false;
                for (int dy = 1; dy >= minDy; dy--) {
                    if (diagonal && dy > 0) continue;
                    int ny = cur.getY() + dy;
                    if (ny < minY || ny > maxY || (dy < -3 && ny <= 1)) continue;
                    if (queuedUpperOrFlat && (!descendingToLowerGoal || dy > -2 || ny < goal.getY() - 2)) {
                        continue;
                    }
                    BlockPos next = new BlockPos(nx, ny, nz);
                    if (!standableCache.computeIfAbsent(next, p -> isStandable(level, p))) continue;
                    if (dy == 1) {
                        if (!curHeadroom2 || !isPassable(level, next.above())) continue;
                        if (surfaceY(level, next) - curSurfaceY > 1.15) continue;
                    } else if (dy < 0) {
                        if (!isColumnClearForDrop(level, cur, next)) continue;
                    }
                    if (diagonal) {
                        int yLow = cur.getY();
                        int yHigh = Math.max(cur.getY(), ny) + 1;
                        boolean blockedDiagonal = false;
                        for (int sy = yLow; sy <= yHigh; sy++) {
                            BlockPos sideA = new BlockPos(cur.getX() + dx, sy, cur.getZ());
                            BlockPos sideB = new BlockPos(cur.getX(), sy, cur.getZ() + dz);
                            if (!isPassable(level, sideA) || !isPassable(level, sideB)) {
                                blockedDiagonal = true;
                                break;
                            }
                        }
                        if (blockedDiagonal) continue;
                    }

                    double thinPerchPenalty = (!next.equals(goal) && isThinPerchBlock(level, next.below())) ? 6.0 : 0.0;
                    double alcovePenalty = (horizDist(next, goal) > 2.0
                            && alcoveCache.computeIfAbsent(next, p -> isAlcoveTile(level, p))) ? 4.5 : 0.0;
                    // Gentle wall-hugging penalty so A* naturally walks down corridor center instead of scraping corners.
                    double wallHugPenalty = 0.0;
                    if (horizDist(next, goal) > 1.5 && alcovePenalty == 0.0) {
                        int blockedAdj = 0;
                        for (int wi = 0; wi < 4; wi++) {
                            if (!isPassable(level, next.offset(DX[wi], 1, DZ[wi]))) blockedAdj++;
                        }
                        if (blockedAdj > 0) wallHugPenalty = Math.min(0.70, blockedAdj * 0.35);
                    }
                    double blastPenalty = 0.0;
                    if (avoidBlastCenter != null && avoidRadius > 0.0 && avoidPenalty > 0.0 && horizDist(next, goal) > 1.5) {
                        double dBlast = Math.hypot((next.getX() + 0.5) - avoidBlastCenter.x(),
                                (next.getZ() + 0.5) - avoidBlastCenter.z());
                        if (dBlast <= avoidRadius) {
                            blastPenalty = avoidPenalty * (1.0 - dBlast / (avoidRadius + 0.5));
                        }
                    }
                    double tntPenalty = 0.0;
                    if (avoidHazards != null && !avoidHazards.isEmpty() && horizDist(next, goal) > 1.2) {
                        double px = next.getX() + 0.5;
                        double pz = next.getZ() + 0.5;
                        for (TntHazard h : avoidHazards) {
                            if (Math.abs(next.getY() - h.center().y()) > 3.5) continue;
                            double dTnt = Math.hypot(px - h.center().x(), pz - h.center().z());
                            if (dTnt <= h.lethalRadius()) {
                                tntPenalty = Math.max(tntPenalty, 28.0);
                            } else if (dTnt <= h.outerRadius()) {
                                tntPenalty = Math.max(tntPenalty, 9.0 * (1.0 - dTnt / (h.outerRadius() + 0.5)));
                            }
                        }
                    }

                    double verticalCost = dy > 0 ? 0.65 : (dy < 0 ? 0.35 * -dy : 0.0);
                    double stepCost = (diagonal ? 1.414 : 1.0) + verticalCost
                            + thinPerchPenalty + alcovePenalty + wallHugPenalty + blastPenalty + tntPenalty;
                    double nextG = current.g() + stepCost;
                    if (nextG + 1e-6 < bestG.getOrDefault(next, Double.POSITIVE_INFINITY)) {
                        bestG.put(next, nextG);
                        parent.put(next, cur);
                        open.add(new Node(next, nextG, nextG + heuristic(next, goal)));
                    }
                    if (!descendingToLowerGoal || dy <= -2) {
                        break;
                    }
                    queuedUpperOrFlat = true;
                }
            }
        }

        if (allowPartial && !closestNode.equals(startNode) && closestH + 0.45 < startH) {
            if (open.isEmpty()) {
                boolean nearGoal = horizDist(closestNode, goal) <= Math.max(radius + 2.0, 3.5)
                        && Math.abs(closestNode.getY() - goal.getY()) <= 3;
                if (!nearGoal) return List.of();
                Vec3 from = Vec3.atBottomCenterOf(closestNode).add(0, 1.15, 0);
                Vec3 to = Vec3.atBottomCenterOf(goal).add(0, 0.85, 0);
                var hit = level.clip(new ClipContext(
                        from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
                boolean clearOrGoal = hit == null
                        || hit.getType() == HitResult.Type.MISS
                        || (hit instanceof BlockHitResult bhr && bhr.getBlockPos().equals(goal));
                if (!clearOrGoal) return List.of();
            }
            return reconstruct(parent, closestNode);
        }
        return List.of();
    }

    /**
     * Finds the best reachable open corridor tile at least {@code minSafeDist} away from {@code blastCenter}
     * (used for T5 Thermonuclear evacuation and pre-spawn alcove exit).
     */
    public static BlockPos findOpenEscapeTile(Level level, BlockPos start, Position blastCenter,
                                              double minSafeDist, int maxSearchRadius) {
        if (level == null || start == null || blastCenter == null) return null;
        BlockPos root = groundedStart(level, start);
        int radius = Math.clamp(maxSearchRadius, 4, 24);
        Set<BlockPos> visited = new HashSet<>(512);
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        visited.add(root);
        queue.add(root);

        BlockPos best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        int expansions = 0;

        while (!queue.isEmpty() && expansions < 750) {
            BlockPos cur = queue.poll();
            expansions++;
            double dBlast = Math.hypot((cur.getX() + 0.5) - blastCenter.x(), (cur.getZ() + 0.5) - blastCenter.z());
            double dStart = horizDist(cur, root);
            boolean alcove = isAlcoveTile(level, cur);
            int openNeighbors = countOpenNeighbors(level, cur);

            if (dStart >= 1.5) {
                double score = 0.0;
                if (dBlast >= minSafeDist) {
                    score += 400.0 - Math.abs(dBlast - (minSafeDist + 1.5)) * 12.0 - dStart * 4.5;
                } else {
                    score += dBlast * 28.0 - dStart * 3.0;
                }
                score += openNeighbors * 16.0;
                if (alcove) score -= 120.0;
                if (Math.abs(cur.getY() - root.getY()) > 3) score -= 25.0;
                if (score > bestScore) {
                    bestScore = score;
                    best = cur;
                }
            }

            if (dStart >= radius) continue;
            for (int dir = 0; dir < 4; dir++) {
                int nx = cur.getX() + DX[dir];
                int nz = cur.getZ() + DZ[dir];
                for (int dy = 1; dy >= -2; dy--) {
                    BlockPos next = new BlockPos(nx, cur.getY() + dy, nz);
                    if (visited.contains(next)) continue;
                    if (!isStandable(level, next)) continue;
                    if (dy == 1 && (!isPassable(level, cur.above(2)) || !isPassable(level, next.above()))) continue;
                    if (dy < 0 && !isColumnClearForDrop(level, cur, next)) continue;
                    visited.add(next);
                    queue.add(next);
                    break;
                }
            }
        }
        return best;
    }

    /** True if tile is tucked inside an IRON_BARS crypt alcove or 3-walled dead end. */
    public static boolean isAlcoveTile(Level level, BlockPos feet) {
        if (level == null || feet == null) return false;
        int blockedSides = 0;
        for (int i = 0; i < 4; i++) {
            BlockPos adj = feet.offset(DX[i], 0, DZ[i]);
            BlockState s0 = level.getBlockState(adj);
            BlockState s1 = level.getBlockState(adj.above());
            if ((s0 != null && s0.is(Blocks.IRON_BARS)) || (s1 != null && s1.is(Blocks.IRON_BARS))) {
                return true;
            }
            if (!isPassable(level, adj) || !isPassable(level, adj.above())) {
                blockedSides++;
            }
        }
        return blockedSides >= 3;
    }

    public static int countOpenNeighbors(Level level, BlockPos feet) {
        if (level == null || feet == null) return 0;
        int open = 0;
        for (int i = 0; i < 4; i++) {
            BlockPos adj = feet.offset(DX[i], 0, DZ[i]);
            if (isStandable(level, adj) || isStandable(level, adj.above()) || isStandable(level, adj.below())) {
                open++;
            }
        }
        return open;
    }

    public static boolean isStandable(Level level, BlockPos feet) {
        if (level == null || feet == null) return false;
        if (isPortalBlock(level, feet) || isPortalBlock(level, feet.below())) return false;
        if (!hasSolidSupport(level, feet.below())) return false;
        if (!isFeetWalkable(level, feet) || !isPassable(level, feet.above())) return false;
        if (surfaceY(level, feet) > feet.getY() + 0.20 && !isPassable(level, feet.above(2))) {
            return false;
        }
        return true;
    }

    /**
     * Checks whether the player (full 0.6m body width + 0.08m shoulder margin) can sprint straight from
     * {@code from} to {@code to} along an open corridor without snagging left/right shoulders on block corners.
     */
    public static boolean hasDirectWalkableLine(Level level, Vec3 from, Vec3 to) {
        if (level == null || from == null || to == null) return false;
        double dx = to.x - from.x;
        double dz = to.z - from.z;
        double horiz = Math.hypot(dx, dz);
        if (horiz < 0.4) return true;
        if (horiz > 14.0 || Math.abs(to.y - from.y) > 2.2) return false;

        // Unit perpendicular shoulder vector for player's 0.6m hitbox width (+ margin -> 0.38m each side)
        double perpX = (-dz / horiz) * 0.38;
        double perpZ = (dx / horiz) * 0.38;

        int steps = Math.max(2, (int) Math.ceil(horiz / 0.45));
        double curY = from.y;
        for (int i = 1; i <= steps; i++) {
            double t = i / (double) steps;
            double sx = from.x + dx * t;
            double sz = from.z + dz * t;
            BlockPos base = BlockPos.containing(sx, curY, sz);
            BlockPos valid = null;
            if (isStandable(level, base)) valid = base;
            else if (isStandable(level, base.above()) && surfaceY(level, base.above()) - curY <= 1.15) valid = base.above();
            else if (isStandable(level, base.below())) valid = base.below();
            else if (isStandable(level, base.below(2))) valid = base.below(2);
            if (valid == null) return false;

            double surfY = surfaceY(level, valid);
            if (i < steps) {
                BlockState atTorso = level.getBlockState(valid.above());
                if (atTorso != null && atTorso.is(Blocks.IRON_BARS)) return false;
                // Check left & right shoulders so corner blocks protruding on either side cannot snag the player!
                if (!isShoulderClear(level, sx + perpX, surfY, sz + perpZ)
                        || !isShoulderClear(level, sx - perpX, surfY, sz - perpZ)) {
                    return false;
                }
            }
            curY = surfY;
        }
        var hit = level.clip(new ClipContext(
                from.add(0, 1.3, 0), to.add(0, 1.1, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        return hit == null || hit.getType() == HitResult.Type.MISS;
    }

    private static boolean isShoulderClear(Level level, double x, double surfY, double z) {
        BlockPos shinPos = BlockPos.containing(x, surfY + 0.62, z);
        BlockPos torsoPos = BlockPos.containing(x, surfY + 1.42, z);
        return isPointPassable(level, x, surfY + 0.62, z, shinPos)
                && isPointPassable(level, x, surfY + 1.42, z, torsoPos);
    }

    private static boolean isPointPassable(Level level, double wx, double wy, double wz, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state == null || state.isAir()) return true;
        VoxelShape shape = state.getCollisionShape(level, pos);
        if (shape == null || shape.isEmpty()) return true;
        double lx = wx - pos.getX();
        double ly = wy - pos.getY();
        double lz = wz - pos.getZ();
        for (var box : shape.toAabbs()) {
            if (lx >= box.minX - 0.02 && lx <= box.maxX + 0.02
                    && ly >= box.minY - 0.02 && ly <= box.maxY + 0.02
                    && lz >= box.minZ - 0.02 && lz <= box.maxZ + 0.02) {
                return false;
            }
        }
        return true;
    }

    /**
     * Probes left-front vs right-front shoulders when colliding with a slight corner obstruction.
     * Returns +1 to slide RIGHT (D) when left is blocked and right is open,
     * -1 to slide LEFT (A) when right is blocked and left is open, or 0 if symmetric.
     */
    public static int detectCornerSlideDirection(Level level, Vec3 feetPos, float yawDeg) {
        if (level == null || feetPos == null) return 0;
        double yawRad = Math.toRadians(yawDeg);
        double fwdX = -Math.sin(yawRad);
        double fwdZ = Math.cos(yawRad);
        // Minecraft left vector relative to (fwdX, fwdZ) is (+fwdZ, -fwdX)
        double leftX = fwdZ;
        double leftZ = -fwdX;

        double probeFwd = 0.72;
        double probeSide = 0.42;
        double lx = feetPos.x + fwdX * probeFwd + leftX * probeSide;
        double lz = feetPos.z + fwdZ * probeFwd + leftZ * probeSide;
        double rx = feetPos.x + fwdX * probeFwd - leftX * probeSide;
        double rz = feetPos.z + fwdZ * probeFwd - leftZ * probeSide;

        boolean leftClear = isShoulderClear(level, lx, feetPos.y, lz);
        boolean rightClear = isShoulderClear(level, rx, feetPos.y, rz);
        if (!leftClear && rightClear) return 1;   // Left obstructed -> slide RIGHT (D)
        if (!rightClear && leftClear) return -1;  // Right obstructed -> slide LEFT (A)

        // Probe slightly wider (0.85m side) if close front shoulders are both clipped at a skewed angle
        double wideSide = 0.85;
        boolean wideLeft = isShoulderClear(level, feetPos.x + fwdX * 0.55 + leftX * wideSide, feetPos.y,
                feetPos.z + fwdZ * 0.55 + leftZ * wideSide);
        boolean wideRight = isShoulderClear(level, feetPos.x + fwdX * 0.55 - leftX * wideSide, feetPos.y,
                feetPos.z + fwdZ * 0.55 - leftZ * wideSide);
        if (!wideLeft && wideRight) return 1;
        if (!wideRight && wideLeft) return -1;
        return 0;
    }

    /**
     * Greedy line-of-sight string-pulling to collapse jagged grid steps into smooth human-like corner waypoints.
     */
    public static List<BlockPos> smoothPath(Level level, List<BlockPos> rawPath) {
        if (level == null || rawPath == null || rawPath.size() <= 2) {
            return rawPath == null ? List.of() : rawPath;
        }
        List<BlockPos> smoothed = new ArrayList<>();
        int anchor = 0;
        smoothed.add(rawPath.get(0));
        while (anchor < rawPath.size() - 1) {
            int furthest = anchor + 1;
            int maxLook = Math.min(rawPath.size() - 1, anchor + 12);
            Vec3 from = Vec3.atBottomCenterOf(rawPath.get(anchor));
            for (int probe = maxLook; probe > anchor + 1; probe--) {
                Vec3 to = Vec3.atBottomCenterOf(rawPath.get(probe));
                if (hasDirectWalkableLine(level, from, to)) {
                    furthest = probe;
                    break;
                }
            }
            smoothed.add(rawPath.get(furthest));
            anchor = furthest;
        }
        return List.copyOf(smoothed);
    }

    /**
     * Returns true ONLY for genuine full-block step-ups (> 0.55m climb), never stairs or slabs!
     */
    public static boolean needsJumpAt(Level level, Vec3 feetPos, float yawDeg) {
        if (level == null || feetPos == null) return false;
        double yawRad = Math.toRadians(yawDeg);
        double fx = -Math.sin(yawRad);
        double fz = Math.cos(yawRad);
        BlockPos ahead = BlockPos.containing(feetPos.x + fx * 0.78, feetPos.y + 0.05, feetPos.z + fz * 0.78);
        BlockState state = level.getBlockState(ahead);
        if (state == null || state.isAir()) return false;
        VoxelShape shape = state.getCollisionShape(level, ahead);
        if (shape == null || shape.isEmpty()) return false;
        double topY = ahead.getY() + shape.max(Direction.Axis.Y);
        double climb = topY - feetPos.y;
        // Stairs & slabs have climb <= 0.55 and auto-step smoothly; only jump for real 0.6..1.25 ledges.
        return climb > 0.55 && climb <= 1.25 && isPassable(level, ahead.above()) && isPassable(level, ahead.above(2));
    }

    public static boolean hasFloorWithin(Level level, int x, int startY, int z, int maxDrop) {
        if (level == null) return false;
        for (int dy = 0; dy <= maxDrop; dy++) {
            int y = startY - dy;
            if (y < -64) return false;
            if (hasSolidSupport(level, new BlockPos(x, y, z))) return true;
        }
        return false;
    }

    private static List<BlockPos> reconstruct(Map<BlockPos, BlockPos> parent, BlockPos end) {
        List<BlockPos> path = new ArrayList<>();
        BlockPos cur = end;
        while (cur != null) {
            path.add(cur);
            cur = parent.get(cur);
        }
        Collections.reverse(path);
        return path.size() >= 2 ? List.copyOf(path) : List.of();
    }

    private static double horizDist(BlockPos a, BlockPos b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    private static double heuristic(BlockPos a, BlockPos b) {
        double dx = Math.abs(a.getX() - b.getX());
        double dz = Math.abs(a.getZ() - b.getZ());
        double dy = Math.abs(a.getY() - b.getY());
        double min = Math.min(dx, dz);
        double max = Math.max(dx, dz);
        return (1.414 * min + (max - min) + dy * 1.15) * 1.05;
    }

    private static boolean isColumnClearForDrop(Level level, BlockPos from, BlockPos to) {
        int topY = Math.max(from.getY() + 1, to.getY() + 1);
        for (int y = to.getY(); y <= topY; y++) {
            BlockPos check = new BlockPos(to.getX(), y, to.getZ());
            if (y == to.getY() ? !isFeetWalkable(level, check) : !isPassable(level, check)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isPortalBlock(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state == null || state.isAir()) return false;
        return state.is(Blocks.END_PORTAL) || state.is(Blocks.END_PORTAL_FRAME) || state.is(Blocks.NETHER_PORTAL);
    }

    private static boolean isThinPerchBlock(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state == null || state.isAir()) return false;
        if (state.getBlock() instanceof CrossCollisionBlock || state.getBlock() instanceof WallBlock) {
            return true;
        }
        VoxelShape shape = state.getCollisionShape(level, pos);
        if (shape == null || shape.isEmpty()) return false;
        double spanX = shape.max(Direction.Axis.X) - shape.min(Direction.Axis.X);
        double spanZ = shape.max(Direction.Axis.Z) - shape.min(Direction.Axis.Z);
        return spanX <= 0.45 || spanZ <= 0.45;
    }

    private static boolean hasSolidSupport(Level level, BlockPos floor) {
        BlockState state = level.getBlockState(floor);
        if (state == null || state.isAir() || state.is(Blocks.LAVA)) return false;
        VoxelShape shape = state.getCollisionShape(level, floor);
        return shape != null && !shape.isEmpty();
    }

    private static boolean isFeetWalkable(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state == null || state.isAir()) return true;
        VoxelShape shape = state.getCollisionShape(level, pos);
        if (shape == null || shape.isEmpty()) return true;
        return shape.max(Direction.Axis.Y) <= 0.55;
    }

    private static boolean isPassable(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state == null || state.isAir()) return true;
        VoxelShape shape = state.getCollisionShape(level, pos);
        return shape == null || shape.isEmpty();
    }

    private static double surfaceY(Level level, BlockPos feet) {
        BlockState feetState = level.getBlockState(feet);
        if (feetState != null && !feetState.isAir()) {
            VoxelShape feetShape = feetState.getCollisionShape(level, feet);
            if (feetShape != null && !feetShape.isEmpty()) {
                return feet.getY() + feetShape.max(Direction.Axis.Y);
            }
        }
        BlockPos below = feet.below();
        BlockState belowState = level.getBlockState(below);
        if (belowState != null && !belowState.isAir()) {
            VoxelShape belowShape = belowState.getCollisionShape(level, below);
            if (belowShape != null && !belowShape.isEmpty()) {
                return below.getY() + belowShape.max(Direction.Axis.Y);
            }
        }
        return feet.getY();
    }
}
