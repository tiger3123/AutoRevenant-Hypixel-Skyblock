package local.revenant.safety;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import local.revenant.core.RevenantFrame.Position;

/** Tick-based heuristics. A missing sample breaks continuity rather than fabricating motion. */
public final class WatchdogDetector {
    public static final int WINDOW_TICKS = 10;
    public enum ThreatLevel { NONE, SUSPICIOUS, ELEVATED, CRITICAL }
    public record Sample(UUID id, Position position, Position eye, Position look,
                         boolean spectator, boolean invisible, boolean excluded) { }
    public record Metrics(double meanAngularSpeed, double directionConsistency, double radialVariance,
                          double meanRadius, int gazeTicks, int orbitTicks) { }
    public record Threat(ThreatLevel level, UUID entity, Metrics metrics) {
        public static Threat none() { return new Threat(ThreatLevel.NONE, null, null); }
    }
    public record Options(boolean orbitDetect, boolean gazeDetect, boolean staffTabCheck) {
        public static Options defaults() { return new Options(true, true, true); }
    }
    private record Polar(double radius, double angle) { }
    private static final class Track {
        private final ArrayDeque<Polar> window = new ArrayDeque<>();
        private final ArrayDeque<Position> positions = new ArrayDeque<>();
        private final ArrayDeque<Long> teleportTicks = new ArrayDeque<>();
        private long tick = Long.MIN_VALUE;
        private int gaze;
        private int orbit;
        private int overhead;
    }
    private final Map<UUID, Track> tracks = new HashMap<>();
    private long lastTick = -1;
    private Threat previous = Threat.none();
    private Options lastOptions = Options.defaults();

    public void reset() {
        tracks.clear();
        lastTick = -1;
        previous = Threat.none();
        lastOptions = Options.defaults();
    }

    public static boolean isStaff(String text) {
        if (text == null) return false;
        String upper = text.toUpperCase(java.util.Locale.ROOT);
        return upper.contains("[ADMIN]") || upper.contains("[GM]") || upper.contains("[MOD]")
                || upper.contains("[OWNER]") || upper.contains("[BUILD TEAM]");
    }

    public Threat update(long tick, Position player, Position playerEye, List<Sample> samples) {
        return update(tick, player, playerEye, samples, List.of(), Options.defaults());
    }

    public Threat update(long tick, Position player, Position playerEye, List<Sample> samples, List<String> tabListEntries) {
        return update(tick, player, playerEye, samples, tabListEntries, Options.defaults());
    }

    public Threat update(long tick, Position player, Position playerEye, List<Sample> samples,
                         List<String> tabListEntries, Options options) {
        Options opts = options == null ? Options.defaults() : options;
        if (!opts.equals(lastOptions)) {
            for (Track track : tracks.values()) {
                if (!opts.orbitDetect()) {
                    track.window.clear();
                    track.positions.clear();
                    track.orbit = 0;
                }
                if (!opts.gazeDetect()) {
                    track.gaze = 0;
                }
            }
            previous = Threat.none();
            lastOptions = opts;
        }
        if (opts.staffTabCheck() && tabListEntries != null) {
            for (String entry : tabListEntries) {
                if (isStaff(entry)) {
                    previous = new Threat(ThreatLevel.CRITICAL, null, new Metrics(0, 1.0, 0, 0, 999, 999));
                    return previous;
                }
            }
        }
        if (tick <= lastTick) return previous;
        lastTick = tick;
        Set<UUID> seen = new HashSet<>();
        List<Threat> threats = new ArrayList<>();
        for (Sample sample : samples) {
            if (sample.excluded() || !finite(sample.position()) || !finite(sample.eye()) || !finite(sample.look())
                    || player.distance(sample.position()) > 32 || !seen.add(sample.id())) continue;
            Track track = tracks.computeIfAbsent(sample.id(), ignored -> new Track());
            if (track.tick != tick - 1) {
                track.window.clear();
                track.positions.clear();
                track.teleportTicks.clear();
                track.gaze = 0;
                track.orbit = 0;
                track.overhead = 0;
            }
            track.tick = tick;
            boolean scrutiny = opts.gazeDetect() && (sample.spectator() || sample.invisible())
                    && player.distance(sample.position()) <= 16;
            track.gaze = scrutiny && gazeDot(sample.eye(), sample.look(), playerEye) > 0.965 ? track.gaze + 1 : 0;
            double radius = 0;
            double variance = 0;
            double angular = 0;
            double consistency = 0;
            boolean orbit = false;
            if (opts.orbitDetect()) {
                double dx = sample.position().x() - player.x();
                double dz = sample.position().z() - player.z();
                double horiz = Math.hypot(dx, dz);
                double dy = sample.position().y() - player.y();
                boolean botLike = sample.invisible() || sample.spectator();
                boolean hoveringAbove = botLike && horiz <= 2.2 && dy >= 1.8 && dy <= 5.2;
                track.overhead = hoveringAbove ? track.overhead + 1 : 0;
                if (botLike && !track.positions.isEmpty()) {
                    double jumpDist = track.positions.getLast().distance(sample.position());
                    if (jumpDist >= 3.0 && player.distance(sample.position()) <= 7.5) {
                        track.teleportTicks.addLast(tick);
                    }
                }
                while (!track.teleportTicks.isEmpty() && tick - track.teleportTicks.getFirst() > 15) {
                    track.teleportTicks.removeFirst();
                }
                track.window.addLast(new Polar(horiz, Math.atan2(dz, dx)));
                if (track.window.size() > WINDOW_TICKS) track.window.removeFirst();
                track.positions.addLast(sample.position());
                if (track.positions.size() > WINDOW_TICKS) track.positions.removeFirst();
                radius = track.window.stream().mapToDouble(Polar::radius).average().orElseThrow();
                double meanRadius = radius;
                variance = track.window.stream().mapToDouble(p -> square(p.radius() - meanRadius)).average().orElseThrow();
                double directions = 0;
                Polar before = null;
                for (Polar polar : track.window) {
                    if (before != null) {
                        double delta = Math.atan2(Math.sin(polar.angle() - before.angle()), Math.cos(polar.angle() - before.angle()));
                        angular += delta;
                        directions += Math.signum(delta);
                    }
                    before = polar;
                }
                int intervals = track.window.size() - 1;
                angular = intervals == 0 ? 0 : angular / intervals;
                consistency = intervals == 0 ? 0 : Math.abs(directions) / intervals;
                double travel = 0;
                Position prevPos = null;
                for (Position pos : track.positions) {
                    if (prevPos != null) travel += prevPos.distance(pos);
                    prevPos = pos;
                }
                orbit = track.window.size() == WINDOW_TICKS && Math.abs(angular) + 1e-12 >= Math.toRadians(10)
                        && consistency >= 0.85 && variance <= 0.30
                        && radius + 1e-6 >= 1.5 && radius - 1e-6 <= 5.5
                        && travel >= 1.0;
                track.orbit = orbit ? track.orbit + 1 : 0;
            } else {
                track.window.clear();
                track.positions.clear();
                track.teleportTicks.clear();
                track.orbit = 0;
                track.overhead = 0;
            }
            ThreatLevel level = track.orbit >= 40 || track.gaze >= 90 || track.overhead >= 25 || track.teleportTicks.size() >= 5 ? ThreatLevel.CRITICAL
                    : orbit || track.gaze >= 30 || track.overhead >= 8 || track.teleportTicks.size() >= 3 ? ThreatLevel.ELEVATED
                    : scrutiny ? ThreatLevel.SUSPICIOUS : ThreatLevel.NONE;
            threats.add(new Threat(level, sample.id(), new Metrics(angular, consistency, variance, radius, track.gaze, track.orbit)));
        }
        tracks.keySet().retainAll(seen);
        previous = threats.stream().filter(threat -> threat.level() != ThreatLevel.NONE)
                .max(java.util.Comparator.comparing(Threat::level).thenComparing(Threat::entity)).orElse(Threat.none());
        return previous;
    }

    private static double gazeDot(Position eye, Position look, Position target) {
        double dx = target.x() - eye.x(), dy = target.y() - eye.y(), dz = target.z() - eye.z();
        double length = Math.sqrt(square(dx) + square(dy) + square(dz));
        double lookLength = Math.sqrt(square(look.x()) + square(look.y()) + square(look.z()));
        return length == 0 || lookLength == 0 ? 0 : (dx * look.x() + dy * look.y() + dz * look.z()) / (length * lookLength);
    }

    private static double square(double value) { return value * value; }

    private static boolean finite(Position position) {
        return Double.isFinite(position.x()) && Double.isFinite(position.y()) && Double.isFinite(position.z());
    }
}
