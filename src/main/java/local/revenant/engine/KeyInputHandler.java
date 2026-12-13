package local.revenant.engine;

import java.lang.ref.WeakReference;

import com.mojang.blaze3d.platform.InputConstants;
import local.revenant.config.RevenantConfig;
import local.revenant.gui.ModNotificationHud;
import local.revenant.gui.RevenantConfigScreen;
import local.revenant.gui.SkyblockerConfigBridge;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

public final class KeyInputHandler {
    private static KeyMapping toggleKey;
    private static KeyMapping menuKey;
    private static KeyMapping abortKey;
    private static boolean lastAbortDown = false;
    private static WeakReference<Screen> activeConfigScreen = new WeakReference<>(null);

    private KeyInputHandler() { }

    static void register() {
        var category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("autorevenant", "category"));
        toggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.autorevenant.toggle",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_J,
                category
        ));
        menuKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.autorevenant.menu",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_RIGHT_ALT,
                category
        ));
        abortKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.autorevenant.abort",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_Y,
                category
        ));
    }

    public static KeyMapping abortKey() { return abortKey; }
    public static KeyMapping toggleKey() { return toggleKey; }
    public static KeyMapping menuKey() { return menuKey; }

    public static Screen createConfigScreen(Screen parent) {
        RevenantConfig cfg = RevenantConfig.getInstance();
        Screen screen = null;
        if (cfg.uiBackend != RevenantConfig.UiBackend.BUILT_IN && FabricLoader.getInstance().isModLoaded("dandelion")) {
            try {
                screen = SkyblockerConfigBridge.createScreen(parent);
            } catch (Throwable error) {
                AutoRevenantMod.LOGGER.warn("Falling back to built-in config screen after Dandelion UI failure", error);
            }
        }
        if (screen == null) {
            screen = new RevenantConfigScreen(parent);
        }
        activeConfigScreen = new WeakReference<>(screen);
        return screen;
    }

    public static void tick(Minecraft client, boolean liveMode) {
        boolean abortTriggered = false;
        while (abortKey != null && abortKey.consumeClick()) {
            abortTriggered = true;
        }
        if (abortKey != null && client != null && client.getWindow() != null) {
            InputConstants.Key bound = KeyMappingHelper.getBoundKeyOf(abortKey);
            boolean isDown = false;
            if (bound != null && bound != InputConstants.UNKNOWN) {
                if (bound.getType() == InputConstants.Type.KEYSYM) {
                    isDown = InputConstants.isKeyDown(client.getWindow(), bound.getValue());
                } else if (bound.getType() == InputConstants.Type.MOUSE) {
                    isDown = GLFW.glfwGetMouseButton(client.getWindow().handle(), bound.getValue()) == GLFW.GLFW_PRESS;
                }
            }
            if (isDown && !lastAbortDown) {
                boolean isCapturing = client.gui != null
                        && client.gui.screen() instanceof RevenantConfigScreen cs && cs.isCapturing();
                if (!isCapturing) {
                    abortTriggered = true;
                }
            }
            lastAbortDown = isDown;
        }
        if (abortTriggered && client != null) {
            CryptFarmController.emergencyAbort(client);
        }

        while (menuKey != null && menuKey.consumeClick()) {
            if (client != null && client.gui != null) {
                Runnable openTask = () -> {
                    Screen current = client.gui.screen();
                    if (current != null && (current instanceof RevenantConfigScreen
                            || current == activeConfigScreen.get())) {
                        current.onClose();
                    } else {
                        client.gui.setScreen(createConfigScreen(current));
                    }
                };
                if (!client.isSameThread()) client.execute(openTask);
                else openTask.run();
            }
        }

        boolean pressed = false;
        if (toggleKey != null) {
            while (toggleKey.consumeClick()) pressed = true;
        }

        if (!pressed || client == null || client.player == null
                || (client.gui != null && client.gui.screen() != null) || client.isPaused() || !liveMode) {
            return;
        }
        boolean active = CryptFarmController.toggle(client);
        String gearWarn = active ? CryptFarmController.gearNotice() : null;
        String msg = "autoRevenant: " + (active ? "ON" : "OFF");
        if (gearWarn != null && !gearWarn.isBlank()) {
            msg += " (" + gearWarn + ")";
        }
        client.player.sendOverlayMessage(Component.literal(msg));
        String detail = (gearWarn != null && !gearWarn.isBlank())
                ? gearWarn
                : ("Tier " + RevenantConfig.getInstance().slayerTier + "  •  " + (active ? "Engaged" : "Disarmed"));
        ModNotificationHud.notifyActivation(active, false, detail);
    }
}
