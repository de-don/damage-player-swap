package io.github.dedon.damageplayerswap;

import io.github.dedon.damageplayerswap.PartnerPicker.Candidate;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PartnerPickerTest {
	private static final String OVERWORLD = "minecraft:overworld";
	private static final String NETHER = "minecraft:the_nether";

	private static Candidate<String> player(String id, String dim) {
		return new Candidate<>(id, id, dim, true, false);
	}

	@Test
	void neverPicksSelf() {
		List<Candidate<String>> all = List.of(player("me", OVERWORLD));
		assertEquals(Optional.empty(), PartnerPicker.pick("me", OVERWORLD, all, Set.of(), false, new Random(1)));
	}

	@Test
	void picksTheOnlyOtherPlayer() {
		List<Candidate<String>> all = List.of(player("me", OVERWORLD), player("you", OVERWORLD));
		assertEquals(Optional.of("you"), PartnerPicker.pick("me", OVERWORLD, all, Set.of(), false, new Random(1)));
	}

	@Test
	void skipsDeadSpectatorsAndExcluded() {
		List<Candidate<String>> all = List.of(
				player("me", OVERWORLD),
				new Candidate<>("dead", "dead", OVERWORLD, false, false),
				new Candidate<>("spec", "spec", OVERWORLD, true, true),
				player("busy", OVERWORLD),
				player("ok", OVERWORLD));
		List<Candidate<String>> eligible = PartnerPicker.eligible("me", OVERWORLD, all, Set.of("busy"), false);
		assertEquals(List.of("ok"), eligible.stream().map(Candidate::handle).toList());
	}

	@Test
	void otherDimensionsOnlyWhenAllowed() {
		List<Candidate<String>> all = List.of(player("me", OVERWORLD), player("nether", NETHER));
		assertEquals(Optional.of("nether"), PartnerPicker.pick("me", OVERWORLD, all, Set.of(), false, new Random(1)));
		assertEquals(Optional.empty(), PartnerPicker.pick("me", OVERWORLD, all, Set.of(), true, new Random(1)));
	}

	@Test
	void sameSeedSameChoice() {
		List<Candidate<String>> all = List.of(player("me", OVERWORLD), player("a", OVERWORLD),
				player("b", NETHER), player("c", OVERWORLD), player("d", OVERWORLD));
		for (long seed = 0; seed < 20; seed++) {
			assertEquals(PartnerPicker.pick("me", OVERWORLD, all, Set.of(), false, new Random(seed)),
					PartnerPicker.pick("me", OVERWORLD, all, Set.of(), false, new Random(seed)));
		}
	}

	@Test
	void everyEligiblePlayerGetsPickedRoughlyEvenly() {
		List<Candidate<String>> all = List.of(player("me", OVERWORLD), player("a", OVERWORLD),
				player("b", OVERWORLD), player("c", OVERWORLD));
		Random random = new Random(42);
		Map<String, Integer> counts = new HashMap<>();
		int rounds = 3000;
		for (int i = 0; i < rounds; i++) {
			counts.merge(PartnerPicker.pick("me", OVERWORLD, all, Set.of(), false, random).orElseThrow(), 1, Integer::sum);
		}
		assertEquals(Set.of("a", "b", "c"), counts.keySet());
		for (int count : counts.values()) {
			assertTrue(count > rounds / 3 - 150 && count < rounds / 3 + 150, counts.toString());
		}
	}
}
