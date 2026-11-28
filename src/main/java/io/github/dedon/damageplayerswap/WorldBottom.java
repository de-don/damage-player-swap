package io.github.dedon.damageplayerswap;

/**
 * The "below the world" rule, without Minecraft classes. A damaged player whose feet are below the lowest
 * block height of their level ({@code Level.getMinY()}) is falling into the void: a swap would put the
 * partner (a player or a mob) there, so such a player is not swapped. The hit itself still happens as
 * usual; only the swap is skipped.
 */
final class WorldBottom {
	private WorldBottom() {
	}

	/** Whether feet at height {@code y} are below a level whose lowest block height is {@code minY}. */
	static boolean isBelow(double y, int minY) {
		return y < minY;
	}
}
