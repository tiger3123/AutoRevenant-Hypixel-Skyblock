package local.revenant.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import local.revenant.core.RevenantFrame.Body;
import local.revenant.core.RevenantFrame.Position;
import local.revenant.core.RevenantFrame.Signal;
import local.revenant.core.RevenantFrame.TntMarker;
import local.revenant.core.RevenantFrame.TntMarkerKind;
import local.revenant.core.RevenantLabels.Evidence;

/**
 * Deterministic state tracker for Revenant Horror T1-T4 and Atoned Horror T5 encounters.
 * Tracks boss HP, T5 33% TNT frenzy threshold, clustered TNT hazard zones, Thermonuclear ("Boom!" + Bedrock)
 * 5-second charge countdown, Redemption (+500k TNT heal) diagnostics, and Crypt farm targets.
 */
public final class RevenantFightTracker {
    public static final long MAX_T4_HP = 1_500_000L;
    public static final long MAX_T5_HP = 10_000_000L;
    public static final long T5_FRENZY_HP = 3_333_333L;
    public static final int THERMO_CHARGE_TICKS = 100; // 5.0 seconds
    private static final int TRACKING_GRACE = 40;

    public enum Status { WAITING, TRACKING, LOST, SUCCEEDED, FAILED }
    public enum ThermoStage { NONE, CHARGING, DETONATING, ENDED }
    public enum FarmTarget {
        CRYPT_GHOUL,
        GOLDEN_GHOUL,
        ZOMBIE,
        REVENANT_SYCOPHANT,
        REVENANT_CHAMPION,
        DEFORMED_REVENANT,
        ATONED_CHAMPION,
        ATONED_REVENANT;

        public boolean isMiniboss() {
            return this == REVENANT_SYCOPHANT
                    || this == REVENANT_CHAMPION
                    || this == DEFORMED_REVENANT
                    || this == ATONED_CHAMPION
                    || this == ATONED_REVENANT;
        }
    }

    public record TntHazard(Position center, double lethalRadius, double outerRadius, long firstSeenTick, boolean airborne) { }

    public record View(
            Status status,
            int tier,
            UUID boss,
            long tick,
            Long hp,
            long maxHp,
            Integer secondsLeft,
            boolean tntFrenzy,
            boolean t4Enraged,
            ThermoStage thermoStage,
            Long thermoStartedTick,
            Long thermoDeadlineTick,
            Position thermoCenter,
            List<TntHazard> tntHazards,
            int bedrockCount,
            int redemptionHeals) { }

    public record Observation(View view, Map<UUID, FarmTarget> farmTargets, boolean pendingBoss) { }

    public static long maxHpForTier(int tier) {
        return switch (Math.clamp(tier, 1, 5)) {
            case 1 -> 500L;
            case 2 -> 20_000L;
            case 3 -> 400_000L;
            case 4 -> MAX_T4_HP;
            default -> MAX_T5_HP;
        };
    }

    private final UUID session;
    private final String player;
    private final int targetTier;
    private final LinkedHashSet<UUID> retired = new LinkedHashSet<>();
    private long tick = -1;
    private long candidateTick;
    private UUID candidate;
    private UUID terminalBoss;
    private Status terminalStatus;
    private Fight fight;

    public RevenantFightTracker(UUID session, String player, int targetTier) {
        this.session = Objects.requireNonNull(session);
        this.player = Objects.requireNonNull(player);
        this.targetTier = Math.clamp(targetTier, 1, 5);
    }

    public UUID trackedBoss() {
        return fight == null ? null : fight.id;
    }

    public int targetTier() {
        return targetTier;
    }

    public static Set<UUID> namedRevenants(RevenantFrame frame) {
        Set<UUID> matches = new HashSet<>();
        RevenantLabels.associate(frame).forEach((id, evidence) -> {
            if (!evidence.otherMob() && !evidence.tiers().isEmpty()) matches.add(id);
        });
        return Set.copyOf(matches);
    }

    public View accept(RevenantFrame frame) {
        return acceptLive(frame, false).view();
    }

    public Observation acceptLive(RevenantFrame frame, boolean classifyFarmTargets) {
        if (!session.equals(frame.session()) || !player.equals(frame.player()) || frame.tick() <= tick) {
            return new Observation(view(), Map.of(), false);
        }
        tick = frame.tick();
        Map<UUID, Evidence> labels = RevenantLabels.associate(frame);
        updateFight(frame, labels);
        boolean pendingBoss = fight == null && frame.bodies().stream().map(Body::id)
                .anyMatch(id -> !retired.contains(id) && ownedTargetBoss(labels.get(id)));

        var targets = new LinkedHashMap<UUID, FarmTarget>();
        if (classifyFarmTargets && fight == null && !pendingBoss) {
            for (Body body : frame.bodies()) {
                Evidence evidence = labels.get(body.id());
                if (evidence != null) {
                    if (!evidence.tiers().isEmpty() || !evidence.owners().isEmpty()) continue;
                    if (evidence.mobs().size() == 1) {
                        switch (evidence.mobs().iterator().next()) {
                            case CRYPT_GHOUL -> targets.put(body.id(), FarmTarget.CRYPT_GHOUL);
                            case GOLDEN_GHOUL -> targets.put(body.id(), FarmTarget.GOLDEN_GHOUL);
                            case ZOMBIE -> targets.put(body.id(), FarmTarget.ZOMBIE);
                            case REVENANT_SYCOPHANT -> targets.put(body.id(), FarmTarget.REVENANT_SYCOPHANT);
                            case REVENANT_CHAMPION -> targets.put(body.id(), FarmTarget.REVENANT_CHAMPION);
                            case DEFORMED_REVENANT -> targets.put(body.id(), FarmTarget.DEFORMED_REVENANT);
                            case ATONED_CHAMPION -> targets.put(body.id(), FarmTarget.ATONED_CHAMPION);
                            case ATONED_REVENANT -> targets.put(body.id(), FarmTarget.ATONED_REVENANT);
                            case OTHER -> { }
                        }
                        continue;
                    }
                }
                // Fallback for Crypt/Golden Ghouls whose ArmorStand nameplate briefly lagged behind movement.
                if (body.goldenArmor()) {
                    targets.put(body.id(), FarmTarget.GOLDEN_GHOUL);
                } else if (body.chainArmor()) {
                    targets.put(body.id(), FarmTarget.CRYPT_GHOUL);
                }
            }
        }
        return new Observation(view(), Map.copyOf(targets), pendingBoss);
    }

    private void updateFight(RevenantFrame frame, Map<UUID, Evidence> labels) {
        if (fight != null && !contradicted(labels.get(fight.id))) {
            Status outcome = outcome(frame);
            if (outcome != null) {
                finish(outcome);
                return;
            }
        }
        Body body = updateIdentity(frame, labels);
        if (fight == null) return;

        if (body != null) {
            Evidence bossEvidence = labels.get(fight.id);
            if (bossEvidence != null && bossEvidence.contradictsOwner(player)) {
                bossEvidence = null;
            }
            fight.observe(body, bossEvidence, frame, tick);
            for (Signal signal : frame.signals()) {
                if (fight.id.equals(signal.boss())) fight.signal(signal, tick);
            }
        }
    }

    private Status outcome(RevenantFrame frame) {
        boolean success = false;
        boolean failure = false;
        for (Signal signal : frame.signals()) {
            if (!fight.id.equals(signal.boss())) continue;
            success |= signal.kind() == RevenantFrame.SignalKind.SUCCESS;
            failure |= signal.kind() == RevenantFrame.SignalKind.FAILED;
        }
        if (success == failure) return null;
        return success ? Status.SUCCEEDED : Status.FAILED;
    }

    private boolean contradicted(Evidence evidence) {
        if (evidence == null) return false;
        if (evidence.contradictsOwner(player)) return true;
        String token = RevenantLabels.tierToken(targetTier);
        boolean wrongExplicit = evidence.tiers().stream()
                .anyMatch(t -> !"ANY".equals(t) && !token.equals(t));
        if (wrongExplicit) return true;
        return evidence.otherMob() && evidence.tiers().isEmpty() && evidence.owners().isEmpty();
    }

    private Body updateIdentity(RevenantFrame frame, Map<UUID, Evidence> labels) {
        if (fight != null) {
            Evidence evidence = labels.get(fight.id);
            if (contradicted(evidence)) {
                finish(null);
            } else {
                for (Body body : frame.bodies()) {
                    if (fight.id.equals(body.id())) return body;
                }
                if (tick - fight.lastSeen <= TRACKING_GRACE) return null;
                finish(null);
            }
        }

        Body possible = null;
        for (Body body : frame.bodies()) {
            Evidence evidence = labels.get(body.id());
            if (retired.contains(body.id()) || !ownedTargetBoss(evidence)) continue;
            if (possible != null) {
                candidate = null;
                return null;
            }
            possible = body;
        }
        if (possible == null) {
            candidate = null;
            return null;
        }
        if (possible.id().equals(candidate) && tick > candidateTick && tick - candidateTick <= 6) {
            fight = new Fight(possible.id(), tick, targetTier);
            terminalBoss = null;
            terminalStatus = null;
            candidate = null;
            return possible;
        }
        candidate = possible.id();
        candidateTick = tick;
        return null;
    }

    private boolean ownedTargetBoss(Evidence evidence) {
        return evidence != null && evidence.matchesTier(targetTier) && evidence.ownedBy(player);
    }

    private void finish(Status status) {
        if (status != null) {
            retired.add(fight.id);
            if (retired.size() > 64) retired.removeFirst();
        }
        terminalBoss = status == null ? null : fight.id;
        terminalStatus = status;
        fight = null;
    }

    public View view() {
        if (fight == null) {
            return new View(
                    terminalStatus == null ? Status.WAITING : terminalStatus,
                    targetTier,
                    terminalBoss,
                    tick,
                    null,
                    maxHpForTier(targetTier),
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
        }
        return fight.view(tick);
    }

    /** Clusters contiguous RED_TERRACOTTA / WHITE_TERRACOTTA / AIRBORNE_TNT markers into compact hazard zones. */
    static List<TntHazard> clusterTntMarkers(List<TntMarker> markers, long tick) {
        if (markers == null || markers.isEmpty()) return List.of();
        List<Position> reds = new ArrayList<>();
        List<Position> whites = new ArrayList<>();
        List<Position> airborne = new ArrayList<>();
        for (TntMarker m : markers) {
            switch (m.kind()) {
                case RED_CENTER -> reds.add(m.position());
                case WHITE_RING -> whites.add(m.position());
                case AIRBORNE_TNT -> airborne.add(m.position());
            }
        }
        List<TntHazard> clusters = new ArrayList<>();
        boolean[] usedRed = new boolean[reds.size()];
        for (int i = 0; i < reds.size(); i++) {
            if (usedRed[i]) continue;
            usedRed[i] = true;
            double sx = reds.get(i).x(), sy = reds.get(i).y(), sz = reds.get(i).z();
            int count = 1;
            for (int j = i + 1; j < reds.size(); j++) {
                if (usedRed[j]) continue;
                if (reds.get(i).horizontalDistance(reds.get(j)) <= 3.2
                        && Math.abs(reds.get(i).y() - reds.get(j).y()) <= 2.5) {
                    usedRed[j] = true;
                    sx += reds.get(j).x();
                    sy += reds.get(j).y();
                    sz += reds.get(j).z();
                    count++;
                }
            }
            Position center = new Position(sx / count, sy / count, sz / count);
            clusters.add(new TntHazard(center, 1.9, 3.4, tick, false));
        }
        // Any white ring far from a red cluster still registers as an outer warning zone.
        boolean[] usedWhite = new boolean[whites.size()];
        for (int i = 0; i < whites.size(); i++) {
            if (usedWhite[i]) continue;
            Position w = whites.get(i);
            boolean coveredByRed = clusters.stream().anyMatch(c -> c.center().horizontalDistance(w) <= 3.6);
            if (coveredByRed) continue;
            usedWhite[i] = true;
            double sx = w.x(), sy = w.y(), sz = w.z();
            int count = 1;
            for (int j = i + 1; j < whites.size(); j++) {
                if (usedWhite[j]) continue;
                if (w.horizontalDistance(whites.get(j)) <= 3.2) {
                    usedWhite[j] = true;
                    sx += whites.get(j).x();
                    sy += whites.get(j).y();
                    sz += whites.get(j).z();
                    count++;
                }
            }
            clusters.add(new TntHazard(new Position(sx / count, sy / count, sz / count), 1.6, 3.1, tick, false));
        }
        for (Position air : airborne) {
            boolean matchesGround = clusters.stream().anyMatch(c -> c.center().horizontalDistance(air) <= 2.2);
            if (!matchesGround) {
                clusters.add(new TntHazard(air, 1.9, 3.3, tick, true));
            }
        }
        return List.copyOf(clusters);
    }

    private static final class Fight {
        private final UUID id;
        private final int tier;
        private final long maxHp;
        private long lastSeen = -1;
        private Long previousHp;
        private Long hp;
        private Integer seconds;
        private boolean tntFrenzy;
        private boolean t4Enraged;
        private ThermoStage thermoStage = ThermoStage.NONE;
        private Long thermoStartedTick;
        private Long thermoDeadlineTick;
        private Position thermoCenter;
        private int thermoQuietTicks;
        private int stationaryTicks;
        private List<TntHazard> tntHazards = List.of();
        private int bedrockCount;
        private int redemptionHeals;

        private Fight(UUID id, long tick, int tier) {
            this.id = id;
            this.tier = tier;
            this.maxHp = maxHpForTier(tier);
            this.lastSeen = tick - 1;
        }

        private void observe(Body body, Evidence evidence, RevenantFrame frame, long tick) {
            Long observedHp = evidence == null ? null : evidence.hp();
            if (observedHp != null) {
                if (tier == 5 && previousHp != null && observedHp - previousHp >= 380_000L) {
                    redemptionHeals++;
                }
                hp = observedHp;
                previousHp = observedHp;
                if (tier == 5 && observedHp <= T5_FRENZY_HP) {
                    tntFrenzy = true;
                }
            }
            Integer observedSeconds = evidence == null ? null : evidence.secondsLeft();
            if (observedSeconds != null) seconds = observedSeconds;

            boolean boomLabel = evidence != null && evidence.boomAlert();
            if (body.horizSpeed() <= 0.025) {
                stationaryTicks++;
            } else {
                stationaryTicks = 0;
            }

            if (tier == 5) {
                tntHazards = clusterTntMarkers(frame.tntMarkers(), tick);
                bedrockCount = frame.bedrockBlocks().size();
                boolean bedrockClusterNearBoss = bedrockCount >= 4
                        && frame.bedrockBlocks().stream().anyMatch(b -> b.horizontalDistance(body.feet()) <= 7.5);
                boolean thermoDetectedNow = boomLabel
                        || (bedrockClusterNearBoss && (stationaryTicks >= 4 || (seconds != null && seconds <= 152)));
                if (thermoDetectedNow) {
                    thermoQuietTicks = 0;
                    if (thermoStage == ThermoStage.NONE || thermoStage == ThermoStage.ENDED) {
                        thermoStage = ThermoStage.CHARGING;
                        thermoStartedTick = tick;
                        thermoDeadlineTick = tick + THERMO_CHARGE_TICKS;
                        thermoCenter = body.feet();
                    } else if (thermoStage == ThermoStage.CHARGING && thermoDeadlineTick != null
                            && tick >= thermoDeadlineTick - 10L) {
                        thermoStage = ThermoStage.DETONATING;
                    }
                } else if (thermoStage == ThermoStage.CHARGING || thermoStage == ThermoStage.DETONATING) {
                    thermoQuietTicks++;
                    boolean expired = thermoDeadlineTick != null && tick >= thermoDeadlineTick + 25L;
                    if (expired || (thermoQuietTicks >= 8 && bedrockCount == 0 && !boomLabel && body.horizSpeed() > 0.06)) {
                        thermoStage = ThermoStage.ENDED;
                        thermoStartedTick = null;
                        thermoDeadlineTick = null;
                        thermoCenter = null;
                    }
                }
            } else {
                tntHazards = List.of();
                bedrockCount = 0;
                thermoStage = ThermoStage.NONE;
            }
            lastSeen = tick;
        }

        private void signal(Signal signal, long tick) {
            switch (signal.kind()) {
                case THERMO_STARTED -> {
                    if (tier == 5 && (thermoStage == ThermoStage.NONE || thermoStage == ThermoStage.ENDED)) {
                        thermoStage = ThermoStage.CHARGING;
                        thermoStartedTick = tick;
                        thermoDeadlineTick = tick + THERMO_CHARGE_TICKS;
                        thermoCenter = signal.position();
                    }
                }
                case THERMO_ENDED -> {
                    thermoStage = ThermoStage.ENDED;
                    thermoStartedTick = null;
                    thermoDeadlineTick = null;
                    thermoCenter = null;
                }
                case ENRAGE_STARTED -> t4Enraged = true;
                case ENRAGE_ENDED -> t4Enraged = false;
                case SUCCESS, FAILED -> { }
            }
        }

        private View view(long tick) {
            boolean visible = lastSeen == tick;
            return new View(
                    visible ? Status.TRACKING : Status.LOST,
                    tier,
                    id,
                    tick,
                    visible ? hp : null,
                    maxHp,
                    visible ? seconds : null,
                    tntFrenzy,
                    t4Enraged,
                    visible ? thermoStage : ThermoStage.NONE,
                    visible ? thermoStartedTick : null,
                    visible ? thermoDeadlineTick : null,
                    visible ? thermoCenter : null,
                    visible ? tntHazards : List.of(),
                    visible ? bedrockCount : 0,
                    redemptionHeals);
        }
    }
}
