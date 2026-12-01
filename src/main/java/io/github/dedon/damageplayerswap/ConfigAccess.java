package io.github.dedon.damageplayerswap;

import net.minecraft.server.MinecraftServer;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * What the optional settings screen (client source set, package {@code client}) may do with the config:
 * read the settings in use, and save new ones to {@code config/damageplayerswap.json} of this game.
 * No client classes here: the class is in the main jar and also loads on a dedicated server (where nothing
 * calls it).
 */
public final class ConfigAccess {
	private ConfigAccess() {
	}

	/** The settings in use in this game (the single player server's, when one runs). */
	public static SwapConfig current() {
		return DamagePlayerSwap.config();
	}

	/**
	 * Writes {@code config} to the config file of this game and applies it.
	 * <ul>
	 *   <li>{@code localServer} running (a single player world, or a LAN world this game hosts): the file
	 *       is read again on that server's thread, exactly like {@code /dps reload}.</li>
	 *   <li>null or no longer running (title screen, a world being closed, or a game connected to someone
	 *       else's server): the file is read again right away. Every single player world also reads it when
	 *       it starts, so a save that raced with closing a world is never lost. Another server is not
	 *       affected: it has its own config file.</li>
	 * </ul>
	 * Values are normalized and clamped like the file's ({@link #normalized}).
	 *
	 * @param onWarnings called with the number of warnings (all in the log) if there were any: config
	 *                   entries matching no damage type, a file from a newer mod version, ... Called on the
	 *                   server's thread when applied there, otherwise on the caller's.
	 * @return null when saved, otherwise why not (also logged; the settings in use are then unchanged)
	 */
	public static String save(SwapConfig config, MinecraftServer localServer, IntConsumer onWarnings) {
		Path path = DamagePlayerSwap.configPath();
		List<String> saveWarnings = new ArrayList<>();
		String error = ConfigFile.save(path, normalized(config), saveWarnings);
		if (error != null) {
			DamagePlayerSwap.LOGGER.error("Settings screen: {}", error);
			return error;
		}
		for (String warning : saveWarnings) {
			DamagePlayerSwap.LOGGER.warn("Settings screen: {}", warning);
		}
		DamagePlayerSwap.LOGGER.info("Settings screen: saved {}", path.getFileName());
		if (localServer != null && localServer.isRunning()) {
			localServer.execute(() -> report(saveWarnings.size()
					+ DamagePlayerSwap.reloadConfig(localServer).warnings(), onWarnings));
		} else {
			report(saveWarnings.size() + DamagePlayerSwap.loadConfig(), onWarnings);
		}
		return null;
	}

	private static void report(int warnings, IntConsumer onWarnings) {
		if (warnings > 0) {
			onWarnings.accept(warnings);
		}
	}

	/** {@code config} cleaned up like the file's values: ids normalized, numbers clamped to their range. */
	static SwapConfig normalized(SwapConfig config) {
		return new SwapConfig(config.enabled(), IdFilter.normalize(config.ignoredDamageTypes()),
				Math.max(0, config.cooldownTicks()), config.sameDimensionOnly(), config.mobFallback(),
				Math.clamp(config.mobSearchRadius(), SwapConfig.MIN_MOB_SEARCH_RADIUS, SwapConfig.MAX_MOB_SEARCH_RADIUS),
				config.safeMobSpotCheck(), config.keepFacing(), config.chatMessages(), config.chatBroadcast(),
				config.logging());
	}
}
