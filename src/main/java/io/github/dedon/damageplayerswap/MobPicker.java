package io.github.dedon.damageplayerswap;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * Chooses the mob for the mob fallback (a damaged player with no eligible player partner swaps with a
 * random living non-player entity nearby). No Minecraft classes: the game side describes every living
 * non-player entity around the player in the player's own level as a {@link Candidate}, so the rules are
 * unit-tested with a seeded random.
 *
 * <p>Eligible: alive, not of an entity type in {@code #damageplayerswap:never_swap}, not riding together
 * with the damaged player (its own horse, a passenger on it: a swap would only dismount them), not in
 * {@code excluded} (entities already swapped this tick), and at most {@code radius} blocks away (a sphere,
 * measured between the positions). Each eligible candidate is equally likely.
 */
final class MobPicker {
	/**
	 * One entity as the picker sees it.
	 *
	 * @param handle           what the caller gets back (the entity in game)
	 * @param id               unique id (the UUID as text in game)
	 * @param distanceSq       squared distance to the damaged player, in blocks
	 * @param alive            alive (not dead, dying or removed)
	 * @param neverSwap        its entity type is in {@code #damageplayerswap:never_swap}
	 * @param ridingWithPlayer in the same vehicle stack as the damaged player
	 */
	record Candidate<T>(T handle, String id, double distanceSq, boolean alive, boolean neverSwap,
	                    boolean ridingWithPlayer) {
		Candidate {
			Objects.requireNonNull(id);
		}
	}

	private MobPicker() {
	}

	/** Every candidate the damaged player could swap with, in input order. */
	static <T> List<Candidate<T>> eligible(List<Candidate<T>> candidates, Set<String> excluded, int radius) {
		double maxSq = (double) radius * radius;
		List<Candidate<T>> result = new ArrayList<>();
		for (Candidate<T> c : candidates) {
			if (!c.alive() || c.neverSwap() || c.ridingWithPlayer() || excluded.contains(c.id())) {
				continue;
			}
			// NaN (should not happen) fails the comparison and is skipped.
			if (!(c.distanceSq() <= maxSq)) {
				continue;
			}
			result.add(c);
		}
		return result;
	}

	/** A uniformly random {@link #eligible} entity, or empty if there is none. */
	static <T> Optional<T> pick(List<Candidate<T>> candidates, Set<String> excluded, int radius, RandomGenerator random) {
		return inRandomOrder(candidates, excluded, radius, 1, random).stream().findFirst();
	}

	/**
	 * Up to {@code limit} {@link #eligible} entities in a uniformly random order, without repeats: the game
	 * side tries them one after another until a swap with one of them is safe for the player. The first one
	 * is drawn exactly like {@link #pick}.
	 */
	static <T> List<T> inRandomOrder(List<Candidate<T>> candidates, Set<String> excluded, int radius, int limit,
	                                 RandomGenerator random) {
		List<Candidate<T>> pool = eligible(candidates, excluded, radius);
		List<T> result = new ArrayList<>();
		while (!pool.isEmpty() && result.size() < limit) {
			result.add(pool.remove(random.nextInt(pool.size())).handle());
		}
		return result;
	}
}
