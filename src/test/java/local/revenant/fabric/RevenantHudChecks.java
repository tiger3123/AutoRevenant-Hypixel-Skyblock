package local.revenant.fabric;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import local.revenant.core.RevenantFightTracker.Status;
import local.revenant.core.RevenantFightTracker.ThermoStage;
import local.revenant.core.RevenantFightTracker.TntHazard;
import local.revenant.core.RevenantFightTracker.View;
import local.revenant.core.RevenantFrame.Position;
import local.revenant.gui.ModNotificationHud;

/** Offline checks for Obsidian Crimson HUD layout, rendering, and notifications (zero GPU required). */
public final class RevenantHudChecks {
    public static void main(String[] args) {
        verifyHudLayoutAndDraw();
        verifyNotificationsDedupAndCap();
        System.out.println("RevenantHudChecks OK");
    }

    private static void verifyHudLayoutAndDraw() {
        View t5Boss = new View(Status.TRACKING, 5, UUID.randomUUID(), 120L, 3_100_000L, 10_000_000L, 146,
                true, false, ThermoStage.CHARGING, 100L, 200L, new Position(0, 42, 0),
                List.of(new TntHazard(new Position(1, 42, 1), 1.9, 3.4, 120L, false)), 10, 1);

        var placement = RevenantObserverHud.placement(960, 540, t5Boss, "Tip: Overflux", 12, 12, 0.65);
        require(placement.scale() > 0.3f && placement.x() >= 0 && placement.y() >= 0, "Valid HUD placement");

        List<String> drawnTexts = new ArrayList<>();
        int[] fills = { 0 };
        RevenantObserverHud.Surface surface = new RevenantObserverHud.Surface() {
            @Override public void fill(int x1, int y1, int x2, int y2, int color) { fills[0]++; }
            @Override public void text(String value, int x, int y, int color, int maxWidth) { drawnTexts.add(value); }
            @Override public int width(String value) { return value.length() * 6; }
        };

        RevenantHudTelemetry tel = new RevenantHudTelemetry(
                true, "BOSS", "THERMONUCLEAR_EVACUATE", 5, "BOSS", "NORMAL", "RED",
                0.85, 0.72, 3_100_000L, 10_000_000L, true, 80, 1, 1,
                true, 20, true, true, false, 7.6, "Atoned Horror T5", "Tip: Overflux");
        RevenantObserverHud.draw(surface, t5Boss, tel, "BOSS", "Tip: Overflux");

        require(fills[0] >= 12, "Expected HUD background & bar fills");
        require(drawnTexts.stream().anyMatch(s -> s.contains("ATONED HORROR V")), "Header must show ATONED HORROR V");
        require(drawnTexts.stream().anyMatch(s -> s.contains("THERMONUCLEAR")), "Must render Thermonuclear section");
        require(drawnTexts.stream().anyMatch(s -> s.contains("RED (1)")), "Must show TNT RED danger badge");
        require(drawnTexts.stream().anyMatch(s -> s.contains("REAPER: ACTIVE")), "Must show Reaper Enrage status");
    }

    private static void verifyNotificationsDedupAndCap() {
        ModNotificationHud.clearForTest();
        long t = 10_000L;
        ModNotificationHud.pushToast(ModNotificationHud.Level.INFO, "AutoRevenant", "Engaged", t);
        ModNotificationHud.pushToast(ModNotificationHud.Level.INFO, "AutoRevenant", "Engaged", t + 500L);
        require(ModNotificationHud.activeToastCount(t + 600L) == 1, "Duplicate toast within dedup window must coalesce");

        for (int i = 0; i < 8; i++) {
            ModNotificationHud.pushToast(ModNotificationHud.Level.WARN, "Warn " + i, "Detail " + i, t + 700L + i);
        }
        require(ModNotificationHud.activeToastCount(t + 800L) == ModNotificationHud.MAX_TOASTS,
                "Toast stack must cap at MAX_TOASTS");
        require(ModNotificationHud.activeToastCount(t + 10_000L) == 0, "Expired toasts must prune");
    }

    private static void require(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }
}
