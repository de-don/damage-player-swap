package io.github.dedon.damageplayerswap;

import io.github.dedon.damageplayerswap.MobPicker.Candidate;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MobPickerTest {
	private static Candidate<String> mob(String id, double distance) {
		return new Candidate<>(id, id, distance * distance, true, false, false);
	}

	@Test
	void nobodyAroundMeansNoMob() {
		assertEquals(Optional.empty(), MobPicker.pick(List.<Candidate<String>>of(), Set.of(), 64, new Random(1)));
	}

	@Test
	void picksTheOnlyMob() {
		assertEquals(Optional.of("cow"), MobPicker.pick(List.of(mob("cow", 3)), Set.of(), 64, new Random(1)));
	}

	@Test
	void radiusIsASphereAndInclusive() {
		List<Candidate<String>> all = List.of(mob("edge", 10), mob("outside", 10.01));
		assertEquals(List.of("edge"), ids(MobPicker.eligible(all, Set.of(), 10)));
		// A box corner (10, 10, 10) is inside the search box but outside the sphere.
		Candidate<String> corner = new Candidate<>("corner", "corner", 300, true, false, false);
		assertTrue(MobPicker.eligible(List.of(corner), Set.of(), 10).isEmpty());
	}

	@Test
	void skipsDeadNeverSwapRidingTogetherAndExcluded() {
		List<Candidate<String>> all = List.of(
				new Candidate<>("dead", "dead", 1, false, false, false),
				new Candidate<>("wither", "wither", 1, true, true, false),
				new Candidate<>("myHorse", "myHorse", 0, true, false, true),
				mob("swappedThisTick", 1),
				mob("zombie", 5));
		assertEquals(List.of("zombie"), ids(MobPicker.eligible(all, Set.of("swappedThisTick"), 64)));
		assertEquals(Optional.of("zombie"), MobPicker.pick(all, Set.of("swappedThisTick"), 64, new Random(3)));
	}

	@Test
	void onlyIneligibleMobsMeansEmpty() {
		List<Candidate<String>> all = List.of(
				new Candidate<>("dragon", "dragon", 1, true, true, false),
				mob("far", 100));
		assertEquals(Optional.empty(), MobPicker.pick(all, Set.of(), 64, new Random(1)));
	}

	@Test
	void notANumberDistanceIsSkipped() {
		Candidate<String> odd = new Candidate<>("odd", "odd", Double.NaN, true, false, false);
		assertTrue(MobPicker.eligible(List.of(odd), Set.of(), 256).isEmpty());
	}

	@Test
	void largestRadius() {
		assertEquals(List.of("m"), ids(MobPicker.eligible(List.of(mob("m", 255.9)), Set.of(), SwapConfig.MAX_MOB_SEARCH_RADIUS)));
	}

	@Test
	void sameSeedSamePick() {
		List<Candidate<String>> all = List.of(mob("a", 1), mob("b", 2), mob("c", 3), mob("d", 4));
		assertEquals(MobPicker.pick(all, Set.of(), 64, new Random(42)), MobPicker.pick(all, Set.of(), 64, new Random(42)));
	}

	@Test
	void everyEligibleMobIsPickedAboutEquallyOften() {
		List<Candidate<String>> all = new ArrayList<>(List.of(mob("a", 1), mob("b", 20), mob("c", 60)));
		all.add(new Candidate<>("boss", "boss", 4, true, true, false));
		Map<String, Integer> counts = new HashMap<>();
		Random random = new Random(7);
		int rounds = 30_000;
		for (int i = 0; i < rounds; i++) {
			counts.merge(MobPicker.pick(all, Set.of(), 64, random).orElseThrow(), 1, Integer::sum);
		}
		assertEquals(Set.of("a", "b", "c"), counts.keySet(), "the boss was picked or a mob never was");
		for (int n : counts.values()) {
			// Expected 10 000 each; nearer mobs are not preferred.
			assertTrue(Math.abs(n - rounds / 3) < 600, "uneven: " + counts);
		}
	}

	@Test
	void randomOrderHasEveryEligibleMobOnceUpToTheLimit() {
		List<Candidate<String>> all = List.of(mob("a", 1), mob("b", 2), new Candidate<>("boss", "boss", 1, true, true, false),
				mob("c", 3), mob("d", 4));
		List<String> order = MobPicker.inRandomOrder(all, Set.of("d"), 64, 10, new Random(5));
		assertEquals(Set.of("a", "b", "c"), Set.copyOf(order));
		assertEquals(3, order.size(), "a mob came twice: " + order);
		assertEquals(2, MobPicker.inRandomOrder(all, Set.of(), 64, 2, new Random(5)).size());
		assertTrue(MobPicker.inRandomOrder(all, Set.of(), 64, 0, new Random(5)).isEmpty());
	}

	@Test
	void randomOrderStartsWithWhatPickWouldPick() {
		List<Candidate<String>> all = List.of(mob("a", 1), mob("b", 2), mob("c", 3), mob("d", 4));
		for (int seed = 0; seed < 20; seed++) {
			assertEquals(MobPicker.pick(all, Set.of(), 64, new Random(seed)).orElseThrow(),
					MobPicker.inRandomOrder(all, Set.of(), 64, 4, new Random(seed)).get(0));
		}
	}

	@Test
	void everyMobIsAboutEquallyOftenSecond() {
		List<Candidate<String>> all = List.of(mob("a", 1), mob("b", 2), mob("c", 3));
		Map<String, Integer> counts = new HashMap<>();
		Random random = new Random(11);
		int rounds = 30_000;
		for (int i = 0; i < rounds; i++) {
			counts.merge(MobPicker.inRandomOrder(all, Set.of(), 64, 3, random).get(1), 1, Integer::sum);
		}
		for (int n : counts.values()) {
			assertTrue(Math.abs(n - rounds / 3) < 600, "uneven: " + counts);
		}
	}

	private static List<String> ids(List<Candidate<String>> list) {
		return list.stream().map(Candidate::id).toList();
	}
}
