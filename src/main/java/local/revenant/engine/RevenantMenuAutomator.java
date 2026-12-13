package local.revenant.engine;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Automates claiming finished Zombie Slayer quests and starting Revenant Horror I-V tasks
 * inside Hypixel Maddox / Abiphone chest GUIs when requested by RevenantQuestController.
 */
public final class RevenantMenuAutomator {
    public record SlotInfo(int index, String name, List<String> lore) { }

    private static final long ARM_WINDOW_MS = 15_000L;
    private static final int MAX_CLICKS_PER_SESSION = 10;

    private final Random random = new Random();
    private long openSettleMs = 240L;
    private long nextClickDelayMs = 320L;
    private long armedUntilMs;
    private long lastClickMs;
    private long containerOpenedAtMs;
    private int activeContainerId = Integer.MIN_VALUE;
    private int clicksInContainer;

    public void arm(long nowMs) {
        arm(nowMs, ARM_WINDOW_MS);
    }

    public void arm(long nowMs, long durationMs) {
        armedUntilMs = Math.max(armedUntilMs, nowMs + Math.max(1_000L, durationMs));
    }

    public void disarm() {
        armedUntilMs = 0L;
        containerOpenedAtMs = 0L;
        activeContainerId = Integer.MIN_VALUE;
        clicksInContainer = 0;
    }

    public boolean isArmed(long nowMs) {
        return nowMs < armedUntilMs;
    }

    public boolean isHandling(Screen screen, RevenantQuestController quest, long nowMs) {
        if (!isArmed(nowMs) && (quest == null || quest.state() != RevenantQuestController.State.START_PENDING)) {
            return false;
        }
        return isSlayerScreen(screen);
    }

    public static boolean isSlayerScreen(Screen screen) {
        if (!(screen instanceof AbstractContainerScreen<?>)) return false;
        String title = clean(screen.getTitle());
        if (title.contains("rng") || title.contains("meter")) return false;
        return title.equals("slayer")
                || title.contains("abiphone")
                || title.contains("abingophone")
                || title.contains("maddox")
                || title.contains("revenant horror")
                || title.contains("zombie slayer")
                || title.contains("atoned horror")
                || title.startsWith("confirm");
    }

    public boolean tick(Minecraft client, AbstractContainerScreen<?> screen, int tier, long nowMs) {
        if (client == null || client.player == null || client.gameMode == null || screen == null) {
            return false;
        }
        AbstractContainerMenu menu = screen.getMenu();
        if (menu == null) return false;
        if (menu.containerId != activeContainerId) {
            activeContainerId = menu.containerId;
            clicksInContainer = 0;
            containerOpenedAtMs = nowMs;
            openSettleMs = 220L + random.nextInt(140);
        }
        if (clicksInContainer >= MAX_CLICKS_PER_SESSION
                || nowMs - containerOpenedAtMs < openSettleMs
                || nowMs - lastClickMs < nextClickDelayMs) {
            return false;
        }
        int playerSlotsStart = Math.max(0, menu.slots.size() - 36);
        List<SlotInfo> chestSlots = extractChestSlots(menu, playerSlotsStart);
        String title = clean(screen.getTitle());
        int targetSlot = findTargetSlot(title, chestSlots, tier);
        if (targetSlot < 0) return false;
        client.gameMode.handleContainerInput(menu.containerId, targetSlot, 0, ContainerInput.PICKUP, client.player);
        lastClickMs = nowMs;
        nextClickDelayMs = 280L + random.nextInt(180);
        clicksInContainer++;
        long extendMs = (title.contains("abiphone") || title.contains("abingophone"))
                ? 15_000L
                : (title.startsWith("confirm") ? 2_500L : 6_000L);
        armedUntilMs = Math.max(armedUntilMs, nowMs + extendMs);
        return true;
    }

    public boolean isOngoingOnly(AbstractContainerScreen<?> screen) {
        if (screen == null || screen.getMenu() == null) return false;
        AbstractContainerMenu menu = screen.getMenu();
        int playerSlotsStart = Math.max(0, menu.slots.size() - 36);
        List<SlotInfo> chestSlots = extractChestSlots(menu, playerSlotsStart);
        return hasOngoingQuestWithoutClaim(clean(screen.getTitle()), chestSlots);
    }

    private static List<SlotInfo> extractChestSlots(AbstractContainerMenu menu, int playerSlotsStart) {
        List<SlotInfo> chestSlots = new ArrayList<>(playerSlotsStart);
        for (int i = 0; i < playerSlotsStart; i++) {
            Slot slot = menu.slots.get(i);
            ItemStack stack = slot == null ? ItemStack.EMPTY : slot.getItem();
            if (stack == null || stack.isEmpty()) continue;
            String name = clean(stack.getHoverName());
            List<String> loreLines = new ArrayList<>();
            var lore = stack.get(DataComponents.LORE);
            if (lore != null) {
                for (Component line : lore.lines()) {
                    String s = clean(line);
                    if (!s.isEmpty()) loreLines.add(s);
                }
            }
            chestSlots.add(new SlotInfo(slot.index, name, List.copyOf(loreLines)));
        }
        return chestSlots;
    }

    public static boolean hasOngoingQuestWithoutClaim(String screenTitle, List<SlotInfo> slots) {
        if (screenTitle == null || slots == null || slots.isEmpty()) return false;
        String title = screenTitle.trim().toLowerCase(Locale.ROOT);
        if (!title.equals("slayer") && !title.contains("maddox")) return false;
        boolean hasOngoing = false;
        for (SlotInfo slot : slots) {
            if (containsClaimPrompt(slot)) return false;
            if (containsCancelWarning(slot)) continue;
            if (slot.name() != null && slot.name().contains("ongoing slayer quest")) {
                hasOngoing = true;
            }
            if (slot.lore() != null) {
                for (String line : slot.lore()) {
                    if (line.contains("ongoing slayer quest") || line.contains("you have an active quest")) {
                        hasOngoing = true;
                    }
                }
            }
        }
        return hasOngoing;
    }

    public static int findTargetSlot(String screenTitle, List<SlotInfo> slots, int tier) {
        if (screenTitle == null || slots == null || slots.isEmpty()) return -1;
        String title = screenTitle.trim().toLowerCase(Locale.ROOT);
        int clampedTier = Math.clamp(tier, 1, 5);
        String targetTier = "revenant horror " + roman(clampedTier);

        if (title.contains("rng") || title.contains("meter")) return -1;

        if (title.contains("abiphone") || title.contains("abingophone")) {
            for (SlotInfo slot : slots) {
                if (containsCancelWarning(slot) || isAbiphoneManagementSlot(slot)) continue;
                if (slot.name() != null && slot.name().contains("maddox")) {
                    return slot.index();
                }
            }
            for (SlotInfo slot : slots) {
                if (containsCancelWarning(slot) || isAbiphoneManagementSlot(slot)) continue;
                if (slot.lore() != null) {
                    for (String line : slot.lore()) {
                        if (line.contains("maddox") || line.contains("call maddox")) {
                            return slot.index();
                        }
                    }
                }
            }
            for (SlotInfo slot : slots) {
                if (slot.name() != null && slot.name().contains("next page")) {
                    return slot.index();
                }
            }
            return -1;
        }

        if (title.startsWith("confirm")) {
            for (SlotInfo slot : slots) {
                if (slot.name() != null && slot.name().contains("confirm") && !containsCancelWarning(slot)) {
                    return slot.index();
                }
            }
            return -1;
        }

        if (title.contains("revenant horror") || title.contains("zombie slayer")) {
            for (SlotInfo slot : slots) {
                if (containsCancelWarning(slot)) continue;
                if (matchesExactTier(slot.name(), targetTier)
                        || (clampedTier == 5 && slot.name() != null && slot.name().contains("atoned horror"))) {
                    return slot.index();
                }
            }
            return -1;
        }

        if (title.equals("slayer") || title.contains("maddox")) {
            for (SlotInfo slot : slots) {
                if (!containsCancelWarning(slot) && containsClaimPrompt(slot)) {
                    return slot.index();
                }
            }
            for (SlotInfo slot : slots) {
                if (!containsCancelWarning(slot) && slot.name() != null
                        && (slot.name().contains("revenant horror") || slot.name().contains("zombie slayer"))) {
                    return slot.index();
                }
            }
        }
        return -1;
    }

    private static boolean isAbiphoneManagementSlot(SlotInfo slot) {
        if (slot.name() != null) {
            String n = slot.name();
            if (n.contains("remove") || n.contains("delete") || n.contains("settings")
                    || n.contains("do not disturb") || n.contains("dnd") || n.contains("ringtone")
                    || n.contains("contacts") || n.contains("add contact") || n.contains("search")) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsCancelWarning(SlotInfo slot) {
        if (slot.name() != null && (slot.name().contains("cancel") || slot.name().contains("rng meter"))) return true;
        if (slot.lore() != null) {
            for (String line : slot.lore()) {
                if (line.contains("cancel") || line.contains("rng meter")) return true;
            }
        }
        return false;
    }

    private static boolean containsClaimPrompt(SlotInfo slot) {
        if (slot.name() != null && (slot.name().contains("slayer quest complete")
                || slot.name().contains("boss slain")
                || slot.name().contains("revenant horror")
                || slot.name().contains("atoned horror"))) {
            if (slot.lore() != null) {
                for (String line : slot.lore()) {
                    if (line.contains("click to collect")
                            || line.contains("click to claim")
                            || line.contains("slayer quest complete")
                            || line.contains("boss slain")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean matchesExactTier(String name, String targetTier) {
        if (name == null) return false;
        int idx = name.indexOf(targetTier);
        if (idx < 0) return false;
        int end = idx + targetTier.length();
        return end == name.length() || !Character.isLetterOrDigit(name.charAt(end));
    }

    private static String roman(int tier) {
        return switch (tier) {
            case 1 -> "i";
            case 2 -> "ii";
            case 3 -> "iii";
            case 4 -> "iv";
            default -> "v";
        };
    }

    private static String clean(Component component) {
        if (component == null) return "";
        String stripped = ChatFormatting.stripFormatting(component.getString());
        return stripped == null ? "" : stripped.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
