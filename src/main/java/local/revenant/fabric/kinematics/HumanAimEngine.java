package local.revenant.fabric.kinematics;

import java.util.Objects;
import java.util.Random;
import java.util.UUID;

import local.revenant.config.RevenantConfig;

/** Minimum-jerk timing over a curved Bézier path, followed by a damped correction. */
public final class HumanAimEngine {
    public record Rotation(float yaw, float pitch) { }
    public record AimOffset(double dx, double dy, double dz) { }
    private final Random random;
    private boolean active;
    private boolean trackingDamped;
    private long started;
    private double duration;
    private double startYaw, startPitch, endYaw, endPitch, curve, overshoot;
    private UUID driftTarget;
    private boolean hasDrift;
    private long lastDriftMs;
    private long driftStep;
    private long saccadeStartMs;
    private long saccadeDurationMs = 520L;
    private long saccadeStartStep;
    private long saccadeSpanSteps = 12L;
    private double fromVert = 0.605;
    private double fromX;
    private double fromZ;
    private double anchorVert = 0.605;
    private double anchorX;
    private double anchorZ;
    private double driftVertNorm = 0.605;
    private double driftHorizX = 0.025;
    private double driftHorizZ = -0.020;
    private double tremorVert;
    private double tremorX;
    private double tremorZ;
    private double smoothVelYaw;
    private double smoothVelPitch;
    private double arcSign = 1.0;

    public HumanAimEngine() { this(new Random()); }
    public HumanAimEngine(Random random) { this.random = random; }

    public void reset() {
        active = false;
        trackingDamped = false;
        driftTarget = null;
        hasDrift = false;
        lastDriftMs = 0;
        driftStep = 0;
        saccadeStartMs = 0;
        saccadeDurationMs = 720L;
        saccadeStartStep = 0;
        saccadeSpanSteps = 14L;
        fromVert = 0.605;
        fromX = 0;
        fromZ = 0;
        tremorVert = 0;
        tremorX = 0;
        tremorZ = 0;
        smoothVelYaw = 0;
        smoothVelPitch = 0;
    }

    public AimOffset organicOffset(UUID targetId, long nowMs, double width, double height) {
        double safeWidth = Math.max(0.5, width);
        double safeHeight = Math.max(1.0, height);
        if (!hasDrift || !Objects.equals(driftTarget, targetId)) {
            hasDrift = true;
            driftTarget = targetId;
            lastDriftMs = nowMs;
            driftStep = 0;
            fromVert = Math.clamp(0.602 + random.nextGaussian() * 0.018, 0.555, 0.652);
            if (Math.abs(fromVert - 0.58) < 0.008) {
                fromVert = fromVert >= 0.58 ? 0.606 : 0.562;
            }
            fromX = Math.clamp(random.nextGaussian() * 0.032, -0.085, 0.085) * safeWidth;
            fromZ = Math.clamp(random.nextGaussian() * 0.032, -0.085, 0.085) * safeWidth;
            if (Math.hypot(fromX, fromZ) < 0.018 * safeWidth) {
                fromX = (random.nextBoolean() ? 1 : -1) * 0.028 * safeWidth;
            }
            driftVertNorm = fromVert;
            driftHorizX = fromX;
            driftHorizZ = fromZ;
            sampleNextFixationAnchor(nowMs, safeWidth);
            tremorVert = random.nextGaussian() * 0.0015;
            tremorX = random.nextGaussian() * 0.002 * safeWidth;
            tremorZ = random.nextGaussian() * 0.002 * safeWidth;
        } else {
            long elapsed = nowMs - lastDriftMs;
            if (elapsed != 0 || driftStep == 0) {
                lastDriftMs = nowMs;
                driftStep++;
                boolean elapsedValid = elapsed > 0 && nowMs > saccadeStartMs;
                double timeU = elapsedValid
                        ? (nowMs - saccadeStartMs) / (double) Math.max(1L, saccadeDurationMs)
                        : (driftStep - saccadeStartStep) / (double) Math.max(1L, saccadeSpanSteps);
                if (timeU >= 1.0) {
                    fromVert = driftVertNorm;
                    fromX = driftHorizX;
                    fromZ = driftHorizZ;
                    sampleNextFixationAnchor(nowMs, safeWidth);
                    timeU = 0.0;
                }
                double glide = minimumJerk(timeU);
                driftVertNorm = Math.clamp(fromVert + (anchorVert - fromVert) * glide, 0.545, 0.665);
                driftHorizX = Math.clamp(fromX + (anchorX - fromX) * glide,
                        -0.105 * safeWidth, 0.105 * safeWidth);
                driftHorizZ = Math.clamp(fromZ + (anchorZ - fromZ) * glide,
                        -0.105 * safeWidth, 0.105 * safeWidth);
                tremorVert = Math.clamp(tremorVert * 0.88 + random.nextGaussian() * 0.0005, -0.0025, 0.0025);
                tremorX = Math.clamp(tremorX * 0.88 + random.nextGaussian() * 0.0007 * safeWidth,
                        -0.0035 * safeWidth, 0.0035 * safeWidth);
                tremorZ = Math.clamp(tremorZ * 0.88 + random.nextGaussian() * 0.0007 * safeWidth,
                        -0.0035 * safeWidth, 0.0035 * safeWidth);
            }
        }
        double finalVert = Math.clamp(driftVertNorm + tremorVert, 0.54, 0.67);
        double finalX = driftHorizX + tremorX;
        double finalZ = driftHorizZ + tremorZ;
        double centerDist = Math.hypot((finalVert - 0.58) / 0.008,
                Math.hypot(finalX, finalZ) / (0.020 * safeWidth));
        if (centerDist < 1.0) {
            finalVert = Math.clamp(finalVert + 0.010 * minimumJerk(1.0 - centerDist), 0.54, 0.67);
        }
        return new AimOffset(finalX, safeHeight * finalVert, finalZ);
    }

    private void sampleNextFixationAnchor(long nowMs, double safeWidth) {
        anchorVert = Math.clamp(0.605 + random.nextGaussian() * 0.022, 0.55, 0.66);
        anchorX = Math.clamp(random.nextGaussian() * 0.036, -0.095, 0.095) * safeWidth;
        anchorZ = Math.clamp(random.nextGaussian() * 0.036, -0.095, 0.095) * safeWidth;
        if (Math.abs(anchorVert - fromVert) < 0.022) {
            anchorVert = fromVert >= 0.605 ? Math.max(0.555, fromVert - 0.030) : Math.min(0.655, fromVert + 0.030);
        }
        if (Math.hypot(anchorX - fromX, anchorZ - fromZ) < 0.022 * safeWidth) {
            anchorX = Math.clamp(-fromX + (random.nextBoolean() ? 0.03 : -0.03) * safeWidth,
                    -0.095 * safeWidth, 0.095 * safeWidth);
        }
        saccadeStartMs = nowMs;
        saccadeDurationMs = 700L + random.nextInt(801);
        saccadeStartStep = driftStep;
        saccadeSpanSteps = 14L + random.nextInt(16);
    }

    public Rotation smoothLook(float yaw, float pitch, float targetYaw, float targetPitch,
                               double sensitivity, double speedMult) {
        float gcd = sensitivityGcd(sensitivity);
        float baseYaw = (float) Math.IEEEremainder(yaw, 360.0);
        double errYaw = wrap(targetYaw - baseYaw);
        double boundedPitch = Math.clamp(targetPitch, -90.0, 90.0);
        double errPitch = boundedPitch - pitch;
        double totalErr = Math.hypot(errYaw, errPitch);
        if (totalErr <= gcd * 0.5) {
            smoothVelYaw *= 0.4;
            smoothVelPitch *= 0.4;
            return new Rotation(baseYaw, pitch);
        }
        if (totalErr > 35.0 && Math.hypot(smoothVelYaw, smoothVelPitch) < 0.8) {
            arcSign = random.nextBoolean() ? 1.0 : -1.0;
        }
        double mult = speedMult <= 0 ? 1.0 : Math.clamp(speedMult, 0.4, 2.5);
        boolean acquisitionSweep = totalErr > 18.0;
        double gain = acquisitionSweep
                ? Math.clamp((0.31 + 0.12 * Math.min(1.0, (totalErr - 18.0) / 50.0)) * mult, 0.24, 0.45)
                : Math.clamp((0.19 + 0.06 * (totalErr / 18.0)) * mult, 0.15, 0.24);
        double arcPitch = acquisitionSweep && Math.abs(errYaw) > 28.0
                ? Math.sin(Math.clamp(errYaw / 180.0, -1.0, 1.0) * Math.PI) * arcSign * 1.4
                : 0.0;
        double desiredStepYaw = Math.clamp(errYaw * gain, -28.0 * mult, 28.0 * mult);
        double desiredStepPitch = Math.clamp((errPitch + arcPitch * gain) * gain, -16.0 * mult, 16.0 * mult);
        double velRetention = acquisitionSweep ? 0.38 : 0.28;
        smoothVelYaw = smoothVelYaw * velRetention + desiredStepYaw * (1.0 - velRetention);
        smoothVelPitch = smoothVelPitch * velRetention + desiredStepPitch * (1.0 - velRetention);
        if (Math.abs(smoothVelYaw) > Math.abs(errYaw)) smoothVelYaw = errYaw;
        if (Math.abs(smoothVelPitch) > Math.abs(errPitch) && Math.abs(errYaw) < 8.0) smoothVelPitch = errPitch;
        float stepYaw = quantize(smoothVelYaw, sensitivity);
        float stepPitch = quantize(smoothVelPitch, sensitivity);
        if (Math.abs(errYaw) > gcd * 0.55 && Math.abs(stepYaw) < gcd * 0.5) {
            stepYaw = (float) Math.copySign(gcd, errYaw);
        }
        if (Math.abs(errPitch) > gcd * 0.55 && Math.abs(stepPitch) < gcd * 0.5) {
            stepPitch = (float) Math.copySign(gcd, errPitch);
        }
        if (pitch + stepPitch > 90) stepPitch = (float) Math.floor((90 - pitch) / gcd) * gcd;
        if (pitch + stepPitch < -90) stepPitch = (float) Math.ceil((-90 - pitch) / gcd) * gcd;
        return new Rotation(baseYaw + stepYaw, pitch + stepPitch);
    }

    public static float sensitivityGcd(double sensitivity) {
        float f = (float) Math.clamp(sensitivity, 0, 1) * 0.6f + 0.2f;
        return 1.2f * f * f * f;
    }

    public static double minimumJerk(double u) {
        u = Math.clamp(u, 0, 1);
        return u * u * u * (10 + u * (-15 + 6 * u));
    }

    public static double wrap(double angle) {
        return angle - 360 * Math.floor((angle + 180) / 360);
    }

    public static float quantize(double delta, double sensitivity) {
        float gcd = sensitivityGcd(sensitivity);
        return Math.round(delta / gcd) * gcd;
    }

    public Rotation aim(float yaw, float pitch, float targetYaw, float targetPitch, double sensitivity, long nowMs) {
        double newEnd = yaw + wrap(targetYaw - yaw);
        double boundedPitch = Math.clamp(targetPitch, -90, 90);
        double err = Math.hypot(wrap(newEnd - yaw), boundedPitch - pitch);
        boolean settled = active && nowMs - started >= duration;
        double targetShift = Math.hypot(wrap(newEnd - endYaw), boundedPitch - endPitch);
        if ((settled && targetShift > 0.15 && targetShift <= 8.0) || (trackingDamped && err <= 8.0)) {
            trackingDamped = true;
            float gcd = sensitivityGcd(sensitivity);
            float baseYaw = (float) Math.IEEEremainder(yaw, 360.0);
            endYaw = newEnd;
            endPitch = boundedPitch;
            double errYaw = wrap(newEnd - baseYaw);
            double errPitch = boundedPitch - pitch;
            double dampedYaw = Math.clamp(errYaw * 0.38, -2.6, 2.6);
            double dampedPitch = Math.clamp(errPitch * 0.38, -2.6, 2.6);
            if (Math.abs(errYaw) > gcd * 0.5 && Math.abs(dampedYaw) < gcd * 0.55) {
                dampedYaw = errYaw;
            }
            if (Math.abs(errPitch) > gcd * 0.5 && Math.abs(dampedPitch) < gcd * 0.55) {
                dampedPitch = errPitch;
            }
            if (Math.abs(errYaw) <= gcd * 0.5 && Math.abs(errPitch) <= gcd * 0.5) {
                trackingDamped = false;
            }
            float nextYaw = baseYaw + quantize(dampedYaw, sensitivity);
            float pitchDelta = quantize(dampedPitch, sensitivity);
            if (pitch + pitchDelta > 90) pitchDelta = (float) Math.floor((90 - pitch) / gcd) * gcd;
            if (pitch + pitchDelta < -90) pitchDelta = (float) Math.ceil((-90 - pitch) / gcd) * gcd;
            return new Rotation(nextYaw, pitch + pitchDelta);
        }
        boolean movedAfterFinish = settled && targetShift > 8.0;
        if (!active || movedAfterFinish || Math.abs(wrap(newEnd - endYaw)) > 25 || Math.abs(boundedPitch - endPitch) > 20) {
            trackingDamped = false;
            active = true;
            started = nowMs;
            startYaw = yaw;
            startPitch = pitch;
            double baseDuration = 150 + 70 * Math.log1p(Math.hypot(newEnd - yaw, boundedPitch - pitch) / 4) / Math.log(2);
            double speedMult = RevenantConfig.getInstance().aimSpeedMultiplier;
            double mult = speedMult <= 0 ? 1.0 : speedMult;
            duration = Math.clamp(baseDuration / mult, 150 / mult, 450 / mult);
            curve = (random.nextBoolean() ? 1 : -1) * (1 + random.nextDouble() * 3);
            overshoot = 0.03 + random.nextDouble() * 0.05;
        }
        endYaw = startYaw + wrap(targetYaw - startYaw);
        endPitch = boundedPitch;
        double u = Math.clamp((nowMs - started) / duration, 0, 1);
        double pathTime = minimumJerk(u / 0.85);
        double progress = u <= 0.85 ? (1 + overshoot) * pathTime
                : 1 + overshoot * (1 - minimumJerk((u - 0.85) / 0.15));
        double dx = endYaw - startYaw, dy = endPitch - startPitch;
        double length = Math.hypot(dx, dy);
        double v = 1 - pathTime;
        double bendScale = Math.min(1.0, length / 25.0);
        double bend = length < 0.5 || u > 0.85 ? 0 : curve * bendScale * (4 * pathTime * v * v * v
                + 3 * pathTime * pathTime * v * v - 4 * pathTime * pathTime * pathTime * v);
        double desiredYaw = startYaw + dx * progress - (length == 0 ? 0 : dy / length * bend);
        double desiredPitch = startPitch + dy * progress + (length == 0 ? 0 : dx / length * bend);
        float baseYaw = (float) Math.IEEEremainder(yaw, 360.0);
        float nextYaw = baseYaw + quantize(wrap(desiredYaw - baseYaw), sensitivity);
        float pitchDelta = quantize(desiredPitch - pitch, sensitivity);
        float gcd = sensitivityGcd(sensitivity);
        if (pitch + pitchDelta > 90) pitchDelta = (float) Math.floor((90 - pitch) / gcd) * gcd;
        if (pitch + pitchDelta < -90) pitchDelta = (float) Math.ceil((-90 - pitch) / gcd) * gcd;
        return new Rotation(nextYaw, pitch + pitchDelta);
    }
}
