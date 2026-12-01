package io.github.dedon.damageplayerswap;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;

import net.minecraft.server.MinecraftServer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.List;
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
		// The swaps themselves: same tick as the hit, after all entities and packets of the tick.
		ServerTickEvents.END_SERVER_TICK.register(server -> service.endTick(server));

		// Single player: the file is read again for every world, so it is the one source of truth even if a
		// settings screen save could not reach a world that was closing (see ConfigAccess.save). A dedicated
		// server read it in onInitialize just before.
		ServerLifecycleEvents.SERVER_STARTING.register(server -> {
			if (!server.isDedicatedServer()) {
				loadConfig();
			}
		});
		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			service.reset();
			// The registries exist only now: report config entries that match no damage type.
			reportUnknownDamageTypes(server);
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> service.stopped());
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> service.forget(handler.player.getUUID()));

		// /dps status|pause|resume|reload, operators only.
		DpsCommand.Target commandTarget = new DpsCommand.Target(service, DamagePlayerSwap::config, DamagePlayerSwap::reloadConfig);
		CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) ->
				DpsCommand.register(dispatcher, commandTarget));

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

	/**
	 * Reads the config file at startup. An unusable file means defaults, and a log entry nobody can miss.
	 *
	 * @return how many warnings were logged (an unusable file counts as one)
	 */
	static int loadConfig() {
		Path path = configPath();
		ConfigFile.Result result = readConfig(path);
		if (result.error() != null) {
			LOGGER.error("""

					************************************************************
					* Damage Player Swap: the config file could not be used!
					* File:   {}
					* Reason: {}
					* ALL SETTINGS ARE AT THEIR DEFAULTS until the file is fixed.
					* The file was left as it is; fix it and use /dps reload or restart.
					************************************************************""", path, result.error());
		}
		config = result.config();
		return result.warnings().size() + (result.error() != null ? 1 : 0);
	}

	/**
	 * {@code /dps reload}: reads the config file again. Unlike at startup, a file that can't be used keeps
	 * the settings in use (falling back to the defaults in a running game would be a surprise); the reason
	 * is logged and returned for the command's reply.
	 */
	static DpsCommand.ReloadResult reloadConfig(MinecraftServer server) {
		Path path = configPath();
		ConfigFile.Result result = readConfig(path);
		if (result.error() != null) {
			LOGGER.error("Config {} could not be used, the current settings are kept: {}", path, result.error());
			return new DpsCommand.ReloadResult(result.error(), result.warnings().size());
		}
		config = result.config();
		int problems = reportUnknownDamageTypes(server);
		LOGGER.info("Config {} reloaded", path.getFileName());
		return new DpsCommand.ReloadResult(null, result.warnings().size() + problems);
	}

	private static ConfigFile.Result readConfig(Path path) {
		ConfigFile.Result result = ConfigFile.load(path);
		for (String warning : result.warnings()) {
			LOGGER.warn("Config {}: {}", path.getFileName(), warning);
		}
		return result;
	}

	/** Logs config entries that match no damage type; returns how many. Needs the server's registries. */
	private static int reportUnknownDamageTypes(MinecraftServer server) {
		List<String> problems = service.damageTypeFilter().problems(config, server.registryAccess());
		for (String problem : problems) {
			LOGGER.warn("Config ignoredDamageTypes: {} matches no damage type and is ignored.", problem);
		}
		return problems.size();
	}
}
