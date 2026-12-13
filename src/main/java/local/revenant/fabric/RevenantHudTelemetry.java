package local.revenant.fabric;

/** Immutable HUD snapshot exported by CryptFarmController and RevenantObserverClient. */
public record RevenantHudTelemetry(
        boolean active,
        String modeLabel,
        String bossState,
        int slayerTier,
        String questState,
        String safetyState,
        String tntDanger,
        double healthRatio,
        double manaRatio,
        Long bossHp,
        long bossMaxHp,
        boolean tntFrenzy,
        int thermoTicksLeft,
        int tntHazardCount,
        int redemptionHeals,
        boolean reaperEnrageActive,
        int reaperEnrageCooldownSec,
        boolean wandActive,
        boolean orbActive,
        boolean cloakActive,
        double recentCps,
        String targetLabel,
        String gearNotice) {

    public static RevenantHudTelemetry idle(int tier) {
        return new RevenantHudTelemetry(
                false, "OFF", "WAIT", tier, "PREFLIGHT", "NORMAL", "SAFE",
                1.0, 1.0, null, local.revenant.core.RevenantFightTracker.maxHpForTier(tier),
                false, -1, 0, 0, false, 0, false, false, false, 0.0, "None", "");
    }
}
