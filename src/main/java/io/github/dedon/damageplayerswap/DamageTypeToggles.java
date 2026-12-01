package io.github.dedon.damageplayerswap;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The settings screen's damage type switches, built from and back into {@link SwapConfig#ignoredDamageTypes()}.
 * A switch is "this damage type causes a swap": on = the id is not in the list, off = it is.
 *
 * <p>The file format does not change: the list stays a list of ids and {@code #tags}. Everything in it that
 * is not one of the switchable ids below ({@link #otherEntries}: tags such as {@code #damageplayerswap:ignored}
 * or {@code #minecraft:is_fire}, modded or hand-written ids, malformed entries, and the void) is kept as it
 * is, in its place. Tags are not expanded: whether a tag covers a switched type is only known in a world, so
 * a switch shows only whether its own id is listed (see docs/decisions.md, step 9).
 *
 * <p>No Minecraft or Cloth classes here, so it is unit-tested.
 */
public final class DamageTypeToggles {
	/**
	 * Falling out of the world. Shown on the screen, but never switchable: it never causes a swap (a player
	 * below the bottom of the world is never swapped, {@link WorldBottom}), and it stays in
	 * {@code #damageplayerswap:ignored}.
	 */
	public static final String IGNORED_TAG = "#damageplayerswap:ignored";

	public static final String VOID = "minecraft:out_of_world";

	/**
	 * The switchable damage types, in the screen's order: the common ones a player may want to turn off.
	 * All checked against the damage type registry of Minecraft 26.1.2 ({@code data/minecraft/damage_type}).
	 */
	public static final List<String> TYPES = List.of(
			"minecraft:fall",
			"minecraft:in_fire",
			"minecraft:on_fire",
			"minecraft:lava",
			"minecraft:hot_floor",
			"minecraft:cactus",
			"minecraft:sweet_berry_bush",
			"minecraft:drown",
			"minecraft:starve",
			"minecraft:in_wall",
			"minecraft:fly_into_wall",
			"minecraft:freeze",
			"minecraft:lightning_bolt",
			"minecraft:explosion",
			"minecraft:player_explosion",
			"minecraft:magic",
			"minecraft:wither",
			"minecraft:mob_attack",
			"minecraft:player_attack",
			"minecraft:arrow",
			"minecraft:trident",
			"minecraft:fireball",
			"minecraft:thorns",
			"minecraft:falling_anvil",
			"minecraft:falling_block",
			"minecraft:stalagmite",
			"minecraft:falling_stalactite",
			"minecraft:cramming",
			"minecraft:dragon_breath",
			"minecraft:sonic_boom",
			"minecraft:generic");

	private DamageTypeToggles() {
	}

	/** Every type the screen shows a row for: {@link #TYPES}, then the (locked) {@link #VOID}. */
	public static List<String> shown() {
		List<String> result = new ArrayList<>(TYPES);
		result.add(VOID);
		return result;
	}

	/** The id without its namespace, for translation keys ({@code minecraft:fall} -> {@code fall}). */
	public static String path(String id) {
		return id.substring(id.indexOf(':') + 1);
	}

	/**
	 * Switch states for a config list (as in the file: case, missing {@code minecraft:} and duplicates do
	 * not matter): for each of {@link #TYPES}, in that order, whether it causes a swap.
	 */
	public static Map<String, Boolean> swapStates(List<String> ignoredDamageTypes) {
		List<String> ignored = IdFilter.normalize(ignoredDamageTypes);
		Map<String, Boolean> result = new LinkedHashMap<>();
		for (String type : TYPES) {
			result.put(type, !ignored.contains(type));
		}
		return result;
	}

	/** The entries no switch stands for, normalized, in the list's order; the screen keeps them as they are. */
	public static List<String> otherEntries(List<String> ignoredDamageTypes) {
		List<String> result = new ArrayList<>();
		for (String entry : IdFilter.normalize(ignoredDamageTypes)) {
			if (!TYPES.contains(entry)) {
				result.add(entry);
			}
		}
		return result;
	}

	/**
	 * The tags in the list other than {@code #damageplayerswap:ignored}: they may cover a switched type, and
	 * the switches do not know (tags are not expanded), so the screen warns about them.
	 */
	public static List<String> coveringTags(List<String> ignoredDamageTypes) {
		List<String> result = new ArrayList<>();
		for (String entry : otherEntries(ignoredDamageTypes)) {
			if (entry.startsWith("#") && !entry.equals(IGNORED_TAG)) {
				result.add(entry);
			}
		}
		return result;
	}

	/**
	 * The config list after the switches: the original entries in their order, minus switched types that now
	 * cause a swap, plus switched-off types that were not listed yet (appended in {@link #TYPES} order).
	 * Every other entry is kept. A type missing from {@code swaps} keeps its state; unknown keys (including
	 * {@link #VOID}) are ignored. Untouched switches give back the original list, normalized.
	 */
	public static List<String> apply(List<String> ignoredDamageTypes, Map<String, Boolean> swaps) {
		List<String> original = IdFilter.normalize(ignoredDamageTypes);
		List<String> result = new ArrayList<>();
		for (String entry : original) {
			if (TYPES.contains(entry) && Boolean.TRUE.equals(swaps.get(entry))) {
				continue; // switched on again: causes a swap
			}
			result.add(entry);
		}
		for (String type : TYPES) {
			if (Boolean.FALSE.equals(swaps.get(type)) && !result.contains(type)) {
				result.add(type);
			}
		}
		return List.copyOf(result);
	}
}
