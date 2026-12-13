package local.revenant.combat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import local.revenant.combat.RevenantStateMachine.State;
import local.revenant.combat.SurvivalController.Item;
import local.revenant.config.RevenantConfig;
import local.revenant.core.RevenantFightTracker.Observation;
import local.revenant.core.RevenantFightTracker.Status;
import local.revenant.core.RevenantFightTracker.ThermoStage;
import local.revenant.core.RevenantFightTracker.TntHazard;
import local.revenant.core.RevenantFightTracker.View;
import local.revenant.core.RevenantFrame.Position;
import local.revenant.engine.RevenantMenuAutomator;
import local.revenant.engine.RevenantMenuAutomator.SlotInfo;
import local.revenant.engine.RevenantQuestController;
import local.revenant.engine.RevenantQuestController.SidebarStatus;

/** Offline checks for TNT Dodge, Thermonuclear Navigator, T4/T5 FSM, Quest Controller & Maddox Menu Automator. */
public final class RevenantBackendChecks {
    public static void main(String[] args) {
        verifyTntDodgeCalculator();
        verifyThermonuclearNavigator();
        verifyStateMachineT5FacetankMeleeFloridFireVeil();
        verifyStateMachineT5OptionalModes();
        verifyStateMachineT4FireVeilAllowed();
        verifyQuestControllerSidebarAndChat();
        verifyMenuAutomatorT4AndT5();
        System.out.println("RevenantBackendChecks OK");
    }

    private static void verifyTntDodgeCalculator() {
        var calc = new TntDodgeCalculator();
        Position player = new Position(0.0, 42.0, 0.0);
        Position boss = new Position(0.0, 42.0, 2.8);
        List<TntHazard> hazards = List.of(new TntHazard(new Position(0.2, 42.0, 0.1), 1.9, 3.4, 10L, false));

        var plan = calc.computePlan(player, 0.0f, boss, hazards, 2.8, -1, (dx, dz) -> true);
        require(plan.currentDanger() == TntDodgeCalculator.DangerLevel.RED_CENTER, "Should detect RED_CENTER");
        require(plan.forward() || plan.retreat() || plan.strafeDir() != 0, "Must move out of RED_CENTER");
        require(plan.safeDestination().horizontalDistance(hazards.getFirst().center()) > 1.9,
                "Destination must exit lethal TNT radius");

        // Block left side (+X when facing yaw=0 -> +Z): must pick clear right side
        var wallPlan = calc.computePlan(player, 0.0f, boss, hazards, 2.8, -1, (dx, dz) -> dx <= 0.0);
        require(wallPlan.strafeDir() != -1, "Must not strafe into blocked left wall");
    }

    private static void verifyThermonuclearNavigator() {
        var nav = new ThermonuclearNavigator();
        Position boss = new Position(0.0, 42.0, 0.0);
        Position close = new Position(2.5, 42.0, 0.0);
        Position outside = new Position(10.2, 42.0, 0.0);

        View earlyCharge = new View(Status.TRACKING, 5, UUID.randomUUID(), 120L, 6_000_000L, 10_000_000L, 148,
                false, false, ThermoStage.CHARGING, 100L, 200L, boss, List.of(), 6, 0);
        // FACETANK_MELEE (default) -> INACTIVE (stays in melee range!)
        require(nav.decide(earlyCharge, close, boss, 0.90, RevenantConfig.ThermoStrategy.FACETANK_MELEE, 9.5)
                == ThermonuclearNavigator.Decision.INACTIVE, "Facetank melee must stay INACTIVE");
        // 20t elapsed (<50t) -> GREEDY_BURST
        require(nav.decide(earlyCharge, close, boss, 0.90, RevenantConfig.ThermoStrategy.GREEDY_THEN_EVACUATE, 9.5)
                == ThermonuclearNavigator.Decision.GREEDY_BURST, "Greedy burst in first 50t");
        // IMMEDIATE_EVACUATE -> EVACUATE right away
        require(nav.decide(earlyCharge, close, boss, 0.90, RevenantConfig.ThermoStrategy.IMMEDIATE_EVACUATE, 9.5)
                == ThermonuclearNavigator.Decision.EVACUATE, "Immediate evacuate");

        // 55t elapsed (<= 45t left) -> EVACUATE
        View lateCharge = new View(Status.TRACKING, 5, earlyCharge.boss(), 155L, 5_000_000L, 10_000_000L, 146,
                false, false, ThermoStage.CHARGING, 100L, 200L, boss, List.of(), 12, 0);
        require(nav.decide(lateCharge, close, boss, 0.90, RevenantConfig.ThermoStrategy.GREEDY_THEN_EVACUATE, 9.5)
                == ThermonuclearNavigator.Decision.EVACUATE, "Mandatory evacuate at <=50t left");
        require(nav.decide(lateCharge, outside, boss, 0.90, RevenantConfig.ThermoStrategy.GREEDY_THEN_EVACUATE, 9.5)
                == ThermonuclearNavigator.Decision.HOLD_OUTSIDE, "Hold outside once >9.5m away");

        // Trapped inside <7.5m with 18t left -> needsEmergencyCloak
        View trapped = new View(Status.TRACKING, 5, earlyCharge.boss(), 182L, 5_000_000L, 10_000_000L, 145,
                false, false, ThermoStage.CHARGING, 100L, 200L, boss, List.of(), 18, 0);
        require(nav.needsEmergencyCloak(trapped, close, boss, 9.5), "Must arm Wither Cloak if trapped <7.5m");
        require(!nav.needsEmergencyCloak(trapped, outside, boss, 9.5), "No cloak needed outside blast radius");
    }

    private static void verifyStateMachineT5FacetankMeleeFloridFireVeil() {
        RevenantConfig cfg = RevenantConfig.getInstance();
        cfg.copyFrom(new RevenantConfig()); // default v2 facetank T5 settings

        var survival = new SurvivalController();
        var fsm = new RevenantStateMachine(survival, new Random(3L));
        UUID bossId = UUID.randomUUID();
        Position player = new Position(0.0, 42.0, 0.0);
        Position boss = new Position(0.0, 42.0, 2.5);

        List<Item> used = new ArrayList<>();
        int[] attacks = { 0 };
        int[] evades = { 0 };

        RevenantStateMachine.Actions spy = new RevenantStateMachine.Actions() {
            @Override public boolean use(Item item) { used.add(item); return true; }
            @Override public double aim(Position target) { return 0.0; }
            @Override public void move(boolean f, boolean r, boolean o, boolean j) { }
            @Override public void orbitDirection(int d) { }
            @Override public void attack(boolean mf) { attacks[0]++; }
            @Override public void pathTo(Position t) { }
            @Override public void evadeThermonuclear(Position c, double d) { evades[0]++; }
            @Override public void cancelPath() { }
            @Override public void pulseReaperEnrageShift() { }
            @Override public boolean clearSight(Position t) { return true; }
            @Override public boolean bossPathBlocked(Position b) { return false; }
            @Override public boolean isStepClear(double dx, double dz) { return true; }
        };

        // Tick 10: Full HP T5 with TNT + Boom! -> stays BOSS_DPS_MELEE, fires Fire Veil ONLY (never melee on ability switch tick!)
        View v10 = new View(Status.TRACKING, 5, bossId, 10L, 9_500_000L, 10_000_000L, 175,
                false, false, ThermoStage.CHARGING, 1L, 101L, boss,
                List.of(new TntHazard(player, 1.9, 3.4, 10L, false)), 8, 0);
        var ctxFullHp = new RevenantStateMachine.Context(player, player, boss, 0f, 0f, 0.98, 0.90, false, false, false, true);
        fsm.update(new Observation(v10, Map.of(), false), ctxFullHp, spy);
        require(fsm.state() == State.BOSS_DPS_MELEE, "Default T5 facetank must stay in BOSS_DPS_MELEE");
        require(evades[0] == 0, "Default T5 facetank must not evade");
        require(used.contains(Item.FIRE_VEIL), "Default T5 facetank must cast Fire Veil Wand");
        require(attacks[0] == 0, "Must NOT melee on the same tick as Fire Veil switch/use");

        // Tick 11: Fire Veil on cooldown, full HP -> resumes melee attacks cleanly!
        used.clear();
        attacks[0] = 0;
        View v11 = new View(Status.TRACKING, 5, bossId, 11L, 9_100_000L, 10_000_000L, 175,
                false, false, ThermoStage.NONE, null, null, null, List.of(), 0, 0);
        fsm.update(new Observation(v11, Map.of(), false), ctxFullHp, spy);
        require(attacks[0] == 1, "Must resume melee on tick after ability");

        // Tick 12: HP drops to 55% (<0.65) -> Zombie Sword (FLORID) bursts immediately without same-tick melee!
        used.clear();
        attacks[0] = 0;
        View v12 = new View(Status.TRACKING, 5, bossId, 12L, 8_500_000L, 10_000_000L, 175,
                false, false, ThermoStage.NONE, null, null, null, List.of(), 0, 0);
        var ctxHurt = new RevenantStateMachine.Context(player, player, boss, 0f, 0f, 0.55, 0.80, false, false, false, true);
        fsm.update(new Observation(v12, Map.of(), false), ctxHurt, spy);
        require(used.contains(Item.FLORID), "Default T5 facetank must heal with Zombie Sword (Florid) when HP < 65%");
        require(attacks[0] == 0, "Must NOT melee on the same tick as Zombie Sword switch/use");

        // Tick 13: After Zombie Sword heal, HP recovered -> resumes melee attacks cleanly!
        used.clear();
        attacks[0] = 0;
        View v13 = new View(Status.TRACKING, 5, bossId, 13L, 8_200_000L, 10_000_000L, 175,
                false, false, ThermoStage.NONE, null, null, null, List.of(), 0, 0);
        fsm.update(new Observation(v13, Map.of(), false), ctxFullHp, spy);
        require(attacks[0] == 1, "Must resume melee after Zombie Sword heal");
    }

    private static void verifyStateMachineT5OptionalModes() {
        RevenantConfig cfg = RevenantConfig.getInstance();
        cfg.copyFrom(new RevenantConfig());
        cfg.useFireVeilOnT4 = false;
        cfg.useReaperEnrageShift = true;
        cfg.useMagicFindSwap = true;
        cfg.mfSwapHpPercent = 0.08;
        cfg.aotsMode = RevenantConfig.AotsMode.AUTO_WEAVE;
        cfg.dodgeTnt = true;
        cfg.thermoStrategy = RevenantConfig.ThermoStrategy.GREEDY_THEN_EVACUATE;

        var survival = new SurvivalController();
        var fsm = new RevenantStateMachine(survival, new Random(7L));
        UUID bossId = UUID.randomUUID();
        Position player = new Position(0.0, 42.0, 0.0);
        Position boss = new Position(0.0, 42.0, 2.7);

        List<Item> used = new ArrayList<>();
        int[] reaperPulses = { 0 };
        boolean[] lastMfSwap = { false };
        int[] attacks = { 0 };
        int[] evades = { 0 };

        RevenantStateMachine.Actions spy = new RevenantStateMachine.Actions() {
            @Override public boolean use(Item item) { used.add(item); return true; }
            @Override public double aim(Position target) { return 0.0; }
            @Override public void move(boolean f, boolean r, boolean o, boolean j) { }
            @Override public void orbitDirection(int d) { }
            @Override public void attack(boolean mf) { attacks[0]++; lastMfSwap[0] = mf; }
            @Override public void pathTo(Position t) { }
            @Override public void evadeThermonuclear(Position c, double d) { evades[0]++; }
            @Override public void cancelPath() { }
            @Override public void pulseReaperEnrageShift() { reaperPulses[0]++; }
            @Override public boolean clearSight(Position t) { return true; }
            @Override public boolean bossPathBlocked(Position b) { return false; }
            @Override public boolean isStepClear(double dx, double dz) { return true; }
        };

        // Tick 10: HP 80% (<0.85 wandHpThreshold) -> Wand takes utility budget, Reaper shift pulses once
        View v10 = new View(Status.TRACKING, 5, bossId, 10L, 9_500_000L, 10_000_000L, 175,
                false, false, ThermoStage.NONE, null, null, null, List.of(), 0, 0);
        var ctxHighMana = new RevenantStateMachine.Context(player, player, boss, 0f, 0f, 0.80, 0.90, true, true, true);
        fsm.update(new Observation(v10, Map.of(), false), ctxHighMana, spy);
        require(fsm.state() == State.BOSS_DPS_MELEE, "Expected BOSS_DPS_MELEE");
        require(used.contains(Item.WAND), "Wand upkeep should fire when HP < wandHpThreshold");
        require(reaperPulses[0] == 1, "Reaper Armor shift-tap should pulse once");

        // Tick 11: Wand is active -> AOTS throw weave fires when mana >= 0.55
        used.clear();
        View v11 = new View(Status.TRACKING, 5, bossId, 11L, 9_400_000L, 10_000_000L, 175,
                false, false, ThermoStage.NONE, null, null, null, List.of(), 0, 0);
        fsm.update(new Observation(v11, Map.of(), false), ctxHighMana, spy);
        require(used.contains(Item.AOTS_THROW), "AOTS throw weave should fire when mana >= 0.55");

        // Tick 25: Low mana (0.30) -> AOTS throw skipped (preserves mana for healing), melee attacks with MF swap
        used.clear();
        attacks[0] = 0;
        View v25 = new View(Status.TRACKING, 5, bossId, 25L, 700_000L, 10_000_000L, 170,
                true, false, ThermoStage.NONE, null, null, null, List.of(), 0, 0);
        var ctxLowMana = new RevenantStateMachine.Context(player, player, boss, 0f, 0f, 0.98, 0.30, true, true, true);
        fsm.update(new Observation(v25, Map.of(), false), ctxLowMana, spy);
        require(!used.contains(Item.AOTS_THROW), "Must respect AOTS mana floor");
        require(attacks[0] == 1 && lastMfSwap[0], "Must swap to Daedalus Axe at 7% HP (<= 8%)");
        require(reaperPulses[0] == 1, "Reaper Armor shift-tap must respect 25.5s cooldown");

        // Tick 30: TNT hazard at player feet (dodgeTnt = true) -> TNT_DODGE_KITE
        View v30 = new View(Status.TRACKING, 5, bossId, 30L, 500_000L, 10_000_000L, 169,
                true, false, ThermoStage.NONE, null, null, null,
                List.of(new TntHazard(player, 1.9, 3.4, 30L, false)), 0, 0);
        fsm.update(new Observation(v30, Map.of(), false), ctxLowMana, spy);
        require(fsm.state() == State.TNT_DODGE_KITE, "Must enter TNT_DODGE_KITE when dodgeTnt=true");

        // Tick 90: Thermonuclear late phase (GREEDY_THEN_EVACUATE) -> THERMONUCLEAR_EVACUATE
        View v90 = new View(Status.TRACKING, 5, bossId, 90L, 5_000_000L, 10_000_000L, 145,
                false, false, ThermoStage.CHARGING, 30L, 130L, boss, List.of(), 10, 0);
        fsm.update(new Observation(v90, Map.of(), false), ctxHighMana, spy);
        require(fsm.state() == State.THERMONUCLEAR_EVACUATE && evades[0] == 1, "Must evacuate Thermonuclear when enabled");
    }

    private static void verifyStateMachineT4FireVeilAllowed() {
        RevenantConfig cfg = RevenantConfig.getInstance();
        cfg.useFireVeilOnT4 = true;
        var fsm = new RevenantStateMachine(new SurvivalController(), new Random(1L));
        UUID bossId = UUID.randomUUID();
        Position player = new Position(0.0, 42.0, 0.0);
        Position boss = new Position(0.0, 42.0, 2.5);
        List<Item> used = new ArrayList<>();
        RevenantStateMachine.Actions spy = new RevenantStateMachine.Actions() {
            @Override public boolean use(Item item) { used.add(item); return true; }
            @Override public double aim(Position t) { return 0; }
            @Override public void move(boolean f, boolean r, boolean o, boolean j) { }
            @Override public void orbitDirection(int d) { }
            @Override public void attack(boolean mf) { }
            @Override public void pathTo(Position t) { }
            @Override public void evadeThermonuclear(Position c, double d) { }
            @Override public void cancelPath() { }
            @Override public void pulseReaperEnrageShift() { }
            @Override public boolean clearSight(Position t) { return true; }
            @Override public boolean bossPathBlocked(Position b) { return false; }
            @Override public boolean isStepClear(double dx, double dz) { return true; }
        };
        View t4Tick10 = new View(Status.TRACKING, 4, bossId, 10L, 1_400_000L, 1_500_000L, 175,
                false, false, ThermoStage.NONE, null, null, null, List.of(), 0, 0);
        View t4Tick11 = new View(Status.TRACKING, 4, bossId, 11L, 1_350_000L, 1_500_000L, 175,
                false, false, ThermoStage.NONE, null, null, null, List.of(), 0, 0);
        var t4Ctx = new RevenantStateMachine.Context(player, player, boss, 0f, 0f, 0.95, 0.85, false, false, false, true);
        fsm.update(new Observation(t4Tick10, Map.of(), false), t4Ctx, spy);
        fsm.update(new Observation(t4Tick11, Map.of(), false), t4Ctx, spy);
        require(used.contains(Item.FIRE_VEIL), "T4 boss MUST allow Fire Veil Wand");
    }

    private static void verifyQuestControllerSidebarAndChat() {
        // Real T5 sidebar from video frame (with "None" zone in underground tunnel!)
        List<String> t5Farming = List.of(
                "SKYBLOCK", "07/26/25 m110F", "None", "Purse: 15,244,043",
                "Slayer Quest", "Revenant Horror V", "16/125 Kills");
        require(RevenantQuestController.parseSidebar(t5Farming, 5) == SidebarStatus.FARMING_REVENANT,
                "Must recognize T5 Revenant Horror V farming sidebar");
        require(RevenantQuestController.parseSidebar(t5Farming, 4) == SidebarStatus.OTHER_SLAYER,
                "Wrong tier must return OTHER_SLAYER");

        List<String> bossReady = List.of(
                "SKYBLOCK", "Coal Mine", "Slayer Quest", "Revenant Horror V", "Slay the boss!");
        require(RevenantQuestController.parseSidebar(bossReady, 5) == SidebarStatus.BOSS_READY,
                "Must recognize Slay the boss!");

        List<String> otherSlayer = List.of(
                "SKYBLOCK", "The End", "Slayer Quest", "Voidgloom Seraph IV", "10/100 Kills");
        require(RevenantQuestController.parseSidebar(otherSlayer, 5) == SidebarStatus.OTHER_SLAYER,
                "Must reject Voidgloom slayer");

        var qc = new RevenantQuestController();
        qc.onChatMessage("SLAYER QUEST STARTED!\n» Slay 6,000 Combat XP worth of Zombies.", 100L);
        require(qc.isQuestActive() && qc.state() == RevenantQuestController.State.FARM,
                "Chat start should enter FARM");
    }

    private static void verifyMenuAutomatorT4AndT5() {
        List<SlotInfo> mainSlayer = List.of(
                new SlotInfo(10, "revenant horror", List.of("zombie slayer", "click to view")),
                new SlotInfo(13, "cancel slayer quest", List.of("click to cancel")));
        require(RevenantMenuAutomator.findTargetSlot("Slayer", mainSlayer, 5) == 10,
                "Must pick Revenant Horror and never Cancel");

        List<SlotInfo> tierMenu = List.of(
                new SlotInfo(11, "revenant horror iii", List.of("tier 3")),
                new SlotInfo(12, "revenant horror iv", List.of("tier 4")),
                new SlotInfo(13, "revenant horror v", List.of("atoned horror")));
        require(RevenantMenuAutomator.findTargetSlot("Revenant Horror", tierMenu, 4) == 12, "Select T4");
        require(RevenantMenuAutomator.findTargetSlot("Revenant Horror", tierMenu, 5) == 13, "Select T5");

        List<SlotInfo> abiphone = List.of(
                new SlotInfo(20, "maddox the slayer", List.of("click to call maddox")),
                new SlotInfo(22, "remove contact", List.of("maddox")));
        require(RevenantMenuAutomator.findTargetSlot("Abiphone XIV", abiphone, 5) == 20, "Call Maddox in Abiphone");

        List<SlotInfo> rngMeter = List.of(
                new SlotInfo(10, "matcha dye", List.of("revenant horror", "click to select")),
                new SlotInfo(11, "warden heart", List.of("atoned horror")));
        require(RevenantMenuAutomator.findTargetSlot("Revenant Horror RNG Meter", rngMeter, 5) == -1,
                "Must NEVER click inside RNG Meter menu");
    }

    private static void require(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }
}
