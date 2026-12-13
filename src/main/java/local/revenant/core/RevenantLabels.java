package local.revenant.core;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Associates Hypixel SkyBlock ArmorStand / TextDisplay / Entity nameplates with Zombie bodies,
 * strictly isolating our own "Spawned by: <player>" Revenant / Atoned Horror from nearby foreign bosses.
 */
public final class RevenantLabels {
    public enum Mob {
        CRYPT_GHOUL,
        GOLDEN_GHOUL,
        ZOMBIE,
        REVENANT_SYCOPHANT,
        REVENANT_CHAMPION,
        DEFORMED_REVENANT,
        ATONED_CHAMPION,
        ATONED_REVENANT,
        OTHER
    }

    private static final int IGNORE_CASE = Pattern.CASE_INSENSITIVE;
    private static final Pattern OBFUSCATED = Pattern.compile("(?i)§k[^§\\s]{1,8}");
    private static final Pattern FORMATTING = Pattern.compile("(?i)§[0-9a-fk-orx]");

    // Tier I-IV boss nameplate: matches Skyblocker's SLAYER_PATTERN anywhere in the stand text
    private static final Pattern REVENANT_BOSS = Pattern.compile(
            "\\bRevenant\\s+Horror(?:\\s+(V|IV|III|II|I))?\\b",
            IGNORE_CASE);
    // Tier V boss nameplate: "☠ Atoned Horror 10M❤" (no Roman numeral V on entity nameplate)
    private static final Pattern ATONED_BOSS = Pattern.compile(
            "\\bAtoned\\s+Horror(?:\\s+V)?\\b",
            IGNORE_CASE);

    private static final Pattern HEALTH = Pattern.compile(
            "^\\s*([0-9,.]+)([KM]?)\\s*(?:/\\s*[0-9,.]+[KM]?\\s*)?❤?\\s*$", IGNORE_CASE);
    private static final Pattern INLINE_HEALTH = Pattern.compile(
            "(?:^|\\s)([0-9,.]+)(?:([KM])(?:\\s*/\\s*[0-9,.]+[KM]?)?❤?|\\s*/\\s*[0-9,.]+[KM]?❤?|❤)(?=\\s|$)",
            IGNORE_CASE);
    private static final Pattern OWNER = Pattern.compile(
            "(?:Spawned\\s+by:\\s*(?:\\[[^\\]]+]\\s*)?([A-Za-z0-9_]{1,16})|\\b([A-Za-z0-9_]{1,16})['’]s\\s+SLAYER\\s+BOSS\\b)",
            IGNORE_CASE);
    // Timer & Thermonuclear "Boom! 02:27" stand
    private static final Pattern BOOM_TIMER = Pattern.compile(
            "^(?:(Boom!?)\\s*)?(\\d{1,2}):([0-5]\\d)$", IGNORE_CASE);
    private static final Pattern INLINE_BOOM_TIMER = Pattern.compile(
            "(?:^|\\s)(?:(Boom!?)\\s*)?(\\d{1,2}):([0-5]\\d)(?=\\s|$)", IGNORE_CASE);
    private static final Pattern BOOM_ONLY = Pattern.compile("^Boom!?$", IGNORE_CASE);
    private static final Pattern FARM_MOB = Pattern.compile(
            "(?:^|\\s|\\])(?:[^\\p{L}\\p{N}]{0,12}\\s*)?(?:(?:\\[?Runic]?|Corrupted)\\s+)?"
                    + "(Atoned\\s+Revenant|Atoned\\s+Champion|Deformed\\s+Revenant|Revenant\\s+Champion|"
                    + "Revenant\\s+Sycophant|Golden\\s+Ghoul|Crypt\\s+Ghoul|Zombie\\s+Villager|Zombie)(?=\\s|$)",
            IGNORE_CASE);

    private RevenantLabels() { }

    public record Evidence(
            Set<String> tiers,
            Set<String> owners,
            Set<Long> health,
            Set<Integer> seconds,
            boolean boomAlert,
            Set<Mob> mobs) {

        public boolean otherMob() { return !mobs.isEmpty(); }

        public boolean matchesTier(int targetTier) {
            String token = tierToken(targetTier);
            if (otherMob()) return false;
            boolean hasExplicit = tiers.stream().anyMatch(t -> !"ANY".equals(t));
            if (hasExplicit) {
                return tiers.stream().filter(t -> !"ANY".equals(t)).allMatch(token::equals)
                        && tiers.stream().filter(t -> !"ANY".equals(t)).distinct().count() == 1;
            }
            return tiers.contains("ANY");
        }

        public boolean contradictsTier(int targetTier) {
            if (otherMob()) return true;
            boolean hasExplicit = tiers.stream().anyMatch(t -> !"ANY".equals(t));
            return hasExplicit && !matchesTier(targetTier);
        }

        public boolean ownedBy(String name) {
            return owners.size() == 1 && owners.iterator().next().equalsIgnoreCase(name);
        }

        public boolean contradictsOwner(String name) {
            return !owners.isEmpty() && !ownedBy(name);
        }

        public Long hp() { return only(health); }
        public Integer secondsLeft() { return only(seconds); }

        private static <T> T only(Set<T> values) {
            return values.size() == 1 ? values.iterator().next() : null;
        }
    }

    public static String tierToken(int tier) {
        return switch (Math.clamp(tier, 1, 5)) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            default -> "V";
        };
    }

    public static Map<UUID, Evidence> associate(RevenantFrame frame) {
        record ParsedLabel(RevenantFrame.Label label, MutableEvidence parts, boolean pureOtherMob, boolean bossRelated) { }

        List<ParsedLabel> parsed = new ArrayList<>(frame.labels().size());
        Set<UUID> knownBossBodies = new HashSet<>();
        Set<UUID> knownOtherMobs = new HashSet<>();
        Set<UUID> foreignBossBodies = new HashSet<>();
        Map<UUID, MutableEvidence> matches = new HashMap<>();

        for (RevenantFrame.Label label : frame.labels()) {
            MutableEvidence parts = new MutableEvidence();
            for (String line : label.text().split("\\R")) {
                String noObf = OBFUSCATED.matcher(line).replaceAll("");
                String text = FORMATTING.matcher(noObf).replaceAll("").replace('\u00a0', ' ').strip();
                if (!text.isEmpty()) parts.read(text);
            }
            if (parts.isEmpty()) continue;
            boolean pureOtherMob = parts.tiers.isEmpty() && parts.owners.isEmpty()
                    && !parts.boomAlert && !parts.mobs.isEmpty();
            boolean bossRelated = !parts.tiers.isEmpty() || !parts.owners.isEmpty() || parts.boomAlert;
            parsed.add(new ParsedLabel(label, parts, pureOtherMob, bossRelated));
        }

        String viewer = frame.player() == null ? "" : frame.player().toLowerCase(Locale.ROOT);
        List<RevenantFrame.Label> ownOwnerLabels = new ArrayList<>();
        List<RevenantFrame.Label> foreignOwnerLabels = new ArrayList<>();
        for (ParsedLabel item : parsed) {
            if (item.parts().owners.isEmpty()) continue;
            boolean isOwn = !viewer.isEmpty() && item.parts().owners.size() == 1
                    && item.parts().owners.contains(viewer);
            if (isOwn) {
                ownOwnerLabels.add(item.label());
            } else {
                foreignOwnerLabels.add(item.label());
                UUID foreignBody = item.label().subject() != null
                        ? item.label().subject()
                        : closest(item.label(), frame, Set.of(), 2.4);
                if (foreignBody != null) foreignBossBodies.add(foreignBody);
            }
        }
        for (ParsedLabel item : parsed) {
            if (item.parts().tiers.isEmpty()) continue;
            if (isStackedWithForeignOwner(item.label(), ownOwnerLabels, foreignOwnerLabels)
                    || (!ownOwnerLabels.isEmpty() && !isAlignedWithOwnOwner(item.label(), ownOwnerLabels, 1.35))) {
                UUID candBody = item.label().subject() != null
                        ? item.label().subject()
                        : closest(item.label(), frame, Set.of(), 1.25);
                if (candBody != null) foreignBossBodies.add(candBody);
            }
        }
        Set<UUID> ownBossBodies = new HashSet<>();
        for (RevenantFrame.Label own : ownOwnerLabels) {
            UUID ownBody = own.subject() != null
                    ? own.subject()
                    : closest(own, frame, foreignBossBodies, 3.4, false, true);
            if (ownBody != null && !foreignBossBodies.contains(ownBody)) {
                ownBossBodies.add(ownBody);
            }
        }
        Set<UUID> nonForeignBodies = new HashSet<>();
        if (!foreignBossBodies.isEmpty()) {
            for (RevenantFrame.Body body : frame.bodies()) {
                if (!foreignBossBodies.contains(body.id())) nonForeignBodies.add(body.id());
            }
        }

        // Pass 0: protect explicit boss bodies from absorbing nearby Crypt Ghoul / Golden Ghoul nameplates.
        knownBossBodies.addAll(ownBossBodies);
        for (ParsedLabel item : parsed) {
            if (item.parts().tiers.isEmpty()) continue;
            if (isStackedWithForeignOwner(item.label(), ownOwnerLabels, foreignOwnerLabels)) continue;
            UUID subject = item.label().subject() != null
                    ? item.label().subject()
                    : closest(item.label(), frame, foreignBossBodies, 3.4, false, true);
            if (subject != null) knownBossBodies.add(subject);
        }

        // Pass 1: associate non-boss Crypt/Golden Ghouls & Minibosses (no tie-rejection so packed Ghouls are never dropped).
        for (ParsedLabel item : parsed) {
            if (!item.pureOtherMob()) continue;
            UUID subject = item.label().subject() != null
                    ? item.label().subject()
                    : closest(item.label(), frame, knownBossBodies, 2.5, false, false);
            if (subject != null) {
                knownOtherMobs.add(subject);
                matches.computeIfAbsent(subject, ignored -> new MutableEvidence()).merge(item.parts());
            }
        }

        // Pass 2A: associate primary boss & owner stands (own-aligned first).
        Map<UUID, Double> bestBossGap = new HashMap<>();
        Map<UUID, RevenantFrame.Position> primaryBossPos = new HashMap<>();
        Map<UUID, RevenantFrame.Position> bodyPositions = new HashMap<>(frame.bodies().size());
        for (RevenantFrame.Body body : frame.bodies()) {
            bodyPositions.put(body.id(), body.feet());
        }
        List<ParsedLabel> primaryLabels = new ArrayList<>();
        List<ParsedLabel> secondaryLabels = new ArrayList<>();
        for (ParsedLabel item : parsed) {
            if (item.pureOtherMob()) continue;
            if (!item.parts().tiers.isEmpty() || !item.parts().owners.isEmpty()) {
                primaryLabels.add(item);
            } else {
                secondaryLabels.add(item);
            }
        }
        primaryLabels.sort(Comparator
                .comparingInt((ParsedLabel item) -> {
                    if (!viewer.isEmpty() && item.parts().owners.contains(viewer)) return 0;
                    double alignRad = ownOwnerAlignRadius(item.label(), ownOwnerLabels, foreignOwnerLabels);
                    if (!ownOwnerLabels.isEmpty() && isAlignedWithOwnOwner(item.label(), ownOwnerLabels, alignRad)) return 1;
                    return 2;
                })
                .thenComparingDouble(item -> nearestHorizontalDist(item.label(), frame.bodies())));

        for (ParsedLabel item : primaryLabels) {
            boolean stackedForeign = item.parts().owners.isEmpty()
                    && isStackedWithForeignOwner(item.label(), ownOwnerLabels, foreignOwnerLabels);
            if (stackedForeign && foreignBossBodies.isEmpty()) continue;
            boolean explicitOwnOwner = !item.parts().owners.isEmpty() && !viewer.isEmpty()
                    && item.parts().owners.contains(viewer);
            Set<UUID> excluded;
            if (stackedForeign) {
                excluded = nonForeignBodies;
            } else if (explicitOwnOwner && !foreignBossBodies.isEmpty()) {
                excluded = new HashSet<>(knownOtherMobs);
                excluded.addAll(foreignBossBodies);
            } else {
                excluded = item.bossRelated() ? knownOtherMobs : Set.of();
            }
            double maxGap = !item.parts().owners.isEmpty() ? 3.4 : 3.6;
            // Require tie-margin ONLY when foreign bosses are nearby; never drop own boss because a Crypt Ghoul walked up!
            boolean strictTie = !foreignBossBodies.isEmpty();
            UUID subject = item.label().subject() != null
                    ? item.label().subject()
                    : closest(item.label(), frame, excluded, maxGap, strictTie, item.bossRelated());
            if (subject == null) continue;
            double alignRad = ownOwnerAlignRadius(item.label(), ownOwnerLabels, foreignOwnerLabels);
            if (ownBossBodies.contains(subject)) {
                if (stackedForeign) continue;
                if (item.parts().owners.isEmpty() && !ownOwnerLabels.isEmpty()
                        && !isAlignedWithOwnOwner(item.label(), ownOwnerLabels, alignRad)) {
                    continue;
                }
            }
            if (!item.parts().tiers.isEmpty()) {
                if (bestBossGap.containsKey(subject)) continue;
                RevenantFrame.Position bodyPos = bodyPositions.get(subject);
                double gap = bodyPos == null ? 0.0 : item.label().position().horizontalDistance(bodyPos);
                bestBossGap.put(subject, gap);
                primaryBossPos.put(subject, item.label().position());
            }
            matches.computeIfAbsent(subject, ignored -> new MutableEvidence()).merge(item.parts());
        }

        // Pass 2B: associate timer / "Boom!" stands aligned with each boss stack.
        for (ParsedLabel item : secondaryLabels) {
            boolean stackedForeign = isStackedWithForeignOwner(item.label(), ownOwnerLabels, foreignOwnerLabels);
            if (stackedForeign && foreignBossBodies.isEmpty()) continue;
            double alignRad = ownOwnerAlignRadius(item.label(), ownOwnerLabels, foreignOwnerLabels);
            Set<UUID> excluded = stackedForeign ? nonForeignBodies
                    : (item.bossRelated() ? knownOtherMobs : Set.of());
            UUID subject = item.label().subject() != null
                    ? item.label().subject()
                    : closest(item.label(), frame, excluded, 2.4);
            if (subject == null) continue;
            if (ownBossBodies.contains(subject)) {
                if (stackedForeign || (!ownOwnerLabels.isEmpty()
                        && !isAlignedWithOwnOwner(item.label(), ownOwnerLabels, alignRad))) {
                    continue;
                }
            }
            RevenantFrame.Position bossLabelPos = primaryBossPos.get(subject);
            if (bossLabelPos != null && !foreignBossBodies.contains(subject)) {
                if (item.label().position().horizontalDistance(bossLabelPos) > Math.max(1.25, alignRad)) {
                    continue;
                }
            }
            matches.computeIfAbsent(subject, ignored -> new MutableEvidence()).merge(item.parts());
        }

        Map<UUID, Evidence> evidence = new HashMap<>();
        matches.forEach((id, match) -> evidence.put(id, match.snapshot()));
        return evidence;
    }

    private static boolean isStackedWithForeignOwner(RevenantFrame.Label label,
                                                     List<RevenantFrame.Label> ownOwnerLabels,
                                                     List<RevenantFrame.Label> foreignOwnerLabels) {
        if (foreignOwnerLabels.isEmpty()) return false;
        double minForeign = Double.POSITIVE_INFINITY;
        for (RevenantFrame.Label fo : foreignOwnerLabels) {
            if (Math.abs(label.position().y() - fo.position().y()) > 2.5) continue;
            minForeign = Math.min(minForeign, label.position().horizontalDistance(fo.position()));
        }
        if (minForeign > 1.45) return false;
        double minOwn = Double.POSITIVE_INFINITY;
        for (RevenantFrame.Label own : ownOwnerLabels) {
            if (Math.abs(label.position().y() - own.position().y()) > 2.5) continue;
            minOwn = Math.min(minOwn, label.position().horizontalDistance(own.position()));
        }
        return minForeign + 0.15 < minOwn;
    }

    private static double ownOwnerAlignRadius(RevenantFrame.Label label,
                                              List<RevenantFrame.Label> ownOwnerLabels,
                                              List<RevenantFrame.Label> foreignOwnerLabels) {
        if (foreignOwnerLabels.isEmpty()) return 1.65;
        double minForeign = Double.POSITIVE_INFINITY;
        for (RevenantFrame.Label fo : foreignOwnerLabels) {
            if (Math.abs(label.position().y() - fo.position().y()) > 2.5) continue;
            minForeign = Math.min(minForeign, label.position().horizontalDistance(fo.position()));
        }
        if (minForeign > 3.5) return 1.65;
        double minOwn = Double.POSITIVE_INFINITY;
        for (RevenantFrame.Label own : ownOwnerLabels) {
            if (Math.abs(label.position().y() - own.position().y()) > 2.5) continue;
            minOwn = Math.min(minOwn, label.position().horizontalDistance(own.position()));
        }
        return minOwn + 0.25 < minForeign ? 1.25 : 0.85;
    }

    private static boolean isAlignedWithOwnOwner(RevenantFrame.Label label,
                                                 List<RevenantFrame.Label> ownOwnerLabels,
                                                 double maxHoriz) {
        if (ownOwnerLabels.isEmpty()) return true;
        double maxDy = label.source() == RevenantFrame.LabelSource.ENTITY ? 4.5 : 2.5;
        for (RevenantFrame.Label own : ownOwnerLabels) {
            if (Math.abs(label.position().y() - own.position().y()) > maxDy) continue;
            if (label.position().horizontalDistance(own.position()) <= maxHoriz) return true;
        }
        return false;
    }

    private static double nearestHorizontalDist(RevenantFrame.Label label, List<RevenantFrame.Body> bodies) {
        if (label.subject() != null) {
            for (RevenantFrame.Body b : bodies) {
                if (label.subject().equals(b.id())) return label.position().horizontalDistance(b.feet());
            }
        }
        double best = Double.POSITIVE_INFINITY;
        for (RevenantFrame.Body b : bodies) {
            best = Math.min(best, label.position().horizontalDistance(b.feet()));
        }
        return best;
    }

    private static UUID closest(RevenantFrame.Label label, RevenantFrame frame, Set<UUID> excluded, double maxGap) {
        return closest(label, frame, excluded, maxGap, true, false);
    }

    private static UUID closest(RevenantFrame.Label label, RevenantFrame frame, Set<UUID> excluded,
                                double maxGap, boolean requireMargin, boolean preferBossBody) {
        UUID closest = null;
        double best = Double.POSITIVE_INFINITY;
        double second = Double.POSITIVE_INFINITY;
        for (RevenantFrame.Body body : frame.bodies()) {
            if (excluded.contains(body.id())) continue;
            double rise = label.position().y() - body.feet().y();
            double gap = label.position().horizontalDistance(body.feet());
            // Zombie height is ~1.95m; stacked stands sit 0.0m..5.8m above feet (mounted or floating).
            if (gap > maxGap || rise < -0.50 || rise > 6.0) continue;
            double score = gap + Math.abs(rise - 2.35) * 0.08;
            // Crypt Ghouls wear chainmail and Golden Ghouls wear gold; Revenant/Atoned Horror never do.
            if (preferBossBody && (body.chainArmor() || body.goldenArmor())) {
                score += 1.5;
            }
            if (score < best) {
                second = best;
                best = score;
                closest = body.id();
            } else {
                second = Math.min(second, score);
            }
        }
        if (!requireMargin) return closest;
        double minMargin = best < 0.35 ? 0.08 : 0.20;
        return second - best < minMargin ? null : closest;
    }

    private static final class MutableEvidence {
        private final Set<String> tiers = new HashSet<>();
        private final Set<String> owners = new HashSet<>();
        private final Set<Long> health = new HashSet<>();
        private final Set<Integer> seconds = new HashSet<>();
        private boolean boomAlert;
        private final Set<Mob> mobs = new HashSet<>();

        private boolean isEmpty() {
            return tiers.isEmpty() && owners.isEmpty() && seconds.isEmpty() && !boomAlert && mobs.isEmpty();
        }

        private MutableEvidence merge(MutableEvidence other) {
            tiers.addAll(other.tiers);
            owners.addAll(other.owners);
            health.addAll(other.health);
            seconds.addAll(other.seconds);
            boomAlert |= other.boomAlert;
            mobs.addAll(other.mobs);
            return this;
        }

        private void read(String text) {
            Matcher atoned = ATONED_BOSS.matcher(text);
            if (atoned.find()) {
                tiers.add("V");
                parseBossTail(text.substring(atoned.end()).strip());
                return;
            }
            Matcher rev = REVENANT_BOSS.matcher(text);
            if (rev.find()) {
                String explicitTier = rev.group(1);
                String tail = text.substring(rev.end()).strip();
                boolean validTail = parseBossTail(tail);
                if (explicitTier != null) {
                    tiers.add(explicitTier.toUpperCase(Locale.ROOT));
                } else if (validTail) {
                    tiers.add("ANY");
                }
                return;
            }
            Matcher owner = OWNER.matcher(text);
            if (owner.find()) {
                String who = owner.group(1) != null ? owner.group(1) : owner.group(2);
                owners.add(who.toLowerCase(Locale.ROOT));
                return;
            }
            if (BOOM_ONLY.matcher(text).matches()) {
                boomAlert = true;
                return;
            }
            Matcher boomTimer = BOOM_TIMER.matcher(text);
            if (boomTimer.matches()) {
                if (boomTimer.group(1) != null) boomAlert = true;
                seconds.add(Integer.parseInt(boomTimer.group(2)) * 60 + Integer.parseInt(boomTimer.group(3)));
                return;
            }
            Matcher mob = FARM_MOB.matcher(text);
            if (mob.find()) {
                String normalized = mob.group(1).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
                mobs.add(switch (normalized) {
                    case "crypt ghoul" -> Mob.CRYPT_GHOUL;
                    case "golden ghoul" -> Mob.GOLDEN_GHOUL;
                    case "zombie", "zombie villager" -> Mob.ZOMBIE;
                    case "revenant sycophant" -> Mob.REVENANT_SYCOPHANT;
                    case "revenant champion" -> Mob.REVENANT_CHAMPION;
                    case "deformed revenant" -> Mob.DEFORMED_REVENANT;
                    case "atoned champion" -> Mob.ATONED_CHAMPION;
                    case "atoned revenant" -> Mob.ATONED_REVENANT;
                    default -> Mob.OTHER;
                });
            }
        }

        private boolean parseBossTail(String tail) {
            if (tail.isEmpty()) return true;
            boolean valid = false;
            String work = tail;
            Matcher timer = INLINE_BOOM_TIMER.matcher(work);
            if (timer.find()) {
                if (timer.group(1) != null) boomAlert = true;
                seconds.add(Integer.parseInt(timer.group(2)) * 60 + Integer.parseInt(timer.group(3)));
                valid = true;
                work = (work.substring(0, timer.start()) + " " + work.substring(timer.end())).strip();
            }
            if (!work.isEmpty()) {
                Matcher hp = HEALTH.matcher(work);
                if (hp.matches()) {
                    addHealth(hp);
                    valid = true;
                } else {
                    Matcher inlineHp = INLINE_HEALTH.matcher(work);
                    if (inlineHp.find()) {
                        addHealth(inlineHp);
                        valid = true;
                    }
                }
            }
            return valid;
        }

        private void addHealth(Matcher hp) {
            try {
                String suffix = hp.group(2) == null ? "" : hp.group(2);
                int scale = switch (suffix.toUpperCase(Locale.ROOT)) {
                    case "K" -> 3;
                    case "M" -> 6;
                    default -> 0;
                };
                long value = new BigDecimal(hp.group(1).replace(",", "")).movePointRight(scale).longValueExact();
                if (value >= 0 && value <= RevenantFightTracker.MAX_T5_HP * 2L) health.add(value);
            } catch (ArithmeticException | NumberFormatException ignored) { }
        }

        private Evidence snapshot() {
            Set<String> resolvedTiers = tiers;
            if (resolvedTiers.contains("ANY") && resolvedTiers.size() > 1) {
                resolvedTiers = new HashSet<>(resolvedTiers);
                resolvedTiers.remove("ANY");
            }
            return new Evidence(Set.copyOf(resolvedTiers), Set.copyOf(owners), Set.copyOf(health),
                    Set.copyOf(seconds), boomAlert, Set.copyOf(mobs));
        }
    }
}
