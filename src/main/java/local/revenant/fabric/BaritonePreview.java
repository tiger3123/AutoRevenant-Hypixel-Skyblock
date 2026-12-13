package local.revenant.fabric;

import java.util.List;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.pathing.calc.IPath;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalNear;
import baritone.api.pathing.movement.ActionCosts;
import baritone.api.utils.BetterBlockPos;
import baritone.api.utils.PathCalculationResult;
import baritone.pathing.calc.AStarPathFinder;
import baritone.pathing.movement.CalculationContext;
import baritone.utils.pathing.Favoring;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

public final class BaritonePreview {
    public record Route(List<BlockPos> positions, double ticks) { }

    private BaritonePreview() { }

    public static Route preview(Minecraft client, BlockPos target, boolean near) {
        if (!RevenantObserverClient.isEligibleWorld(client) || BaritoneAPI.getSettings().slowPath.value) return null;
        IBaritone baritone = BaritoneAPI.getProvider().getPrimaryBaritone();
        var player = baritone.getPlayerContext();
        if (player.player() != client.player || player.world() != client.level) return null;
        Goal goal = near ? new GoalNear(target, 1) : new GoalBlock(target);
        return calculate(player.playerFeet(), goal, new SurveyContext(baritone));
    }

    public static Route previewToward(Minecraft client, BlockPos target, int goalRadius) {
        if (!RevenantObserverClient.isEligibleWorld(client) || target == null) return null;
        try {
            IBaritone baritone = BaritoneAPI.getProvider().getPrimaryBaritone();
            if (baritone == null) return null;
            var player = baritone.getPlayerContext();
            if (player.player() != client.player || player.world() != client.level) return null;
            Goal goal = new GoalNear(target, Math.max(1, goalRadius));
            return calculateSegment(player.playerFeet(), goal, new SurveyContext(baritone));
        } catch (Throwable ignored) {
            return null;
        }
    }

    static Route calculateSegment(BetterBlockPos start, Goal goal, CalculationContext context) {
        var finder = new AStarPathFinder(start, start.getX(), start.getY(), start.getZ(), goal,
                new Favoring(null, context), context);
        PathCalculationResult result = finder.calculate(15, 30);
        if ((result.getType() != PathCalculationResult.Type.SUCCESS_TO_GOAL
                && result.getType() != PathCalculationResult.Type.SUCCESS_SEGMENT)
                || result.getPath().isEmpty()) {
            return null;
        }
        IPath path = result.getPath().get();
        if (path.positions().size() < 2) return null;
        return new Route(path.positions().stream().map(pos -> new BlockPos(pos.getX(), pos.getY(), pos.getZ())).toList(),
                path.ticksRemainingFrom(0));
    }

    static Route calculate(BetterBlockPos start, Goal goal, CalculationContext context) {
        var finder = new AStarPathFinder(start, start.getX(), start.getY(), start.getZ(), goal,
                new Favoring(null, context), context);
        PathCalculationResult result = finder.calculate(25, 50);
        if (result.getType() != PathCalculationResult.Type.SUCCESS_TO_GOAL) return null;
        IPath path = result.getPath().orElseThrow();
        return new Route(path.positions().stream().map(pos -> new BlockPos(pos.getX(), pos.getY(), pos.getZ())).toList(),
                path.ticksRemainingFrom(0));
    }

    private static final class SurveyContext extends CalculationContext {
        private SurveyContext(IBaritone baritone) { super(baritone); }

        @Override public double costOfPlacingAt(int x, int y, int z, BlockState state) { return ActionCosts.COST_INF; }
        @Override public double breakCostMultiplierAt(int x, int y, int z, BlockState state) { return ActionCosts.COST_INF; }
        @Override public double placeBucketCost() { return ActionCosts.COST_INF; }
    }
}
