package local.revenant.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexSorting;
import local.revenant.config.RevenantConfig;
import local.revenant.core.RevenantFightTracker;
import local.revenant.core.RevenantFightTracker.Status;
import local.revenant.core.RevenantFightTracker.ThermoStage;
import local.revenant.core.RevenantFightTracker.TntHazard;
import local.revenant.core.RevenantFrame.Position;
import local.revenant.engine.CryptFarmController;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4fc;

/**
 * 3D world overlay renderer for Auto Revenant Slayer (Minecraft 26.2 StagedVertexBuffer):
 *  - Target hitbox + floating chevron colored by role (Boss Crimson, Miniboss Orange, Ghoul Mint, Loot Gold)
 *  - T5 TNT hazard zones (red center boxes + outer white warning rings)
 *  - T5 Thermonuclear ("Boom!") 7.5m blast danger ring & 9.5m safe ring
 *  - Ground-aligned route breadcrumbs & destination reticle
 */
public final class RevenantWorldRenderer {
    private static final int PATH_CYAN = 0xCC00E5FF;
    private static final int DEST_FILL = 0x3400E5FF;
    private static final int TNT_RED_FILL = 0x55FF2A4B;
    private static final int TNT_RED_OUTLINE = 0xFFFF2A4B;
    private static final int TNT_WHITE_OUTLINE = 0xCCFFD166;
    private static final int THERMO_BLAST_RED = 0xFFFF2A4B;
    private static final int THERMO_SAFE_GREEN = 0xAA5CE1A8;

    private static final int[][] FACES = {
            {0, 1, 5, 4}, {2, 6, 7, 3}, {0, 2, 3, 1},
            {4, 5, 7, 6}, {0, 4, 6, 2}, {1, 3, 7, 5}
    };

    private static final RenderStateDataKey<Frame> FRAME_KEY =
            RenderStateDataKey.create(() -> "autorevenant:world_visuals");
    private static final Frame EMPTY = new Frame(List.of(), null, null, 0, 0, List.of(), List.of());

    private static boolean registered;
    private static StagedVertexBuffer buffer;

    public record ColoredBox(AABB box, int fillColor, int outlineColor) { }
    public record LineSegment(Vec3 from, Vec3 to, int color) { }

    private record Frame(
            List<Vec3> path,
            AABB destination,
            AABB target,
            int targetFillColor,
            int targetOutlineColor,
            List<ColoredBox> boxes,
            List<LineSegment> lines) {
        boolean isEmpty() {
            return path.size() < 2 && destination == null && target == null
                    && boxes.isEmpty() && lines.isEmpty();
        }
    }

    private RevenantWorldRenderer() { }

    public static synchronized void register(
            Supplier<UUID> targetUuidSupplier,
            Function<ClientLevel, RevenantFightTracker.View> viewSupplier) {
        Objects.requireNonNull(targetUuidSupplier);
        Objects.requireNonNull(viewSupplier);
        if (registered) return;
        registered = true;

        LevelExtractionEvents.END_EXTRACTION.register(ctx -> extract(ctx, targetUuidSupplier, viewSupplier));
        LevelRenderEvents.END_MAIN.register(RevenantWorldRenderer::draw);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            if (buffer != null) {
                buffer.close();
                buffer = null;
            }
        });
    }

    public static List<LineSegment> buildHorizontalRing(Position center, double radius, int segments, int color) {
        if (center == null || radius <= 0.1) return List.of();
        int count = Math.clamp(segments, 8, 48);
        double y = center.y() + 0.08;
        List<LineSegment> out = new ArrayList<>(count);
        Vec3 first = null;
        Vec3 prev = null;
        for (int i = 0; i < count; i++) {
            double ang = i * (2.0 * Math.PI / count);
            Vec3 pt = new Vec3(center.x() + Math.cos(ang) * radius, y, center.z() + Math.sin(ang) * radius);
            if (prev != null) out.add(new LineSegment(prev, pt, color));
            else first = pt;
            prev = pt;
        }
        if (prev != null && first != null) out.add(new LineSegment(prev, first, color));
        return List.copyOf(out);
    }

    public static ColoredBox buildTntHazardBox(TntHazard hazard) {
        Position c = hazard.center();
        AABB box = new AABB(c.x() - 0.55, c.y() - 0.05, c.z() - 0.55, c.x() + 0.55, c.y() + 0.35, c.z() + 0.55);
        return new ColoredBox(box, TNT_RED_FILL, TNT_RED_OUTLINE);
    }

    private static void extract(
            LevelExtractionContext context,
            Supplier<UUID> targetUuidSupplier,
            Function<ClientLevel, RevenantFightTracker.View> viewSupplier) {
        FabricRenderState state = (FabricRenderState) context.levelState();
        state.setData(FRAME_KEY, EMPTY);
        try {
            Minecraft client = Minecraft.getInstance();
            CryptFarmController.onRenderFrame(client);
            RevenantConfig cfg = RevenantConfig.getInstance();
            if (!cfg.espEnabled || client.player == null || context.level() != client.level) return;

            List<Vec3> path = List.of();
            AABB destBox = null;
            List<BlockPos> route = CryptFarmController.visualRoute();
            if (!route.isEmpty()) {
                if (cfg.renderBreadcrumbs) {
                    List<Vec3> pts = new ArrayList<>(route.size() + 1);
                    pts.add(client.player.position().add(0, 0.06, 0));
                    for (BlockPos bp : route) {
                        pts.add(new Vec3(bp.getX() + 0.5, resolveSurfaceY(context.level(), bp), bp.getZ() + 0.5));
                    }
                    path = List.copyOf(pts);
                }
                if (cfg.renderDestinationBox) {
                    BlockPos dest = route.getLast();
                    destBox = new AABB(dest.below());
                }
            }

            AABB targetBox = null;
            int targetFill = 0;
            int targetOutline = 0;
            List<ColoredBox> extraBoxes = new ArrayList<>();
            List<LineSegment> extraLines = new ArrayList<>();

            float partialTick = 1.0f;
            try {
                partialTick = context.deltaTracker().getGameTimeDeltaPartialTick(false);
            } catch (Throwable ignored) { }

            if (cfg.renderTargetHitbox) {
                UUID targetUuid = targetUuidSupplier.get();
                Entity target = findEntity(context.level(), targetUuid);
                if (target != null && target.isAlive() && !target.isRemoved()) {
                    Vec3 offset = target.getPosition(partialTick).subtract(target.position());
                    targetBox = target.getBoundingBox().inflate(0.05).move(offset);
                    var role = CryptFarmController.visualTargetRole();
                    targetFill = switch (role) {
                        case BOSS -> 0x40FF3B5C;
                        case MINIBOSS -> 0x3CFF8A3D;
                        case LOOT -> 0x3CFFD166;
                        default -> 0x325CE1A8;
                    };
                    targetOutline = switch (role) {
                        case BOSS -> 0xEEFF3B5C;
                        case MINIBOSS -> 0xEEFF8A3D;
                        case LOOT -> 0xEEFFD166;
                        default -> 0xEE5CE1A8;
                    };
                }
            }

            RevenantFightTracker.View view = context.level() instanceof ClientLevel cl ? viewSupplier.apply(cl) : null;
            if (view != null && view.status() == Status.TRACKING) {
                if (cfg.renderTntEsp && !view.tntHazards().isEmpty()) {
                    for (TntHazard h : view.tntHazards()) {
                        extraBoxes.add(buildTntHazardBox(h));
                        extraLines.addAll(buildHorizontalRing(h.center(), h.outerRadius(), 14, TNT_WHITE_OUTLINE));
                    }
                }
                if (cfg.renderThermoRing && (view.thermoStage() == ThermoStage.CHARGING
                        || view.thermoStage() == ThermoStage.DETONATING)) {
                    Position center = view.thermoCenter();
                    if (center != null) {
                        extraLines.addAll(buildHorizontalRing(center, 7.5, 28, THERMO_BLAST_RED));
                        extraLines.addAll(buildHorizontalRing(center, cfg.thermoSafeDistance, 28, THERMO_SAFE_GREEN));
                    }
                }
            }

            state.setData(FRAME_KEY, new Frame(path, destBox, targetBox, targetFill, targetOutline,
                    List.copyOf(extraBoxes), List.copyOf(extraLines)));
        } catch (Throwable ignored) { }
    }

    private static void draw(LevelRenderContext context) {
        try {
            Frame frame = ((FabricRenderState) context.levelState()).getDataOrDefault(FRAME_KEY, EMPTY);
            if (frame.isEmpty()) return;
            var camera = context.levelState().cameraRenderState;
            if (camera == null || !camera.initialized) return;

            RenderSystem.assertOnRenderThread();
            if (buffer == null) {
                buffer = new StagedVertexBuffer(() -> "autoRevenant world visuals", 256 * 1024);
            }

            RenderType fills = RenderTypes.debugFilledBox();
            RenderType lines = RenderTypes.linesTranslucent();
            Vec3 invCam = camera.pos.scale(-1);

            boolean hasFills = frame.destination() != null || frame.target() != null || !frame.boxes().isEmpty();
            boolean hasLines = frame.path().size() >= 2 || frame.destination() != null || frame.target() != null
                    || !frame.boxes().isEmpty() || !frame.lines().isEmpty();

            try {
                StagedVertexBuffer.Draw fillDraw = null;
                if (hasFills) {
                    fillDraw = buffer.appendDraw(fills.format(), fills.primitiveTopology(), VertexSorting.DISTANCE_TO_ORIGIN);
                    VertexConsumer vc = buffer.getVertexBuilder(fillDraw);
                    if (frame.destination() != null) fillBox(vc, frame.destination().move(invCam), DEST_FILL);
                    if (frame.target() != null) fillBox(vc, frame.target().move(invCam), frame.targetFillColor());
                    for (ColoredBox b : frame.boxes()) fillBox(vc, b.box().move(invCam), b.fillColor());
                }

                StagedVertexBuffer.Draw lineDraw = null;
                if (hasLines) {
                    lineDraw = buffer.appendDraw(lines.format(), lines.primitiveTopology());
                    VertexConsumer vc = buffer.getVertexBuilder(lineDraw);
                    for (int i = 1; i < frame.path().size(); i++) {
                        line(vc, frame.path().get(i - 1).subtract(camera.pos),
                                frame.path().get(i).subtract(camera.pos), camera.viewRotationMatrix, PATH_CYAN);
                    }
                    if (frame.destination() != null) {
                        outline(vc, frame.destination().move(invCam), camera.viewRotationMatrix, PATH_CYAN);
                    }
                    if (frame.target() != null) {
                        outline(vc, frame.target().move(invCam), camera.viewRotationMatrix, frame.targetOutlineColor());
                    }
                    for (ColoredBox b : frame.boxes()) {
                        outline(vc, b.box().move(invCam), camera.viewRotationMatrix, b.outlineColor());
                    }
                    for (LineSegment s : frame.lines()) {
                        line(vc, s.from().subtract(camera.pos), s.to().subtract(camera.pos),
                                camera.viewRotationMatrix, s.color());
                    }
                }

                if (fillDraw != null || lineDraw != null) {
                    buffer.upload();
                    if (fillDraw != null) execute(fills, fillDraw);
                    if (lineDraw != null) execute(lines, lineDraw);
                }
            } finally {
                buffer.endFrame();
            }
        } catch (Throwable ignored) { }
    }

    private static Entity findEntity(ClientLevel level, UUID uuid) {
        if (level == null || uuid == null) return null;
        for (Entity e : level.entitiesForRendering()) {
            if (e != null && uuid.equals(e.getUUID())) return e;
        }
        return null;
    }

    private static double resolveSurfaceY(BlockGetter level, BlockPos feetPos) {
        if (level != null) {
            BlockPos below = feetPos.below();
            BlockState belowState = level.getBlockState(below);
            if (belowState != null && !belowState.isAir()) {
                VoxelShape shape = belowState.getCollisionShape(level, below);
                if (shape != null && !shape.isEmpty()) {
                    return below.getY() + shape.max(Direction.Axis.Y) + 0.06;
                }
            }
        }
        return feetPos.getY() + 0.06;
    }

    private static void execute(RenderType type, StagedVertexBuffer.Draw draw) {
        StagedVertexBuffer.ExecuteInfo info = buffer.getExecuteInfo(draw);
        if (info != null) type.prepare().drawFromBuffer(info);
    }

    private static Vec3 corner(AABB box, int idx) {
        return new Vec3(
                (idx & 1) == 0 ? box.minX : box.maxX,
                (idx & 2) == 0 ? box.minY : box.maxY,
                (idx & 4) == 0 ? box.minZ : box.maxZ);
    }

    private static void fillBox(VertexConsumer vc, AABB box, int color) {
        for (int[] face : FACES) {
            for (int idx : face) {
                Vec3 pt = corner(box, idx);
                vc.addVertex((float) pt.x, (float) pt.y, (float) pt.z).setColor(color);
            }
        }
    }

    private static void outline(VertexConsumer vc, AABB box, Matrix4fc view, int color) {
        for (int idx = 0; idx < 8; idx++) {
            for (int bit = 1; bit <= 4; bit <<= 1) {
                if ((idx & bit) == 0) {
                    line(vc, corner(box, idx), corner(box, idx | bit), view, color);
                }
            }
        }
    }

    private static void line(VertexConsumer vc, Vec3 from, Vec3 to, Matrix4fc view, int color) {
        double fromZ = view.m02() * from.x + view.m12() * from.y + view.m22() * from.z + view.m32();
        double toZ = view.m02() * to.x + view.m12() * to.y + view.m22() * to.z + view.m32();
        double near = -0.05;
        if (fromZ > near && toZ > near) return;
        if ((fromZ > near) != (toZ > near)) {
            Vec3 clipped = from.lerp(to, (near - fromZ) / (toZ - fromZ));
            if (fromZ > near) from = clipped;
            else to = clipped;
        }
        Vec3 dir = to.subtract(from);
        if (dir.lengthSqr() < 1.0E-12) return;
        dir = dir.normalize();
        vc.addVertex((float) from.x, (float) from.y, (float) from.z).setColor(color)
                .setNormal((float) dir.x, (float) dir.y, (float) dir.z).setLineWidth(2.0F);
        vc.addVertex((float) to.x, (float) to.y, (float) to.z).setColor(color)
                .setNormal((float) dir.x, (float) dir.y, (float) dir.z).setLineWidth(2.0F);
    }
}
