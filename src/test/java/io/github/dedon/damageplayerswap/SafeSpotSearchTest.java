package io.github.dedon.damageplayerswap;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SafeSpotSearchTest {
	private static final List<int[]> OFFSETS = SafeSpotSearch.OFFSETS;

	@Test
	void startsAtTheTargetThenGoesUp() {
		assertArrayEquals(new int[] {0, 0, 0}, OFFSETS.get(0));
		assertArrayEquals(new int[] {0, 1, 0}, OFFSETS.get(1));
		assertArrayEquals(new int[] {0, 2, 0}, OFFSETS.get(2));
		assertArrayEquals(new int[] {0, -1, 0}, OFFSETS.get(3));
	}

	@Test
	void coversTheWholeBoxOnceEach() {
		int side = 2 * SafeSpotSearch.MAX_RING + 1;
		assertEquals(side * side * 4, OFFSETS.size());
		Set<String> seen = new HashSet<>();
		for (int[] o : OFFSETS) {
			assertTrue(seen.add(Arrays.toString(o)), "duplicate " + Arrays.toString(o));
			assertTrue(Math.abs(o[0]) <= SafeSpotSearch.MAX_RING && Math.abs(o[2]) <= SafeSpotSearch.MAX_RING);
			assertTrue(o[1] >= -1 && o[1] <= SafeSpotSearch.MAX_UP);
		}
	}

	@Test
	void nearerRingsAndStraightNeighboursFirst() {
		int lastRing = 0;
		for (int[] o : OFFSETS) {
			int ring = Math.max(Math.abs(o[0]), Math.abs(o[2]));
			assertTrue(ring >= lastRing, "ring order");
			lastRing = ring;
		}
		// First entry of ring 1 is a straight neighbour, not a diagonal.
		int[] firstOfRing1 = OFFSETS.stream().filter(o -> Math.max(Math.abs(o[0]), Math.abs(o[2])) == 1).findFirst().orElseThrow();
		assertEquals(1, Math.abs(firstOfRing1[0]) + Math.abs(firstOfRing1[2]));
		assertEquals(0, firstOfRing1[1]);
	}
}
