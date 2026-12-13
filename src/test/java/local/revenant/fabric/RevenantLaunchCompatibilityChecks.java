package local.revenant.fabric;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Packaging & launch compatibility checks on the final built autoRevenant JAR:
 *  - Verifies fabric.mod.json metadata & client entrypoints
 *  - Verifies every declared entrypoint class exists and is loadable
 *  - Verifies zero class/namespace collision with autoVoidgloom
 *  - Verifies en_us.json translation keys exist
 */
public final class RevenantLaunchCompatibilityChecks {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Expected path to packaged JAR");
        try (JarFile jar = new JarFile(args[0])) {
            Set<String> entries = new HashSet<>();
            Enumeration<JarEntry> en = jar.entries();
            while (en.hasMoreElements()) {
                String name = en.nextElement().getName();
                entries.add(name);
                require(!name.startsWith("local/voidgloom/"), "JAR must not contain local.voidgloom classes: " + name);
            }

            JarEntry modJsonEntry = jar.getJarEntry("fabric.mod.json");
            require(modJsonEntry != null, "Missing fabric.mod.json");
            JsonObject modJson;
            try (var reader = new InputStreamReader(jar.getInputStream(modJsonEntry), StandardCharsets.UTF_8)) {
                modJson = JsonParser.parseReader(reader).getAsJsonObject();
            }
            require("autorevenant".equals(modJson.get("id").getAsString()), "Mod ID must be autorevenant");
            require("client".equals(modJson.get("environment").getAsString()), "Environment must be client");

            JsonArray clientEntrypoints = modJson.getAsJsonObject("entrypoints").getAsJsonArray("client");
            require(clientEntrypoints.size() == 2, "Expected 2 client entrypoints");
            for (JsonElement el : clientEntrypoints) {
                String clsName = el.getAsString();
                require(clsName.startsWith("local.revenant."), "Entrypoint must live in local.revenant.*: " + clsName);
                String classPath = clsName.replace('.', '/') + ".class";
                require(entries.contains(classPath), "Missing entrypoint class in JAR: " + classPath);
                Class<?> loaded = Class.forName(clsName, false, RevenantLaunchCompatibilityChecks.class.getClassLoader());
                require(net.fabricmc.api.ClientModInitializer.class.isAssignableFrom(loaded),
                        "Entrypoint must implement ClientModInitializer: " + clsName);
            }

            JarEntry langEntry = jar.getJarEntry("assets/autorevenant/lang/en_us.json");
            require(langEntry != null, "Missing assets/autorevenant/lang/en_us.json");
            JsonObject lang;
            try (var reader = new InputStreamReader(jar.getInputStream(langEntry), StandardCharsets.UTF_8)) {
                lang = JsonParser.parseReader(reader).getAsJsonObject();
            }
            require(lang.has("key.autorevenant.toggle"), "Missing key.autorevenant.toggle");
            require(lang.has("key.autorevenant.menu"), "Missing key.autorevenant.menu");
            require(lang.has("key.autorevenant.abort"), "Missing key.autorevenant.abort");
            require(lang.has("key.revenant_observer.toggle"), "Missing key.revenant_observer.toggle");
        }
        System.out.println("RevenantLaunchCompatibilityChecks OK");
    }

    private static void require(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }
}
