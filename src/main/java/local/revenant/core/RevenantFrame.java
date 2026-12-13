package local.revenant.core;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable per-tick snapshot of Hub Crypts / Revenant Slayer world state.
 * Pure data only — zero Minecraft entity/level references so all logic is deterministically testable offline.
 */
public record RevenantFrame(
        int version,
        UUID session,
        long tick,
        String player,
        List<Body> bodies,
        List<Label> labels,
        List<TntMarker> tntMarkers,
        List<Position> bedrockBlocks,
        List<Signal> signals) {

    public static final int VERSION = 1;

    public RevenantFrame {
        if (version != VERSION || tick < 0 || tick > Long.MAX_VALUE - 1000) {
            throw new IllegalArgumentException("Unsupported frame version or invalid tick");
        }
        Objects.requireNonNull(session);
        if (player == null || player.isBlank()) throw new IllegalArgumentException("Missing player");
        bodies = List.copyOf(bodies);
        labels = List.copyOf(labels);
        tntMarkers = List.copyOf(tntMarkers);
        bedrockBlocks = List.copyOf(bedrockBlocks);
        signals = List.copyOf(signals);
    }

    public record Position(double x, double y, double z) {
        public Position {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("Non-finite position");
            }
        }

        public double horizontalDistance(Position other) {
            return Math.hypot(x - other.x, z - other.z);
        }

        public double distance(Position other) {
            return Math.hypot(horizontalDistance(other), y - other.y);
        }
    }

    public record Body(UUID id, Position feet, double horizSpeed, boolean goldenArmor, boolean chainArmor) {
        public Body {
            Objects.requireNonNull(id);
            Objects.requireNonNull(feet);
        }
    }

    public enum LabelSource { ENTITY, ARMOR_STAND, TEXT_DISPLAY }

    public record Label(UUID id, UUID subject, Position position, LabelSource source, String text) {
        public Label {
            Objects.requireNonNull(id);
            Objects.requireNonNull(position);
            Objects.requireNonNull(source);
            Objects.requireNonNull(text);
        }
    }

    public enum TntMarkerKind { RED_CENTER, WHITE_RING, AIRBORNE_TNT }

    public record TntMarker(Position position, TntMarkerKind kind) {
        public TntMarker {
            Objects.requireNonNull(position);
            Objects.requireNonNull(kind);
        }
    }

    public enum SignalKind {
        THERMO_STARTED,
        THERMO_ENDED,
        ENRAGE_STARTED,
        ENRAGE_ENDED,
        SUCCESS,
        FAILED
    }

    public record Signal(SignalKind kind, UUID boss, Position position) {
        public Signal {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(boss);
        }
    }
}
