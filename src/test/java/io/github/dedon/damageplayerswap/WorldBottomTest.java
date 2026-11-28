package io.github.dedon.damageplayerswap;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldBottomTest {
	@Test
	void belowTheLowestBlockHeightIsBelow() {
		assertTrue(WorldBottom.isBelow(-64.001, -64));
		assertTrue(WorldBottom.isBelow(-70, -64));
		assertTrue(WorldBottom.isBelow(-1, 0));
	}

	@Test
	void standingOnTheLowestBlockIsNotBelow() {
		// Feet exactly at the lowest block height (standing in the bottom block layer) or anywhere above.
		assertFalse(WorldBottom.isBelow(-64, -64));
		assertFalse(WorldBottom.isBelow(-63.5, -64));
		assertFalse(WorldBottom.isBelow(0, 0));
		assertFalse(WorldBottom.isBelow(320, -64));
	}
}
