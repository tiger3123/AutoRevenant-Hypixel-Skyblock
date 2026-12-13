package local.revenant.fabric;

import java.util.Locale;

import local.revenant.config.RevenantConfig;
import local.revenant.core.RevenantFightTracker;
import local.revenant.core.RevenantFightTracker.Status;
import local.revenant.core.RevenantFightTracker.ThermoStage;
import local.revenant.core.RevenantFightTracker.View;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Obsidian Crimson telemetry HUD for Auto Revenant Slayer (T4 & T5 Atoned Horror).
 * Draws Boss HP with 33% TNT frenzy tick marker, TNT Danger badge (SAFE/WHITE/RED),
 * Thermonuclear ("Boom!") countdown bar, Reaper Enrage / Wand / Orb / Mana / CPS / Failsafe.
 */
public final class RevenantObserverHud {
    public static final int WIDTH = 300;
    static final int TEXT = 0xFFF3F4F8;
    static final int MUTED = 0xFFB0B4C2;
    static final int CRIMSON = 0xFFFF3B5C;
    static final int ORANGE = 0xFFFF8A3D;
    static final int GREEN = 0xFF5CE1A8;
    static final int YELLOW = 0xFFFFD166;
    static final int BLUE = 0xFF6EC8FF;
    private static final int TRACK = 0xFF221A24;
    private static final int CARD_BG = 0xCC16111A;
    private static final int CARD_BORDER = 0xFF3A2431;

    private RevenantObserverHud() { }

    interface Surface {
        void fill(int x1, int y1, int x2, int y2, int color);
        void text(String value, int x, int y, int color, int maxWidth);
        int width(String value);
    }

    public record Layout(float scale, int height) { }
    public record Placement(int x, int y, float scale) { }

    public static Layout layout(int width, int height, View fight, String notice) {
        boolean encounter = fight != null && (fight.status() == Status.TRACKING || fight.status() == Status.LOST);
        int content = (encounter ? 242 : 142) + (notice != null && !notice.isBlank() ? 14 : 0);
        return new Layout(Math.max(0f, Math.min(1f, Math.min((width - 12f) / WIDTH, (height - 12f) / content))), content);
    }

    public static Placement placement(int viewportWidth, int viewportHeight, View fight, String notice,
                                      int desiredX, int desiredY, double desiredScale) {
        Layout base = layout(viewportWidth, viewportHeight, fight, notice);
        int contentHeight = base.height();
        double safeDesired = Double.isFinite(desiredScale) ? Math.clamp(desiredScale, 0.35, 1.5) : 0.65;
        float guiAdapt = Math.clamp(Math.min(viewportWidth / 960f, viewportHeight / 540f), 0.55f, 1.0f);
        float fitScale = Math.max(0f, Math.min((viewportWidth - 12f) / WIDTH, (viewportHeight - 12f) / contentHeight));
        float scale = fitScale <= 0f ? base.scale() : Math.min((float) safeDesired * guiAdapt, fitScale);
        int maxX = Math.max(0, (int) Math.floor(viewportWidth - WIDTH * scale));
        int maxY = Math.max(0, (int) Math.floor(viewportHeight - contentHeight * scale));
        return new Placement(Math.clamp(desiredX, 0, maxX), Math.clamp(desiredY, 0, maxY), scale);
    }

    public static void draw(GuiGraphicsExtractor graphics, Font font, View fight, RevenantHudTelemetry telemetry,
                            String mode, String notice) {
        if (graphics == null || font == null || graphics.guiWidth() < 24 || graphics.guiHeight() < 24) return;
        RevenantConfig cfg = RevenantConfig.getInstance();
        Placement placement = placement(graphics.guiWidth(), graphics.guiHeight(), fight, notice,
                cfg.hudX, cfg.hudY, cfg.hudScale);
        graphics.pose().pushMatrix();
        try {
            graphics.pose().translate(placement.x(), placement.y());
            graphics.pose().scale(placement.scale(), placement.scale());
            draw(new Surface() {
                @Override public void fill(int x1, int y1, int x2, int y2, int color) {
                    graphics.fill(x1, y1, x2, y2, color);
                }
                @Override public void text(String value, int x, int y, int color, int maxWidth) {
                    graphics.text(font, font.plainSubstrByWidth(value, Math.max(0, maxWidth)), x, y, color, false);
                }
                @Override public int width(String value) { return font.width(value); }
            }, fight, telemetry, mode, notice);
        } finally {
            graphics.pose().popMatrix();
        }
    }

    static void draw(Surface canvas, View fight, RevenantHudTelemetry telemetry, String mode, String notice) {
        RevenantHudTelemetry tel = telemetry != null ? telemetry : RevenantHudTelemetry.idle(5);
        int height = layout(WIDTH + 12, 1000, fight, notice).height();
        boolean encounter = fight != null && (fight.status() == Status.TRACKING || fight.status() == Status.LOST);
        boolean thermoActive = fight != null && (fight.thermoStage() == ThermoStage.CHARGING
                || fight.thermoStage() == ThermoStage.DETONATING);

        int topAccent;
        if ("EMERGENCY_ABORT".equals(tel.safetyState()) || thermoActive || "RED".equals(tel.tntDanger())) {
            topAccent = CRIMSON;
        } else if ("DEFENSIVE_EVADE".equals(tel.safetyState()) || "WHITE".equals(tel.tntDanger())) {
            topAccent = YELLOW;
        } else if (encounter) {
            topAccent = ORANGE;
        } else if (tel.active()) {
            topAccent = GREEN;
        } else {
            topAccent = CRIMSON;
        }

        // Obsidian Crimson frame
        canvas.fill(0, 0, WIDTH, height, 0xEE0F0A12);
        canvas.fill(0, 0, 1, height, CARD_BORDER);
        canvas.fill(WIDTH - 1, 0, WIDTH, height, CARD_BORDER);
        canvas.fill(0, height - 1, WIDTH, height, CARD_BORDER);
        canvas.fill(0, 0, WIDTH, 2, topAccent);

        // Header bar
        canvas.fill(1, 2, WIDTH - 1, 23, 0xFF1B1220);
        canvas.fill(1, 23, WIDTH - 1, 24, CARD_BORDER);
        int tier = fight != null ? fight.tier() : tel.slayerTier();
        String title = tier >= 5 ? "ATONED HORROR V" : "REVENANT HORROR T" + tier;
        text(canvas, title, 9, 9, CRIMSON, 155);
        right(canvas, mode != null ? mode : tel.modeLabel(), 291, 9, tel.active() ? GREEN : MUTED, 125);

        int y;
        if (encounter) {
            // Card 1: Boss HP + 33% Frenzy Marker + Timer
            canvas.fill(5, 26, WIDTH - 5, 74, CARD_BG);
            boolean knownHp = fight.status() == Status.TRACKING && fight.hp() != null;
            String hpText = knownHp
                    ? format("%.2fM / %.1fM", fight.hp() / 1_000_000.0, fight.maxHp() / 1_000_000.0)
                    : "HP -- / " + format("%.1fM", fight.maxHp() / 1_000_000.0);
            String stateTag = tel.bossState().replace('_', ' ');
            text(canvas, stateTag, 9, 30, ORANGE, 150);
            right(canvas, hpText, 291, 30, TEXT, 130);
            bar(canvas, 9, 43, 282, 7, knownHp ? ratio(fight.hp(), fight.maxHp()) : null,
                    fight.tntFrenzy() ? CRIMSON : ORANGE);
            if (tier >= 5) {
                // 33.3% TNT Frenzy tick marker
                int frenzyX = 9 + (int) Math.round(282.0 * (RevenantFightTracker.T5_FRENZY_HP / (double) RevenantFightTracker.MAX_T5_HP));
                canvas.fill(frenzyX, 42, frenzyX + 1, 51, YELLOW);
            }
            String subInfo = (fight.tntFrenzy() ? "TNT FRENZY 2x  |  " : "")
                    + (fight.redemptionHeals() > 0 ? "Heals: " + fight.redemptionHeals() : "Target: " + tel.targetLabel());
            text(canvas, subInfo, 9, 56, fight.tntFrenzy() ? YELLOW : MUTED, 225);
            if (fight.secondsLeft() != null) {
                right(canvas, duration(fight.secondsLeft()), 291, 56, MUTED, 50);
            }

            // Card 2: TNT Danger & Thermonuclear ("Boom!")
            canvas.fill(5, 77, WIDTH - 5, 148, CARD_BG);
            int tntColor = "RED".equals(tel.tntDanger()) ? CRIMSON : "WHITE".equals(tel.tntDanger()) ? YELLOW : GREEN;
            text(canvas, "EXPLOSIVE ASSAULT (TNT)", 9, 82, TEXT, 180);
            badge(canvas, tel.tntDanger() + " (" + tel.tntHazardCount() + ")", 208, 79, 83, tntColor);

            int thermoColor = thermoActive ? CRIMSON : MUTED;
            text(canvas, "THERMONUCLEAR (BOOM!)", 9, 102, thermoColor, 175);
            String thermoLabel = thermoActive && tel.thermoTicksLeft() >= 0
                    ? format("%.1fs / 5.0s", tel.thermoTicksLeft() / 20.0)
                    : "IDLE";
            right(canvas, thermoLabel, 291, 102, thermoColor, 100);
            bar(canvas, 9, 115, 282, 6,
                    thermoActive && tel.thermoTicksLeft() >= 0 ? tel.thermoTicksLeft() / 100.0 : null,
                    thermoColor);
            String thermoHint = thermoActive
                    ? "EVACUATE > 9.5m FROM BEDROCK RING!"
                    : (tier >= 5 ? "T5 Magic Immune  |  Melee / AOTS Only" : "T4 Melee + Fire Veil");
            text(canvas, thermoHint, 9, 126, thermoActive ? CRIMSON : MUTED, 282);
            y = 151;
        } else {
            canvas.fill(5, 26, WIDTH - 5, 48, CARD_BG);
            canvas.fill(5, 26, 7, 48, tel.active() ? GREEN : CRIMSON);
            text(canvas, tel.questState() + "  •  " + tel.targetLabel(), 12, 33, TEXT, 280);
            y = 51;
        }

        // Card 3: Failsafe & Survival / Gear telemetry
        int safeColor = "EMERGENCY_ABORT".equals(tel.safetyState()) ? CRIMSON
                : "DEFENSIVE_EVADE".equals(tel.safetyState()) ? YELLOW
                : tel.active() ? GREEN : MUTED;
        canvas.fill(5, y, WIDTH - 5, y + 22, 0xFF1A1320);
        canvas.fill(5, y, 7, y + 22, safeColor);
        text(canvas, "FAILSAFE", 12, y + 7, MUTED, 66);
        right(canvas, tel.safetyState() + format("  |  %.1f CPS", tel.recentCps()), 291, y + 7, safeColor, 200);

        int gy = y + 25;
        canvas.fill(5, gy, WIDTH - 5, gy + 61, CARD_BG);
        // Row 1: HP & Mana bars
        text(canvas, "HP", 9, gy + 5, CRIMSON, 24);
        bar(canvas, 34, gy + 7, 104, 5, tel.healthRatio(), tel.healthRatio() <= 0.45 ? CRIMSON : GREEN);
        text(canvas, "MANA", 148, gy + 5, BLUE, 34);
        bar(canvas, 184, gy + 7, 107, 5, tel.manaRatio(), BLUE);

        // Row 2: Reaper Enrage + Wand
        String reaperStatus = tel.reaperEnrageActive() ? "ACTIVE"
                : (tel.reaperEnrageCooldownSec() > 0 ? tel.reaperEnrageCooldownSec() + "s CD" : "READY");
        text(canvas, "REAPER: " + reaperStatus, 9, gy + 22, tel.reaperEnrageActive() ? ORANGE : MUTED, 138);
        right(canvas, "WAND: " + (tel.wandActive() ? "TICKING" : "READY"), 291, gy + 22,
                tel.wandActive() ? GREEN : MUTED, 130);

        // Row 3: Power Orb + Cloak
        text(canvas, "ORB: " + (tel.orbActive() ? "PLACED" : "READY"), 9, gy + 38,
                tel.orbActive() ? BLUE : MUTED, 135);
        right(canvas, "CLOAK: " + (tel.cloakActive() ? "ACTIVE" : "STANDBY"), 291, gy + 38,
                tel.cloakActive() ? YELLOW : MUTED, 135);

        if (notice != null && !notice.isBlank()) {
            int ny = gy + 64;
            canvas.fill(5, ny, WIDTH - 5, ny + 12, 0xCC211622);
            text(canvas, notice, 9, ny + 2, YELLOW, 282);
        }
    }

    static double ratio(double value, double total) {
        return !Double.isFinite(value) || !Double.isFinite(total) || total <= 0 ? 0.0 : Math.clamp(value / total, 0.0, 1.0);
    }

    private static void bar(Surface canvas, int x, int y, int width, int height, Double fraction, int color) {
        canvas.fill(x, y, x + width, y + height, TRACK);
        if (fraction != null) {
            int filled = (int) Math.round(width * ratio(fraction, 1.0));
            if (filled > 0) canvas.fill(x, y, x + filled, y + height, color);
        } else {
            for (int off = 3; off < width; off += 9) {
                canvas.fill(x + off, y + height / 2, x + Math.min(off + 3, width), y + height / 2 + 1, MUTED);
            }
        }
    }

    private static void badge(Surface canvas, String value, int x, int y, int width, int color) {
        canvas.fill(x, y, x + width, y + 13, 0xFF281A24);
        text(canvas, value, x + 5, y + 3, color, width - 10);
    }

    private static void text(Surface canvas, String value, int x, int y, int color, int maxWidth) {
        canvas.text(value, x, y, color, Math.max(0, Math.min(maxWidth, WIDTH - 9 - x)));
    }

    private static void right(Surface canvas, String value, int right, int y, int color, int maxWidth) {
        text(canvas, value, right - Math.min(canvas.width(value), maxWidth), y, color, maxWidth);
    }

    private static String format(String fmt, Object... args) {
        return String.format(Locale.ROOT, fmt, args);
    }

    private static String duration(int seconds) {
        return format("%d:%02d", Math.max(0, seconds) / 60, Math.max(0, seconds) % 60);
    }
}
