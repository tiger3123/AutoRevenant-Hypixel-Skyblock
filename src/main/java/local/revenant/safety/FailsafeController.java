package local.revenant.safety;

import java.util.Random;
import java.util.UUID;

import local.revenant.safety.WatchdogDetector.Threat;
import local.revenant.safety.WatchdogDetector.ThreatLevel;

/** All callbacks run on the client thread; no sleeping or delayed background input. */
public final class FailsafeController {
    public enum State { NORMAL, DEFENSIVE_EVADE, EMERGENCY_ABORT }
    public enum Idle { SNEAK, LOOK, STRAFE_LEFT, STRAFE_RIGHT }
    public enum Action { LOBBY_AND_DISCONNECT, LOBBY_ONLY, PAUSE_ONLY }
    public record Options(Action abortAction, boolean suspiciousMicroGlance) {
        public static Options defaults() { return new Options(Action.PAUSE_ONLY, true); }
    }
    public interface Actions {
        void halt();
        void clearInputs();
        void deflect(UUID entity, double degrees);
        void idle(Idle behavior, long durationMs);
        void command(String command);
        boolean connected();
        void disconnect();
        void notifyUser(String message);
    }
    private final Random random;
    private State state = State.NORMAL;
    private Action latchedAbortAction = Action.PAUSE_ONLY;
    private long clearSince = -1;
    private long evadeUntil;
    private long nextIdle;
    private long commandAt;
    private long commandTick = -1;
    private long resumeAt;
    private long elevatedSince = -1;
    private long quietDuration;
    private boolean disconnected;

    public FailsafeController() { this(new Random()); }
    public FailsafeController(Random random) { this.random = random; }
    public State state() { return state; }
    public Action latchedAbortAction() { return latchedAbortAction; }
    public boolean locked() { return state == State.EMERGENCY_ABORT; }
    public boolean allowsCombat(long nowMs) { return state == State.NORMAL && nowMs >= resumeAt; }
    public boolean allowsEmergencyUtility(long nowMs) { return state != State.EMERGENCY_ABORT; }

    public void triggerEmergencyAbort(long tick, long nowMs, Actions actions) {
        triggerEmergencyAbort(tick, nowMs, actions, Action.PAUSE_ONLY);
    }

    public void triggerEmergencyAbort(long tick, long nowMs, Actions actions, Action abortAction) {
        if (state != State.EMERGENCY_ABORT) {
            state = State.EMERGENCY_ABORT;
            latchedAbortAction = abortAction == null ? Action.PAUSE_ONLY : abortAction;
            actions.halt();
            actions.clearInputs();
            commandAt = nowMs + 150;
            actions.notifyUser("autoRevenant: emergency abort; press J manually to reactivate.");
        }
    }

    public void update(Threat threat, long tick, long nowMs, Actions actions) {
        update(threat, tick, nowMs, actions, Options.defaults());
    }

    public void update(Threat threat, long tick, long nowMs, Actions actions, Options options) {
        Options opts = options == null ? Options.defaults() : options;
        Action abortAction = opts.abortAction() == null ? Action.PAUSE_ONLY : opts.abortAction();
        boolean elevated = threat.level().ordinal() >= ThreatLevel.ELEVATED.ordinal();
        if (!elevated) elevatedSince = -1;
        else if (elevatedSince < 0) elevatedSince = nowMs;
        if (state != State.EMERGENCY_ABORT && (threat.level() == ThreatLevel.CRITICAL
                || elevatedSince >= 0 && nowMs - elevatedSince >= 5000)) {
            state = State.EMERGENCY_ABORT;
            latchedAbortAction = abortAction;
            actions.halt();
            actions.clearInputs();
            commandAt = nowMs + 150;
            actions.notifyUser("autoRevenant: emergency abort; press J manually to reactivate.");
        }
        if (state == State.EMERGENCY_ABORT) {
            actions.clearInputs();
            if (latchedAbortAction == Action.PAUSE_ONLY) {
                return;
            }
            if (commandTick < 0 && nowMs >= commandAt) {
                if (actions.connected()) actions.command(random.nextBoolean() ? "lobby" : "hub");
                commandTick = tick;
            }
            if (latchedAbortAction == Action.LOBBY_AND_DISCONNECT
                    && !disconnected && commandTick >= 0 && tick - commandTick >= 20) {
                if (actions.connected()) actions.disconnect();
                disconnected = true;
            }
            return;
        }
        if (state == State.NORMAL && threat.level() == ThreatLevel.SUSPICIOUS) {
            if (opts.suspiciousMicroGlance() && nowMs >= nextIdle) {
                actions.idle(Idle.LOOK, 150 + random.nextInt(100));
                nextIdle = nowMs + 1000 + random.nextInt(1000);
            }
        }
        if (state == State.NORMAL && elevated) {
            state = State.DEFENSIVE_EVADE;
            actions.halt();
            actions.clearInputs();
            actions.deflect(threat.entity(), (random.nextBoolean() ? 1 : -1) * (45 + random.nextDouble() * 45));
            quietDuration = 3000 + random.nextInt(2001);
            evadeUntil = nowMs + quietDuration;
            clearSince = -1;
            nextIdle = nowMs + 500;
            actions.notifyUser("autoRevenant: defensive pause.");
        }
        if (state == State.DEFENSIVE_EVADE) {
            if (threat.level() != ThreatLevel.NONE) clearSince = -1;
            else if (clearSince < 0) clearSince = nowMs;
            if (clearSince >= 0 && nowMs >= evadeUntil && nowMs - clearSince >= quietDuration) {
                actions.clearInputs();
                state = State.NORMAL;
                resumeAt = nowMs + Math.round(120 + Math.exp(4.25 + 0.35 * random.nextGaussian()));
                return;
            }
            if (nowMs >= nextIdle) {
                Idle idle = Idle.values()[random.nextInt(Idle.values().length)];
                actions.idle(idle, idle == Idle.SNEAK ? 150 + random.nextInt(101) : 200 + random.nextInt(201));
                nextIdle = nowMs + 600 + random.nextInt(601);
            }
        }
    }
}
