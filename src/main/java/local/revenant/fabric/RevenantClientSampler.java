package local.revenant.fabric;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import local.revenant.core.RevenantFrame;
import local.revenant.core.RevenantFrame.Body;
import local.revenant.core.RevenantFrame.Label;
import local.revenant.core.RevenantFrame.LabelSource;
import local.revenant.core.RevenantFrame.Position;
import local.revenant.core.RevenantFrame.TntMarker;
import local.revenant.core.RevenantFrame.TntMarkerKind;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Display.TextDisplay;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Per-tick client world sampler producing pure {@link RevenantFrame} snapshots.
 * Tracks Zombie velocities, ArmorStand/TextDisplay nameplates, airborne TNT entities,
 * and baseline-diffed RED_TERRACOTTA / WHITE_TERRACOTTA / BEDROCK arena changes during boss fights.
 */
public final class RevenantClientSampler {
    private static final int RANGE = 64;

    private UUID observedBoss;
    private final Map<UUID, Position> previousZombiePos = new HashMap<>();
    private final Set<BlockPos> baselineRedTerracotta = new HashSet<>();
    private final Set<BlockPos> baselineWhiteTerracotta = new HashSet<>();
    private final Set<BlockPos> baselineBedrock = new HashSet<>();
    private boolean baselineCaptured;

    public void reset() {
        observedBoss = null;
        previousZombiePos.clear();
        baselineRedTerracotta.clear();
        baselineWhiteTerracotta.clear();
        baselineBedrock.clear();
        baselineCaptured = false;
    }

    public RevenantFrame sample(ClientLevel level, LocalPlayer player, UUID session, long tick, UUID boss) {
        if (level == null || player == null || (player.position() != null && !isFiniteEntity(player))) {
            String safeName = (player != null && player.getGameProfile() != null && player.getGameProfile().name() != null)
                    ? player.getGameProfile().name()
                    : "Player";
            return new RevenantFrame(RevenantFrame.VERSION, session, tick, safeName,
                    List.of(), List.of(), List.of(), List.of(), List.of());
        }
        if (!Objects.equals(boss, observedBoss)) {
            observedBoss = boss;
            baselineRedTerracotta.clear();
            baselineWhiteTerracotta.clear();
            baselineBedrock.clear();
            baselineCaptured = false;
        }

        Map<UUID, Body> bodies = new LinkedHashMap<>();
        Map<UUID, Position> currentZombiePos = new HashMap<>();
        List<Label> labels = new ArrayList<>();
        List<TntMarker> tntMarkers = new ArrayList<>();
        List<Position> bedrockBlocks = new ArrayList<>();

        for (Entity entity : level.entitiesForRendering()) {
            if (entity == null || !entity.isAlive() || !isFiniteEntity(entity)) continue;
            double distSq = entity.distanceToSqr(player);
            if (!Double.isFinite(distSq) || distSq > RANGE * RANGE) continue;

            if (entity instanceof Zombie zombie) {
                UUID id = zombie.getUUID();
                Position pos = position(zombie);
                Position prev = previousZombiePos.get(id);
                double speed = prev == null ? 0.0 : prev.horizontalDistance(pos);
                currentZombiePos.put(id, pos);
                bodies.put(id, new Body(id, pos, speed, hasGoldenArmor(zombie), hasChainArmor(zombie)));
                addLabel(labels, id, id, pos, LabelSource.ENTITY, zombie.getCustomName());
            } else if (entity instanceof ArmorStand stand) {
                UUID id = stand.getUUID();
                Position pos = position(stand);
                Component standName = stand.getCustomName();
                if (standName == null && stand.hasCustomName()) standName = stand.getName();
                addLabel(labels, id, null, pos, LabelSource.ARMOR_STAND, standName);
                if (boss != null) {
                    ItemStack helmet = stand.getItemBySlot(EquipmentSlot.HEAD);
                    if (helmet.is(Items.TNT)) {
                        tntMarkers.add(new TntMarker(pos, TntMarkerKind.AIRBORNE_TNT));
                    }
                }
            } else if (entity instanceof TextDisplay display) {
                Position pos = position(display);
                var state = display.textRenderState();
                addLabel(labels, display.getUUID(), null, pos, LabelSource.TEXT_DISPLAY,
                        state == null ? display.getCustomName() : state.text());
            } else if (boss != null && entity instanceof PrimedTnt) {
                tntMarkers.add(new TntMarker(position(entity), TntMarkerKind.AIRBORNE_TNT));
            } else if (boss != null && entity instanceof FallingBlockEntity falling) {
                BlockState state = falling.getBlockState();
                if (state != null && state.is(Blocks.TNT)) {
                    tntMarkers.add(new TntMarker(position(entity), TntMarkerKind.AIRBORNE_TNT));
                }
            }
        }

        previousZombiePos.clear();
        previousZombiePos.putAll(currentZombiePos);

        var cfg = local.revenant.config.RevenantConfig.getInstance();
        boolean needArenaScan = cfg.dodgeTnt
                || cfg.thermoStrategy != local.revenant.config.RevenantConfig.ThermoStrategy.FACETANK_MELEE;
        if (boss != null && bodies.containsKey(boss) && needArenaScan) {
            Position playerPos = position(player);
            Position bossPos = bodies.get(boss).feet();
            if (!baselineCaptured) {
                captureBaseline(level, playerPos, bossPos);
                baselineCaptured = true;
            }
            // Scan arena terracotta/bedrock at 10Hz (every 2 ticks) to keep render thread lightweight.
            if ((tick & 1L) == 0L || tntMarkers.isEmpty()) {
                scanArenaHazards(level, playerPos, bossPos, tntMarkers, bedrockBlocks);
            }
        } else if (boss == null) {
            baselineRedTerracotta.clear();
            baselineWhiteTerracotta.clear();
            baselineBedrock.clear();
            baselineCaptured = false;
        }

        String name = player.getGameProfile() != null && player.getGameProfile().name() != null
                ? player.getGameProfile().name()
                : "Player";
        return new RevenantFrame(
                RevenantFrame.VERSION,
                session,
                tick,
                name,
                List.copyOf(bodies.values()),
                labels,
                tntMarkers,
                bedrockBlocks,
                List.of());
    }

    private void captureBaseline(ClientLevel level, Position playerPos, Position bossPos) {
        captureBaselineAround(level, playerPos, 16);
        if (playerPos.horizontalDistance(bossPos) > 5.0) {
            captureBaselineAround(level, bossPos, 14);
        }
    }

    private void captureBaselineAround(ClientLevel level, Position center, int radius) {
        BlockPos origin = BlockPos.containing(center.x(), center.y(), center.z());
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int bx = origin.getX() + dx;
                int bz = origin.getZ() + dz;
                if (!level.hasChunk(bx >> 4, bz >> 4)) continue;
                for (int dy = -3; dy <= 2; dy++) {
                    BlockPos p = new BlockPos(bx, origin.getY() + dy, bz);
                    BlockState state = level.getBlockState(p);
                    if (state.is(Blocks.DYED_TERRACOTTA.red())) {
                        baselineRedTerracotta.add(p.immutable());
                    } else if (state.is(Blocks.DYED_TERRACOTTA.white())) {
                        baselineWhiteTerracotta.add(p.immutable());
                    } else if (state.is(Blocks.BEDROCK)) {
                        baselineBedrock.add(p.immutable());
                    }
                }
            }
        }
    }

    private void scanArenaHazards(ClientLevel level, Position playerPos, Position bossPos,
                                  List<TntMarker> tntOut, List<Position> bedrockOut) {
        Set<BlockPos> visited = new HashSet<>(512);
        scanRegion(level, playerPos, 13, visited, tntOut, bedrockOut);
        if (playerPos.horizontalDistance(bossPos) > 4.0) {
            scanRegion(level, bossPos, 11, visited, tntOut, bedrockOut);
        }
    }

    private void scanRegion(ClientLevel level, Position center, int radius, Set<BlockPos> visited,
                            List<TntMarker> tntOut, List<Position> bedrockOut) {
        BlockPos origin = BlockPos.containing(center.x(), center.y(), center.z());
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radius * radius) continue;
                int bx = origin.getX() + dx;
                int bz = origin.getZ() + dz;
                if (!level.hasChunk(bx >> 4, bz >> 4)) continue;
                for (int dy = -3; dy <= 1; dy++) {
                    int by = origin.getY() + dy;
                    cursor.set(bx, by, bz);
                    BlockState state = level.getBlockState(cursor);
                    boolean isRed = state.is(Blocks.DYED_TERRACOTTA.red());
                    boolean isWhite = !isRed && state.is(Blocks.DYED_TERRACOTTA.white());
                    boolean isBedrock = !isRed && !isWhite && state.is(Blocks.BEDROCK);
                    if (!isRed && !isWhite && !isBedrock) continue;

                    BlockPos imm = cursor.immutable();
                    if (!visited.add(imm)) continue;
                    Position blockCenter = new Position(bx + 0.5, by + 1.0, bz + 0.5);
                    if (isRed && !baselineRedTerracotta.contains(imm)) {
                        tntOut.add(new TntMarker(blockCenter, TntMarkerKind.RED_CENTER));
                    } else if (isWhite && !baselineWhiteTerracotta.contains(imm)) {
                        tntOut.add(new TntMarker(blockCenter, TntMarkerKind.WHITE_RING));
                    } else if (isBedrock && !baselineBedrock.contains(imm)) {
                        bedrockOut.add(blockCenter);
                    }
                }
            }
        }
    }

    private static boolean hasGoldenArmor(Zombie zombie) {
        return isGoldenPiece(zombie.getItemBySlot(EquipmentSlot.CHEST))
                || isGoldenPiece(zombie.getItemBySlot(EquipmentSlot.HEAD))
                || isGoldenPiece(zombie.getItemBySlot(EquipmentSlot.LEGS))
                || isGoldenPiece(zombie.getItemBySlot(EquipmentSlot.FEET));
    }

    private static boolean isGoldenPiece(ItemStack stack) {
        return stack != null && !stack.isEmpty() && (stack.is(Items.GOLDEN_CHESTPLATE)
                || stack.is(Items.GOLDEN_HELMET) || stack.is(Items.GOLDEN_LEGGINGS) || stack.is(Items.GOLDEN_BOOTS));
    }

    private static boolean hasChainArmor(Zombie zombie) {
        return isChainPiece(zombie.getItemBySlot(EquipmentSlot.CHEST))
                || isChainPiece(zombie.getItemBySlot(EquipmentSlot.LEGS))
                || isChainPiece(zombie.getItemBySlot(EquipmentSlot.FEET));
    }

    private static boolean isChainPiece(ItemStack stack) {
        return stack != null && !stack.isEmpty() && (stack.is(Items.CHAINMAIL_CHESTPLATE)
                || stack.is(Items.CHAINMAIL_HELMET) || stack.is(Items.CHAINMAIL_LEGGINGS) || stack.is(Items.CHAINMAIL_BOOTS));
    }

    private static boolean isFiniteEntity(Entity entity) {
        if (entity == null || entity.position() == null) return false;
        var pos = entity.position();
        return Double.isFinite(pos.x) && Double.isFinite(pos.y) && Double.isFinite(pos.z)
                && Double.isFinite(entity.getX())
                && Double.isFinite(entity.getY())
                && Double.isFinite(entity.getZ());
    }

    private static Position position(Entity entity) {
        if (!isFiniteEntity(entity)) return new Position(0.0, 64.0, 0.0);
        return new Position(entity.getX(), entity.getY(), entity.getZ());
    }

    private static void addLabel(List<Label> labels, UUID id, UUID subject, Position position, LabelSource source,
                                 Component component) {
        if (component == null) return;
        String text = component.getString();
        if (text.length() <= 256 && !text.isBlank()) {
            labels.add(new Label(id, subject, position, source, text));
        }
    }
}
