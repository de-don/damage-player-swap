package io.github.dedon.damageplayerswap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads and writes {@code config/damageplayerswap.json}. No Minecraft classes, so it is unit-tested.
 *
 * <ul>
 *   <li>Missing file: defaults, and the file is created.</li>
 *   <li>File that is not valid JSON (or can't be read): defaults, {@link Result#error()} says why, and the
 *       file is left untouched so the owner can fix it. The caller logs this loudly.</li>
 *   <li>Valid JSON: every key is read on its own. A key with the wrong type or a value out of range falls
 *       back to its default (or is clamped) with a warning; the rest of the file still counts. Unknown keys
 *       are warned about. Keys starting with {@code _} are comments.</li>
 *   <li>The normalized result is written back (only if the text changed), so new keys appear with their
 *       defaults and typos like {@code "Drown"} become {@code "minecraft:drown"}. Nothing the owner wrote is
 *       lost on the way: a value of the wrong type stays in the file as written (the default is used and
 *       warned about on every load), and unknown keys and the owner's own {@code _} comment keys are kept
 *       at the end. Only the mod's own {@code _help} keys are rewritten. A file from a newer mod version
 *       ({@code configVersion} above {@link #CONFIG_VERSION}) is read but never rewritten.</li>
 * </ul>
 */
final class ConfigFile {
	/**
	 * Version of the file layout. 1: mod 0.1.0 and 0.2.0. A file without a newer key ({@code safeMobSpotCheck},
	 * {@code chatBroadcast} in 0.2.0) simply gets the key added with its default on the next load, so the
	 * layout version stays 1.
	 */
	static final int CONFIG_VERSION = 1;
	static final String FILE_NAME = DamagePlayerSwap.MOD_ID + ".json";

	private static final Map<String, String> HELP = Map.ofEntries(
			Map.entry("enabled", "Master switch. false = taking damage never swaps anybody."),
			Map.entry("ignoredDamageTypes", "Damage types that do NOT cause a swap, as ids or #tags, e.g. [\"minecraft:fall\", \"#minecraft:is_fire\"]. The \"minecraft:\" prefix is optional. The default tag #damageplayerswap:ignored holds only the void (falling out of the world); a datapack can change it. A hit that kills never swaps anyway. Use [] to let every damage type cause swaps."),
			Map.entry("cooldownTicks", "Minimum ticks between two swaps caused by the same player (20 ticks = 1 second). 0 = no cooldown."),
			Map.entry("sameDimensionOnly", "Only swap with players in the same dimension."),
			Map.entry("mobFallback", "When no other player can be swapped with, swap with a random living mob within mobSearchRadius blocks in the same dimension instead (makes the mod work in single player). Entity types in the tag #damageplayerswap:never_swap (the ender dragon, the wither, armor stands, mannequins; a datapack can change it) are never picked."),
			Map.entry("mobSearchRadius", "How far to look for a mob for the mob fallback, in blocks (" + SwapConfig.MIN_MOB_SEARCH_RADIUS + ".." + SwapConfig.MAX_MOB_SEARCH_RADIUS + ")."),
			Map.entry("safeMobSpotCheck", "Mob fallback only. true = swap only with a mob whose spot is safe for the player (no lava, fire, cactus or other harmful block in or under it, no fall into lava or the void, eyes not under water, nobody stuck in blocks); mobs with an unsafe spot are skipped. false (default) = the mob's spot is not checked, like a player's spot."),
			Map.entry("keepFacing", "Each swapped entity keeps looking where it looked. false = each takes over the other's view direction."),
			Map.entry("chatMessages", "Tell the swapped players what happened (each gets a message about their own swap)."),
			Map.entry("chatBroadcast", "true = every player on the server gets a chat message about each swap (\"A took damage and swapped places with B\"), whatever chatMessages says. The swapped players still get only one message: their own one if chatMessages is true, otherwise this one. false (default) = only the swapped players are told (if chatMessages is true)."),
			Map.entry("logging", "Write every swap to the server log."));

	static final Set<String> KEYS = Set.of("configVersion", "enabled", "ignoredDamageTypes", "cooldownTicks",
			"sameDimensionOnly", "mobFallback", "mobSearchRadius", "safeMobSpotCheck", "keepFacing", "chatMessages", "chatBroadcast", "logging");

	/**
	 * @param config   the settings to use (defaults if the file was unusable)
	 * @param warnings non-fatal problems, one line each
	 * @param error    null, or why the file could not be used at all
	 */
	record Result(SwapConfig config, List<String> warnings, String error) {
	}

	private ConfigFile() {
	}

	static Result load(Path path) {
		List<String> warnings = new ArrayList<>();
		if (!Files.exists(path)) {
			writeIfChanged(path, render(SwapConfig.DEFAULTS), null, warnings);
			return new Result(SwapConfig.DEFAULTS, warnings, null);
		}
		String text;
		JsonObject root;
		try {
			text = Files.readString(path, StandardCharsets.UTF_8);
			JsonElement parsed = JsonParser.parseString(text);
			if (!parsed.isJsonObject()) {
				return new Result(SwapConfig.DEFAULTS, warnings, "the file must hold one JSON object { ... }");
			}
			root = parsed.getAsJsonObject();
		} catch (Exception e) {
			// Gson's JsonParseException, IOException, a non-UTF-8 file, ...
			String message = e.getMessage();
			return new Result(SwapConfig.DEFAULTS, warnings, message != null ? message : e.toString());
		}

		int version = readVersion(root, warnings);
		Set<String> rejected = new HashSet<>();
		SwapConfig config = parse(root, warnings, rejected);
		if (version > CONFIG_VERSION) {
			warnings.add("configVersion " + version + " was written by a newer version of the mod (this one writes "
					+ CONFIG_VERSION + "); known keys are used and the file is not rewritten");
		} else {
			writeIfChanged(path, render(config, root, rejected), text, warnings);
		}
		return new Result(config, warnings, null);
	}

	private static int readVersion(JsonObject root, List<String> warnings) {
		JsonElement value = root.get("configVersion");
		if (value == null) {
			return CONFIG_VERSION; // nothing older exists yet
		}
		Integer version = asInt(value);
		if (version == null) {
			warnings.add("configVersion: expected a whole number, got " + value + "; treated as " + CONFIG_VERSION);
			return CONFIG_VERSION;
		}
		return version;
	}

	/** Reads every known key on its own, falling back to the default for keys that are missing or wrong. */
	static SwapConfig parse(JsonObject root, List<String> warnings) {
		return parse(root, warnings, new HashSet<>());
	}

	/** Like {@link #parse(JsonObject, List)}; also collects the keys whose value had the wrong type. */
	static SwapConfig parse(JsonObject root, List<String> warnings, Set<String> rejected) {
		SwapConfig d = SwapConfig.DEFAULTS;
		for (String key : root.keySet()) {
			if (!key.startsWith("_") && !KEYS.contains(key)) {
				warnings.add(key + ": unknown setting, ignored");
			}
		}
		boolean enabled = readBoolean(root, rejected, "enabled", d.enabled(), warnings);
		List<String> ignored = readIdList(root, rejected, "ignoredDamageTypes", d.ignoredDamageTypes(), warnings);
		int cooldown = readInt(root, rejected, "cooldownTicks", d.cooldownTicks(), 0, Integer.MAX_VALUE, warnings);
		boolean sameDimension = readBoolean(root, rejected, "sameDimensionOnly", d.sameDimensionOnly(), warnings);
		boolean mobFallback = readBoolean(root, rejected, "mobFallback", d.mobFallback(), warnings);
		int radius = readInt(root, rejected, "mobSearchRadius", d.mobSearchRadius(),
				SwapConfig.MIN_MOB_SEARCH_RADIUS, SwapConfig.MAX_MOB_SEARCH_RADIUS, warnings);
		boolean safeMobSpot = readBoolean(root, rejected, "safeMobSpotCheck", d.safeMobSpotCheck(), warnings);
		boolean keepFacing = readBoolean(root, rejected, "keepFacing", d.keepFacing(), warnings);
		boolean chat = readBoolean(root, rejected, "chatMessages", d.chatMessages(), warnings);
		boolean broadcast = readBoolean(root, rejected, "chatBroadcast", d.chatBroadcast(), warnings);
		boolean logging = readBoolean(root, rejected, "logging", d.logging(), warnings);
		return new SwapConfig(enabled, ignored, cooldown, sameDimension, mobFallback, radius, safeMobSpot, keepFacing,
				chat, broadcast, logging);
	}

	private static boolean readBoolean(JsonObject root, Set<String> rejected, String key, boolean fallback, List<String> warnings) {
		JsonElement value = root.get(key);
		if (value == null || value.isJsonNull()) {
			return fallback;
		}
		if (value instanceof JsonPrimitive p && p.isBoolean()) {
			return p.getAsBoolean();
		}
		warnings.add(key + ": expected true or false, got " + value + "; using the default " + fallback);
		rejected.add(key);
		return fallback;
	}

	private static int readInt(JsonObject root, Set<String> rejected, String key, int fallback, int min, int max, List<String> warnings) {
		JsonElement value = root.get(key);
		if (value == null || value.isJsonNull()) {
			return fallback;
		}
		Integer number = asInt(value);
		if (number == null) {
			warnings.add(key + ": expected a whole number, got " + value + "; using the default " + fallback);
			rejected.add(key);
			return fallback;
		}
		int clamped = Math.max(min, Math.min(max, number));
		if (clamped != number) {
			warnings.add(key + ": " + number + " is out of range " + min + ".." + max + "; using " + clamped);
		}
		return clamped;
	}

	/** A whole JSON number as an int (saturated to the int range), or null if it isn't one. */
	private static Integer asInt(JsonElement value) {
		if (!(value instanceof JsonPrimitive p) || !p.isNumber()) {
			return null;
		}
		double d = p.getAsDouble();
		if (!Double.isFinite(d) || d != Math.rint(d)) {
			return null;
		}
		return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, d));
	}

	private static List<String> readIdList(JsonObject root, Set<String> rejected, String key, List<String> fallback, List<String> warnings) {
		JsonElement value = root.get(key);
		// An explicit null is treated like a missing key, not like [] (which means "nothing is ignored").
		if (value == null || value.isJsonNull()) {
			return fallback;
		}
		if (!value.isJsonArray()) {
			warnings.add(key + ": expected a list like [\"minecraft:drown\"], got " + value + "; using the default " + fallback);
			rejected.add(key);
			return fallback;
		}
		List<String> raw = new ArrayList<>();
		for (JsonElement entry : value.getAsJsonArray()) {
			if (entry instanceof JsonPrimitive p && p.isString()) {
				raw.add(p.getAsString());
			} else {
				warnings.add(key + ": entry " + entry + " is not a string, ignored");
			}
		}
		return IdFilter.normalize(raw);
	}

	/** The file text for {@code config}: every key, in a fixed order, each with a {@code _help} line. */
	static String render(SwapConfig config) {
		return render(config, new JsonObject(), Set.of());
	}

	/**
	 * Like {@link #render(SwapConfig)}, but keeps what the owner wrote in {@code original}: the values of
	 * the {@code rejected} keys as they were, and unknown keys and own {@code _} comments at the end.
	 */
	static String render(SwapConfig config, JsonObject original, Set<String> rejected) {
		JsonObject out = new JsonObject();
		out.addProperty("_help", "Damage Player Swap config. Read when the game (single player) or the server starts, and by /dps reload (operators).");
		out.addProperty("configVersion", CONFIG_VERSION);
		add(out, "enabled", new JsonPrimitive(config.enabled()));
		JsonArray ignored = new JsonArray();
		config.ignoredDamageTypes().forEach(ignored::add);
		add(out, "ignoredDamageTypes", ignored);
		add(out, "cooldownTicks", new JsonPrimitive(config.cooldownTicks()));
		add(out, "sameDimensionOnly", new JsonPrimitive(config.sameDimensionOnly()));
		add(out, "mobFallback", new JsonPrimitive(config.mobFallback()));
		add(out, "mobSearchRadius", new JsonPrimitive(config.mobSearchRadius()));
		add(out, "safeMobSpotCheck", new JsonPrimitive(config.safeMobSpotCheck()));
		add(out, "keepFacing", new JsonPrimitive(config.keepFacing()));
		add(out, "chatMessages", new JsonPrimitive(config.chatMessages()));
		add(out, "chatBroadcast", new JsonPrimitive(config.chatBroadcast()));
		add(out, "logging", new JsonPrimitive(config.logging()));
		for (String key : rejected) {
			if (original.has(key)) {
				out.add(key, original.get(key));
			}
		}
		for (Map.Entry<String, JsonElement> e : original.entrySet()) {
			if (!out.has(e.getKey()) && !e.getKey().equals("_help") && !e.getKey().startsWith("_help_")) {
				out.add(e.getKey(), e.getValue());
			}
		}
		Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
		return gson.toJson(out) + "\n";
	}

	private static void add(JsonObject out, String key, JsonElement value) {
		out.addProperty("_help_" + key, HELP.get(key));
		out.add(key, value);
	}

	/**
	 * Writes {@code config} to the file, for the settings screen. Like a load's rewrite, the owner's unknown
	 * keys and own {@code _} comments in the file are kept; a value of the wrong type is replaced, since the
	 * screen sets every key. A file that is not a JSON object is first copied to {@code <name>.broken}
	 * (replacing an older copy), so nothing the owner wrote is lost. A file from a newer mod version is
	 * rewritten too (its unknown keys are kept): saving the screen is an explicit request.
	 *
	 * @return null when written, otherwise why not (the file is then unchanged)
	 */
	static String save(Path path, SwapConfig config) {
		return save(path, config, new ArrayList<>());
	}

	/**
	 * Like {@link #save(Path, SwapConfig)}; also adds a warning to {@code warnings} for what the owner may
	 * not expect: a file from a newer mod version gets this version's {@code configVersion}, and a file
	 * that could not be read was moved to {@link #brokenCopy}.
	 */
	static String save(Path path, SwapConfig config, List<String> warnings) {
		JsonObject original = new JsonObject();
		try {
			if (Files.exists(path)) {
				JsonElement parsed = null;
				try {
					parsed = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8));
				} catch (Exception e) {
					// Not JSON, or not readable as UTF-8: kept aside below.
				}
				if (parsed != null && parsed.isJsonObject()) {
					original = parsed.getAsJsonObject();
					Integer version = original.has("configVersion") ? asInt(original.get("configVersion")) : null;
					if (version != null && version > CONFIG_VERSION) {
						warnings.add("configVersion " + version + " was written by a newer version of the mod; the file is"
								+ " now written as configVersion " + CONFIG_VERSION + " (its unknown keys are kept)");
					}
				} else {
					Files.copy(path, brokenCopy(path), StandardCopyOption.REPLACE_EXISTING);
					warnings.add("the old file could not be read and was kept as " + brokenCopy(path).getFileName());
				}
			}
			write(path, render(config, original, Set.of()));
			return null;
		} catch (IOException e) {
			return "could not write " + path + ": " + e;
		}
	}

	/** Where {@link #save} keeps a file it could not read. */
	static Path brokenCopy(Path path) {
		return path.resolveSibling(path.getFileName() + ".broken");
	}

	/** Writes the normalized file unless it already says exactly that. Failures only warn. */
	private static void writeIfChanged(Path path, String text, String oldText, List<String> warnings) {
		if (text.equals(oldText)) {
			return;
		}
		try {
			write(path, text);
		} catch (IOException e) {
			warnings.add("could not write " + path + ": " + e);
		}
	}

	private static void write(Path path, String text) throws IOException {
		Path dir = path.toAbsolutePath().getParent();
		Files.createDirectories(dir);
		// Write a temp file and move it over, so a crash mid-write never leaves half a config behind.
		Path tmp = Files.createTempFile(dir, FILE_NAME, ".tmp");
		try {
			Files.writeString(tmp, text, StandardCharsets.UTF_8);
			try {
				Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
			}
		} finally {
			Files.deleteIfExists(tmp);
		}
	}
}
