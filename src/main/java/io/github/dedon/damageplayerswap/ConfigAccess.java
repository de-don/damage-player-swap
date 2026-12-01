package io.github.dedon.damageplayerswap;

import net.minecraft.server.MinecraftServer;

import java.nio.file.Path;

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
	 *   <li>{@code localServer} not null (a single player world, or a LAN world this game hosts): the file
	 *       is read again on that server's thread, exactly like {@code /dps reload}.</li>
	 *   <li>null (title screen, or a game connected to someone else's server): the file is read again
	 *       right away, so the next single player world starts with it. Another server is not affected:
	 *       it has its own config file.</li>
	 * </ul>
	 * Values are normalized and clamped like the file's ({@link ConfigFile}).
	 *
	 * @return null when saved, otherwise why not (also logged; the settings in use are then unchanged)
	 */
	public static String save(SwapConfig config, MinecraftServer localServer) {
		SwapConfig clean = new SwapConfig(config.enabled(), IdFilter.normalize(config.ignoredDamageTypes()),
				Math.max(0, config.cooldownTicks()), config.sameDimensionOnly(), config.mobFallback(),
				Math.clamp(config.mobSearchRadius(), SwapConfig.MIN_MOB_SEARCH_RADIUS, SwapConfig.MAX_MOB_SEARCH_RADIUS),
				config.safeMobSpotCheck(), config.keepFacing(), config.chatMessages(), config.chatBroadcast(),
				config.logging());
		Path path = DamagePlayerSwap.configPath();
		String error = ConfigFile.save(path, clean);
		if (error != null) {
			DamagePlayerSwap.LOGGER.error("Settings screen: {}", error);
			return error;
		}
		DamagePlayerSwap.LOGGER.info("Settings screen: saved {}", path.getFileName());
		if (localServer != null) {
			localServer.execute(() -> DamagePlayerSwap.reloadConfig(localServer));
		} else {
			DamagePlayerSwap.loadConfig();
		}
		return null;
	}
}
