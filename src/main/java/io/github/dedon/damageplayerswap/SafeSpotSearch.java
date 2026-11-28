package io.github.dedon.damageplayerswap;

import java.util.ArrayList;
import java.util.List;

/**
 * Where to look for a free spot when a swap target is inside solid blocks (the two entities have
 * different sizes, or the partner was crawling through a one block gap). No Minecraft classes: this
 * only produces block offsets from the target block, in the order to try them; the game side checks
 * each spot for collisions and takes the first free one.
 *
 * <p>Order: the target block itself, then up to {@value #MAX_UP} blocks straight up (a fall of at most
 * that many blocks never hurts), then one block down, then the same heights in growing square rings up
 * to {@value #MAX_RING} blocks away, nearest first. Up before down, because "inside a block" mostly means
 * the head is in the ceiling's way or the feet are in a block, and going down is more often into stone.
 */
final class SafeSpotSearch {
	static final int MAX_UP = 2;
	static final int MAX_RING = 2;
	private static final int[] HEIGHTS = {0, 1, 2, -1};

	/** {dx, dy, dz} triples. */
	static final List<int[]> OFFSETS = build();

	private SafeSpotSearch() {
	}

	private static List<int[]> build() {
		List<int[]> result = new ArrayList<>();
		for (int ring = 0; ring <= MAX_RING; ring++) {
			for (int dy : HEIGHTS) {
				// Within a ring, the four straight neighbours before the diagonals.
				for (int manhattan = ring; manhattan <= 2 * ring; manhattan++) {
					for (int dx = -ring; dx <= ring; dx++) {
						for (int dz = -ring; dz <= ring; dz++) {
							if (Math.max(Math.abs(dx), Math.abs(dz)) == ring && Math.abs(dx) + Math.abs(dz) == manhattan) {
								result.add(new int[] {dx, dy, dz});
							}
						}
					}
				}
			}
		}
		return List.copyOf(result);
	}
}
