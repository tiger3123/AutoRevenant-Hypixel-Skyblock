package local.revenant.engine;

import local.revenant.config.RevenantConfig;
import local.revenant.core.RevenantItemResolver;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Inspects hotbar, inventory, and armor slots for Revenant Slayer T4/T5 readiness.
 */
public final class RevenantGearInspector {
    public record ReadinessReport(
            boolean hasSlayerSword,
            boolean hasAots,
            boolean hasFallbackMelee,
            boolean hasClearWeapon,
            boolean hasDaedalus,
            boolean hasWand,
            boolean hasFlorid,
            boolean hasPowerOrb,
            boolean hasWitherCloak,
            boolean hasFireVeil,
            boolean hasTeleport,
            boolean hasBatphone,
            boolean hasAbiphone,
            boolean wearingReaperArmor,
            List<String> missingCore,
            List<String> missingRecommended) {

        public boolean hasAnyMeleeWeapon() {
            return hasSlayerSword || hasAots || hasFallbackMelee;
        }

        public boolean hasAnyHealing() {
            return hasWand || hasFlorid;
        }

        public String summary(int tier) {
            if (!missingCore.isEmpty()) {
                return "Missing Core T" + tier + ": " + String.join(", ", missingCore);
            }
            if (!missingRecommended.isEmpty()) {
                return "Tip T" + tier + ": " + String.join(", ", missingRecommended);
            }
            return "";
        }
    }

    private RevenantGearInspector() { }

    public static ReadinessReport inspect(Player player, RevenantConfig cfg) {
        if (player == null) {
            return inspect(List.of(), List.of(), cfg, false);
        }
        return inspect(player.getInventory(), cfg, RevenantItemResolver.isWearingReaperArmor(player));
    }

    public static ReadinessReport inspect(Inventory inventory, RevenantConfig cfg, boolean wearingReaper) {
        if (inventory == null) return inspect(List.of(), List.of(), cfg, wearingReaper);
        List<ItemStack> hotbar = new ArrayList<>(9);
        for (int s = 0; s < 9; s++) hotbar.add(inventory.getItem(s));
        List<ItemStack> bag = new ArrayList<>(27);
        for (int s = 9; s < 36; s++) bag.add(inventory.getItem(s));
        return inspect(hotbar, bag, cfg, wearingReaper);
    }

    public static ReadinessReport inspect(List<ItemStack> hotbar, List<ItemStack> bag,
                                          RevenantConfig cfg, boolean wearingReaper) {
        RevenantConfig config = cfg == null ? new RevenantConfig() : cfg;
        boolean hasSlayerSword = false;
        boolean hasAots = false;
        boolean hasFallbackMelee = false;
        boolean hasClearWeapon = false;
        boolean hasDaedalus = false;
        boolean hasWand = false;
        boolean hasFlorid = false;
        boolean hasPowerOrb = false;
        boolean hasWitherCloak = false;
        boolean hasFireVeil = false;
        boolean hasTeleport = false;
        boolean hasBatphone = false;
        boolean hasAbiphone = false;

        if (hotbar != null) {
            int limit = Math.min(9, hotbar.size());
            for (int i = 0; i < limit; i++) {
                ItemStack stack = hotbar.get(i);
                if (stack == null || stack.isEmpty()) continue;
                if (RevenantItemResolver.isAots(stack)) hasAots = true;
                if (RevenantItemResolver.isSlayerSword(stack) || RevenantItemResolver.isKatana(stack)) hasSlayerSword = true;
                else if (RevenantItemResolver.isMeleeFallbackWeapon(stack)) hasFallbackMelee = true;
                if (RevenantItemResolver.isClearWeapon(stack)) hasClearWeapon = true;
                if (RevenantItemResolver.isDaedalus(stack)) hasDaedalus = true;
                if (RevenantItemResolver.isWand(stack)) hasWand = true;
                if (RevenantItemResolver.isFlorid(stack)) hasFlorid = true;
                if (RevenantItemResolver.isPowerOrb(stack)) hasPowerOrb = true;
                if (RevenantItemResolver.isWitherCloak(stack)) hasWitherCloak = true;
                if (RevenantItemResolver.isFireVeil(stack)) hasFireVeil = true;
                if (RevenantItemResolver.isTeleport(stack)) hasTeleport = true;
                if (RevenantItemResolver.isBatphone(stack)) hasBatphone = true;
                if (RevenantItemResolver.isAbiphone(stack)) hasAbiphone = true;
            }
        }
        if (bag != null) {
            for (ItemStack stack : bag) {
                if (stack == null || stack.isEmpty()) continue;
                if (RevenantItemResolver.isAbiphone(stack)) hasAbiphone = true;
            }
        }

        List<String> missingCore = new ArrayList<>();
        List<String> missingRecommended = new ArrayList<>();
        boolean anyMelee = hasSlayerSword || hasAots || hasFallbackMelee || config.bossWeaponSlot > 0;
        boolean anyHeal = hasWand || hasFlorid;
        if (!anyMelee) {
            missingCore.add(config.slayerTier >= 5 ? "Melee Sword (T5 Magic Immune!)" : "Melee Weapon");
        }
        if (config.slayerTier >= 4 && !anyHeal) {
            missingCore.add("Healing (Wand/Florid)");
        }
        if (config.slayerTier >= 5 && !hasSlayerSword && hasFallbackMelee) {
            missingRecommended.add("Falchion/AOTS recommended for T5");
        }
        if (config.usePowerOrb && !hasPowerOrb) {
            missingRecommended.add("Power Orb");
        }
        if (config.slayerTier >= 5 && config.useWitherCloak && !hasWitherCloak) {
            missingRecommended.add("Wither Cloak");
        }
        if (config.useAote && !hasTeleport) {
            missingRecommended.add("AOTE/AOTV");
        }
        if (config.questMethod == RevenantConfig.QuestMethod.BATPHONE_ONLY && !hasBatphone) {
            missingRecommended.add("Maddox Batphone");
        }

        return new ReadinessReport(
                hasSlayerSword, hasAots, hasFallbackMelee, hasClearWeapon, hasDaedalus,
                hasWand, hasFlorid, hasPowerOrb, hasWitherCloak, hasFireVeil, hasTeleport,
                hasBatphone, hasAbiphone, wearingReaper,
                List.copyOf(missingCore), List.copyOf(missingRecommended));
    }
}
