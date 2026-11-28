package io.github.dedon.damageplayerswap;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * Chooses who a damaged player swaps with. No Minecraft classes: the game side describes every online
 * player as a {@link Candidate}, so the rules are unit-tested with a seeded random.
 *
 * <p>Eligible: not the damaged player, alive, not a spectator, not in {@code excluded} (players already
 * swapped this tick), and in the same dimension when {@code sameDimensionOnly} is on. Each eligible
 * candidate is equally likely; the order of the input list only matters for reproducibility.
 */
final class PartnerPicker {
	/**
	 * One online player as the picker sees it.
	 *
	 * @param handle    what the caller gets back (the player object in game)
	 * @param id        unique id (the UUID as text in game)
	 * @param dimension dimension id, e.g. {@code minecraft:the_nether}
	 * @param alive     not dead or dying
	 * @param spectator in spectator mode
	 */
	record Candidate<T>(T handle, String id, String dimension, boolean alive, boolean spectator) {
		Candidate {
			Objects.requireNonNull(id);
			Objects.requireNonNull(dimension);
		}
	}

	private PartnerPicker() {
	}

	/** Everybody the player {@code selfId} in {@code selfDimension} could swap with, in input order. */
	static <T> List<Candidate<T>> eligible(String selfId, String selfDimension, List<Candidate<T>> candidates,
	                                       Set<String> excluded, boolean sameDimensionOnly) {
		List<Candidate<T>> result = new ArrayList<>();
		for (Candidate<T> c : candidates) {
			if (c.id().equals(selfId) || !c.alive() || c.spectator() || excluded.contains(c.id())) {
				continue;
			}
			if (sameDimensionOnly && !c.dimension().equals(selfDimension)) {
				continue;
			}
			result.add(c);
		}
		return result;
	}

	/** A uniformly random {@link #eligible} partner, or empty if there is none. */
	static <T> Optional<T> pick(String selfId, String selfDimension, List<Candidate<T>> candidates,
	                            Set<String> excluded, boolean sameDimensionOnly, RandomGenerator random) {
		List<Candidate<T>> pool = eligible(selfId, selfDimension, candidates, excluded, sameDimensionOnly);
		if (pool.isEmpty()) {
			return Optional.empty();
		}
		return Optional.of(pool.get(random.nextInt(pool.size())).handle());
	}
}
