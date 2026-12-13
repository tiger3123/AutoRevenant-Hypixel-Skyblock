package local.revenant.gui;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import local.revenant.config.RevenantConfig;
import local.revenant.engine.CryptFarmController;
import local.revenant.engine.RevenantGearInspector;
import net.azureaaron.dandelion.api.ConfigCategory;
import net.azureaaron.dandelion.api.ConfigManager;
import net.azureaaron.dandelion.api.ConfigType;
import net.azureaaron.dandelion.api.DandelionConfigScreen;
import net.azureaaron.dandelion.api.LabelOption;
import net.azureaaron.dandelion.api.Option;
import net.azureaaron.dandelion.api.OptionGroup;
import net.azureaaron.dandelion.api.controllers.BooleanController;
import net.azureaaron.dandelion.api.controllers.EnumController;
import net.azureaaron.dandelion.api.controllers.FloatController;
import net.azureaaron.dandelion.api.controllers.IntegerController;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;

/**
 * Skyblocker Dandelion (MoulConfig & YACL) configuration bridge for Auto Revenant Slayer (T4 & T5).
 */
public final class SkyblockerConfigBridge {
    private static final Component TAG_CORE = Component.literal("Core").withStyle(ChatFormatting.GOLD);
    private static final Component TAG_BOSS = Component.literal("T5 Boss").withStyle(ChatFormatting.RED);
    private static final Component TAG_FARM = Component.literal("Crypts").withStyle(ChatFormatting.GREEN);
    private static final Component TAG_SAFETY = Component.literal("Safety").withStyle(ChatFormatting.AQUA);
    private static volatile ConfigManager<RevenantConfig> sharedManager;

    private SkyblockerConfigBridge() { }

    public static ConfigManager<RevenantConfig> createManager(Path path) {
        return ConfigManager.create(RevenantConfig.class, path, builder -> builder.disableHtmlEscaping());
    }

    private static ConfigManager<RevenantConfig> defaultManager() {
        ConfigManager<RevenantConfig> cur = sharedManager;
        if (cur == null) {
            synchronized (SkyblockerConfigBridge.class) {
                cur = sharedManager;
                if (cur == null) {
                    cur = createManager(RevenantConfig.configPath());
                    sharedManager = cur;
                }
            }
        }
        return cur;
    }

    public static void syncFromLive(RevenantConfig live) {
        if (sharedManager == null || live == null) return;
        live.normalize();
        RevenantConfig managed = sharedManager.unpatchedInstance();
        if (managed != null && managed != live) managed.copyFrom(live);
        sharedManager.updatePatchedInstance();
    }

    public static Screen createScreen(Screen parent) {
        RevenantConfig live = RevenantConfig.getInstance();
        DandelionConfigScreen dandelion = build(defaultManager(), live, Minecraft.getInstance());
        ConfigType type = live.uiBackend == RevenantConfig.UiBackend.SKYBLOCKER_YACL
                ? ConfigType.YACL
                : ConfigType.MOUL_CONFIG;
        return dandelion.generateScreen(parent, type);
    }

    public static DandelionConfigScreen build(ConfigManager<RevenantConfig> manager,
                                              RevenantConfig liveConfig, Minecraft client) {
        RevenantConfig targetLive = liveConfig == null ? RevenantConfig.getInstance() : liveConfig;
        targetLive.normalize();
        RevenantConfig managed = manager.unpatchedInstance();
        if (managed != null && managed != targetLive) managed.copyFrom(targetLive);
        manager.updatePatchedInstance();

        return DandelionConfigScreen.create(manager, (defaults, cfg, builder) -> {
            builder.title(Component.literal("☠ ").withStyle(ChatFormatting.RED)
                    .append(Component.literal("autoRevenant").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                    .append(Component.literal("  T4/T5 v1.0").withStyle(ChatFormatting.GRAY)));

            // 1. Quick Start
            LabelOption quickBanner = LabelOption.createBuilder()
                    .label(Component.literal("Full Zombie Slayer loop in Hub Crypts: Quest → Crypt/Golden Ghouls → T4/T5 Boss → Rare Loot.")
                                    .withStyle(ChatFormatting.GRAY),
                            buildGearLine(client, targetLive))
                    .build();

            OptionGroup quickCore = OptionGroup.createBuilder()
                    .id(id("group_quick"))
                    .name(Component.literal("✦ Quick Setup").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                    .collapsed(false)
                    .option(boolOpt("macro_enabled", "Enable Auto Revenant", ChatFormatting.GREEN, true,
                            "Turns Auto Revenant Slayer ON or OFF (Keybind: J).", TAG_CORE, false,
                            () -> targetLive == RevenantConfig.getInstance() && client != null && client.level != null
                                    ? CryptFarmController.isActive() : cfg.macroEnabled,
                            value -> {
                                Minecraft mc = client != null ? client : Minecraft.getInstance();
                                boolean next = value;
                                if (mc != null && mc.level != null) {
                                    if (value) CryptFarmController.start(mc);
                                    else CryptFarmController.stop(mc);
                                    next = CryptFarmController.isActive();
                                    ModNotificationHud.notifyActivation(next, false,
                                            "Tier " + targetLive.slayerTier + "  •  " + (next ? "Engaged" : "Disarmed"));
                                }
                                cfg.macroEnabled = next;
                                if (targetLive != cfg) targetLive.macroEnabled = next;
                            }))
                    .option(intSlider("slayer_tier", "Boss Tier (T4 / T5)", ChatFormatting.RED,
                            "Revenant Horror Tier I–IV or Tier V (Atoned Horror).", TAG_CORE,
                            defaults.slayerTier, () -> cfg.slayerTier,
                            syncInt(cfg, targetLive, (c, v) -> c.slayerTier = v), 1, 5, 1))
                    .option(enumOpt("thermo_strategy", "T5 Thermonuclear Strategy", ChatFormatting.RED,
                            "How to react to Atoned Horror's 5s Boom! Bedrock explosion.", TAG_BOSS,
                            defaults.thermoStrategy, () -> cfg.thermoStrategy,
                            sync(cfg, targetLive, (c, v) -> c.thermoStrategy = v),
                            RevenantConfig.ThermoStrategy::label))
                    .option(enumOpt("aots_mode", "AOTS / Halberd Mode", ChatFormatting.GOLD,
                            "Right-click axe throw weave (melee-scaled, works on T5!).", TAG_BOSS,
                            defaults.aotsMode, () -> cfg.aotsMode,
                            sync(cfg, targetLive, (c, v) -> c.aotsMode = v),
                            RevenantConfig.AotsMode::label))
                    .option(enumOpt("auto_slayer", "Auto-Slayer Mode", ChatFormatting.AQUA,
                            "Auto-detects Hypixel Auto-Slayer (Slayer 6+) or calls Maddox automatically.", TAG_CORE,
                            defaults.autoSlayerMode, () -> cfg.autoSlayerMode,
                            sync(cfg, targetLive, (c, v) -> c.autoSlayerMode = v),
                            RevenantConfig.AutoSlayerMode::label))
                    .option(enumOpt("quest_method", "Call Maddox Via", ChatFormatting.WHITE,
                            "Preferred method to start/claim Revenant Slayer quests.", TAG_CORE,
                            defaults.questMethod, () -> cfg.questMethod,
                            sync(cfg, targetLive, (c, v) -> c.questMethod = v),
                            RevenantConfig.QuestMethod::label))
                    .option(enumOpt("ui_backend", "Menu Theme", ChatFormatting.AQUA,
                            "Choose MoulConfig, YACL, or compact built-in menu.", TAG_CORE,
                            defaults.uiBackend, () -> cfg.uiBackend,
                            sync(cfg, targetLive, (c, v) -> c.uiBackend = v),
                            RevenantConfig.UiBackend::label))
                    .build();

            builder.category(ConfigCategory.createBuilder()
                    .id(id("cat_quick"))
                    .name(Component.literal("★ Quick Start").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
                    .option(quickBanner)
                    .group(quickCore)
                    .build());

            // 2. Boss Combat & Healing
            OptionGroup t5Combat = OptionGroup.createBuilder()
                    .id(id("group_boss_combat"))
                    .name(Component.literal("☠ T4 & T5 Atoned Horror Combat").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                    .collapsed(false)
                    .option(boolOpt("dodge_tnt", "T5 Explosive Assault TNT Dodge", ChatFormatting.RED, true,
                            "Continuously dodges RED/WHITE terracotta blast zones & flying TNT to prevent +500k boss heals.",
                            TAG_BOSS, defaults.dodgeTnt, () -> cfg.dodgeTnt,
                            syncBool(cfg, targetLive, (c, v) -> c.dodgeTnt = v)))
                    .option(boolOpt("circle_kite", "Circle-Kite Boss", ChatFormatting.YELLOW, false,
                            "Keeps moving laterally around the boss to avoid stationary TNT drops and T4 slam-dunks.",
                            TAG_BOSS, defaults.circleKiteBoss, () -> cfg.circleKiteBoss,
                            syncBool(cfg, targetLive, (c, v) -> c.circleKiteBoss = v)))
                    .option(floatSlider("thermo_safe_dist", "Thermonuclear Safe Distance (m)", ChatFormatting.RED,
                            "Evacuation radius outside the 7-block Bedrock ring during Boom!.", TAG_BOSS,
                            (float) defaults.thermoSafeDistance, () -> (float) cfg.thermoSafeDistance,
                            syncFloat(cfg, targetLive, (c, v) -> c.thermoSafeDistance = v.doubleValue()),
                            7.5f, 14.0f, 0.5f))
                    .option(boolOpt("reaper_shift", "Reaper Armor Enrage (Shift Tap)", ChatFormatting.GOLD, false,
                            "Briefly taps Shift every 25s when wearing 3/4 Reaper Armor (never holds Shift during TNT).",
                            TAG_BOSS, defaults.useReaperEnrageShift, () -> cfg.useReaperEnrageShift,
                            syncBool(cfg, targetLive, (c, v) -> c.useReaperEnrageShift = v)))
                    .option(boolOpt("fire_veil_t4", "Fire Veil Wand (T4 & T5)", ChatFormatting.GOLD, false,
                            "Weaves Fire Veil Wand alongside Melee + Zombie Sword heal on both T4 and T5.",
                            TAG_BOSS, defaults.useFireVeilOnT4, () -> cfg.useFireVeilOnT4,
                            syncBool(cfg, targetLive, (c, v) -> c.useFireVeilOnT4 = v)))
                    .option(boolOpt("mf_swap", "Daedalus Axe Magic Find Swap", ChatFormatting.GOLD, false,
                            "Swaps to Daedalus Axe near kill threshold for bonus Magic Find.",
                            TAG_BOSS, defaults.useMagicFindSwap, () -> cfg.useMagicFindSwap,
                            syncBool(cfg, targetLive, (c, v) -> c.useMagicFindSwap = v)))
                    .option(intSlider("boss_weapon_slot", "Boss Weapon Slot (0=Auto)", ChatFormatting.WHITE,
                            "0 auto-picks best Slayer Sword (Halberd/AOTS/Reaper Falchion); 1-9 locks slot.", TAG_BOSS,
                            defaults.bossWeaponSlot, () -> cfg.bossWeaponSlot,
                            syncInt(cfg, targetLive, (c, v) -> c.bossWeaponSlot = v), 0, 9, 1))
                    .build();

            OptionGroup healing = OptionGroup.createBuilder()
                    .id(id("group_healing"))
                    .name(Component.literal("♥ Survival & Utility").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                    .collapsed(false)
                    .option(boolOpt("use_wand", "Wand of Atonement", ChatFormatting.GREEN, false,
                            "Maintains regeneration ticking during boss combat.", TAG_BOSS,
                            defaults.useWand, () -> cfg.useWand, syncBool(cfg, targetLive, (c, v) -> c.useWand = v)))
                    .option(boolOpt("use_florid", "Florid Zombie Sword", ChatFormatting.GREEN, false,
                            "Burst heals when HP drops below threshold.", TAG_BOSS,
                            defaults.useFlorid, () -> cfg.useFlorid, syncBool(cfg, targetLive, (c, v) -> c.useFlorid = v)))
                    .option(boolOpt("use_orb", "Power Orb (Pre-Spawn & Boss)", ChatFormatting.AQUA, false,
                            "Places Overflux/Plasmaflux/Mana Flux in open corridors before boss spawns.", TAG_BOSS,
                            defaults.usePowerOrb, () -> cfg.usePowerOrb, syncBool(cfg, targetLive, (c, v) -> c.usePowerOrb = v)))
                    .option(boolOpt("use_cloak", "Wither Cloak (Thermo Backup)", ChatFormatting.YELLOW, false,
                            "Activates Creeper Veil if cornered inside Thermonuclear detonation.", TAG_BOSS,
                            defaults.useWitherCloak, () -> cfg.useWitherCloak,
                            syncBool(cfg, targetLive, (c, v) -> c.useWitherCloak = v)))
                    .option(boolOpt("use_aote", "AOTE / AOTV Escape Warp", ChatFormatting.AQUA, false,
                            "Uses one clean forward warp down open corridors when escaping Boom!.", TAG_BOSS,
                            defaults.useAote, () -> cfg.useAote, syncBool(cfg, targetLive, (c, v) -> c.useAote = v)))
                    .build();

            builder.category(ConfigCategory.createBuilder()
                    .id(id("cat_combat"))
                    .name(Component.literal("☠ Boss Combat").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                    .group(t5Combat)
                    .group(healing)
                    .build());

            // 3. Crypt Farming
            OptionGroup cryptFarm = OptionGroup.createBuilder()
                    .id(id("group_crypt_farm"))
                    .name(Component.literal("✦ Hub Crypts Spawning & Loot").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                    .collapsed(false)
                    .option(boolOpt("farm_crypts", "Hunt Crypt Ghouls", ChatFormatting.GREEN, true,
                            "Automatically farms Crypt/Golden Ghouls to spawn the boss.", TAG_FARM,
                            defaults.farmCryptMobs, () -> cfg.farmCryptMobs,
                            syncBool(cfg, targetLive, (c, v) -> c.farmCryptMobs = v)))
                    .option(boolOpt("target_mini", "Prioritize Minibosses", ChatFormatting.GOLD, false,
                            "Focuses Atoned Revenant, Atoned Champion, Deformed Revenant, etc.", TAG_FARM,
                            defaults.targetMinibosses, () -> cfg.targetMinibosses,
                            syncBool(cfg, targetLive, (c, v) -> c.targetMinibosses = v)))
                    .option(enumOpt("crypt_area", "Crypt Hunting Mode", ChatFormatting.GREEN,
                            "Select which zombies to target in Hub Crypts / Graveyard.", TAG_FARM,
                            defaults.cryptAreaMode, () -> cfg.cryptAreaMode,
                            sync(cfg, targetLive, (c, v) -> c.cryptAreaMode = v),
                            RevenantConfig.CryptAreaMode::label))
                    .option(boolOpt("patrol_empty", "Calm Corridor Patrol", ChatFormatting.WHITE, false,
                            "Walks smoothly through crypt tunnels when empty (zero A/D strafing).", TAG_FARM,
                            defaults.patrolWhenEmpty, () -> cfg.patrolWhenEmpty,
                            syncBool(cfg, targetLive, (c, v) -> c.patrolWhenEmpty = v)))
                    .option(boolOpt("auto_loot", "Loot Rare Drops (Warden Heart / Shard)", ChatFormatting.GOLD, false,
                            "Collects rare Zombie Slayer drops right after boss death.", TAG_FARM,
                            defaults.autoLoot, () -> cfg.autoLoot,
                            syncBool(cfg, targetLive, (c, v) -> c.autoLoot = v)))
                    .option(intSlider("max_range", "Scan Range (Blocks)", ChatFormatting.WHITE,
                            "Maximum horizontal distance to search for Crypt mobs.", TAG_FARM,
                            defaults.maxTargetRange, () -> cfg.maxTargetRange,
                            syncInt(cfg, targetLive, (c, v) -> c.maxTargetRange = v), 16, 64, 2))
                    .option(floatSlider("aim_speed", "Aim Smoothness Multiplier", ChatFormatting.WHITE,
                            "Camera turn speed multiplier (0.25x - 3.00x).", TAG_FARM,
                            (float) defaults.aimSpeedMultiplier, () -> (float) cfg.aimSpeedMultiplier,
                            syncFloat(cfg, targetLive, (c, v) -> c.aimSpeedMultiplier = v.doubleValue()),
                            0.25f, 3.0f, 0.05f))
                    .build();

            builder.category(ConfigCategory.createBuilder()
                    .id(id("cat_farm"))
                    .name(Component.literal("✦ Crypt Farming").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                    .group(cryptFarm)
                    .build());

            // 4. Safety & Visuals
            OptionGroup safetyGroup = OptionGroup.createBuilder()
                    .id(id("group_safety"))
                    .name(Component.literal("✦ Safety & Failsafe").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                    .collapsed(false)
                    .option(enumOpt("failsafe_action", "Emergency Action", ChatFormatting.RED,
                            "Action on staff check or critical anomaly.", TAG_SAFETY,
                            defaults.failsafeAction, () -> cfg.failsafeAction,
                            sync(cfg, targetLive, (c, v) -> c.failsafeAction = v),
                            RevenantConfig.FailsafeAction::label))
                    .option(boolOpt("stop_tp", "Stop on Unexpected Teleport", ChatFormatting.WHITE, false,
                            "Halts if teleported >100 blocks or out of Hub.", TAG_SAFETY,
                            defaults.stopOnWorldTeleport, () -> cfg.stopOnWorldTeleport,
                            syncBool(cfg, targetLive, (c, v) -> c.stopOnWorldTeleport = v)))
                    .option(boolOpt("orbit_detect", "Watchdog Orbit Detector", ChatFormatting.WHITE, false,
                            "Detects invisible orbiting entities.", TAG_SAFETY,
                            defaults.watchdogOrbitDetect, () -> cfg.watchdogOrbitDetect,
                            syncBool(cfg, targetLive, (c, v) -> c.watchdogOrbitDetect = v)))
                    .option(boolOpt("staff_tab", "Staff Tab Check", ChatFormatting.WHITE, false,
                            "Checks tab list for staff tags.", TAG_SAFETY,
                            defaults.staffTabCheck, () -> cfg.staffTabCheck,
                            syncBool(cfg, targetLive, (c, v) -> c.staffTabCheck = v)))
                    .build();

            OptionGroup visualsGroup = OptionGroup.createBuilder()
                    .id(id("group_visuals"))
                    .name(Component.literal("✦ HUD & 3D ESP").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                    .collapsed(false)
                    .option(boolOpt("render_hud", "Show Revenant HUD", ChatFormatting.AQUA, false,
                            "Displays Obsidian Crimson Boss HP, TNT Danger, Boom! timer, and Survival HUD.", TAG_CORE,
                            defaults.renderObserverHud, () -> cfg.renderObserverHud,
                            syncBool(cfg, targetLive, (c, v) -> c.renderObserverHud = v)))
                    .option(boolOpt("esp_enabled", "Enable 3D ESP", ChatFormatting.RED, false,
                            "Renders target hitbox, TNT hazard zones, Boom! ring, and path breadcrumbs.", TAG_BOSS,
                            defaults.espEnabled, () -> cfg.espEnabled,
                            syncBool(cfg, targetLive, (c, v) -> c.espEnabled = v)))
                    .option(boolOpt("tnt_esp", "Highlight T5 TNT Zones", ChatFormatting.RED, false,
                            "Highlights RED_TERRACOTTA blast centers & outer warning rings.", TAG_BOSS,
                            defaults.renderTntEsp, () -> cfg.renderTntEsp,
                            syncBool(cfg, targetLive, (c, v) -> c.renderTntEsp = v)))
                    .option(boolOpt("thermo_ring", "Show Thermonuclear Blast Ring", ChatFormatting.RED, false,
                            "Draws 7.5m danger ring and safe evacuation ring during Boom!.", TAG_BOSS,
                            defaults.renderThermoRing, () -> cfg.renderThermoRing,
                            syncBool(cfg, targetLive, (c, v) -> c.renderThermoRing = v)))
                    .option(floatSlider("hud_scale", "HUD Scale", ChatFormatting.WHITE,
                            "Scale factor for telemetry HUD.", TAG_CORE,
                            (float) defaults.hudScale, () -> (float) cfg.hudScale,
                            syncFloat(cfg, targetLive, (c, v) -> c.hudScale = v.doubleValue()),
                            0.35f, 1.50f, 0.05f))
                    .build();

            builder.category(ConfigCategory.createBuilder()
                    .id(id("cat_safety_visuals"))
                    .name(Component.literal("✦ Safety & HUD").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                    .group(safetyGroup)
                    .group(visualsGroup)
                    .build());

            return builder;
        });
    }

    private static Component buildGearLine(Minecraft client, RevenantConfig cfg) {
        if (client == null || client.player == null) {
            return Component.literal("Auto-detects: ").withStyle(ChatFormatting.DARK_RED)
                    .append(Component.literal("Halberd/AOTS, Reaper Falchion, 3/4 Reaper Armor, Wand, Florid, Overflux, Daedalus")
                            .withStyle(ChatFormatting.GRAY));
        }
        var r = RevenantGearInspector.inspect(client.player, cfg);
        List<String> found = new ArrayList<>();
        if (r.hasAots()) found.add("AOTS/Halberd");
        else if (r.hasSlayerSword()) found.add("Slayer Sword / Katana");
        else if (r.hasFallbackMelee()) found.add("Melee");
        if (r.wearingReaperArmor()) found.add("3/4 Reaper");
        if (r.hasWand()) found.add("Wand");
        if (r.hasFlorid()) found.add("Florid");
        if (r.hasPowerOrb()) found.add("Orb");
        if (r.hasDaedalus()) found.add("Daedalus");
        MutableComponent line = Component.literal("Detected Gear: ").withStyle(ChatFormatting.DARK_RED)
                .append(Component.literal(found.isEmpty() ? "None" : String.join(", ", found))
                        .withStyle(found.isEmpty() ? ChatFormatting.YELLOW : ChatFormatting.GREEN));
        String warn = r.summary(cfg.slayerTier);
        if (!warn.isBlank()) line.append(Component.literal("  |  " + warn).withStyle(ChatFormatting.YELLOW));
        return line;
    }

    @FunctionalInterface
    private interface FieldSetter<V> { void apply(RevenantConfig target, V value); }

    private static <V> Consumer<V> sync(RevenantConfig cfg, RevenantConfig live, FieldSetter<V> setter) {
        return value -> {
            setter.apply(cfg, value);
            cfg.normalize();
            if (live != null && live != cfg) {
                setter.apply(live, value);
                live.normalize();
            }
        };
    }

    private static Consumer<Boolean> syncBool(RevenantConfig cfg, RevenantConfig live, FieldSetter<Boolean> s) { return sync(cfg, live, s); }
    private static Consumer<Integer> syncInt(RevenantConfig cfg, RevenantConfig live, FieldSetter<Integer> s) { return sync(cfg, live, s); }
    private static Consumer<Float> syncFloat(RevenantConfig cfg, RevenantConfig live, FieldSetter<Float> s) { return sync(cfg, live, s); }

    private static <E extends Enum<E>> Option<E> enumOpt(String key, String title, ChatFormatting color, String desc,
                                                         Component tag, E def, Supplier<E> getter, Consumer<E> setter,
                                                         Function<E, String> labeler) {
        return Option.<E>createBuilder()
                .id(id(key))
                .name(Component.literal(title).withStyle(color))
                .description(Component.literal(desc).withStyle(ChatFormatting.GRAY))
                .tags(tag)
                .binding(def, getter, setter)
                .controller(EnumController.<E>createBuilder()
                        .dropdown(true)
                        .formatter(v -> Component.literal(labeler.apply(v)).withStyle(ChatFormatting.AQUA))
                        .build())
                .build();
    }

    private static Option<Boolean> boolOpt(String key, String title, ChatFormatting color, boolean bold, String desc,
                                           Component tag, boolean def, Supplier<Boolean> getter, Consumer<Boolean> setter) {
        var name = bold ? Component.literal(title).withStyle(color, ChatFormatting.BOLD)
                : Component.literal(title).withStyle(color);
        return Option.<Boolean>createBuilder()
                .id(id(key))
                .name(name)
                .description(Component.literal(desc).withStyle(ChatFormatting.GRAY))
                .tags(tag)
                .binding(def, getter, setter)
                .controller(BooleanController.createBuilder()
                        .booleanStyle(BooleanController.BooleanStyle.ON_OFF)
                        .coloured(true)
                        .build())
                .build();
    }

    private static Option<Integer> intSlider(String key, String title, ChatFormatting color, String desc, Component tag,
                                             int def, Supplier<Integer> getter, Consumer<Integer> setter,
                                             int min, int max, int step) {
        return Option.<Integer>createBuilder()
                .id(id(key))
                .name(Component.literal(title).withStyle(color))
                .description(Component.literal(desc).withStyle(ChatFormatting.GRAY))
                .tags(tag)
                .binding(def, getter, setter)
                .controller(IntegerController.createBuilder().range(min, max).slider(step).build())
                .build();
    }

    private static Option<Float> floatSlider(String key, String title, ChatFormatting color, String desc, Component tag,
                                             float def, Supplier<Float> getter, Consumer<Float> setter,
                                             float min, float max, float step) {
        return Option.<Float>createBuilder()
                .id(id(key))
                .name(Component.literal(title).withStyle(color))
                .description(Component.literal(desc).withStyle(ChatFormatting.GRAY))
                .tags(tag)
                .binding(def, getter, setter)
                .controller(FloatController.createBuilder().range(min, max).slider(step).build())
                .build();
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("autorevenant", path);
    }
}
