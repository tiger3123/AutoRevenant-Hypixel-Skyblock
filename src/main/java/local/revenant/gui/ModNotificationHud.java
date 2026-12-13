package local.revenant.gui;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

import local.revenant.config.RevenantConfig;
import local.revenant.fabric.RevenantObserverHud;
import local.revenant.fabric.kinematics.HumanAimEngine;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Obsidian Crimson activation capsule and auto-avoiding toast stack for Auto Revenant Slayer. */
public final class ModNotificationHud {
    public enum Level {
        INFO("[i]", 0xFFFF8A3D),
        SUCCESS("[+]", 0xFF5CE1A8),
        WARN("[!]", 0xFFFFD166),
        CRITICAL("[x]", 0xFFFF3B5C);

        private final String badge;
        private final int accentColor;
        Level(String badge, int accentColor) { this.badge = badge; this.accentColor = accentColor; }
        public String badge() { return badge; }
        public int accentColor() { return accentColor; }
    }

    public static final long BANNER_DURATION_MS = 2600L;
    public static final long TOAST_DURATION_MS = 3800L;
    public static final long DEDUP_WINDOW_MS = 2500L;
    public static final int MAX_TOASTS = 4;

    private static final int BACKDROP_RGB = 0x110B14;
    private static final int ELEVATED_RGB = 0x1D1221;
    private static final int BORDER_RGB = 0x3D2533;
    private static final int PRIMARY_TEXT_RGB = 0xF3F4F8;
    private static final int SECONDARY_TEXT_RGB = 0xC4BFC8;
    private static final int TRACK_RGB = 0x2A1C27;
    private static final Object LOCK = new Object();

    private record ActivationEvent(boolean active, boolean emergencyAbort, String detail, long triggeredAtMs) {
        String title() {
            if (emergencyAbort) return "▲ REVENANT ABORT";
            return active ? "◆ REVENANT ACTIVE" : "◇ REVENANT STANDBY";
        }
        int accentColor() {
            if (emergencyAbort) return 0xFFFF3B5C;
            return active ? 0xFF5CE1A8 : 0xFFA4A8B8;
        }
    }

    private static final class ToastEntry {
        final Level level;
        final String title;
        final String detail;
        final long createdAtMs;
        long updatedAtMs;
        int repeatCount;

        ToastEntry(Level level, String title, String detail, long nowMs) {
            this.level = level;
            this.title = title;
            this.detail = detail;
            this.createdAtMs = nowMs;
            this.updatedAtMs = nowMs;
            this.repeatCount = 1;
        }

        boolean matches(Level otherLevel, String otherTitle, String otherDetail) {
            return level == otherLevel && Objects.equals(title, otherTitle) && Objects.equals(detail, otherDetail);
        }

        boolean isExpired(long nowMs) {
            return nowMs - updatedAtMs >= TOAST_DURATION_MS;
        }
    }

    private static ActivationEvent activation;
    private static final List<ToastEntry> TOASTS = new ArrayList<>();

    private ModNotificationHud() { }

    private static long monotonicMs() { return System.nanoTime() / 1_000_000L; }

    public static void clearForTest() {
        synchronized (LOCK) {
            activation = null;
            TOASTS.clear();
        }
    }

    public static void notifyActivation(boolean active, boolean emergencyAbort, String detail) {
        notifyActivation(active, emergencyAbort, detail, monotonicMs());
    }

    public static void notifyActivation(boolean active, boolean emergencyAbort, String detail, long nowMs) {
        synchronized (LOCK) {
            activation = new ActivationEvent(active, emergencyAbort, cleanLine(detail), nowMs);
        }
    }

    public static void pushToast(Level level, String title, String detail) {
        pushToast(level, title, detail, monotonicMs());
    }

    public static void pushToast(Level level, String title, String detail, long nowMs) {
        Level safeLevel = level == null ? Level.INFO : level;
        String safeTitle = cleanLine(title);
        if (safeTitle.isEmpty()) safeTitle = "Notification";
        String safeDetail = cleanLine(detail);
        synchronized (LOCK) {
            pruneLocked(nowMs);
            for (ToastEntry entry : TOASTS) {
                if (entry.matches(safeLevel, safeTitle, safeDetail) && (nowMs - entry.updatedAtMs) <= DEDUP_WINDOW_MS) {
                    entry.updatedAtMs = nowMs;
                    entry.repeatCount = Math.min(99, entry.repeatCount + 1);
                    return;
                }
            }
            TOASTS.addFirst(new ToastEntry(safeLevel, safeTitle, safeDetail, nowMs));
            while (TOASTS.size() > MAX_TOASTS) TOASTS.removeLast();
        }
    }

    public static int activeToastCount(long nowMs) {
        synchronized (LOCK) {
            pruneLocked(nowMs);
            return TOASTS.size();
        }
    }

    public static void draw(GuiGraphicsExtractor graphics, Font font) {
        drawAt(graphics, font, monotonicMs());
    }

    public static void drawAt(GuiGraphicsExtractor graphics, Font font, long nowMs) {
        if (graphics == null || font == null) return;
        int screenW = graphics.guiWidth();
        int screenH = graphics.guiHeight();
        if (screenW < 80 || screenH < 60) return;

        ActivationEvent curAct;
        List<ToastEntry> visible;
        synchronized (LOCK) {
            curAct = activation;
            if (curAct != null && (nowMs - curAct.triggeredAtMs() >= BANNER_DURATION_MS || nowMs < curAct.triggeredAtMs())) {
                curAct = null;
                activation = null;
            }
            pruneLocked(nowMs);
            visible = TOASTS.isEmpty() ? List.of() : List.copyOf(TOASTS);
        }
        boolean bannerDrawn = curAct != null && drawActivationCapsule(graphics, font, screenW, screenH, curAct, nowMs);
        if (!visible.isEmpty()) {
            drawToastStack(graphics, font, screenW, screenH, bannerDrawn, visible, nowMs);
        }
    }

    private static boolean drawActivationCapsule(GuiGraphicsExtractor graphics, Font font, int screenW, int screenH,
                                                 ActivationEvent event, long nowMs) {
        long elapsed = nowMs - event.triggeredAtMs();
        if (elapsed < 0 || elapsed >= BANNER_DURATION_MS) return false;
        double slideIn = elapsed < 260L ? HumanAimEngine.minimumJerk(elapsed / 260.0) : 1.0;
        double fadeOut = elapsed > BANNER_DURATION_MS - 360L
                ? 1.0 - HumanAimEngine.minimumJerk((elapsed - (BANNER_DURATION_MS - 360L)) / 360.0)
                : 1.0;
        double vis = Math.clamp(slideIn * fadeOut, 0.0, 1.0);
        int bgA = (int) Math.round(238.0 * vis);
        int textA = (int) Math.round(255.0 * vis);
        if (textA < 12) return false;

        String title = event.title();
        String detail = event.detail();
        boolean hasDetail = detail != null && !detail.isBlank();
        int contentW = Math.max(font.width(title), hasDetail ? font.width(detail) : 0);
        int boxW = Math.clamp(contentW + 28, 176, Math.min(280, Math.max(120, screenW - 20)));
        int boxH = hasDetail ? 36 : 24;
        int targetY = Math.min(12, Math.max(4, screenH - boxH - 10));
        int x = Math.clamp((screenW - boxW) / 2, 10, Math.max(10, screenW - boxW - 10));
        int y = (int) Math.round(-boxH + (targetY + boxH) * slideIn);
        if (y + boxH <= 0) return false;

        int accent = withAlpha(event.accentColor(), textA);
        graphics.fill(x, y, x + boxW, y + boxH, withAlpha(BACKDROP_RGB, bgA));
        graphics.fill(x + 1, y + 1, x + boxW - 1, y + 14, withAlpha(ELEVATED_RGB, bgA));
        graphics.outline(x, y, boxW, boxH, withAlpha(BORDER_RGB, bgA));
        graphics.fill(x, y, x + 3, y + boxH, accent);

        String clippedTitle = font.plainSubstrByWidth(title, Math.max(20, boxW - 16));
        int titleX = x + 3 + Math.max(6, (boxW - 3 - font.width(clippedTitle)) / 2);
        graphics.text(font, clippedTitle, titleX, y + (hasDetail ? 6 : 8), accent, false);
        if (hasDetail) {
            String clippedDetail = font.plainSubstrByWidth(detail, Math.max(20, boxW - 18));
            int detailX = x + 3 + Math.max(6, (boxW - 3 - font.width(clippedDetail)) / 2);
            graphics.text(font, clippedDetail, detailX, y + 19, withAlpha(SECONDARY_TEXT_RGB, textA), false);
        }
        double rem = Math.clamp(1.0 - (elapsed / (double) BANNER_DURATION_MS), 0.0, 1.0);
        int progW = (int) Math.round((boxW - 6) * rem);
        graphics.fill(x + 3, y + boxH - 2, x + boxW - 1, y + boxH - 1, withAlpha(TRACK_RGB, bgA));
        if (progW > 0) graphics.fill(x + 3, y + boxH - 2, x + 3 + progW, y + boxH - 1, accent);
        return true;
    }

    private static void drawToastStack(GuiGraphicsExtractor graphics, Font font, int screenW, int screenH,
                                       boolean bannerDrawn, List<ToastEntry> toasts, long nowMs) {
        RevenantConfig cfg = RevenantConfig.getInstance();
        int hudW = cfg.renderObserverHud ? Math.round(RevenantObserverHud.WIDTH * (float) Math.clamp(cfg.hudScale, 0.35, 1.5)) : 0;
        int toastW = Math.min(232, Math.max(152, screenW - 24));
        int rightX = Math.max(12, screenW - toastW - 12);
        int anchorX = (hudW > 0 && rightX < cfg.hudX + hudW + 8 && (rightX + toastW) > cfg.hudX - 8) ? 12 : rightX;
        int curY = (bannerDrawn && screenW < 640) ? 56 : 12;

        for (ToastEntry toast : toasts) {
            long age = nowMs - toast.updatedAtMs;
            if (age < 0 || age >= TOAST_DURATION_MS) continue;
            double vis = age < 220L ? HumanAimEngine.minimumJerk(age / 220.0)
                    : (age > TOAST_DURATION_MS - 320L
                            ? 1.0 - HumanAimEngine.minimumJerk((age - (TOAST_DURATION_MS - 320L)) / 320.0)
                            : 1.0);
            int bgA = (int) Math.round(234.0 * Math.clamp(vis, 0.0, 1.0));
            int textA = (int) Math.round(255.0 * Math.clamp(vis, 0.0, 1.0));
            if (textA < 12) continue;

            boolean hasDetail = toast.detail != null && !toast.detail.isBlank();
            int cardH = hasDetail ? 32 : 22;
            if (curY + cardH > screenH - 10) break;

            int accent = withAlpha(toast.level.accentColor(), textA);
            graphics.fill(anchorX, curY, anchorX + toastW, curY + cardH, withAlpha(BACKDROP_RGB, bgA));
            graphics.outline(anchorX, curY, toastW, cardH, withAlpha(BORDER_RGB, bgA));
            graphics.fill(anchorX, curY, anchorX + 3, curY + cardH, accent);

            String badge = toast.level.badge();
            graphics.text(font, badge, anchorX + 7, curY + 5, accent, false);
            int badgeW = font.width(badge) + 5;
            String titleStr = toast.repeatCount > 1 ? toast.title + " (x" + toast.repeatCount + ")" : toast.title;
            graphics.text(font, font.plainSubstrByWidth(titleStr, Math.max(20, toastW - 12 - badgeW)),
                    anchorX + 7 + badgeW, curY + 5, withAlpha(PRIMARY_TEXT_RGB, textA), false);
            if (hasDetail) {
                graphics.text(font, font.plainSubstrByWidth(toast.detail, Math.max(20, toastW - 14)),
                        anchorX + 7, curY + 17, withAlpha(SECONDARY_TEXT_RGB, textA), false);
            }
            curY += cardH + 6;
        }
    }

    private static void pruneLocked(long nowMs) {
        Iterator<ToastEntry> it = TOASTS.iterator();
        while (it.hasNext()) {
            ToastEntry e = it.next();
            if (e.isExpired(nowMs) || nowMs < e.updatedAtMs) it.remove();
        }
    }

    private static int withAlpha(int argb, int alpha) {
        return (Math.clamp(alpha, 0, 255) << 24) | (argb & 0x00FFFFFF);
    }

    private static String cleanLine(String raw) {
        return raw == null ? "" : raw.replace('\n', ' ').replace('\r', ' ').strip();
    }
}
