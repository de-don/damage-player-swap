package io.github.dedon.damageplayerswap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigFileTest {
	@TempDir
	Path dir;

	private Path file() {
		return dir.resolve("config").resolve(ConfigFile.FILE_NAME);
	}

	private ConfigFile.Result loadText(String json) throws Exception {
		Files.createDirectories(file().getParent());
		Files.writeString(file(), json, StandardCharsets.UTF_8);
		return ConfigFile.load(file());
	}

	@Test
	void defaultsMatchTheDesign() {
		SwapConfig d = SwapConfig.DEFAULTS;
		assertTrue(d.enabled());
		assertEquals(List.of("#damageplayerswap:ignored"), d.ignoredDamageTypes());
		assertEquals(20, d.cooldownTicks());
		assertFalse(d.sameDimensionOnly());
		assertTrue(d.mobFallback());
		assertEquals(64, d.mobSearchRadius());
		assertFalse(d.safeMobSpotCheck(), "the mob's spot is not checked by default");
		assertTrue(d.keepFacing());
		assertTrue(d.chatMessages());
		assertFalse(d.chatBroadcast(), "by default only the swapped players are told");
		assertTrue(d.logging());
	}

	@Test
	void fileWithoutChatBroadcastGetsItAddedOff() throws Exception {
		// A config of mod 0.1.0 has no chatBroadcast key; the layout version stays 1.
		ConfigFile.Result result = loadText("{\"configVersion\": 1, \"chatMessages\": false}");
		assertNull(result.error());
		assertFalse(result.config().chatBroadcast());
		assertFalse(result.config().chatMessages());
		assertTrue(result.warnings().isEmpty(), result.warnings().toString());
		String text = Files.readString(file());
		assertTrue(text.contains("\"chatBroadcast\": false"), text);
		assertTrue(text.contains("\"_help_chatBroadcast\""), text);
		assertTrue(text.contains("\"configVersion\": 1"), text);
	}

	@Test
	void chatBroadcastIsReadOnItsOwn() throws Exception {
		ConfigFile.Result on = loadText("{\"chatBroadcast\": true}");
		assertTrue(on.config().chatBroadcast());
		assertTrue(on.config().chatMessages(), "chatMessages keeps its default");
		assertTrue(on.warnings().isEmpty(), on.warnings().toString());

		ConfigFile.Result wrong = loadText("{\"chatBroadcast\": \"yes\"}");
		assertFalse(wrong.config().chatBroadcast(), "a wrong type falls back to the default");
		assertEquals(1, wrong.warnings().size(), wrong.warnings().toString());
		assertTrue(wrong.warnings().get(0).startsWith("chatBroadcast:"), wrong.warnings().toString());
		assertTrue(Files.readString(file()).contains("\"chatBroadcast\": \"yes\""), "the owner's value is kept as written");
	}

	@Test
	void everyKeyOfTheFileIsAConfigKeyOfTheScreen() {
		java.util.Set<String> keys = new java.util.HashSet<>(ConfigFile.KEYS);
		keys.remove("configVersion");
		assertEquals(keys, new java.util.HashSet<>(ConfigScreenTexts.SETTINGS));
		assertEquals(ConfigScreenTexts.SETTINGS.size(), new java.util.HashSet<>(ConfigScreenTexts.SETTINGS).size());
	}

	@Test
	void theScreenShowsTheKeysInTheFilesOrder() {
		// Gson keeps the insertion order of a parsed object.
		com.google.gson.JsonObject rendered = com.google.gson.JsonParser
				.parseString(ConfigFile.render(SwapConfig.DEFAULTS)).getAsJsonObject();
		List<String> fileOrder = rendered.keySet().stream()
				.filter(k -> !k.startsWith("_") && !k.equals("configVersion"))
				.toList();
		assertEquals(fileOrder, ConfigScreenTexts.SETTINGS);
	}

	@Test
	void saveWarnsWhenItDowngradesANewerFile() throws Exception {
		Files.createDirectories(file().getParent());
		Files.writeString(file(), "{\"configVersion\": 7, \"futureKey\": true}");
		List<String> warnings = new java.util.ArrayList<>();
		assertNull(ConfigFile.save(file(), SwapConfig.DEFAULTS, warnings));
		assertEquals(1, warnings.size(), warnings.toString());
		assertTrue(warnings.get(0).startsWith("configVersion 7"), warnings.toString());
		String text = Files.readString(file());
		assertTrue(text.contains("\"configVersion\": 1") && text.contains("\"futureKey\": true"), text);
	}

	@Test
	void saveWarnsAboutABrokenFileAndNotAboutAGoodOne() throws Exception {
		Files.createDirectories(file().getParent());
		Files.writeString(file(), "{ broken");
		List<String> warnings = new java.util.ArrayList<>();
		assertNull(ConfigFile.save(file(), SwapConfig.DEFAULTS, warnings));
		assertEquals(1, warnings.size(), warnings.toString());
		assertTrue(warnings.get(0).contains(ConfigFile.brokenCopy(file()).getFileName().toString()), warnings.toString());

		warnings.clear();
		assertNull(ConfigFile.save(file(), SwapConfig.DEFAULTS, warnings));
		assertTrue(warnings.isEmpty(), warnings.toString());
	}

	@Test
	void theScreensValuesAreNormalizedAndClampedLikeTheFiles() {
		SwapConfig raw = new SwapConfig(true, List.of(" Fall ", "", "#is_fire", "minecraft:fall"), -5, false, true,
				100_000, false, true, true, false, true);
		SwapConfig clean = ConfigAccess.normalized(raw);
		assertEquals(List.of("minecraft:fall", "#minecraft:is_fire"), clean.ignoredDamageTypes());
		assertEquals(0, clean.cooldownTicks());
		assertEquals(SwapConfig.MAX_MOB_SEARCH_RADIUS, clean.mobSearchRadius());
		SwapConfig tooSmall = new SwapConfig(true, List.of(), 3, false, true, 0, false, true, true, false, true);
		assertEquals(SwapConfig.MIN_MOB_SEARCH_RADIUS, ConfigAccess.normalized(tooSmall).mobSearchRadius());
		assertEquals(3, ConfigAccess.normalized(tooSmall).cooldownTicks());
	}

	@Test
	void saveWritesEveryKeyAndKeepsTheOwnersExtras() throws Exception {
		Files.createDirectories(file().getParent());
		Files.writeString(file(), "{\"configVersion\": 1, \"_note\": \"mine\", \"futureKey\": 3, \"cooldownTicks\": \"x\"}");
		SwapConfig wanted = new SwapConfig(true, List.of("minecraft:fall"), 5, true, false, 10, true, false, false, true, true);
		assertNull(ConfigFile.save(file(), wanted));
		String text = Files.readString(file());
		assertTrue(text.contains("\"_note\": \"mine\"") && text.contains("\"futureKey\": 3"), text);
		assertTrue(text.contains("\"cooldownTicks\": 5"), "the screen's value replaces a wrongly typed one: " + text);
		ConfigFile.Result back = ConfigFile.load(file());
		assertEquals(wanted, back.config());
		assertFalse(Files.exists(ConfigFile.brokenCopy(file())));
	}

	@Test
	void saveOverABrokenFileKeepsACopyOfIt() throws Exception {
		Files.createDirectories(file().getParent());
		Files.writeString(file(), "{ broken");
		SwapConfig wanted = SwapConfig.DEFAULTS.withEnabled(false);
		assertNull(ConfigFile.save(file(), wanted));
		assertEquals("{ broken", Files.readString(ConfigFile.brokenCopy(file())));
		assertEquals(wanted, ConfigFile.load(file()).config());
	}

	@Test
	void saveCreatesAMissingFile() {
		assertNull(ConfigFile.save(file(), SwapConfig.DEFAULTS));
		assertEquals(SwapConfig.DEFAULTS, ConfigFile.load(file()).config());
	}

	@Test
	void missingFileGivesDefaultsAndIsCreated() throws Exception {
		ConfigFile.Result result = ConfigFile.load(file());
		assertNull(result.error());
		assertEquals(SwapConfig.DEFAULTS, result.config());
		assertTrue(result.warnings().isEmpty(), result.warnings().toString());
		assertTrue(Files.exists(file()));
		String text = Files.readString(file());
		assertTrue(text.contains("\"configVersion\": 1"), text);
		assertTrue(text.contains("\"#damageplayerswap:ignored\""), text);
	}

	@Test
	void fileWithoutSafeMobSpotCheckGetsItAddedOff() throws Exception {
		// A config written by an earlier build of 0.1 has no safeMobSpotCheck key.
		ConfigFile.Result result = loadText("{\"configVersion\": 1, \"mobFallback\": true}");
		assertNull(result.error());
		assertFalse(result.config().safeMobSpotCheck());
		assertTrue(result.warnings().isEmpty(), result.warnings().toString());
		assertTrue(Files.readString(file()).contains("\"safeMobSpotCheck\": false"));
	}

	@Test
	void writtenFileReadsBackUnchanged() throws Exception {
		ConfigFile.load(file());
		String first = Files.readString(file());
		ConfigFile.Result again = ConfigFile.load(file());
		assertEquals(SwapConfig.DEFAULTS, again.config());
		assertTrue(again.warnings().isEmpty(), again.warnings().toString());
		assertEquals(first, Files.readString(file()));
	}

	@Test
	void valuesAreReadAndRoundTrip() throws Exception {
		ConfigFile.Result result = loadText("""
				{"configVersion": 1, "enabled": false, "ignoredDamageTypes": ["minecraft:fall"], "cooldownTicks": 0,
				 "sameDimensionOnly": true, "mobFallback": false, "mobSearchRadius": 16, "safeMobSpotCheck": true, "keepFacing": false,
				 "chatMessages": false, "chatBroadcast": true, "logging": false}""");
		SwapConfig expected = new SwapConfig(false, List.of("minecraft:fall"), 0, true, false, 16, true, false, false, true, false);
		assertNull(result.error());
		assertEquals(expected, result.config());
		assertTrue(result.warnings().isEmpty(), result.warnings().toString());
		assertEquals(expected, ConfigFile.load(file()).config());
	}

	@Test
	void damageTypeListIsNormalizedAndWrittenBack() throws Exception {
		ConfigFile.Result result = loadText("{\"ignoredDamageTypes\": [\" Drown \", \"#minecraft:IS_FIRE\", \"drown\", \"\", \"# \"]}");
		assertEquals(List.of("minecraft:drown", "#minecraft:is_fire"), result.config().ignoredDamageTypes());
		assertTrue(Files.readString(file()).contains("\"minecraft:drown\""));
	}

	@Test
	void emptyListMeansNothingIsIgnoredButNullMeansDefault() throws Exception {
		assertEquals(List.of(), loadText("{\"ignoredDamageTypes\": []}").config().ignoredDamageTypes());
		assertEquals(SwapConfig.DEFAULT_IGNORED_DAMAGE_TYPES, loadText("{\"ignoredDamageTypes\": null}").config().ignoredDamageTypes());
	}

	@Test
	void outOfRangeValuesAreClampedWithAWarning() throws Exception {
		ConfigFile.Result result = loadText("{\"cooldownTicks\": -5, \"mobSearchRadius\": 100000}");
		assertEquals(0, result.config().cooldownTicks());
		assertEquals(SwapConfig.MAX_MOB_SEARCH_RADIUS, result.config().mobSearchRadius());
		assertEquals(2, result.warnings().size(), result.warnings().toString());
		assertEquals(SwapConfig.MIN_MOB_SEARCH_RADIUS, loadText("{\"mobSearchRadius\": 0}").config().mobSearchRadius());
	}

	@Test
	void aWrongKeyFallsBackAloneTheRestStillCounts() throws Exception {
		ConfigFile.Result result = loadText("""
				{"enabled": "yes", "cooldownTicks": 2.5, "ignoredDamageTypes": "minecraft:fall",
				 "keepFacing": false, "sameDimensionOnly": true}""");
		assertNull(result.error());
		SwapConfig c = result.config();
		assertTrue(c.enabled());
		assertEquals(SwapConfig.DEFAULT_COOLDOWN_TICKS, c.cooldownTicks());
		assertEquals(SwapConfig.DEFAULT_IGNORED_DAMAGE_TYPES, c.ignoredDamageTypes());
		assertFalse(c.keepFacing());
		assertTrue(c.sameDimensionOnly());
		assertEquals(3, result.warnings().size(), result.warnings().toString());
	}

	@Test
	void nonStringListEntriesAreDroppedWithAWarning() throws Exception {
		ConfigFile.Result result = loadText("{\"ignoredDamageTypes\": [\"minecraft:fall\", 5, null]}");
		assertEquals(List.of("minecraft:fall"), result.config().ignoredDamageTypes());
		assertEquals(2, result.warnings().size(), result.warnings().toString());
	}

	@Test
	void unknownKeysAreWarnedAboutCommentsAreNot() throws Exception {
		ConfigFile.Result result = loadText("{\"_note\": \"hi\", \"enabeld\": false}");
		assertEquals(1, result.warnings().size(), result.warnings().toString());
		assertTrue(result.warnings().get(0).startsWith("enabeld"));
		assertTrue(result.config().enabled());
	}

	@Test
	void brokenFileGivesDefaultsAnErrorAndIsLeftAlone() throws Exception {
		String broken = "{\"enabled\": false, \"cooldownTicks\": ";
		ConfigFile.Result result = loadText(broken);
		assertNotNull(result.error());
		assertEquals(SwapConfig.DEFAULTS, result.config());
		assertEquals(broken, Files.readString(file()), "the owner's file must not be overwritten");
	}

	@Test
	void nonObjectFileIsAnError() throws Exception {
		assertNotNull(loadText("[1, 2]").error());
		assertNotNull(loadText("").error());
		assertNotNull(loadText("true").error());
	}

	@Test
	void fileFromANewerVersionIsReadButNotRewritten() throws Exception {
		String newer = "{\"configVersion\": 99, \"cooldownTicks\": 5, \"someFutureKey\": 1}";
		ConfigFile.Result result = loadText(newer);
		assertNull(result.error());
		assertEquals(5, result.config().cooldownTicks());
		assertTrue(result.warnings().stream().anyMatch(w -> w.contains("newer")), result.warnings().toString());
		assertEquals(newer, Files.readString(file()));
	}

	@Test
	void missingKeysAreAddedToAnOlderFile() throws Exception {
		loadText("{\"cooldownTicks\": 7}");
		String text = Files.readString(file());
		assertTrue(text.contains("\"cooldownTicks\": 7"), text);
		assertTrue(text.contains("\"keepFacing\": true"), text);
		assertTrue(text.contains("\"configVersion\": 1"), text);
	}

	@Test
	void rewriteKeepsWhatTheOwnerWrote() throws Exception {
		ConfigFile.Result result = loadText("""
				{"_note": "my server", "enabeld": false, "cooldownTicks": "abc", "keepFacing": false}""");
		assertEquals(SwapConfig.DEFAULTS.cooldownTicks(), result.config().cooldownTicks());
		assertFalse(result.config().keepFacing());
		String text = Files.readString(file());
		assertTrue(text.contains("\"_note\": \"my server\""), text);
		assertTrue(text.contains("\"enabeld\": false"), text);
		assertTrue(text.contains("\"cooldownTicks\": \"abc\""), text);
		assertTrue(text.contains("\"_help_enabled\""), "missing keys are still added: " + text);
		// Stable: the second load writes the same text.
		ConfigFile.load(file());
		assertEquals(text, Files.readString(file()));
	}
}
