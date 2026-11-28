package io.github.dedon.damageplayerswap;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.Random;

public class DamagePlayerSwap implements ModInitializer {
	public static final String MOD_ID = "damageplayerswap";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	// Replaced as a whole on load/reload; read on the server thread on every hit.
	private static volatile SwapConfig config = SwapConfig.DEFAULTS;
	// Created with the class, not in onInitialize: other mods' entrypoints (the gametests) may run first.
	private static final SwapService service =
			new SwapService(DamagePlayerSwap::config, server -> server.getPlayerList().getPlayers(), new Random());

	@Override
	public void onInitialize() {
		loadConfig();

		// Runs at the end of LivingEntity.hurtServer for every hit that went through (see SwapService.onDamaged).
		ServerLivingEntityEvents.AFTER_DAMAGE.register(service::onDamaged);
		// No fall damage for a player swapped into the air until they have landed (see SwapService.allowDamage).
		ServerLivingEntityEvents.ALLOW_DAMAGE.register(service::allowDamage);
		// The swaps themselves: same tick as the hit, after all entities and packets of the tick.
		ServerTickEvents.END_SERVER_TICK.register(server -> service.endTick(server));

		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			service.reset();
			// The registries exist only now: report config entries that match no damage type.
			for (String problem : service.damageTypeFilter().problems(config, server.registryAccess())) {
				LOGGER.warn("Config ignoredDamageTypes: {} matches no damage type and is ignored.", problem);
			}
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> service.stopped());
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> service.forget(handler.player.getUUID()));

		LOGGER.info("Damage Player Swap loaded");
	}

	static SwapConfig config() {
		return config;
	}

	/** The mod's service; package-private for the gametests. */
	static SwapService service() {
		return service;
	}

	static Path configPath() {
		return FabricLoader.getInstance().getConfigDir().resolve(ConfigFile.FILE_NAME);
	}

	/** Reads the config file. An unusable file means defaults, and a log entry nobody can miss. */
	static void loadConfig() {
		Path path = configPath();
		ConfigFile.Result result = ConfigFile.load(path);
		for (String warning : result.warnings()) {
			LOGGER.warn("Config {}: {}", path.getFileName(), warning);
		}
		if (result.error() != null) {
			LOGGER.error("""

					************************************************************
					* Damage Player Swap: the config file could not be used!
					* File:   {}
					* Reason: {}
					* ALL SETTINGS ARE AT THEIR DEFAULTS until the file is fixed.
					* The file was left as it is; fix it and restart.
					************************************************************""", path, result.error());
		}
		config = result.config();
	}
}
