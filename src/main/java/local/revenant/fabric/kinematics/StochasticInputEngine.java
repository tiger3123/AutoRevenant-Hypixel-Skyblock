package local.revenant.fabric.kinematics;

import java.util.Random;

/** Monotonic-millisecond input scheduler. The caller applies the returned intent on the client thread. */
public final class StochasticInputEngine {
    public record Click(boolean press, boolean held, boolean release) { }
    public record Motion(boolean forward, boolean backward, boolean left, boolean right, boolean jump, boolean sprint) { }
    private final Random random;
    private long readyAt;
    private long nextClick;
    private long releaseAt;
    private boolean held;
    private long nextRightClick;
    private long rightReleaseAt;
    private boolean rightHeld;
    private long lastCombatInterval;
    private long lastRightInterval;
    private int combatBurstCounter;
    private int combatBurstPauseAt = 9;
    private long phaseUntil;
    private boolean left;
    private long forwardReleaseUntil;

    public StochasticInputEngine() { this(new Random()); }
    public StochasticInputEngine(Random random) { this.random = random; }
    public long reactionDelayMs() { return Math.round(120 + Math.exp(4.25 + 0.35 * random.nextGaussian())); }
    public long clickIntervalMs() {
        double weibull = 115 * Math.pow(-Math.log1p(-random.nextDouble()), 1 / 3.6);
        return Math.round(Math.clamp(weibull, 80, 1000.0 / 7.5));
    }

    /** Exact Voidgloom-calibrated human melee click interval (6.0-9.0 CPS, mostly 7-8 CPS). */
    public long combatClickIntervalMs(boolean urgentBurst) {
        double center = urgentBurst ? 127.0 : 131.0;
        double sample = center + random.nextGaussian() * 10.5;
        combatBurstCounter++;
        if (combatBurstCounter >= combatBurstPauseAt) {
            combatBurstCounter = 0;
            combatBurstPauseAt = 8 + random.nextInt(6);
            sample += 12.0 + random.nextInt(14);
        } else if (!urgentBurst && random.nextInt(25) == 0) {
            sample += 18.0 + random.nextInt(15);
        }
        long interval = Math.round(Math.clamp(sample, 111.0, 166.0));
        if (interval == lastCombatInterval) {
            interval = Math.clamp(interval + (random.nextBoolean() ? 4L : -4L), 111L, 166L);
        }
        lastCombatInterval = interval;
        return interval;
    }

    public long rightClickIntervalMs() {
        double sample = 135.0 + random.nextGaussian() * 11.0;
        if (random.nextInt(14) == 0) {
            sample += 10.0 + random.nextInt(12);
        }
        long interval = Math.round(Math.clamp(sample, 111.0, 166.0));
        if (interval == lastRightInterval) {
            interval = Math.clamp(interval + (random.nextBoolean() ? 5L : -5L), 111L, 166L);
        }
        lastRightInterval = interval;
        return interval;
    }

    public long holdDurationMs() { return 45 + random.nextInt(66); }
    public boolean strafingLeft(long nowMs) {
        if (nowMs >= phaseUntil) {
            left = !left;
            phaseUntil = nowMs + 400 + random.nextInt(501);
        }
        return left;
    }
    public void react(long nowMs) { readyAt = nowMs + reactionDelayMs(); }
    public boolean ready(long nowMs) { return nowMs >= readyAt; }
    public void onHit(long nowMs) { forwardReleaseUntil = nowMs + 50; }

    public void reset() {
        held = false;
        nextClick = 0;
        releaseAt = 0;
        rightHeld = false;
        nextRightClick = 0;
        rightReleaseAt = 0;
        lastCombatInterval = 0;
        lastRightInterval = 0;
        combatBurstCounter = 0;
        combatBurstPauseAt = 9;
        phaseUntil = 0;
        readyAt = 0;
        forwardReleaseUntil = 0;
    }

    public Click releaseExpired(long nowMs) {
        boolean release = held && nowMs >= releaseAt;
        if (release) held = false;
        return new Click(false, held, release);
    }

    public Click releaseExpiredRight(long nowMs) {
        boolean release = rightHeld && nowMs >= rightReleaseAt;
        if (release) rightHeld = false;
        return new Click(false, rightHeld, release);
    }

    public Click combatClick(long nowMs, boolean enabled, boolean urgentBurst) {
        boolean release = held && (!enabled || nowMs >= releaseAt);
        if (release) held = false;
        boolean press = enabled && ready(nowMs) && !held && nowMs >= nextClick;
        if (press) {
            long interval = combatClickIntervalMs(urgentBurst);
            long hold = 45L + random.nextInt(36);
            releaseAt = nowMs + hold;
            long scheduled = (nextClick > 0 && nowMs - nextClick < 55L) ? (nextClick + interval) : (nowMs + interval);
            nextClick = Math.max(scheduled, nowMs + Math.max(92L, hold + 8L));
            held = true;
        }
        return new Click(press, held, release);
    }

    public Click rightClick(long nowMs, boolean enabled) {
        boolean release = rightHeld && (!enabled || nowMs >= rightReleaseAt);
        if (release) rightHeld = false;
        boolean press = enabled && ready(nowMs) && !rightHeld && nowMs >= nextRightClick;
        if (press) {
            long interval = rightClickIntervalMs();
            long hold = 40L + random.nextInt(36);
            rightReleaseAt = nowMs + hold;
            long scheduled = (nextRightClick > 0 && nowMs - nextRightClick < 55L) ? (nextRightClick + interval) : (nowMs + interval);
            nextRightClick = Math.max(scheduled, nowMs + Math.max(92L, hold + 8L));
            rightHeld = true;
        }
        return new Click(press, rightHeld, release);
    }

    public Motion movement(long nowMs, boolean advance, boolean retreat, boolean orbit,
                           boolean obstacleAhead, boolean onGround, boolean forceJump) {
        strafingLeft(nowMs);
        boolean forward = advance && !retreat && nowMs >= forwardReleaseUntil;
        return new Motion(forward, retreat, orbit && left, orbit && !left,
                onGround && (obstacleAhead && (forward || retreat || orbit) || forceJump), forward);
    }
}
