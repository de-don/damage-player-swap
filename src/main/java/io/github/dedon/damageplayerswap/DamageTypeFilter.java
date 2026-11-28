package io.github.dedon.damageplayerswap;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Which kinds of damage don't cause a swap: {@link SwapConfig#ignoredDamageTypes()}, by default the tag
 * {@code #damageplayerswap:ignored}, which holds only the void ({@code minecraft:out_of_world}): falling out
 * of the world must not swap a partner into the void. Every other damage type swaps (lethal hits never do,
 * see {@link SwapService#onDamaged}). The matching rules live in {@link IdFilter}. Server thread only.
 */
final class DamageTypeFilter {
	private SwapConfig builtFor;
	private IdFilter filter = IdFilter.EMPTY;
	private Map<String, TagKey<DamageType>> tags = Map.of();

	/** Whether this hit must not cause a swap. */
	boolean ignores(DamageSource source, SwapConfig config) {
		rebuild(config);
		Holder<DamageType> type = source.typeHolder();
		String id = type.unwrapKey().map(key -> key.identifier().toString()).orElse("");
		return filter.matches(id, tag -> type.is(tags.get(tag)));
	}

	/** Entries of the config list that match nothing (typo, unknown damage type or tag), for a warning. */
	List<String> problems(SwapConfig config, RegistryAccess registries) {
		rebuild(config);
		Registry<DamageType> registry = registries.lookupOrThrow(Registries.DAMAGE_TYPE);
		return filter.problems(
				id -> registry.containsKey(Identifier.parse(id)),
				tag -> registry.get(tags.get(tag)).isPresent());
	}

	// TagKeys only name a tag; whether a damage type is in it is looked up live, so a datapack /reload
	// that changes the tag needs no rebuild here. Only a new config does.
	private void rebuild(SwapConfig config) {
		if (config == builtFor) {
			return;
		}
		builtFor = config;
		filter = IdFilter.parse(config.ignoredDamageTypes());
		Map<String, TagKey<DamageType>> keys = new HashMap<>();
		for (String tag : filter.tags()) {
			keys.put(tag, TagKey.create(Registries.DAMAGE_TYPE, Identifier.parse(tag)));
		}
		tags = keys;
	}
}
