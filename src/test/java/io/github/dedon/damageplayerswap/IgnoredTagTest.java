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

/** The default tag file holds exactly the repeating/administrative damage types named in the design. */
class IgnoredTagTest {
	@Test
	void defaultTagHasTheDesignedEntries() throws Exception {
		List<String> values = new ArrayList<>();
		try (InputStream in = IgnoredTagTest.class.getResourceAsStream("/data/damageplayerswap/tags/damage_type/ignored.json")) {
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
		assertEquals(Set.of("minecraft:drown", "minecraft:starve", "minecraft:freeze", "minecraft:in_wall",
				"minecraft:cramming", "minecraft:out_of_world", "minecraft:outside_border", "minecraft:generic_kill",
				"minecraft:on_fire", "minecraft:wither", "minecraft:dry_out"), Set.copyOf(values));
	}
}
