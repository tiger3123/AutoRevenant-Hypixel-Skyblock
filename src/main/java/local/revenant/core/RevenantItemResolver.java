package local.revenant.core;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Canonical Hypixel SkyBlock item resolver for Zombie Slayer (Revenant T4 & Atoned Horror T5).
 * Recognizes all Zombie Slayer swords, Enderman Katanas (Atomsplit/Vorpal/Voidedge),
 * Necron Blades, Bouquet of Lies, Daedalus Axe, and vanilla sword/axe fallbacks without relying
 * solely on server-synced ItemTags.
 */
public final class RevenantItemResolver {
    private static final Pattern STAR_AND_SYMBOL_STRIP = Pattern.compile("[✪⚚➊➋➌➍➎✦◆◇★☆]+");

    public static final Set<String> SLAYER_SWORD_IDS = Set.of(
            "HALBERD_OF_THE_SHREDDED", "AXE_OF_THE_SHREDDED",
            "REAPER_FALCHION", "REVENANT_FALCHION", "UNDEAD_SWORD");
    public static final Set<String> SLAYER_SWORD_NAMES = Set.of(
            "halberd of the shredded", "axe of the shredded",
            "reaper falchion", "revenant falchion", "undead sword");

    public static final Set<String> KATANA_IDS = Set.of(
            "ATOMSPLIT_KATANA", "VORPAL_KATANA", "VOIDEDGE_KATANA", "VOIDWALKER_KATANA");
    public static final Set<String> KATANA_NAMES = Set.of(
            "atomsplit katana", "vorpal katana", "voidedge katana", "voidwalker katana");

    public static final Set<String> AOTS_IDS = Set.of("HALBERD_OF_THE_SHREDDED", "AXE_OF_THE_SHREDDED");
    public static final Set<String> AOTS_NAMES = Set.of("halberd of the shredded", "axe of the shredded");

    public static final Set<String> CLEAR_ABILITY_IDS = Set.of(
            "BOUQUET_OF_LIES", "FLOWER_OF_TRUTH");
    public static final Set<String> CLEAR_ABILITY_NAMES = Set.of(
            "bouquet of lies", "flower of truth");

    public static final Set<String> MAGIC_ONLY_IDS = Set.of(
            "SPIRIT_SCEPTRE", "GLACIAL_SCYTHE", "FROZEN_SCYTHE", "MIDAS_STAFF", "YETI_SWORD", "FIRE_VEIL_WAND");
    public static final Set<String> MAGIC_ONLY_NAMES = Set.of(
            "spirit sceptre", "glacial scythe", "frozen scythe", "midas staff", "yeti sword", "fire veil wand");

    public static final Set<String> DAEDALUS_IDS = Set.of("DAEDALUS_AXE", "DAEDALUS_BLADE");
    public static final Set<String> DAEDALUS_NAMES = Set.of("daedalus axe", "daedalus blade");

    public static final Set<String> TELEPORT_IDS = Set.of("ASPECT_OF_THE_VOID", "ASPECT_OF_THE_END");
    public static final Set<String> TELEPORT_NAMES = Set.of("aspect of the void", "aspect of the end");

    public static final Set<String> WAND_IDS = Set.of(
            "WAND_OF_ATONEMENT", "WAND_OF_RESTORATION", "WAND_OF_MENDING", "WAND_OF_HEALING");
    public static final Set<String> WAND_NAMES = Set.of(
            "wand of atonement", "wand of restoration", "wand of mending", "wand of healing");

    public static final Set<String> FLORID_IDS = Set.of(
            "FLORID_ZOMBIE_SWORD", "ORNATE_ZOMBIE_SWORD", "ORNERY_ZOMBIE_SWORD", "ZOMBIE_SWORD");
    public static final Set<String> FLORID_NAMES = Set.of(
            "florid zombie sword", "ornate zombie sword", "ornery zombie sword", "zombie sword");

    public static final Set<String> WITHER_CLOAK_IDS = Set.of("WITHER_CLOAK", "WITHER_CLOAK_SWORD");
    public static final Set<String> WITHER_CLOAK_NAMES = Set.of("wither cloak sword", "wither cloak");

    public static final Set<String> POWER_ORB_IDS = Set.of(
            "PLASMAFLUX_POWER_ORB", "OVERFLUX_POWER_ORB", "MANA_FLUX_POWER_ORB", "RADIANT_POWER_ORB",
            "SOS_FLARE", "ALERT_FLARE", "WARNING_FLARE");
    public static final Set<String> POWER_ORB_NAMES = Set.of(
            "plasmaflux power orb", "overflux power orb", "mana flux power orb", "radiant power orb",
            "sos flare", "alert flare", "warning flare");

    public static final Set<String> FIRE_VEIL_IDS = Set.of("FIRE_VEIL_WAND");
    public static final Set<String> FIRE_VEIL_NAMES = Set.of("fire veil wand");

    public static final Set<String> BATPHONE_IDS = Set.of("AATROX_BATPHONE", "MADDOX_BATPHONE");
    public static final Set<String> BATPHONE_NAMES = Set.of("maddox batphone");

    public static final Set<String> REAPER_ARMOR_IDS = Set.of(
            "REAPER_CHESTPLATE", "REAPER_LEGGINGS", "REAPER_BOOTS");
    public static final Set<String> REAPER_ARMOR_NAMES = Set.of(
            "reaper chestplate", "reaper leggings", "reaper boots");

    public static final Set<String> COMMON_ZOMBIE_DROP_IDS = Set.of(
            "REVENANT_FLESH", "ROTTEN_FLESH", "FOUL_FLESH", "REVENANT_VISCERA",
            "PESTILENCE_RUNE", "UNDEAD_CATALYST", "REVENANT_CATALYST",
            "GOLDEN_POWDER", "GOLD_INGOT", "BONE", "ARROW", "COAL");
    public static final Set<String> COMMON_ZOMBIE_DROP_NAMES = Set.of(
            "revenant flesh", "rotten flesh", "foul flesh", "revenant viscera",
            "pestilence rune", "undead catalyst", "revenant catalyst",
            "golden powder", "gold ingot", "bone", "arrow", "coal");

    public static final Set<String> RARE_ZOMBIE_DROP_IDS = Set.of(
            "WARDEN_HEART", "SHARD_OF_THE_SHREDDED", "SCYTHE_BLADE",
            "BEHEADED_HORROR", "SEVERED_HAND", "SNAKE_RUNE",
            "ENCHANTED_BOOK", "SLAYER_ENERGY_DRINK", "SMITE_7");
    public static final Set<String> RARE_ZOMBIE_DROP_NAMES = Set.of(
            "warden heart", "shard of the shredded", "scythe blade",
            "beheaded horror", "severed hand", "snake rune",
            "smite vii", "smite vi", "enchanted book", "slayer energy drink", "ghoul");

    private static final Set<String> MELEE_TOKENS = Set.of(
            "katana", "atomsplit", "vorpal", "voidedge", "voidwalker",
            "falchion", "shredded", "claymore", "giant", "shadow fury", "livid",
            "hyperion", "valkyrie", "scylla", "astraea", "necron",
            "sword", "blade", "dagger", "halberd", "felthorn", "bouquet",
            "flower of truth", "midas", "axe", "scythe", "cleaver", "raider");

    private static final String[] REFORGES = {
            "fabled ", "withered ", "heroic ", "spicy ", "warped ", "ancient ",
            "giant ", "pure ", "clean ", "necrotic ", "dirty ", "suspicious ",
            "gilded ", "sharp ", "legendary ", "fast ", "odd ", "gentle ",
            "epic ", "fair ", "awkward ", "rich ", "bulky ", "chomp "
    };

    private RevenantItemResolver() { }

    public static String getItemId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "";
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data != null) {
            var tag = data.copyTag();
            String id = tag.getStringOr("id", "");
            if (!id.isEmpty()) return id;
            var extra = tag.getCompoundOrEmpty("ExtraAttributes");
            if (!extra.isEmpty()) {
                id = extra.getStringOr("id", "");
                if (!id.isEmpty()) return id;
            }
        }
        return "";
    }

    public static String getCleanName(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "";
        String stripped = ChatFormatting.stripFormatting(stack.getHoverName().getString());
        if (stripped == null) return "";
        String raw = STAR_AND_SYMBOL_STRIP.matcher(stripped).replaceAll(" ")
                .replaceAll("\\s+", " ").strip().toLowerCase(Locale.ROOT);
        for (String prefix : REFORGES) {
            if (raw.startsWith(prefix)) {
                raw = raw.substring(prefix.length()).strip();
                break;
            }
        }
        return raw;
    }

    public static boolean matches(ItemStack stack, Set<String> canonicalIds, Set<String> names) {
        if (stack == null || stack.isEmpty()) return false;
        String id = getItemId(stack);
        if (!id.isEmpty()) {
            if (canonicalIds.contains(id)) return true;
        }
        String cleanName = getCleanName(stack);
        if (cleanName.isEmpty()) return false;
        if (names.contains(cleanName)) return true;
        for (String n : names) {
            if (cleanName.contains(n)) return true;
        }
        return false;
    }

    public static boolean isSlayerSword(ItemStack stack) {
        return matches(stack, SLAYER_SWORD_IDS, SLAYER_SWORD_NAMES);
    }

    public static boolean isKatana(ItemStack stack) {
        return matches(stack, KATANA_IDS, KATANA_NAMES);
    }

    public static int slayerSwordPriority(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return 0;
        if (isUtilityNonWeapon(stack) || isMagicOnlyWeapon(stack)) return 0;
        String id = getItemId(stack).toUpperCase(Locale.ROOT);
        String name = getCleanName(stack);
        if (id.equals("HALBERD_OF_THE_SHREDDED") || name.contains("halberd of the shredded")) return 100;
        if (id.equals("AXE_OF_THE_SHREDDED") || name.contains("axe of the shredded")) return 95;
        if (id.equals("REAPER_FALCHION") || name.contains("reaper falchion")) return 90;
        if (id.equals("DARK_CLAYMORE") || name.contains("dark claymore")) return 88;
        if (id.equals("ATOMSPLIT_KATANA") || name.contains("atomsplit katana")) return 86;
        if (id.equals("HYPERION") || id.equals("VALKYRIE") || id.equals("SCYLLA") || id.equals("ASTRAEA")
                || name.contains("hyperion") || name.contains("valkyrie") || name.contains("scylla") || name.contains("astraea")) {
            return 84;
        }
        if (id.equals("GIANTS_SWORD") || name.contains("giant's sword") || name.contains("giants sword")) return 82;
        if (id.equals("REVENANT_FALCHION") || name.contains("revenant falchion")) return 80;
        if (id.equals("VORPAL_KATANA") || name.contains("vorpal katana")) return 78;
        if (id.equals("FELTHORN_REAPER") || name.contains("felthorn reaper")) return 76;
        if (id.equals("SHADOW_FURY") || name.contains("shadow fury")) return 74;
        if (id.equals("BOUQUET_OF_LIES") || name.contains("bouquet of lies")) return 72;
        if (id.equals("LIVID_DAGGER") || name.contains("livid dagger")) return 70;
        if (id.equals("VOIDEDGE_KATANA") || name.contains("voidedge katana")) return 68;
        if (id.equals("DAEDALUS_AXE") || id.equals("DAEDALUS_BLADE") || name.contains("daedalus")) return 65;
        if (id.equals("FLOWER_OF_TRUTH") || name.contains("flower of truth")) return 62;
        if (id.equals("MIDAS_SWORD") || id.equals("ASPECT_OF_THE_DRAGONS") || name.contains("midas sword")
                || name.contains("aspect of the dragons")) return 60;
        if (id.equals("UNDEAD_SWORD") || name.contains("undead sword")) return 50;
        return isMeleeFallbackWeapon(stack) ? 35 : 0;
    }

    public static boolean isAots(ItemStack stack) { return matches(stack, AOTS_IDS, AOTS_NAMES); }
    public static boolean isClearWeapon(ItemStack stack) { return matches(stack, CLEAR_ABILITY_IDS, CLEAR_ABILITY_NAMES); }
    public static boolean isMagicOnlyWeapon(ItemStack stack) { return matches(stack, MAGIC_ONLY_IDS, MAGIC_ONLY_NAMES); }
    public static boolean isDaedalus(ItemStack stack) { return matches(stack, DAEDALUS_IDS, DAEDALUS_NAMES); }
    public static boolean isTeleport(ItemStack stack) { return matches(stack, TELEPORT_IDS, TELEPORT_NAMES); }
    public static boolean isWand(ItemStack stack) { return matches(stack, WAND_IDS, WAND_NAMES); }
    public static boolean isFlorid(ItemStack stack) { return matches(stack, FLORID_IDS, FLORID_NAMES); }
    public static boolean isWitherCloak(ItemStack stack) { return matches(stack, WITHER_CLOAK_IDS, WITHER_CLOAK_NAMES); }
    public static boolean isPowerOrb(ItemStack stack) { return matches(stack, POWER_ORB_IDS, POWER_ORB_NAMES); }
    public static boolean isFireVeil(ItemStack stack) { return matches(stack, FIRE_VEIL_IDS, FIRE_VEIL_NAMES); }
    public static boolean isBatphone(ItemStack stack) { return matches(stack, BATPHONE_IDS, BATPHONE_NAMES); }

    public static boolean isAbiphone(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        String id = getItemId(stack).toUpperCase(Locale.ROOT);
        if (!id.isEmpty()) return id.startsWith("ABIPHONE") || id.equals("ABINGOPHONE");
        String cleanName = getCleanName(stack);
        return cleanName.contains("abiphone") || cleanName.contains("abingophone");
    }

    public static boolean isUtilityNonWeapon(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return true;
        if (isWand(stack) || isFlorid(stack) || isWitherCloak(stack) || isTeleport(stack)
                || isPowerOrb(stack) || isFireVeil(stack) || isBatphone(stack) || isAbiphone(stack)) {
            return true;
        }
        String name = getCleanName(stack);
        return name.contains("skyblock menu") || name.contains("quiver") || name.contains("grappling hook")
                || name.contains("rogue sword") || name.contains("end stone sword") || name.contains("gyrokinetic");
    }

    /** 3/4 Reaper Armor (Chest/Legs/Boots) activates Enrage on Sneak even when wearing Reaper Mask or Warden Helmet. */
    public static boolean isWearingReaperArmor(Player player) {
        if (player == null) return false;
        try {
            return matches(player.getItemBySlot(EquipmentSlot.CHEST), REAPER_ARMOR_IDS, REAPER_ARMOR_NAMES)
                    && matches(player.getItemBySlot(EquipmentSlot.LEGS), REAPER_ARMOR_IDS, REAPER_ARMOR_NAMES)
                    && matches(player.getItemBySlot(EquipmentSlot.FEET), REAPER_ARMOR_IDS, REAPER_ARMOR_NAMES);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isVanillaSwordOrAxe(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return stack.is(Items.NETHERITE_SWORD) || stack.is(Items.DIAMOND_SWORD)
                || stack.is(Items.IRON_SWORD) || stack.is(Items.GOLDEN_SWORD)
                || stack.is(Items.STONE_SWORD) || stack.is(Items.WOODEN_SWORD)
                || stack.is(Items.NETHERITE_AXE) || stack.is(Items.DIAMOND_AXE)
                || stack.is(Items.IRON_AXE) || stack.is(Items.GOLDEN_AXE)
                || stack.is(ItemTags.SWORDS) || stack.is(ItemTags.AXES);
    }

    public static boolean isMeleeFallbackWeapon(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (isUtilityNonWeapon(stack) || isMagicOnlyWeapon(stack)) return false;
        if (isSlayerSword(stack) || isKatana(stack) || isDaedalus(stack) || isClearWeapon(stack)) return true;
        String id = getItemId(stack).toLowerCase(Locale.ROOT);
        String name = getCleanName(stack);
        for (String token : MELEE_TOKENS) {
            if (id.contains(token) || name.contains(token)) return true;
        }
        return isVanillaSwordOrAxe(stack);
    }

    public static boolean isCommonZombieDrop(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (matches(stack, COMMON_ZOMBIE_DROP_IDS, COMMON_ZOMBIE_DROP_NAMES)) return true;
        return getItemId(stack).isEmpty() && (stack.is(Items.ROTTEN_FLESH)
                || stack.is(Items.GOLD_INGOT) || stack.is(Items.BONE) || stack.is(Items.ARROW) || stack.is(Items.COAL));
    }

    public static boolean isRareZombieDrop(ItemStack stack) {
        if (stack == null || stack.isEmpty() || isCommonZombieDrop(stack)) return false;
        if (matches(stack, RARE_ZOMBIE_DROP_IDS, RARE_ZOMBIE_DROP_NAMES)) return true;
        var lore = stack.get(DataComponents.LORE);
        if (lore != null) {
            for (var line : lore.lines()) {
                String stripped = ChatFormatting.stripFormatting(line.getString());
                if (stripped == null) continue;
                String upper = stripped.toUpperCase(Locale.ROOT);
                if (upper.contains("LEGENDARY") || upper.contains("MYTHIC")
                        || upper.contains("DIVINE") || upper.contains("VERY SPECIAL")
                        || upper.contains("SPECIAL") || upper.contains("EPIC")) {
                    return true;
                }
            }
        }
        Component hoverName = stack.getHoverName();
        String raw = hoverName.getString();
        if (raw.contains("§6") || raw.contains("§d") || raw.contains("§b") || raw.contains("§c")) return true;
        boolean[] styledRare = { false };
        hoverName.visit((Style style, String text) -> {
            int color = style.getColor() == null ? -1 : style.getColor().getValue();
            if (color == 0xFFAA00 || color == 0xFF55FF || color == 0x55FFFF || color == 0xFF5555) {
                styledRare[0] = true;
            }
            return Optional.<Boolean>empty();
        }, Style.EMPTY);
        return styledRare[0];
    }
}
