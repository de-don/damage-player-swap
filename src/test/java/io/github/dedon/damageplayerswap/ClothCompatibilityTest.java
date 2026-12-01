package io.github.dedon.damageplayerswap;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClothCompatibilityTest {
	@Test
	void anyClothWorksWhileMinecraftHasSetScreen() {
		assertTrue(ClothCompatibility.usable("26.1.154", true));
		assertTrue(ClothCompatibility.usable("25.0.1", true));
	}

	@Test
	void cloth26_1IsRefusedWithoutSetScreen() {
		// Minecraft 26.2 and 26.3: Cloth 26.1.154 would crash on Esc or Save.
		assertFalse(ClothCompatibility.usable("26.1.154", false));
		assertFalse(ClothCompatibility.usable("25.9.1", false));
	}

	@Test
	void clothBuiltFor26_2OrLaterIsAccepted() {
		assertTrue(ClothCompatibility.usable("26.2.1", false));
		assertTrue(ClothCompatibility.usable("26.3.170", false));
		assertTrue(ClothCompatibility.usable("27.0.1", false));
		assertTrue(ClothCompatibility.usable("26.2.1+build.3", false));
	}

	@Test
	void unknownVersionSchemesAreNotJudged() {
		assertTrue(ClothCompatibility.usable("${version}", false));
		assertTrue(ClothCompatibility.usable("26", false));
		assertTrue(ClothCompatibility.usable(null, false));
	}

	@Test
	void majorMinorParsing() {
		assertArrayEquals(new int[] {26, 1}, ClothCompatibility.majorMinor("26.1.154"));
		assertArrayEquals(new int[] {26, 2}, ClothCompatibility.majorMinor("26.2-beta.1"));
		assertNull(ClothCompatibility.majorMinor("v26.1"));
	}
}
