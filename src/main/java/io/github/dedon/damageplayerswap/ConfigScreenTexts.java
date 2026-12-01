package io.github.dedon.damageplayerswap;

import java.util.ArrayList;
import java.util.List;

/**
 * Translation keys of the optional settings screen and key binding (client source set). They live here,
 * without client classes, so a unit test checks that {@code en_us.json} and {@code ru_ru.json} have every
 * one of them and that there is a label for every config key.
 *
 * <p>Unlike the server's chat lines ({@link Messages}) these need no English fallback: only a client that
 * has the mod (and so its language files) ever shows them.
 */
public final class ConfigScreenTexts {
	/** Every config key, in the file's order; the screen shows one entry for each. */
	public static final List<String> SETTINGS = List.of("enabled", "ignoredDamageTypes", "cooldownTicks",
			"sameDimensionOnly", "mobFallback", "mobSearchRadius", "safeMobSpotCheck", "keepFacing",
			"chatMessages", "chatBroadcast", "logging");

	private static final String P = DamagePlayerSwap.MOD_ID + ".config.";

	public static final String TITLE = P + "title";
	public static final String CATEGORY = P + "category";
	/** Where the settings are saved and when they apply. */
	public static final String ABOUT = P + "about";
	/** Shown on someone else's server: that server's own config counts there. */
	public static final String REMOTE = P + "remote";
	/** The settings could not be saved; argument: the reason. */
	public static final String SAVE_FAILED = P + "save_failed";
	/** The key binding was pressed, but Cloth Config is not installed. */
	public static final String NO_CLOTH = P + "no_cloth";
	/**
	 * The installed Cloth Config is made for an older Minecraft and would crash this one when the screen
	 * closes ({@link ClothCompatibility}); argument: its version.
	 */
	public static final String OLD_CLOTH = P + "old_cloth";
	/** Saved and applied, but with problems (unknown damage types, ...); argument: how many. */
	public static final String SAVED_WITH_WARNINGS = P + "saved_with_warnings";
	/** The key binding's name in Options, Controls. */
	public static final String KEY_OPEN = "key." + DamagePlayerSwap.MOD_ID + ".settings";
	/** First line inside the damage type section: what a switch means. */
	public static final String DAMAGE_TYPES_HINT = P + "damage_types.hint";
	/** Tooltip of every damage type switch ({@link DamageTypeToggles#TYPES}). */
	public static final String DAMAGE_TYPE_TOOLTIP = P + "damage_types.switch.tooltip";
	/** The void row's state text instead of Yes/No: it is always ignored. */
	public static final String VOID_STATE = P + "damage_types.void.state";
	/** Tooltip of the void row. */
	public static final String VOID_TOOLTIP = P + "damage_types.void.tooltip";
	/** Entries of the list no switch stands for (tags, other mods' ids), kept as they are; argument: them. */
	public static final String OTHER_ENTRIES = P + "damage_types.other";
	/** Warning when the list holds tags other than the mod's own: they may cover switches; argument: them. */
	public static final String TAGS_WARNING = P + "damage_types.tags_warning";
	/** Chat line when Cloth Config's API does not match the screen (a {@code LinkageError}). */
	public static final String CLOTH_MISMATCH = P + "cloth_mismatch";

	private ConfigScreenTexts() {
	}

	public static String label(String setting) {
		return P + setting;
	}

	public static String tooltip(String setting) {
		return P + setting + ".tooltip";
	}

	/** A damage type's name on the screen, e.g. {@code damageplayerswap.config.damage_type.fall}. */
	public static String damageType(String id) {
		return P + "damage_type." + DamageTypeToggles.path(id);
	}

	/** Every key above, for the language file test. */
	static List<String> all() {
		List<String> keys = new ArrayList<>(List.of(TITLE, CATEGORY, ABOUT, REMOTE, SAVE_FAILED, NO_CLOTH, OLD_CLOTH,
				SAVED_WITH_WARNINGS, KEY_OPEN, DAMAGE_TYPES_HINT, DAMAGE_TYPE_TOOLTIP, VOID_STATE, VOID_TOOLTIP,
				OTHER_ENTRIES, TAGS_WARNING, CLOTH_MISMATCH));
		for (String setting : SETTINGS) {
			keys.add(label(setting));
			keys.add(tooltip(setting));
		}
		for (String id : DamageTypeToggles.shown()) {
			keys.add(damageType(id));
		}
		return keys;
	}
}
