package io.github.dedon.damageplayerswap;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DamageTypeTogglesTest {
	private static final String IGNORED_TAG = "#damageplayerswap:ignored";

	@Test
	void typesAreValidDistinctIdsWithoutTheVoid() {
		assertEquals(DamageTypeToggles.TYPES.size(), new HashSet<>(DamageTypeToggles.TYPES).size());
		for (String type : DamageTypeToggles.TYPES) {
			assertTrue(IdFilter.isValidId(type), type);
			assertEquals(List.of(type), IdFilter.normalize(List.of(type)), type + " is not normalized");
		}
		assertFalse(DamageTypeToggles.TYPES.contains(DamageTypeToggles.VOID));
		assertEquals(DamageTypeToggles.VOID, DamageTypeToggles.shown().getLast());
		assertEquals(DamageTypeToggles.TYPES.size() + 1, DamageTypeToggles.shown().size());
		assertEquals("out_of_world", DamageTypeToggles.path(DamageTypeToggles.VOID));
	}

	@Test
	void defaultsSwitchEverythingOn() {
		Map<String, Boolean> states = DamageTypeToggles.swapStates(SwapConfig.DEFAULT_IGNORED_DAMAGE_TYPES);
		assertEquals(DamageTypeToggles.TYPES, List.copyOf(states.keySet()));
		assertTrue(states.values().stream().allMatch(on -> on));
		assertEquals(List.of(IGNORED_TAG), DamageTypeToggles.otherEntries(SwapConfig.DEFAULT_IGNORED_DAMAGE_TYPES));
	}

	@Test
	void emptyListSwitchesEverythingOnAndStaysEmpty() {
		Map<String, Boolean> states = DamageTypeToggles.swapStates(List.of());
		assertTrue(states.values().stream().allMatch(on -> on));
		assertEquals(List.of(), DamageTypeToggles.otherEntries(List.of()));
		assertEquals(List.of(), DamageTypeToggles.apply(List.of(), states));
	}

	@Test
	void listedIdsAreOffWhateverTheirSpelling() {
		Map<String, Boolean> states = DamageTypeToggles.swapStates(List.of(" FALL ", "minecraft:Drown", "lava", "lava"));
		assertFalse(states.get("minecraft:fall"));
		assertFalse(states.get("minecraft:drown"));
		assertFalse(states.get("minecraft:lava"));
		assertTrue(states.get("minecraft:cactus"));
	}

	@Test
	void roundTripLoadClickSave() {
		List<String> file = List.of(IGNORED_TAG, "minecraft:fall", "#minecraft:is_fire", "othermod:acid", "cactus");
		Map<String, Boolean> states = new LinkedHashMap<>(DamageTypeToggles.swapStates(file));
		// Untouched: the same list back.
		assertEquals(List.of(IGNORED_TAG, "minecraft:fall", "#minecraft:is_fire", "othermod:acid", "minecraft:cactus"),
				DamageTypeToggles.apply(file, states));

		states.put("minecraft:fall", true); // fall swaps again
		states.put("minecraft:drown", false); // drowning no longer swaps
		states.put("minecraft:freeze", false);
		List<String> saved = DamageTypeToggles.apply(file, states);
		assertEquals(List.of(IGNORED_TAG, "#minecraft:is_fire", "othermod:acid", "minecraft:cactus",
				"minecraft:drown", "minecraft:freeze"), saved);

		// Loading the saved list shows the clicked states; saving it again changes nothing.
		Map<String, Boolean> reloaded = DamageTypeToggles.swapStates(saved);
		assertEquals(states, reloaded);
		assertEquals(saved, DamageTypeToggles.apply(saved, reloaded));
	}

	@Test
	void unknownEntriesTagsAndTheVoidAreKept() {
		List<String> file = List.of("#minecraft:is_fire", "minecraft:out_of_world", "Bad Id!", "othermod:acid", IGNORED_TAG);
		assertEquals(IdFilter.normalize(file), DamageTypeToggles.otherEntries(file));
		Map<String, Boolean> allOn = DamageTypeToggles.swapStates(file);
		assertEquals(IdFilter.normalize(file), DamageTypeToggles.apply(file, allOn));
		// Even a request to "switch" the void or an unknown id does nothing.
		Map<String, Boolean> bogus = new LinkedHashMap<>(allOn);
		bogus.put(DamageTypeToggles.VOID, true);
		bogus.put("othermod:acid", true);
		assertEquals(IdFilter.normalize(file), DamageTypeToggles.apply(file, bogus));
	}

	@Test
	void theIgnoredTagSurvivesEverySwitchState() {
		Map<String, Boolean> allOff = new LinkedHashMap<>();
		DamageTypeToggles.TYPES.forEach(type -> allOff.put(type, false));
		List<String> saved = DamageTypeToggles.apply(List.of(IGNORED_TAG), allOff);
		assertEquals(IGNORED_TAG, saved.getFirst());
		assertEquals(DamageTypeToggles.TYPES, saved.subList(1, saved.size()));

		Map<String, Boolean> allOn = new LinkedHashMap<>();
		DamageTypeToggles.TYPES.forEach(type -> allOn.put(type, true));
		assertEquals(List.of(IGNORED_TAG), DamageTypeToggles.apply(saved, allOn));
	}

	@Test
	void duplicatesAreSavedOnce() {
		List<String> file = List.of("fall", "minecraft:fall", "FALL", IGNORED_TAG, "#DamagePlayerSwap:Ignored");
		Map<String, Boolean> states = DamageTypeToggles.swapStates(file);
		assertEquals(List.of("minecraft:fall", IGNORED_TAG), DamageTypeToggles.apply(file, states));
		Map<String, Boolean> fallOn = new LinkedHashMap<>(states);
		fallOn.put("minecraft:fall", true);
		assertEquals(List.of(IGNORED_TAG), DamageTypeToggles.apply(file, fallOn));
	}

	@Test
	void aTagCoveringASwitchedTypeDoesNotBreakSaving() {
		// #minecraft:is_fire holds in_fire, on_fire, lava, ...: the switches show only their own ids.
		List<String> file = List.of("#minecraft:is_fire", "minecraft:lava");
		Map<String, Boolean> states = new LinkedHashMap<>(DamageTypeToggles.swapStates(file));
		assertTrue(states.get("minecraft:in_fire"));
		assertFalse(states.get("minecraft:lava"));
		states.put("minecraft:lava", true);
		states.put("minecraft:in_fire", false);
		assertEquals(List.of("#minecraft:is_fire", "minecraft:in_fire"), DamageTypeToggles.apply(file, states));
	}

	@Test
	void aMissingSwitchKeepsItsState() {
		assertEquals(List.of("minecraft:fall"), DamageTypeToggles.apply(List.of("fall"), Map.of()));
		assertEquals(List.of(), DamageTypeToggles.apply(null, Map.of()));
	}

	@Test
	void coveringTagsAreTheTagsOtherThanTheModsOwn() {
		assertEquals(List.of(), DamageTypeToggles.coveringTags(SwapConfig.DEFAULT_IGNORED_DAMAGE_TYPES));
		assertEquals(List.of("#minecraft:is_fire"), DamageTypeToggles.coveringTags(
				List.of("#damageplayerswap:ignored", "#MINECRAFT:is_fire", "fall", "other:thing")));
		assertEquals(List.of(), DamageTypeToggles.coveringTags(null));
	}
}
