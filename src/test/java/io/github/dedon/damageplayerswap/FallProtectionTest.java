package io.github.dedon.damageplayerswap;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FallProtectionTest {
	@Test
	void fallHitIsCancelledOnceAndUsesTheProtectionUp() {
		FallProtection<String> p = new FallProtection<>();
		p.protect("a", 10);
		assertTrue(p.consumeFall("a"));
		assertFalse(p.consumeFall("a"));
		assertFalse(p.consumeFall("b"));
	}

	@Test
	void notClearedInTheTickOfTheSwap() {
		FallProtection<String> p = new FallProtection<>();
		p.protect("a", 10);
		p.update(10, k -> FallProtection.State.SETTLED);
		assertTrue(p.isProtected("a"), "on-ground state of the swap tick may be from before the teleport");
		p.update(11, k -> FallProtection.State.SETTLED);
		assertFalse(p.isProtected("a"));
	}

	@Test
	void staysWhileAirborne() {
		FallProtection<String> p = new FallProtection<>();
		p.protect("a", 10);
		for (long t = 11; t <= 10 + FallProtection.MAX_TICKS; t++) {
			p.update(t, k -> FallProtection.State.AIRBORNE);
		}
		assertTrue(p.isProtected("a"));
		p.update(11 + FallProtection.MAX_TICKS, k -> FallProtection.State.AIRBORNE);
		assertFalse(p.isProtected("a"), "protection must not last forever");
	}

	@Test
	void goneOrClockGoingBackDrops() {
		FallProtection<String> p = new FallProtection<>();
		p.protect("a", 10);
		p.protect("b", 10);
		p.update(10, k -> k.equals("a") ? FallProtection.State.GONE : FallProtection.State.AIRBORNE);
		assertFalse(p.isProtected("a"));
		assertTrue(p.isProtected("b"));
		p.update(5, k -> FallProtection.State.AIRBORNE);
		assertFalse(p.isProtected("b"));
		assertTrue(p.isEmpty());
	}
}
