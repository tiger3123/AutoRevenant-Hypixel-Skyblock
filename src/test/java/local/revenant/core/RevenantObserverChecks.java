package local.revenant.core;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import local.revenant.core.RevenantFightTracker.FarmTarget;
import local.revenant.core.RevenantFightTracker.Status;
import local.revenant.core.RevenantFightTracker.ThermoStage;
import local.revenant.core.RevenantFrame.Body;
import local.revenant.core.RevenantFrame.Label;
import local.revenant.core.RevenantFrame.LabelSource;
import local.revenant.core.RevenantFrame.Position;
import local.revenant.core.RevenantFrame.Signal;
import local.revenant.core.RevenantFrame.SignalKind;
import local.revenant.core.RevenantFrame.TntMarker;
import local.revenant.core.RevenantFrame.TntMarkerKind;

/** Offline deterministic checks for T4/T5 Revenant nameplate parsing, multi-boss isolation, TNT clustering & Boom!. */
public final class RevenantObserverChecks {
    public static void main(String[] args) {
        verifyT5AtonedHorrorTrackingAndFrenzy();
        verifyT5AtonedHorrorBesidePackedCryptGhoul();
        verifyT4RevenantTrackingAndForeignBossIsolation();
        verifyThermonuclearBoomAndBedrockRecovery();
        verifyTntMarkerClustering();
        verifyCryptMobAndMinibossClassification();
        System.out.println("RevenantObserverChecks OK");
    }

    private static void verifyT5AtonedHorrorTrackingAndFrenzy() {
        UUID session = UUID.randomUUID();
        UUID bossId = UUID.randomUUID();
        var tracker = new RevenantFightTracker(session, "Goatszzz", 5);
        Position p = new Position(-126.0, 42.0, -146.0);

        // Real T5 nameplate has NO Roman numeral "V": "☠ Atoned Horror 10M❤"
        RevenantFrame f1 = new RevenantFrame(RevenantFrame.VERSION, session, 1L, "Goatszzz",
                List.of(new Body(bossId, p, 0.25, false, false)),
                List.of(
                        new Label(UUID.randomUUID(), null, new Position(p.x(), p.y() + 2.1, p.z()),
                                LabelSource.ARMOR_STAND, "§c☠ §fAtoned Horror §a10M§c❤"),
                        new Label(UUID.randomUUID(), null, new Position(p.x(), p.y() + 2.4, p.z()),
                                LabelSource.ARMOR_STAND, "§eSpawned by: §bGoatszzz"),
                        new Label(UUID.randomUUID(), null, new Position(p.x(), p.y() + 2.7, p.z()),
                                LabelSource.ARMOR_STAND, "§c02:58")),
                List.of(), List.of(), List.of());
        require(tracker.accept(f1).status() == Status.WAITING, "Needs 2-tick confirmation");

        RevenantFrame f2 = new RevenantFrame(RevenantFrame.VERSION, session, 2L, "Goatszzz",
                f1.bodies(), f1.labels(), List.of(), List.of(), List.of());
        var v2 = tracker.accept(f2);
        require(v2.status() == Status.TRACKING, "T5 Atoned Horror should lock on tick 2");
        require(v2.tier() == 5 && v2.hp() == 10_000_000L && v2.secondsLeft() == 178, "Parsed T5 HP & timer");
        require(!v2.tntFrenzy(), "Not in TNT frenzy at 10M HP");

        // Drop below 3.33M HP -> TNT frenzy activates; then +500k jump -> Redemption heal increments
        RevenantFrame f3 = new RevenantFrame(RevenantFrame.VERSION, session, 3L, "Goatszzz",
                List.of(new Body(bossId, p, 0.20, false, false)),
                List.of(
                        new Label(UUID.randomUUID(), null, new Position(p.x(), p.y() + 2.1, p.z()),
                                LabelSource.ARMOR_STAND, "☠ Atoned Horror 3.1M❤"),
                        new Label(UUID.randomUUID(), null, new Position(p.x(), p.y() + 2.4, p.z()),
                                LabelSource.ARMOR_STAND, "Spawned by: Goatszzz")),
                List.of(), List.of(), List.of());
        var v3 = tracker.accept(f3);
        require(v3.tntFrenzy(), "Should enter TNT frenzy at 3.1M HP");
        require(v3.redemptionHeals() == 0, "No redemption heal yet");

        RevenantFrame f4 = new RevenantFrame(RevenantFrame.VERSION, session, 4L, "Goatszzz",
                List.of(new Body(bossId, p, 0.20, false, false)),
                List.of(
                        new Label(UUID.randomUUID(), null, new Position(p.x(), p.y() + 2.1, p.z()),
                                LabelSource.ARMOR_STAND, "☠ Atoned Horror 3.6M❤"),
                        new Label(UUID.randomUUID(), null, new Position(p.x(), p.y() + 2.4, p.z()),
                                LabelSource.ARMOR_STAND, "Spawned by: Goatszzz")),
                List.of(), List.of(), List.of());
        var v4 = tracker.accept(f4);
        require(v4.redemptionHeals() == 1, "Should record +500k Redemption TNT heal");
    }

    private static void verifyT5AtonedHorrorBesidePackedCryptGhoul() {
        UUID session = UUID.randomUUID();
        UUID bossId = UUID.randomUUID();
        UUID ghoulId = UUID.randomUUID();
        var tracker = new RevenantFightTracker(session, "Goatszzz", 5);
        Position pBoss = new Position(-126.0, 42.0, -146.0);
        // Crypt Ghoul wearing chainmail stands literally 0.15m beside Atoned Horror!
        Position pGhoul = new Position(-126.15, 42.0, -146.0);

        List<Body> bodies = List.of(
                new Body(ghoulId, pGhoul, 0.2, false, true),
                new Body(bossId, pBoss, 0.2, false, false));
        List<Label> labels = List.of(
                new Label(UUID.randomUUID(), null, new Position(pBoss.x(), pBoss.y() + 2.1, pBoss.z()),
                        LabelSource.ARMOR_STAND, "§c☠ §fAtoned Horror §a10M§c❤"),
                new Label(UUID.randomUUID(), null, new Position(pBoss.x(), pBoss.y() + 2.6, pBoss.z()),
                        LabelSource.ARMOR_STAND, "§eSpawned by: §b[MVP+] Goatszzz"),
                new Label(UUID.randomUUID(), null, new Position(pGhoul.x(), pGhoul.y() + 2.1, pGhoul.z()),
                        LabelSource.ARMOR_STAND, "[Lv30] Crypt Ghoul 2000/2000❤"));

        tracker.accept(new RevenantFrame(RevenantFrame.VERSION, session, 1L, "Goatszzz",
                bodies, labels, List.of(), List.of(), List.of()));
        var v2 = tracker.accept(new RevenantFrame(RevenantFrame.VERSION, session, 2L, "Goatszzz",
                bodies, labels, List.of(), List.of(), List.of()));
        require(v2.status() == Status.TRACKING && bossId.equals(v2.boss()),
                "Atoned Horror T5 must lock cleanly even when a Crypt Ghoul stands 0.15m beside it");
    }

    private static void verifyT4RevenantTrackingAndForeignBossIsolation() {
        UUID session = UUID.randomUUID();
        UUID foreignT4 = UUID.randomUUID();
        UUID ownT5 = UUID.randomUUID();
        var tracker = new RevenantFightTracker(session, "Goatszzz", 5);
        Position pForeign = new Position(-120.0, 42.0, -140.0);
        Position pOwn = new Position(-125.0, 42.0, -142.0);

        List<Body> bodies = List.of(
                new Body(foreignT4, pForeign, 0.2, false, false),
                new Body(ownT5, pOwn, 0.2, false, false));
        List<Label> labels = List.of(
                new Label(UUID.randomUUID(), null, new Position(pForeign.x(), pForeign.y() + 2.1, pForeign.z()),
                        LabelSource.ARMOR_STAND, "☠ Revenant Horror IV 1.5M❤"),
                new Label(UUID.randomUUID(), null, new Position(pForeign.x(), pForeign.y() + 2.4, pForeign.z()),
                        LabelSource.ARMOR_STAND, "Spawned by: rolando02"),
                new Label(UUID.randomUUID(), null, new Position(pOwn.x(), pOwn.y() + 2.1, pOwn.z()),
                        LabelSource.ARMOR_STAND, "☠ Atoned Horror 9.2M❤"),
                new Label(UUID.randomUUID(), null, new Position(pOwn.x(), pOwn.y() + 2.4, pOwn.z()),
                        LabelSource.ARMOR_STAND, "Spawned by: Goatszzz"));

        tracker.accept(new RevenantFrame(RevenantFrame.VERSION, session, 1L, "Goatszzz",
                bodies, labels, List.of(), List.of(), List.of()));
        var v2 = tracker.accept(new RevenantFrame(RevenantFrame.VERSION, session, 2L, "Goatszzz",
                bodies, labels, List.of(), List.of(), List.of()));
        require(v2.status() == Status.TRACKING && ownT5.equals(v2.boss()),
                "Must strictly lock onto own T5 boss and ignore adjacent foreign T4 boss");

        // Also test T4 tracker locks cleanly onto T4 boss
        var t4Tracker = new RevenantFightTracker(session, "rolando02", 4);
        t4Tracker.accept(new RevenantFrame(RevenantFrame.VERSION, session, 1L, "rolando02",
                bodies, labels, List.of(), List.of(), List.of()));
        var vt4 = t4Tracker.accept(new RevenantFrame(RevenantFrame.VERSION, session, 2L, "rolando02",
                bodies, labels, List.of(), List.of(), List.of()));
        require(vt4.status() == Status.TRACKING && foreignT4.equals(vt4.boss()) && vt4.tier() == 4,
                "T4 tracker must lock onto rolando02's Revenant Horror IV");
    }

    private static void verifyThermonuclearBoomAndBedrockRecovery() {
        UUID session = UUID.randomUUID();
        UUID bossId = UUID.randomUUID();
        var tracker = new RevenantFightTracker(session, "Goatszzz", 5);
        Position p = new Position(-130.0, 42.0, -145.0);

        for (long t = 1; t <= 2; t++) {
            tracker.accept(new RevenantFrame(RevenantFrame.VERSION, session, t, "Goatszzz",
                    List.of(new Body(bossId, p, 0.2, false, false)),
                    List.of(
                            new Label(UUID.randomUUID(), null, new Position(p.x(), p.y() + 2.1, p.z()),
                                    LabelSource.ARMOR_STAND, "☠ Atoned Horror 6.5M❤"),
                            new Label(UUID.randomUUID(), null, new Position(p.x(), p.y() + 2.4, p.z()),
                                    LabelSource.ARMOR_STAND, "Spawned by: Goatszzz")),
                    List.of(), List.of(), List.of()));
        }

        // Tick 3: "Boom! 02:27" stand + Bedrock blocks -> CHARGING with 100-tick deadline
        List<Position> bedrocks = List.of(
                new Position(-129.5, 42.0, -145.5),
                new Position(-130.5, 42.0, -145.5),
                new Position(-130.5, 42.0, -144.5),
                new Position(-129.5, 42.0, -144.5),
                new Position(-131.5, 42.0, -145.5));
        var vBoom = tracker.accept(new RevenantFrame(RevenantFrame.VERSION, session, 3L, "Goatszzz",
                List.of(new Body(bossId, p, 0.0, false, false)),
                List.of(
                        new Label(UUID.randomUUID(), null, new Position(p.x(), p.y() + 2.1, p.z()),
                                LabelSource.ARMOR_STAND, "☠ Atoned Horror 6.5M❤"),
                        new Label(UUID.randomUUID(), null, new Position(p.x(), p.y() + 2.4, p.z()),
                                LabelSource.ARMOR_STAND, "Spawned by: Goatszzz"),
                        new Label(UUID.randomUUID(), null, new Position(p.x(), p.y() + 2.7, p.z()),
                                LabelSource.ARMOR_STAND, "§c§lBoom! §e02:27")),
                List.of(), bedrocks, List.of()));
        require(vBoom.thermoStage() == ThermoStage.CHARGING, "Expected THERMO CHARGING on Boom!");
        require(vBoom.thermoDeadlineTick() == 103L, "Expected 100-tick Thermonuclear deadline");
        require(vBoom.bedrockCount() == 5, "Expected 5 bedrock blocks tracked");

        // Tick 104: After explosion, boss moves again, bedrock clears, Boom! disappears -> ENDED
        var vAfter = vBoom;
        for (long t = 104; t <= 114; t++) {
            vAfter = tracker.accept(new RevenantFrame(RevenantFrame.VERSION, session, t, "Goatszzz",
                    List.of(new Body(bossId, new Position(p.x() + 0.3 * (t - 103), p.y(), p.z()), 0.25, false, false)),
                    List.of(
                            new Label(UUID.randomUUID(), null, new Position(p.x() + 0.3 * (t - 103), p.y() + 2.1, p.z()),
                                    LabelSource.ARMOR_STAND, "☠ Atoned Horror 6.1M❤"),
                            new Label(UUID.randomUUID(), null, new Position(p.x() + 0.3 * (t - 103), p.y() + 2.4, p.z()),
                                    LabelSource.ARMOR_STAND, "Spawned by: Goatszzz")),
                    List.of(), List.of(), List.of()));
        }
        require(vAfter.thermoStage() == ThermoStage.ENDED, "Thermonuclear should end after detonation clears");

        // Success outcome retires boss
        var vDone = tracker.accept(new RevenantFrame(RevenantFrame.VERSION, session, 115L, "Goatszzz",
                List.of(), List.of(), List.of(), List.of(),
                List.of(new Signal(SignalKind.SUCCESS, bossId, null))));
        require(vDone.status() == Status.SUCCEEDED, "Boss should finish as SUCCEEDED");
    }

    private static void verifyTntMarkerClustering() {
        List<TntMarker> markers = List.of(
                new TntMarker(new Position(10.5, 42.0, 10.5), TntMarkerKind.RED_CENTER),
                new TntMarker(new Position(11.5, 42.0, 10.5), TntMarkerKind.RED_CENTER),
                new TntMarker(new Position(10.5, 42.0, 12.5), TntMarkerKind.WHITE_RING),
                new TntMarker(new Position(22.5, 42.0, 10.5), TntMarkerKind.AIRBORNE_TNT));
        var clusters = RevenantFightTracker.clusterTntMarkers(markers, 50L);
        require(clusters.size() == 2, "Expected 2 clusters (ground red+white merged + separate airborne), got " + clusters.size());
    }

    private static void verifyCryptMobAndMinibossClassification() {
        UUID session = UUID.randomUUID();
        var tracker = new RevenantFightTracker(session, "Goatszzz", 5);
        List<Body> bodies = new ArrayList<>();
        List<Label> labels = new ArrayList<>();
        String[] mobNames = {
                "[Lv30] Crypt Ghoul 2000/2000❤",
                "[Lv50] Golden Ghoul 45000/45000❤",
                "[Lv90] Revenant Sycophant 24000/24000❤",
                "[Lv150] Revenant Champion 90000/90000❤",
                "[Lv200] Deformed Revenant 360000/360000❤",
                "[Lv250] Atoned Champion 600k/600k❤",
                "[Lv300] Atoned Revenant 2.4M/2.4M❤"
        };
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < mobNames.length; i++) {
            UUID id = UUID.randomUUID();
            ids.add(id);
            Position pos = new Position(i * 6.0, 42.0, 0.0);
            bodies.add(new Body(id, pos, 0.1, i == 1, i == 0));
            labels.add(new Label(UUID.randomUUID(), null, new Position(pos.x(), pos.y() + 2.1, pos.z()),
                    LabelSource.ARMOR_STAND, mobNames[i]));
        }
        var obs = tracker.acceptLive(new RevenantFrame(RevenantFrame.VERSION, session, 1L, "Goatszzz",
                bodies, labels, List.of(), List.of(), List.of()), true);
        require(obs.farmTargets().get(ids.get(0)) == FarmTarget.CRYPT_GHOUL, "Crypt Ghoul");
        require(obs.farmTargets().get(ids.get(1)) == FarmTarget.GOLDEN_GHOUL, "Golden Ghoul");
        require(obs.farmTargets().get(ids.get(2)) == FarmTarget.REVENANT_SYCOPHANT, "Revenant Sycophant");
        require(obs.farmTargets().get(ids.get(3)) == FarmTarget.REVENANT_CHAMPION, "Revenant Champion");
        require(obs.farmTargets().get(ids.get(4)) == FarmTarget.DEFORMED_REVENANT, "Deformed Revenant");
        require(obs.farmTargets().get(ids.get(5)) == FarmTarget.ATONED_CHAMPION, "Atoned Champion");
        require(obs.farmTargets().get(ids.get(6)) == FarmTarget.ATONED_REVENANT, "Atoned Revenant");
        require(obs.farmTargets().get(ids.get(6)).isMiniboss(), "Atoned Revenant must be miniboss");

        // Packed Crypt Ghouls standing right next to each other + unlabeled chainmail Crypt Ghoul fallback
        UUID g1 = UUID.randomUUID(), g2 = UUID.randomUUID(), g3 = UUID.randomUUID();
        var packedObs = tracker.acceptLive(new RevenantFrame(RevenantFrame.VERSION, session, 2L, "Goatszzz",
                List.of(
                        new Body(g1, new Position(0.0, 42.0, 0.0), 0.1, false, true),
                        new Body(g2, new Position(0.12, 42.0, 0.0), 0.1, false, true),
                        new Body(g3, new Position(6.0, 42.0, 0.0), 0.1, false, true)),
                List.of(
                        new Label(UUID.randomUUID(), null, new Position(0.0, 44.1, 0.0),
                                LabelSource.ARMOR_STAND, "[Lv30] Crypt Ghoul 2000/2000❤"),
                        new Label(UUID.randomUUID(), null, new Position(0.12, 44.1, 0.0),
                                LabelSource.ARMOR_STAND, "[Lv30] Crypt Ghoul 2000/2000❤")),
                List.of(), List.of(), List.of()), true);
        require(packedObs.farmTargets().get(g1) == FarmTarget.CRYPT_GHOUL, "Packed Ghoul 1 detected");
        require(packedObs.farmTargets().get(g2) == FarmTarget.CRYPT_GHOUL, "Packed Ghoul 2 detected");
        require(packedObs.farmTargets().get(g3) == FarmTarget.CRYPT_GHOUL, "Chainmail fallback Ghoul 3 detected");
    }

    private static void require(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }
}
