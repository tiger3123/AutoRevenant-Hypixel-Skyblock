package local.revenant.engine;

import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class AutoRevenantMod implements ClientModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("autorevenant");

    @Override
    public void onInitializeClient() {
        KeyInputHandler.register();
    }
}
