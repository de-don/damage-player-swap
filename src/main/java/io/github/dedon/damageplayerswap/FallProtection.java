package io.github.dedon.damageplayerswap;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * "No fall damage from the swap": a swapped player may land where the partner was flying, gliding or
 * jumping, and then falls. Such a player is protected from the next fall damage until they are settled
 * again (on the ground, in water, climbing, ...). No Minecraft classes, so it is unit-tested. Server
 * thread only.
 *
 * @param <K> the player key (a UUID in game)
 */
final class FallProtection<K> {
	/**
	 * Upper bound in ticks (30 s). A fall from the build limit to the bottom of the world takes well under
	 * 10 s; the bound only makes sure a protection that is never cleared (odd mod states) does not last.
	 */
	static final int MAX_TICKS = 600;

	/** What the game says about a protected player at the end of a tick. */
	enum State {
		/** Gone (left, removed, dead): drop the protection. */
		GONE,
		/** On the ground, in water/lava, climbing, riding, flying in creative...: the fall is over. */
		SETTLED,
		/** Still in the air. */
		AIRBORNE
	}

	private final Map<K, Long> since = new HashMap<>();

	/** {@code key} was swapped at tick {@code now}. */
	void protect(K key, long now) {
		since.put(key, now);
	}

	boolean isProtected(K key) {
		return since.containsKey(key);
	}

	/**
	 * Takes a fall damage hit: returns true (cancel the hit) if {@code key} was protected. The landing
	 * that hurts ends the fall, so the protection is used up.
	 */
	boolean consumeFall(K key) {
		return since.remove(key) != null;
	}

	/**
	 * End of tick {@code now}: drops protections of players who are settled or gone. Not in the tick of
	 * the swap itself: the "on ground" state then may still describe the spot before the teleport.
	 */
	void update(long now, Function<K, State> state) {
		since.entrySet().removeIf(e -> {
			long start = e.getValue();
			// now < start: the tick counter went back (another world loaded); drop it.
			if (now < start || now - start > MAX_TICKS) {
				return true;
			}
			State s = state.apply(e.getKey());
			return s == State.GONE || (s == State.SETTLED && now > start);
		});
	}

	void forget(K key) {
		since.remove(key);
	}

	void clear() {
		since.clear();
	}

	boolean isEmpty() {
		return since.isEmpty();
	}
}
