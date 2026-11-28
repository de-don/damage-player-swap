package io.github.dedon.damageplayerswap;

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class DamagePlayerSwap implements ModInitializer {
	public static final String MOD_ID = "damageplayerswap";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		LOGGER.info("Damage Player Swap loaded");
	}
}
