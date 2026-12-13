package local.revenant.fabric;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import local.revenant.config.RevenantConfig;
import local.revenant.core.RevenantFightTracker;
import local.revenant.core.RevenantFrame;
import local.revenant.engine.CryptFarmController;
import local.revenant.engine.KeyInputHandler;
import local.revenant.gui.ModNotificationHud;
import local.revenant.render.RevenantWorldRenderer;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class RevenantObserverClient implements ClientModInitializer {
    static final String ID = "revenant_observer";
    private static final Logger LOGGER = LoggerFactory.getLogger(ID);

    private KeyMapping hudToggleKey;
    private boolean hudEnabled;
    private ClientLevel level;
    private LocalPlayer player;
    private UUID session;
    private long tick;
    private int liveTrackerTier = 5;
    private RevenantFightTracker liveTracker;
    private RevenantClientSampler sampler;
    private final List<RevenantFrame.Signal> pendingOutcomes = new ArrayList<>(2);
    private static volatile RevenantFightTracker.View liveVisualView;
    private static volatile ClientLevel liveVisualLevel;
    private Component lastEarlyOverlay;
    private long lastErrorWarnTick = -1000L;

    public static RevenantFightTracker.View liveVisualView(ClientLevel expectedLevel) {
        return expectedLevel != null && liveVisualLevel == expectedLevel ? liveVisualView : null;
    }

    public static boolean isEligibleWorld(Minecraft client) {
        return client != null && client.level != null && client.player != null;
    }

    @Override
    public void onInitializeClient() {
        RevenantConfig.getInstance();
        RevenantWorldRenderer.register(
                CryptFarmController::visualTarget,
                RevenantObserverClient::liveVisualView);

        var category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(ID, "controls"));
        hudToggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.revenant_observer.toggle", GLFW.GLFW_KEY_F6, category));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            try {
                onTick(client);
            } catch (Throwable t) {
                warnThrottled("client tick", t);
            }
        });

        Identifier earlyActionBar = Identifier.fromNamespaceAndPath(ID, "early_action_bar");
        ClientReceiveMessageEvents.ALLOW_GAME.addPhaseOrdering(earlyActionBar, Event.DEFAULT_PHASE);
        ClientReceiveMessageEvents.ALLOW_GAME.register(earlyActionBar, (message, overlay) -> {
            try {
                if (overlay) {
                    lastEarlyOverlay = message;
                    CryptFarmController.onActionBar(message);
                }
            } catch (Throwable t) {
                warnThrottled("action bar", t);
            }
            return true;
        });

        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            try {
                if (overlay) {
                    if (message != lastEarlyOverlay) {
                        CryptFarmController.onActionBar(message);
                    }
                } else {
                    String stripped = ChatFormatting.stripFormatting(message.getString());
                    String safeText = stripped == null ? "" : stripped;
                    CryptFarmController.onChatMessage(safeText);
                    String batphoneCmd = extractBatphoneCommand(message);
                    if (batphoneCmd != null) {
                        CryptFarmController.onBatphoneMenuCommand(batphoneCmd);
                    }
                    observeOutcome(Minecraft.getInstance(), safeText);
                }
            } catch (Throwable t) {
                warnThrottled("chat message", t);
            }
        });

        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            clearWorld();
            CryptFarmController.stop(client);
        });

        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(ID, "fight"), (graphics, delta) -> {
            try {
                Minecraft client = Minecraft.getInstance();
                CryptFarmController.onRenderFrame(client);
                RevenantConfig cfg = RevenantConfig.getInstance();
                boolean visible = hudEnabled || (CryptFarmController.isActive() && cfg.autoShowHudWhenActive);
                if (!visible || !isEligibleWorld(client) || client.gui.hud.isHidden() || !cfg.renderObserverHud) return;
                RevenantFightTracker.View view = liveTracker != null ? liveTracker.view() : null;
                RevenantHudTelemetry tel = CryptFarmController.hudTelemetry();
                String mode = CryptFarmController.isActive() ? tel.modeLabel() : "autoRevenant";
                RevenantObserverHud.draw(graphics, client.font, view, tel, mode, CryptFarmController.gearNotice());
            } catch (Throwable t) {
                warnThrottled("HUD render", t);
            }
        });

        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(ID, "notifications"), (graphics, delta) -> {
            try {
                Minecraft client = Minecraft.getInstance();
                if (client.player == null || (client.gui != null && client.gui.hud != null && client.gui.hud.isHidden())) {
                    return;
                }
                ModNotificationHud.draw(graphics, client.font);
            } catch (Throwable t) {
                warnThrottled("notification HUD", t);
            }
        });

        LOGGER.info("autoRevenant T4/T5 observer initialized");
    }

    private void onTick(Minecraft client) {
        if (hudToggleKey != null) {
            boolean pressed = false;
            while (hudToggleKey.consumeClick()) pressed = true;
            if (pressed) {
                hudEnabled = !hudEnabled;
                ModNotificationHud.pushToast(
                        hudEnabled ? ModNotificationHud.Level.INFO : ModNotificationHud.Level.WARN,
                        "Revenant HUD",
                        hudEnabled ? "Telemetry overlay visible (F6)" : "Telemetry overlay hidden");
            }
        }

        KeyInputHandler.tick(client, true);

        if (!isEligibleWorld(client) || client.player.isDeadOrDying()) {
            if (level != null) clearWorld();
            return;
        }
        if (level != client.level || player != client.player) {
            clearWorld();
            level = client.level;
            player = client.player;
        }
        if (client.isPaused()) return;
        if (!hudEnabled && !CryptFarmController.isActive()) {
            clearLive();
            return;
        }

        int desiredTier = Math.clamp(RevenantConfig.getInstance().slayerTier, 1, 5);
        if (sampler == null || liveTracker == null) {
            session = UUID.randomUUID();
            tick = 0L;
            liveTrackerTier = desiredTier;
            liveTracker = new RevenantFightTracker(session, client.player.getGameProfile().name(), liveTrackerTier);
            sampler = new RevenantClientSampler();
        } else if (liveTracker.trackedBoss() == null && liveTrackerTier != desiredTier) {
            session = UUID.randomUUID();
            tick = 0L;
            liveTrackerTier = desiredTier;
            liveTracker = new RevenantFightTracker(session, client.player.getGameProfile().name(), liveTrackerTier);
        }

        RevenantFrame frame = sampler.sample(level, client.player, session, tick++, liveTracker.trackedBoss());
        if (!pendingOutcomes.isEmpty()) {
            var signals = new ArrayList<>(frame.signals());
            signals.addAll(pendingOutcomes);
            frame = new RevenantFrame(frame.version(), frame.session(), frame.tick(), frame.player(),
                    frame.bodies(), frame.labels(), frame.tntMarkers(), frame.bedrockBlocks(), signals);
            pendingOutcomes.clear();
        }

        var observation = liveTracker.acceptLive(frame, CryptFarmController.isActive());
        liveVisualLevel = level;
        liveVisualView = observation.view();

        CryptFarmController.tick(client, observation, frame, tick);
    }

    private void observeOutcome(Minecraft client, String text) {
        if (liveTracker == null || level != client.level || player != client.player) return;
        UUID boss = liveTracker.trackedBoss();
        RevenantFrame.SignalKind kind = outcomeKind(text);
        if (boss == null || kind == null) return;
        var signal = new RevenantFrame.Signal(kind, boss, null);
        if (!pendingOutcomes.contains(signal)) pendingOutcomes.add(signal);
    }

    public static RevenantFrame.SignalKind outcomeKind(String text) {
        if (text == null) return null;
        String message = ChatFormatting.stripFormatting(text).strip().lines().findFirst().orElse("").strip();
        return switch (message) {
            case "SLAYER QUEST COMPLETE!", "NICE! SLAYER BOSS SLAIN!" -> RevenantFrame.SignalKind.SUCCESS;
            case "SLAYER QUEST FAILED!", "YOU DIED! SLAYER QUEST FAILED!", "Your Slayer Quest has been cancelled!" ->
                    RevenantFrame.SignalKind.FAILED;
            default -> null;
        };
    }

    public static String extractBatphoneCommand(Component message) {
        if (message == null) return null;
        // Strictly ignore Hypixel post-kill RNG Meter / AutoPet / Stash / Drop clickable /cb links!
        String fullText = ChatFormatting.stripFormatting(message.getString());
        if (fullText != null) {
            String lower = fullText.toLowerCase(Locale.ROOT);
            if (lower.contains("rng meter") || lower.contains("stored xp")
                    || lower.contains("autopet") || lower.contains("view rule")
                    || lower.contains("pick them up") || lower.contains("stashed")) {
                return null;
            }
            // Only Maddox Batphone "[OPEN MENU]" / "✆" messages should trigger /cb commands.
            boolean looksLikeMaddox = lower.contains("open menu") || lower.contains("maddox") || lower.contains("✆");
            if (!looksLikeMaddox) {
                return null;
            }
        }
        return extractCbCommandRecursive(message);
    }

    private static String extractCbCommandRecursive(Component message) {
        if (message == null) return null;
        ClickEvent event = message.getStyle().getClickEvent();
        if (event instanceof ClickEvent.RunCommand runCmd) {
            String cmd = runCmd.command();
            if (cmd != null) {
                String trimmed = cmd.strip();
                if (trimmed.startsWith("/")) trimmed = trimmed.substring(1).strip();
                if (trimmed.toLowerCase(Locale.ROOT).startsWith("cb ")) {
                    return trimmed;
                }
            }
        }
        for (Component sibling : message.getSiblings()) {
            String found = extractCbCommandRecursive(sibling);
            if (found != null) return found;
        }
        return null;
    }

    private void warnThrottled(String context, Throwable error) {
        if (tick - lastErrorWarnTick >= 100L || lastErrorWarnTick > tick) {
            lastErrorWarnTick = tick;
            LOGGER.warn("autoRevenant recovered from {} error", context, error);
        }
    }

    private void clearLive() {
        lastEarlyOverlay = null;
        liveTracker = null;
        sampler = null;
        liveVisualView = null;
        liveVisualLevel = null;
        pendingOutcomes.clear();
    }

    private void clearWorld() {
        clearLive();
        level = null;
        player = null;
    }
}
