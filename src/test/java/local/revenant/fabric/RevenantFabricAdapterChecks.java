package local.revenant.fabric;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import local.revenant.config.RevenantConfig;
import local.revenant.core.RevenantFightTracker.TntHazard;
import local.revenant.core.RevenantFrame.Position;
import local.revenant.core.RevenantItemResolver;
import local.revenant.engine.CryptFarmController;
import local.revenant.engine.CryptPatrolPlanner;
import local.revenant.engine.RevenantGearInspector;
import local.revenant.fabric.kinematics.HumanAimEngine;
import local.revenant.fabric.kinematics.StochasticInputEngine;
import local.revenant.safety.FailsafeController;
import local.revenant.safety.WatchdogDetector;
import net.minecraft.SharedConstants;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Offline Minecraft 26.2 adapter verification:
 *  - Hub Crypts sidebar allow/deny (including underground "None" tunnel)
 *  - Synthetic Hub Crypts IRON_BARS alcove detection & escape pathing
 *  - Synthetic Thermonuclear >9.5m evacuation pathing & TNT hazard avoidance
 *  - Calm empty-area patrol (heading init from yaw, cooldown backoff on dead-end)
 *  - Skyblock NBT item resolver & T5 Magic Immunity gear inspection
 *  - Batphone clickable /cb command extraction & Watchdog/Failsafe halts
 */
public final class RevenantFabricAdapterChecks {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        BuiltInRegistries.ITEM.listElements().forEach(holder -> holder.bindComponents(DataComponentMap.EMPTY));

        verifyHubCryptsSidebarGuard();
        verifyIronBarsAlcoveAndThermoEscape();
        verifyCalmPatrolPlanner();
        verifyItemResolverAndGearInspector();
        verifyBatphoneExtractionAndSafety();
        verifyKinematicsGcdAndClickCadence();
        verifyPreSpawnTargetResolution();
        System.out.println("RevenantFabricAdapterChecks OK");
    }

    private static void verifyHubCryptsSidebarGuard() {
        // Real underground Hub Crypts displays "None" on sidebar!
        require(CryptFarmController.isHubSidebarAllowed(List.of("SKYBLOCK", "None", "Slayer Quest", "Revenant Horror V")),
                "Must ALLOW underground Hub Crypts 'None' sidebar");
        require(CryptFarmController.isHubSidebarAllowed(List.of("SKYBLOCK", "Coal Mine", "Purse: 15M")),
                "Must ALLOW Coal Mine");
        require(CryptFarmController.isHubSidebarAllowed(List.of("SKYBLOCK", "Graveyard")),
                "Must ALLOW Graveyard");
        require(CryptFarmController.isHubSidebarAllowed(List.of("SKYBLOCK", "Crypts")),
                "Must ALLOW Crypts");

        require(!CryptFarmController.isHubSidebarAllowed(List.of("SKYBLOCK", "The End", "Void Sepulture")),
                "Must REJECT The End / Void Sepulture");
        require(!CryptFarmController.isHubSidebarAllowed(List.of("SKYBLOCK", "Crimson Isle")),
                "Must REJECT Crimson Isle");
        require(!CryptFarmController.isHubSidebarAllowed(List.of("SKYBLOCK", "Private Island")),
                "Must REJECT Private Island");
        require(!CryptFarmController.isHubSidebarAllowed(List.of("SKYBLOCK", "The Garden")),
                "Must REJECT Garden");
    }

    private static void verifyIronBarsAlcoveAndThermoEscape() throws Exception {
        TestLevel lvl = createFlatCryptLevel();
        // Build an IRON_BARS alcove around (0, 64, 0) open only toward +Z
        lvl.blocks.put(new BlockPos(-1, 64, 0), Blocks.IRON_BARS.defaultBlockState());
        lvl.blocks.put(new BlockPos(1, 64, 0), Blocks.STONE.defaultBlockState());
        lvl.blocks.put(new BlockPos(1, 65, 0), Blocks.STONE.defaultBlockState());
        lvl.blocks.put(new BlockPos(0, 64, -1), Blocks.STONE.defaultBlockState());
        lvl.blocks.put(new BlockPos(0, 65, -1), Blocks.STONE.defaultBlockState());

        BlockPos alcovePos = new BlockPos(0, 64, 0);
        require(CryptGridPathfinder.isAlcoveTile(lvl, alcovePos), "Tile next to IRON_BARS must be detected as alcove");
        require(!CryptGridPathfinder.isAlcoveTile(lvl, new BlockPos(0, 64, 6)), "Open corridor tile must not be alcove");

        // Escape Thermonuclear centered at (0, 64, 2) with minSafeDist = 9.5m
        Position blastCenter = new Position(0.5, 64.0, 2.5);
        BlockPos escape = CryptGridPathfinder.findOpenEscapeTile(lvl, alcovePos, blastCenter, 9.5, 16);
        require(escape != null, "Must find escape tile out of blast zone");
        double dBlast = Math.hypot((escape.getX() + 0.5) - blastCenter.x(), (escape.getZ() + 0.5) - blastCenter.z());
        require(dBlast >= 9.5, "Escape tile must be >= 9.5m from Thermonuclear center, got " + dBlast);
        require(!CryptGridPathfinder.isAlcoveTile(lvl, escape), "Escape tile must not be an IRON_BARS alcove");

        // Pathfind around a TNT hazard sitting directly at (0, 64, 5)
        List<TntHazard> tnt = List.of(new TntHazard(new Position(0.5, 64.0, 5.5), 1.9, 3.4, 1L, false));
        List<BlockPos> path = CryptGridPathfinder.findPath(lvl, new BlockPos(0, 64, 2), new BlockPos(0, 64, 10),
                1, 1000, true, null, 0.0, 0.0, tnt);
        require(path.size() >= 3, "Must compute path around TNT hazard");
        boolean steppedOnRedCenter = path.stream().anyMatch(bp ->
                Math.hypot((bp.getX() + 0.5) - 0.5, (bp.getZ() + 0.5) - 5.5) < 1.2);
        require(!steppedOnRedCenter, "Pathfinder must route around lethal TNT red center");
    }

    private static void verifyCalmPatrolPlanner() throws Exception {
        TestLevel openLvl = createFlatCryptLevel();
        var planner = new CryptPatrolPlanner(new java.util.Random(42L));
        // Player facing +Z (yaw = 0) -> patrol goal must be generally ahead (+Z), not snapping backward
        List<BlockPos> route = planner.update(openLvl, new BlockPos(0, 64, 0), 0.0f, 10L);
        require(route.size() >= 2 && planner.activeGoal() != null, "Open crypt should produce smoothed patrol route");
        require(planner.activeGoal().getZ() > 0, "Initial patrol waypoint must respect current forward heading");

        // Verify path smoothing collapses jagged grid steps & slab vs ledge jump detection
        List<BlockPos> jagged = List.of(
                new BlockPos(0, 64, 0), new BlockPos(0, 64, 1), new BlockPos(1, 64, 1),
                new BlockPos(1, 64, 2), new BlockPos(2, 64, 2), new BlockPos(2, 64, 3));
        List<BlockPos> smooth = CryptGridPathfinder.smoothPath(openLvl, jagged);
        require(smooth.size() == 2, "Open floor jagged path should smooth to 2 endpoints, got " + smooth.size());
        require(CryptGridPathfinder.hasDirectWalkableLine(openLvl, new Vec3(0.5, 64.0, 0.5), new Vec3(0.5, 64.0, 8.5)),
                "Open corridor must allow direct sprint-chase");
        openLvl.blocks.put(new BlockPos(0, 64, 1), Blocks.STONE_BRICK_SLAB.defaultBlockState());
        require(!CryptGridPathfinder.needsJumpAt(openLvl, new Vec3(0.5, 64.0, 0.5), 0.0f),
                "Slabs/stairs (<=0.55m) must NOT trigger jump");
        openLvl.blocks.put(new BlockPos(0, 64, 1), Blocks.STONE.defaultBlockState());
        require(CryptGridPathfinder.needsJumpAt(openLvl, new Vec3(0.5, 64.0, 0.5), 0.0f),
                "Full 1-block stone step MUST trigger jump");

        // Left-corner protrusion check: player at (0.85, 64, 0.5) facing +Z (yaw=0 -> left is +X)
        // Block at (1, 64..65, 2) protrudes into left shoulder -> must reject direct line and slide RIGHT (+1)
        TestLevel cornerLvl = createFlatCryptLevel();
        cornerLvl.blocks.put(new BlockPos(1, 64, 1), Blocks.STONE.defaultBlockState());
        cornerLvl.blocks.put(new BlockPos(1, 65, 1), Blocks.STONE.defaultBlockState());
        require(!CryptGridPathfinder.hasDirectWalkableLine(cornerLvl, new Vec3(0.85, 64.0, 0.5), new Vec3(0.85, 64.0, 5.5)),
                "Left-protruding block must fail shoulder-checked direct line");
        require(CryptGridPathfinder.detectCornerSlideDirection(cornerLvl, new Vec3(0.85, 64.0, 0.5), 0.0f) == 1,
                "Left obstruction must recommend sliding RIGHT (+1)");
        // Mirror right-corner obstruction (right is -X when facing +Z)
        TestLevel rightCornerLvl = createFlatCryptLevel();
        rightCornerLvl.blocks.put(new BlockPos(-1, 64, 1), Blocks.STONE.defaultBlockState());
        rightCornerLvl.blocks.put(new BlockPos(-1, 65, 1), Blocks.STONE.defaultBlockState());
        require(CryptGridPathfinder.detectCornerSlideDirection(rightCornerLvl, new Vec3(0.15, 64.0, 0.5), 0.0f) == -1,
                "Right obstruction must recommend sliding LEFT (-1)");

        // Boxed-in tiny room -> planner backs off cleanly without oscillating
        TestLevel boxed = createFlatCryptLevel();
        for (int x = -2; x <= 2; x++) {
            for (int y = 64; y <= 66; y++) {
                boxed.blocks.put(new BlockPos(x, y, -2), Blocks.STONE.defaultBlockState());
                boxed.blocks.put(new BlockPos(x, y, 2), Blocks.STONE.defaultBlockState());
                boxed.blocks.put(new BlockPos(-2, y, x), Blocks.STONE.defaultBlockState());
                boxed.blocks.put(new BlockPos(2, y, x), Blocks.STONE.defaultBlockState());
            }
        }
        var boxedPlanner = new CryptPatrolPlanner(new java.util.Random(42L));
        List<BlockPos> emptyRoute = boxedPlanner.update(boxed, new BlockPos(0, 64, 0), 0.0f, 10L);
        require(emptyRoute.isEmpty(), "Boxed room must return empty route");
        require(boxedPlanner.isSuspended(15L), "Failed patrol search must enter calm cooldown");
    }

    private static void verifyItemResolverAndGearInspector() {
        ItemStack halberd = skyblockItem(Items.DIAMOND_AXE, "HALBERD_OF_THE_SHREDDED");
        ItemStack aots = skyblockItem(Items.DIAMOND_AXE, "AXE_OF_THE_SHREDDED");
        ItemStack atomsplit = skyblockItem(Items.DIAMOND_SWORD, "ATOMSPLIT_KATANA");
        ItemStack atomsplitNamedOnly = new ItemStack(Items.STICK);
        atomsplitNamedOnly.set(DataComponents.CUSTOM_NAME, Component.literal("§dWithered Atomsplit Katana §6✪✪✪✪✪"));
        ItemStack falchion = skyblockItem(Items.DIAMOND_SWORD, "REAPER_FALCHION");
        ItemStack fireVeil = skyblockItem(Items.BLAZE_ROD, "FIRE_VEIL_WAND");
        ItemStack wand = skyblockItem(Items.STICK, "WAND_OF_ATONEMENT");
        ItemStack daed = skyblockItem(Items.GOLDEN_AXE, "DAEDALUS_AXE");
        ItemStack wardenHeart = skyblockItem(Items.PLAYER_HEAD, "WARDEN_HEART");
        ItemStack revFlesh = skyblockItem(Items.ROTTEN_FLESH, "REVENANT_FLESH");

        require(RevenantItemResolver.isKatana(atomsplit) && RevenantItemResolver.isKatana(atomsplitNamedOnly),
                "Atomsplit Katana recognized by NBT ID and starred display name");
        require(RevenantItemResolver.isMeleeFallbackWeapon(atomsplit) && RevenantItemResolver.slayerSwordPriority(atomsplit) >= 85,
                "Atomsplit Katana detected as high-priority melee sword");
        require(RevenantItemResolver.slayerSwordPriority(halberd) > RevenantItemResolver.slayerSwordPriority(aots),
                "Halberd > AOTS priority");
        require(RevenantItemResolver.slayerSwordPriority(aots) > RevenantItemResolver.slayerSwordPriority(falchion),
                "AOTS > Reaper Falchion priority");
        require(RevenantItemResolver.isAots(halberd) && RevenantItemResolver.isAots(aots), "Both match isAots");
        require(RevenantItemResolver.isMagicOnlyWeapon(fireVeil), "Fire Veil is magic-only");
        require(RevenantItemResolver.isDaedalus(daed), "Daedalus recognized");
        require(RevenantItemResolver.isRareZombieDrop(wardenHeart), "Warden Heart is rare drop");
        require(!RevenantItemResolver.isRareZombieDrop(revFlesh), "Revenant Flesh is common drop");

        RevenantConfig cfg = new RevenantConfig();
        cfg.slayerTier = 4;
        var katanaReport = RevenantGearInspector.inspect(List.of(atomsplit, wand), List.of(), cfg, false);
        require(katanaReport.hasSlayerSword() && katanaReport.missingCore().isEmpty(),
                "Atomsplit Katana + Wand satisfies T4 gear check with zero warnings");

        cfg.slayerTier = 5;
        var report = RevenantGearInspector.inspect(List.of(aots, wand, daed), List.of(), cfg, true);
        require(report.hasAots() && report.hasWand() && report.hasDaedalus() && report.wearingReaperArmor(),
                "Gear inspector detects AOTS, Wand, Daedalus & 3/4 Reaper");
        require(report.missingCore().isEmpty(), "Core T5 gear satisfied");

        var missingReport = RevenantGearInspector.inspect(List.of(fireVeil), List.of(), cfg, false);
        require(!missingReport.missingCore().isEmpty(), "Magic-only loadout must flag missing T5 melee & healing");
    }

    private static void verifyBatphoneExtractionAndSafety() {
        Component clickMsg = Component.literal("[OPEN MENU]").withStyle(
                Style.EMPTY.withClickEvent(new ClickEvent.RunCommand("/cb 12345-abcde")));
        require("cb 12345-abcde".equals(RevenantObserverClient.extractBatphoneCommand(clickMsg)),
                "Must extract /cb batphone command from Maddox [OPEN MENU]");
        Component rngMsg = Component.literal("§dRNG Meter §f- §d30,452 Stored XP").withStyle(
                Style.EMPTY.withClickEvent(new ClickEvent.RunCommand("/cb 99999-rngmeter")));
        require(RevenantObserverClient.extractBatphoneCommand(rngMsg) == null,
                "Must IGNORE /cb click command on post-kill RNG Meter message!");
        Component autopetMsg = Component.literal("Autopet equipped your Zombie! VIEW RULE").withStyle(
                Style.EMPTY.withClickEvent(new ClickEvent.RunCommand("/cb 88888-autopet")));
        require(RevenantObserverClient.extractBatphoneCommand(autopetMsg) == null,
                "Must IGNORE /cb click command on Autopet VIEW RULE message!");
        require(RevenantObserverClient.outcomeKind("§a§lNICE! SLAYER BOSS SLAIN!")
                == local.revenant.core.RevenantFrame.SignalKind.SUCCESS, "Outcome SUCCESS parsed");

        var detector = new WatchdogDetector();
        var threat = detector.update(1L, new Position(0, 42, 0), new Position(0, 43.6, 0),
                List.of(), List.of("[ADMIN] Plancke"), WatchdogDetector.Options.defaults());
        require(threat.level() == WatchdogDetector.ThreatLevel.CRITICAL, "Staff tag triggers CRITICAL");

        var failsafe = new FailsafeController();
        boolean[] halted = { false };
        failsafe.update(threat, 1L, 1000L, new FailsafeController.Actions() {
            @Override public void halt() { halted[0] = true; }
            @Override public void clearInputs() { }
            @Override public void deflect(UUID e, double d) { }
            @Override public void idle(FailsafeController.Idle b, long ms) { }
            @Override public void command(String c) { }
            @Override public boolean connected() { return true; }
            @Override public void disconnect() { }
            @Override public void notifyUser(String m) { }
        }, new FailsafeController.Options(FailsafeController.Action.PAUSE_ONLY, true));
        require(failsafe.locked() && halted[0], "Failsafe locks and halts immediately on CRITICAL");
    }

    private static void verifyKinematicsGcdAndClickCadence() {
        var aim = new HumanAimEngine(new java.util.Random(3L));
        var rot = aim.smoothLook(0f, 0f, 45f, 10f, 0.5, 1.0);
        require(Float.isFinite(rot.yaw()) && Float.isFinite(rot.pitch()), "Aim rotation finite");
        var input = new StochasticInputEngine(new java.util.Random(3L));
        long interval = input.combatClickIntervalMs(false);
        require(interval >= 111L && interval <= 166L, "Farm click interval matches Voidgloom 6-9 CPS bounds");
        long urgentInterval = input.combatClickIntervalMs(true);
        require(urgentInterval >= 111L && urgentInterval <= 166L, "Boss click interval matches Voidgloom 6-9 CPS bounds");
    }

    private static void verifyPreSpawnTargetResolution() {
        Position player = new Position(0.0, 42.0, 0.0);
        Position pendingBoss = new Position(3.5, 42.0, -2.0);
        Position recentMob = new Position(1.5, 42.0, 1.5);

        Position pickedPending = CryptFarmController.resolvePreSpawnTarget(pendingBoss, recentMob, 10L, player, 0.0f);
        require(pendingBoss.equals(pickedPending), "Must prioritize pendingBossPos over lastMobPos");

        Position pickedRecent = CryptFarmController.resolvePreSpawnTarget(null, recentMob, 20L, player, 0.0f);
        require(recentMob.equals(pickedRecent), "Must fall back to recent lastMobPos when pendingBossPos is null");

        Position pickedForward = CryptFarmController.resolvePreSpawnTarget(null, recentMob, 200L, player, 0.0f);
        require(pickedForward != null && Math.abs(pickedForward.x() - 0.0) < 1e-6 && Math.abs(pickedForward.z() - 2.4) < 1e-6,
                "Stale lastMobPos must fall back 2.4m ahead along playerYaw");

        Position pickedForwardNull = CryptFarmController.resolvePreSpawnTarget(null, null, 0L, player, 0.0f);
        require(pickedForwardNull != null && Math.abs(pickedForwardNull.z() - 2.4) < 1e-6,
                "Null lastMobPos must fall back 2.4m ahead along playerYaw");
    }

    private static ItemStack skyblockItem(net.minecraft.world.item.Item item, String skyblockId) {
        ItemStack stack = new ItemStack(item);
        CompoundTag tag = new CompoundTag();
        tag.putString("id", skyblockId);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    private static TestLevel createFlatCryptLevel() throws Exception {
        TestLevel lvl = allocate(TestLevel.class);
        lvl.blocks = new HashMap<>();
        lvl.entities = new ArrayList<>();
        lvl.flatTerrain = true;
        return lvl;
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field f = unsafeClass.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        Object unsafe = f.get(null);
        return type.cast(unsafeClass.getMethod("allocateInstance", Class.class).invoke(unsafe, type));
    }

    private static final class TestLevel extends ClientLevel {
        Map<BlockPos, BlockState> blocks;
        List<Entity> entities;
        boolean flatTerrain;

        TestLevel() { super(null, null, null, null, 0, 0, null, false, 0, 0); }
        @Override public boolean hasChunk(int x, int z) { return true; }
        @Override public Iterable<Entity> entitiesForRendering() { return entities; }
        @Override public BlockState getBlockState(BlockPos pos) {
            return blocks.getOrDefault(pos, (flatTerrain && pos.getY() < 64 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        }
        @Override public BlockHitResult clip(ClipContext context) {
            Vec3 from = context.getFrom();
            Vec3 to = context.getTo();
            for (int i = 1; i <= 16; i++) {
                Vec3 p = from.lerp(to, i / 16.0);
                BlockPos bp = BlockPos.containing(p);
                if (!getBlockState(bp).getCollisionShape(this, bp).isEmpty()) {
                    return new BlockHitResult(p, Direction.NORTH, bp, false);
                }
            }
            return BlockHitResult.miss(to, Direction.UP, BlockPos.containing(to));
        }
    }

    private static void require(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }
}
