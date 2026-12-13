package local.revenant.combat;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** Strictly prioritized single-winner intent arbiter per client tick. */
public final class IntentArbiter {
    public enum Priority {
        EMERGENCY_FAILSAFE(0),
        THERMO_EVACUATE(1),
        TNT_DODGE(2),
        SURVIVAL_DEFENSE(3),
        COMBAT_OFFENSE(4),
        LIFECYCLE_QUEST_LOOT(5),
        IDLE_PATROL(6);

        private final int rank;
        Priority(int rank) { this.rank = rank; }
        public int rank() { return rank; }
    }

    public record Intent(Priority priority, String source, Runnable action) {
        public Intent {
            Objects.requireNonNull(priority, "priority");
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(action, "action");
        }

        public static Intent of(Priority priority, String source, Runnable action) {
            return new Intent(priority, source, action);
        }
    }

    private Intent lastCommitted;

    public Intent lastCommitted() { return lastCommitted; }

    public Intent commit(List<Intent> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            lastCommitted = null;
            return null;
        }
        Intent winner = candidates.stream()
                .filter(Objects::nonNull)
                .min(Comparator.comparingInt(i -> i.priority().rank()))
                .orElse(null);
        lastCommitted = winner;
        if (winner != null) winner.action().run();
        return winner;
    }
}
