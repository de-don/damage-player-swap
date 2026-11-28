package io.github.dedon.damageplayerswap;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdFilterTest {
	@Test
	void normalizeCleansUp() {
		List<String> raw = Arrays.asList(" Drown", "#IS_FIRE", "minecraft:drown", null, "", "  ", "#", "mymod:Zap", "# minecraft:in_wall");
		assertEquals(List.of("minecraft:drown", "#minecraft:is_fire", "mymod:zap", "#minecraft:in_wall"), IdFilter.normalize(raw));
		assertEquals(List.of(), IdFilter.normalize(null));
	}

	@Test
	void parseSplitsIdsTagsAndMalformed() {
		IdFilter f = IdFilter.parse(List.of("minecraft:drown", "#minecraft:is_fire", "minecraft:bad id", "#:x"));
		assertEquals(Set.of("minecraft:drown"), f.ids());
		assertEquals(Set.of("minecraft:is_fire"), f.tags());
		assertEquals(List.of("minecraft:bad id (not a valid id)", "#:x (not a valid id)"), f.problems(id -> true, tag -> true));
	}

	@Test
	void validIdRules() {
		assertTrue(IdFilter.isValidId("minecraft:drown"));
		assertTrue(IdFilter.isValidId("my-mod.x:a/b_c"));
		assertFalse(IdFilter.isValidId("minecraft:"));
		assertFalse(IdFilter.isValidId(":drown"));
		assertFalse(IdFilter.isValidId("minecraft:Drown"));
		assertFalse(IdFilter.isValidId("mine/craft:drown"));
	}

	@Test
	void unknownIdsAndTagsAreReported() {
		IdFilter f = IdFilter.parse(List.of("minecraft:drown", "minecraft:drownn", "#minecraft:is_fire", "#mymod:nope"));
		List<String> problems = f.problems(id -> id.equals("minecraft:drown"), tag -> tag.equals("minecraft:is_fire"));
		assertEquals(List.of("minecraft:drownn (unknown id)", "#mymod:nope (unknown tag)"), problems);
	}

	@Test
	void matchesByIdOrTag() {
		IdFilter f = IdFilter.parse(List.of("minecraft:fall", "#damageplayerswap:ignored"));
		assertTrue(f.matches("minecraft:fall", tag -> false));
		assertTrue(f.matches("minecraft:drown", tag -> tag.equals("damageplayerswap:ignored")));
		assertFalse(f.matches("minecraft:arrow", tag -> false));
		assertFalse(IdFilter.EMPTY.matches("minecraft:fall", tag -> true));
	}
}
