package local.revenant.fabric;

import java.nio.file.Files;
import java.nio.file.Path;

import local.revenant.config.RevenantConfig;
import local.revenant.core.RevenantFightTracker.TntHazard;
import local.revenant.core.RevenantFrame.Position;
import local.revenant.gui.SkyblockerConfigBridge;
import local.revenant.render.RevenantWorldRenderer;

/** Offline checks for RevenantConfig normalization, 3D ESP geometry builders, and Dandelion config screen wiring. */
public final class RevenantConfigAndVisualsChecks {
    public static void main(String[] args) throws Exception {
        verifyConfigNormalization();
        verifyRendererGeometryBuilders();
        verifyDandelionConfigBuilder();
        System.out.println("RevenantConfigAndVisualsChecks OK");
    }

    private static void verifyConfigNormalization() {
        RevenantConfig cfg = new RevenantConfig();
        cfg.slayerTier = 99;
        cfg.thermoSafeDistance = 2.0;
        cfg.aimSpeedMultiplier = Double.NaN;
        cfg.cryptAreaMode = null;
        cfg.thermoStrategy = null;
        cfg.aotsMode = null;
        cfg.normalize();

        require(cfg.slayerTier == 5, "Tier clamps to 5");
        require(cfg.thermoSafeDistance == 7.5, "Thermo safe distance clamps to >= 7.5");
        require(cfg.aimSpeedMultiplier == 1.0, "NaN aim speed resets to 1.0");
        require(cfg.cryptAreaMode == RevenantConfig.CryptAreaMode.CRYPTS_ALL, "Null enum resets to default");
        require(cfg.thermoStrategy == RevenantConfig.ThermoStrategy.FACETANK_MELEE, "Thermo default restored");
        require(cfg.aotsMode == RevenantConfig.AotsMode.MELEE_ONLY, "AOTS default restored");
    }

    private static void verifyRendererGeometryBuilders() {
        Position c = new Position(-126.0, 42.0, -146.0);
        var ring = RevenantWorldRenderer.buildHorizontalRing(c, 7.5, 24, 0xFFFF2A4B);
        require(ring.size() == 24, "24-segment Thermonuclear ring");
        var box = RevenantWorldRenderer.buildTntHazardBox(new TntHazard(c, 1.9, 3.4, 1L, false));
        require(box.box().getXsize() > 1.0 && box.box().getZsize() > 1.0, "Valid TNT hazard box");
    }

    private static void verifyDandelionConfigBuilder() throws Exception {
        Path tmp = Files.createTempDirectory("autorevenant-dandelion-test");
        try {
            var manager = SkyblockerConfigBridge.createManager(tmp.resolve("config.json"));
            var screen = SkyblockerConfigBridge.build(manager, new RevenantConfig(), null);
            require(screen != null, "DandelionConfigScreen built successfully");
        } finally {
            Files.walk(tmp).sorted((a, b) -> b.compareTo(a)).forEach(p -> p.toFile().delete());
        }
    }

    private static void require(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }
}
