package io.github.dedon.damageplayerswap;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The default {@code #damageplayerswap:never_swap} entity type tag: the two vanilla bosses and the living
 * entities that are not creatures (armor stand, mannequin). All ids exist in 26.1 - 26.3; that they load
 * in the game is checked by a gametest.
 */
class NeverSwapTagTest {
	@Test
	void defaultTagHasBossesAndNonCreatures() throws Exception {
		List<String> values = new ArrayList<>();
		try (InputStream in = NeverSwapTagTest.class.getResourceAsStream("/data/damageplayerswap/tags/entity_type/never_swap.json")) {
			assertNotNull(in, "tag file missing");
			JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
			for (JsonElement e : root.getAsJsonArray("values")) {
				values.add(e.getAsString());
			}
		}
		for (String id : values) {
			assertTrue(IdFilter.isValidId(id), id);
		}
		assertEquals(values.size(), Set.copyOf(values).size(), "duplicates: " + values);
		assertEquals(Set.of("minecraft:ender_dragon", "minecraft:wither", "minecraft:armor_stand", "minecraft:mannequin"),
				Set.copyOf(values));
	}
}
