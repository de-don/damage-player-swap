package io.github.dedon.damageplayerswap;

import java.util.HashMap;
import java.util.Map;

/**
 * Per-player cooldown: the minimum number of ticks between two swaps caused by the same player.
 * Only the player whose hit caused a swap is put on cooldown, not the partner. A cooldown of 0 turns
 * it off. No Minecraft classes, so it is unit-tested. Server thread only.
 *
 * @param <K> the player key (a UUID in game)
 */
final class SwapCooldown<K> {
	private final Map<K, Long> lastSwapTick = new HashMap<>();

	/** Whether {@code key} may cause a swap at tick {@code now}. */
	boolean isReady(K key, long now, int cooldownTicks) {
		if (cooldownTicks <= 0) {
			return true;
		}
		Long last = lastSwapTick.get(key);
		// now < last: the tick counter went back (another world was loaded in single player); don't block.
		return last == null || now < last || now - last >= cooldownTicks;
	}

	/** Records that {@code key} caused a swap at tick {@code now}. */
	void markSwapped(K key, long now) {
		lastSwapTick.put(key, now);
	}

	/** Forgets one player (they left). */
	void forget(K key) {
		lastSwapTick.remove(key);
	}

	void clear() {
		lastSwapTick.clear();
	}

	boolean has(K key) {
		return lastSwapTick.containsKey(key);
	}
}
