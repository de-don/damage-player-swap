package io.github.dedon.damageplayerswap;

import java.util.List;

/**
 * The settings from {@code config/damageplayerswap.json}, already normalized (see {@link ConfigFile}).
 * Immutable: a reload swaps in a whole new instance, so the server thread never sees a half-applied file.
 * No Minecraft classes here, so it is unit-tested.
 *
 * @param enabled            master switch
 * @param ignoredDamageTypes damage type ids and {@code #tags} that do NOT cause a swap, normalized
 * @param cooldownTicks      min ticks between two swaps caused by the same player; 0 = no cooldown
 * @param sameDimensionOnly  only swap with players in the same dimension
 * @param mobFallback        swap with a nearby mob when no other player is eligible
 * @param mobSearchRadius    blocks, {@value #MIN_MOB_SEARCH_RADIUS}..{@value #MAX_MOB_SEARCH_RADIUS}
 * @param safeMobSpotCheck   mob fallback only swaps to a mob whose spot is safe for the player (off by default)
 * @param keepFacing         each entity keeps its own yaw/pitch
 * @param chatMessages       tell the swapped players what happened
 * @param chatBroadcast      tell every player on the server about each swap (see {@link ChatRecipients})
 * @param logging            log swaps
 */
public record SwapConfig(
		boolean enabled,
		List<String> ignoredDamageTypes,
		int cooldownTicks,
		boolean sameDimensionOnly,
		boolean mobFallback,
		int mobSearchRadius,
		boolean safeMobSpotCheck,
		boolean keepFacing,
		boolean chatMessages,
		boolean chatBroadcast,
		boolean logging) {

	/** By default the damage types in this tag don't cause a swap: only falling out of the world (the void). */
	public static final List<String> DEFAULT_IGNORED_DAMAGE_TYPES = List.of("#" + DamagePlayerSwap.MOD_ID + ":ignored");
	public static final int DEFAULT_COOLDOWN_TICKS = 20;
	public static final int DEFAULT_MOB_SEARCH_RADIUS = 64;
	public static final int MIN_MOB_SEARCH_RADIUS = 1;
	/** Larger radii would mean scanning a huge area on every hit; 256 is already 16 chunks. */
	public static final int MAX_MOB_SEARCH_RADIUS = 256;

	public static final SwapConfig DEFAULTS = new SwapConfig(true, DEFAULT_IGNORED_DAMAGE_TYPES,
			DEFAULT_COOLDOWN_TICKS, false, true, DEFAULT_MOB_SEARCH_RADIUS, false, true, true, false, true);

	public SwapConfig {
		ignoredDamageTypes = List.copyOf(ignoredDamageTypes);
	}

	/** A copy with another master switch (used by tests and, later, the settings commands). */
	public SwapConfig withEnabled(boolean value) {
		return new SwapConfig(value, ignoredDamageTypes, cooldownTicks, sameDimensionOnly, mobFallback,
				mobSearchRadius, safeMobSpotCheck, keepFacing, chatMessages, chatBroadcast, logging);
	}
}
