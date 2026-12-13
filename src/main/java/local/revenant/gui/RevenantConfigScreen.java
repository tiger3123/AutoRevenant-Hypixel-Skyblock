package local.revenant.gui;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

import local.revenant.config.RevenantConfig;
import local.revenant.engine.CryptFarmController;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Compact built-in fallback configuration screen for Auto Revenant Slayer (T4 & T5). */
public final class RevenantConfigScreen extends Screen {
    private static final Logger LOGGER = LoggerFactory.getLogger("autorevenant/gui");
    private static final int CRIMSON = 0xFFFF3B5C;
    private static final int PANEL_BG = 0xF2100B14;
    private static final int BORDER = 0xFF3E2634;

    private enum Tab {
        QUICK("Quick"),
        COMBAT("T4/T5 Boss"),
        FARM("Crypts"),
        SAFETY("Safety/HUD");

        final String label;
        Tab(String label) { this.label = label; }
    }

    private record Bounds(int x, int y, int width) { }

    private final Screen parent;
    private final RevenantConfig cfg = RevenantConfig.getInstance();
    private final List<Function<Bounds, AbstractWidget>> rows = new ArrayList<>();
    private Tab tab = Tab.QUICK;
    private boolean savedOnClose;

    public RevenantConfigScreen(Screen parent) {
        super(Component.literal("autoRevenant T4/T5 Settings"));
        this.parent = parent;
    }

    public boolean isCapturing() {
        return false;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        clearWidgets();
        rows.clear();
        buildTabRows();

        int panelW = Math.min(460, Math.max(280, this.width - 28));
        int panelH = Math.min(340, Math.max(220, this.height - 28));
        int left = (this.width - panelW) / 2;
        int top = (this.height - panelH) / 2;

        // Tab buttons
        Tab[] tabs = Tab.values();
        int tabW = (panelW - 24 - (tabs.length - 1) * 4) / tabs.length;
        for (int i = 0; i < tabs.length; i++) {
            Tab t = tabs[i];
            int tx = left + 12 + i * (tabW + 4);
            Component label = t == tab
                    ? Component.literal("▸ " + t.label).withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
                    : Component.literal(t.label).withStyle(ChatFormatting.GRAY);
            addRenderableWidget(Button.builder(label, btn -> {
                tab = t;
                init();
            }).bounds(tx, top + 28, tabW, 20).build());
        }

        // Content rows
        int rowX = left + 14;
        int rowW = panelW - 28;
        int rowY = top + 56;
        int maxRows = Math.max(1, (panelH - 96) / 24);
        for (int i = 0; i < Math.min(rows.size(), maxRows); i++) {
            addRenderableWidget(rows.get(i).apply(new Bounds(rowX, rowY + i * 24, rowW)));
        }

        // Footer Done button
        addRenderableWidget(Button.builder(Component.literal("Save & Close"), btn -> onClose())
                .bounds(left + panelW - 114, top + panelH - 28, 100, 20).build());
    }

    private void buildTabRows() {
        switch (tab) {
            case QUICK -> {
                addToggle("Auto Revenant", () -> CryptFarmController.isActive(), v -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (v) CryptFarmController.start(mc);
                    else CryptFarmController.stop(mc);
                });
                addSlider("Slayer Tier", 1, 5, 1, () -> cfg.slayerTier, v -> cfg.slayerTier = (int) Math.round(v),
                        v -> "Tier " + (int) Math.round(v));
                addCycle("Thermonuclear", () -> cfg.thermoStrategy.label(), () -> cfg.thermoStrategy = cfg.thermoStrategy.next());
                addCycle("AOTS Mode", () -> cfg.aotsMode.label(), () -> cfg.aotsMode = cfg.aotsMode.next());
                addCycle("Auto-Slayer", () -> cfg.autoSlayerMode.label(), () -> cfg.autoSlayerMode = cfg.autoSlayerMode.next());
                addCycle("Call Maddox", () -> cfg.questMethod.label(), () -> cfg.questMethod = cfg.questMethod.next());
                addCycle("UI Theme", () -> cfg.uiBackend.label(), () -> cfg.uiBackend = cfg.uiBackend.next());
            }
            case COMBAT -> {
                addToggle("T5 TNT Dodge", () -> cfg.dodgeTnt, v -> cfg.dodgeTnt = v);
                addToggle("Circle Kite Boss", () -> cfg.circleKiteBoss, v -> cfg.circleKiteBoss = v);
                addToggle("Reaper Shift-Tap", () -> cfg.useReaperEnrageShift, v -> cfg.useReaperEnrageShift = v);
                addToggle("Fire Veil (T4 & T5)", () -> cfg.useFireVeilOnT4, v -> cfg.useFireVeilOnT4 = v);
                addToggle("Daedalus MF Swap", () -> cfg.useMagicFindSwap, v -> cfg.useMagicFindSwap = v);
                addSlider("Thermo Safe Dist", 7.5, 14.0, 0.5, () -> cfg.thermoSafeDistance,
                        v -> cfg.thermoSafeDistance = v, v -> String.format(Locale.ROOT, "%.1fm", v));
                addToggle("Wand of Atonement", () -> cfg.useWand, v -> cfg.useWand = v);
                addToggle("Florid Zombie Sword", () -> cfg.useFlorid, v -> cfg.useFlorid = v);
                addToggle("Power Orb", () -> cfg.usePowerOrb, v -> cfg.usePowerOrb = v);
                addToggle("Wither Cloak", () -> cfg.useWitherCloak, v -> cfg.useWitherCloak = v);
            }
            case FARM -> {
                addToggle("Farm Crypt Mobs", () -> cfg.farmCryptMobs, v -> cfg.farmCryptMobs = v);
                addToggle("Prioritize Minibosses", () -> cfg.targetMinibosses, v -> cfg.targetMinibosses = v);
                addCycle("Crypt Area", () -> cfg.cryptAreaMode.label(), () -> cfg.cryptAreaMode = cfg.cryptAreaMode.next());
                addToggle("Calm Patrol When Empty", () -> cfg.patrolWhenEmpty, v -> cfg.patrolWhenEmpty = v);
                addToggle("Auto Loot Rare Drops", () -> cfg.autoLoot, v -> cfg.autoLoot = v);
                addSlider("Search Range", 16, 64, 2, () -> cfg.maxTargetRange,
                        v -> cfg.maxTargetRange = (int) Math.round(v), v -> (int) Math.round(v) + "m");
                addSlider("Aim Speed", 0.4, 2.5, 0.1, () -> cfg.aimSpeedMultiplier,
                        v -> cfg.aimSpeedMultiplier = v, v -> String.format(Locale.ROOT, "%.1fx", v));
            }
            case SAFETY -> {
                addCycle("Failsafe Action", () -> cfg.failsafeAction.label(), () -> cfg.failsafeAction = cfg.failsafeAction.next());
                addToggle("Stop on Teleport", () -> cfg.stopOnWorldTeleport, v -> cfg.stopOnWorldTeleport = v);
                addToggle("Watchdog Orbit Detect", () -> cfg.watchdogOrbitDetect, v -> cfg.watchdogOrbitDetect = v);
                addToggle("Staff Tab Check", () -> cfg.staffTabCheck, v -> cfg.staffTabCheck = v);
                addToggle("Show Telemetry HUD", () -> cfg.renderObserverHud, v -> cfg.renderObserverHud = v);
                addToggle("3D World ESP", () -> cfg.espEnabled, v -> cfg.espEnabled = v);
                addToggle("TNT Danger ESP", () -> cfg.renderTntEsp, v -> cfg.renderTntEsp = v);
                addToggle("Thermo Blast Ring", () -> cfg.renderThermoRing, v -> cfg.renderThermoRing = v);
            }
        }
    }

    private void addToggle(String label, BooleanSupplier getter, Consumer<Boolean> setter) {
        rows.add(b -> Button.builder(toggleText(label, getter.getAsBoolean()), btn -> {
            boolean next = !getter.getAsBoolean();
            setter.accept(next);
            btn.setMessage(toggleText(label, getter.getAsBoolean()));
        }).bounds(b.x(), b.y(), b.width(), 20).build());
    }

    private void addCycle(String label, Supplier<String> valueLabel, Runnable cycler) {
        rows.add(b -> Button.builder(cycleText(label, valueLabel.get()), btn -> {
            cycler.run();
            btn.setMessage(cycleText(label, valueLabel.get()));
        }).bounds(b.x(), b.y(), b.width(), 20).build());
    }

    private void addSlider(String label, double min, double max, double step, DoubleSupplier getter,
                           DoubleConsumer setter, Function<Double, String> formatter) {
        rows.add(b -> new SimpleSlider(b.x(), b.y(), b.width(), 20, label, min, max, step, getter, setter, formatter));
    }

    private static Component toggleText(String label, boolean on) {
        return Component.literal(label + ": ").withStyle(ChatFormatting.GRAY)
                .append(Component.literal(on ? "ON" : "OFF")
                        .withStyle(on ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD));
    }

    private static Component cycleText(String label, String val) {
        return Component.literal(label + ": ").withStyle(ChatFormatting.GRAY)
                .append(Component.literal(val).withStyle(ChatFormatting.GOLD));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        int panelW = Math.min(460, Math.max(280, this.width - 28));
        int panelH = Math.min(340, Math.max(220, this.height - 28));
        int left = (this.width - panelW) / 2;
        int top = (this.height - panelH) / 2;

        graphics.fill(left, top, left + panelW, top + panelH, PANEL_BG);
        graphics.outline(left, top, panelW, panelH, BORDER);
        graphics.fill(left, top, left + panelW, top + 2, CRIMSON);
        graphics.text(this.font, "autoRevenant  •  T4/T5 Atoned Horror", left + 14, top + 10, CRIMSON, false);

        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        saveSafely();
        savedOnClose = true;
        if (this.minecraft != null && this.minecraft.gui != null) this.minecraft.gui.setScreen(parent);
    }

    @Override
    public void removed() {
        if (!savedOnClose) saveSafely();
        super.removed();
    }

    private void saveSafely() {
        try {
            cfg.save();
            SkyblockerConfigBridge.syncFromLive(cfg);
        } catch (IOException e) {
            LOGGER.warn("Cannot save autoRevenant config", e);
        }
    }

    private static final class SimpleSlider extends AbstractSliderButton {
        private final String label;
        private final double min, max, step;
        private final DoubleConsumer setter;
        private final Function<Double, String> formatter;

        SimpleSlider(int x, int y, int w, int h, String label, double min, double max, double step,
                     DoubleSupplier getter, DoubleConsumer setter, Function<Double, String> formatter) {
            super(x, y, w, h, Component.empty(), Math.clamp((getter.getAsDouble() - min) / Math.max(1e-6, max - min), 0.0, 1.0));
            this.label = label;
            this.min = min;
            this.max = max;
            this.step = step;
            this.setter = setter;
            this.formatter = formatter;
            updateMessage();
        }

        private double currentVal() {
            double raw = min + this.value * (max - min);
            double snapped = Math.round(raw / step) * step;
            return Math.clamp(snapped, min, max);
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.literal(label + ": ").withStyle(ChatFormatting.GRAY)
                    .append(Component.literal(formatter.apply(currentVal())).withStyle(ChatFormatting.AQUA)));
        }

        @Override
        protected void applyValue() {
            setter.accept(currentVal());
        }
    }
}
