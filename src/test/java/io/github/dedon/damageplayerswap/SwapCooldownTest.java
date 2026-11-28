package io.github.dedon.damageplayerswap;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SwapCooldownTest {
	@Test
	void readyUntilTheFirstSwap() {
		SwapCooldown<String> c = new SwapCooldown<>();
		assertTrue(c.isReady("a", 100, 20));
	}

	@Test
	void blocksForCooldownTicksThenAllows() {
		SwapCooldown<String> c = new SwapCooldown<>();
		c.markSwapped("a", 100);
		assertFalse(c.isReady("a", 100, 20));
		assertFalse(c.isReady("a", 119, 20));
		assertTrue(c.isReady("a", 120, 20));
	}

	@Test
	void isPerPlayer() {
		SwapCooldown<String> c = new SwapCooldown<>();
		c.markSwapped("a", 100);
		assertTrue(c.isReady("b", 101, 20));
	}

	@Test
	void zeroMeansNoCooldown() {
		SwapCooldown<String> c = new SwapCooldown<>();
		c.markSwapped("a", 100);
		assertTrue(c.isReady("a", 100, 0));
	}

	@Test
	void tickCounterGoingBackDoesNotBlock() {
		SwapCooldown<String> c = new SwapCooldown<>();
		c.markSwapped("a", 5000);
		assertTrue(c.isReady("a", 3, 20));
	}

	@Test
	void forgetAndClear() {
		SwapCooldown<String> c = new SwapCooldown<>();
		c.markSwapped("a", 100);
		c.markSwapped("b", 100);
		c.forget("a");
		assertTrue(c.isReady("a", 101, 20));
		assertFalse(c.isReady("b", 101, 20));
		c.clear();
		assertTrue(c.isReady("b", 101, 20));
		assertFalse(c.has("b"));
	}
}
