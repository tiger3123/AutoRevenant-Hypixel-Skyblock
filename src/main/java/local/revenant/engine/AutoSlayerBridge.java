package local.revenant.engine;

import net.fabricmc.loader.api.FabricLoader;

/**
 * Runtime mutual-exclusion bridge so autoRevenant coexists cleanly with autoVoidgloom and autofarm
 * without compile-time coupling. Starting autoRevenant pauses any active autoVoidgloom/autofarm loop;
 * if the user later enables autoVoidgloom/autofarm, autoRevenant steps aside instead of fighting inputs.
 */
public final class AutoSlayerBridge {
    private AutoSlayerBridge() { }

    public static boolean isOtherSlayerOrFarmActive() {
        try {
            var loader = FabricLoader.getInstance();
            if (loader == null) return false;
            if (loader.isModLoaded("autovoidgloom")
                    && isControllerActive("local.voidgloom.engine.ZealotFarmController")) {
                return true;
            }
            if (loader.isModLoaded("autofarm")
                    && (isControllerActive("net.autofarm.mod.ZealotFarmController")
                            || isControllerActive("net.autofarm.mod.AutoFarmController"))) {
                return true;
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean pauseOtherSlayerOrFarm() {
        try {
            var loader = FabricLoader.getInstance();
            if (loader == null) return false;
            boolean paused = false;
            if (loader.isModLoaded("autovoidgloom")
                    && isControllerActive("local.voidgloom.engine.ZealotFarmController")) {
                stopVoidgloom();
                paused = true;
            }
            if (loader.isModLoaded("autofarm")) {
                if (isControllerActive("net.autofarm.mod.ZealotFarmController")) {
                    toggleController("net.autofarm.mod.ZealotFarmController");
                    paused = true;
                }
                if (isControllerActive("net.autofarm.mod.AutoFarmController")) {
                    toggleController("net.autofarm.mod.AutoFarmController");
                    paused = true;
                }
            }
            return paused;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isControllerActive(String className) throws ReflectiveOperationException {
        Class<?> clazz = Class.forName(className, false, AutoSlayerBridge.class.getClassLoader());
        return Boolean.TRUE.equals(clazz.getMethod("isActive").invoke(null));
    }

    private static void stopVoidgloom() throws ReflectiveOperationException {
        Class<?> clazz = Class.forName("local.voidgloom.engine.ZealotFarmController", false,
                AutoSlayerBridge.class.getClassLoader());
        clazz.getMethod("stop", net.minecraft.client.Minecraft.class)
                .invoke(null, net.minecraft.client.Minecraft.getInstance());
    }

    private static void toggleController(String className) throws ReflectiveOperationException {
        Class<?> clazz = Class.forName(className, false, AutoSlayerBridge.class.getClassLoader());
        clazz.getMethod("toggleActive").invoke(null);
    }
}
