package local.revenant.combat;

import local.revenant.config.RevenantConfig;

/** Survival abilities share the adapter's one-item-use-per-tick budget with combat abilities. */
public final class SurvivalController {
    public enum Item {
        SLAYER_SWORD,
        AOTS_THROW,
        CLEAR_WEAPON,
        DAEDALUS,
        TELEPORT,
        WAND,
        FLORID,
        WITHER_CLOAK,
        POWER_ORB,
        FIRE_VEIL
    }

    public interface Actions {
        boolean use(Item item);
    }

    private long nextWand;
    private long nextFlorid;
    private long nextCloakToggle;
    private long nextOrb;
    private boolean cloak;
    private double prevHealthRatio = Double.NaN;
    private long prevHealthTick = -1000L;

    public boolean cloakActive() { return cloak; }
    public long wandReadyAt() { return nextWand; }
    public long orbReadyAt() { return nextOrb; }
    public void invalidateOrb() { nextOrb = 0; }
    public void rescheduleWand(long readyAtTick) { nextWand = Math.max(0L, readyAtTick); }
    public void rescheduleFlorid(long readyAtTick) { nextFlorid = Math.max(0L, readyAtTick); }
    public void resetHealthHistory() { prevHealthRatio = Double.NaN; prevHealthTick = -1000L; }

    public boolean protect(long tick, boolean danger, Actions actions) {
        if (danger == cloak || (!danger && tick < nextCloakToggle)) return false;
        if (!actions.use(Item.WITHER_CLOAK)) return false;
        cloak = danger;
        nextCloakToggle = tick + 10;
        return true;
    }

    public boolean deployOrb(long tick, Actions actions) {
        if (tick >= nextOrb && actions.use(Item.POWER_ORB)) {
            nextOrb = tick + 1200; // 60s
            return true;
        }
        return false;
    }

    public boolean update(long tick, double healthRatio, boolean inCombat, boolean cloakDanger, Actions actions) {
        if (protect(tick, cloakDanger, actions)) return true;
        if (!Double.isFinite(healthRatio)) return false;
        boolean rapidDrop = inCombat
                && Double.isFinite(prevHealthRatio)
                && tick >= prevHealthTick
                && tick - prevHealthTick <= 10
                && (prevHealthRatio - healthRatio) >= 0.16;
        if (!Double.isFinite(prevHealthRatio) || tick < prevHealthTick
                || tick - prevHealthTick >= 8 || healthRatio > prevHealthRatio) {
            prevHealthRatio = healthRatio;
            prevHealthTick = tick;
        }
        RevenantConfig cfg = RevenantConfig.getInstance();
        boolean triggerFlorid = healthRatio < cfg.floridHpThreshold
                || (rapidDrop && healthRatio < Math.min(0.68, cfg.floridHpThreshold + 0.14));
        if (cfg.useFlorid && triggerFlorid && tick >= nextFlorid && actions.use(Item.FLORID)) {
            nextFlorid = tick + (healthRatio < 0.40 ? 6 : 18);
            return true;
        }
        if (cfg.useWand && (inCombat || healthRatio < cfg.wandHpThreshold) && tick >= nextWand && actions.use(Item.WAND)) {
            nextWand = tick + 120; // 6.0s Wand of Atonement / Restoration duration
            return true;
        }
        return false;
    }
}
