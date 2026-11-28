package io.github.dedon.damageplayerswap;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

/**
 * Swaps the places of two entities, both within the same call (so in the same tick): each goes to where
 * the other stood, dimension included. Then: fall distance and velocity reset, nobody keeps riding or
 * carrying anything, and each keeps its own view direction ({@code keepFacing}) or takes the other's.
 *
 * <p>No damage may come from the swap itself: the target is where the other one stood, but the two
 * may differ in size (or the other was crawling through a gap), so if the target would put this entity
 * inside blocks, the nearest free spot from {@link SafeSpotSearch} is used instead.
 */
final class EntitySwapper {
	/** Where an entity was right before the swap. */
	private record Spot(ServerLevel level, Vec3 pos, float yRot, float xRot) {
		static Spot of(Entity e) {
			return new Spot((ServerLevel) e.level(), e.position(), e.getYRot(), e.getXRot());
		}
	}

	private EntitySwapper() {
	}

	/** Swaps {@code a} and {@code b}. Returns false (and leaves both where they were) if a teleport failed. */
	static boolean swap(Entity a, Entity b, boolean keepFacing) {
		Spot spotA = Spot.of(a);
		Spot spotB = Spot.of(b);

		// A vehicle or passenger would be dragged along (or left behind) and break the swap.
		dismount(a);
		dismount(b);

		Vec3 targetA = safeSpot(a, spotB.level(), spotB.pos());
		Vec3 targetB = safeSpot(b, spotA.level(), spotA.pos());

		if (!moveTo(a, spotB.level(), targetA, keepFacing ? spotA : spotB)) {
			return false;
		}
		if (!moveTo(b, spotA.level(), targetB, keepFacing ? spotB : spotA)) {
			// Half a swap is worse than none: put a back.
			moveTo(a, spotA.level(), spotA.pos(), spotA);
			return false;
		}
		return true;
	}

	private static void dismount(Entity e) {
		e.stopRiding();
		e.ejectPassengers();
	}

	private static boolean moveTo(Entity e, ServerLevel level, Vec3 pos, Spot facing) {
		// No relative flags: absolute position and rotation, and the velocity sent to the client is zero.
		// The last argument resets a spectating player's camera to themselves, like /tp does.
		if (!e.teleportTo(level, pos.x, pos.y, pos.z, Set.of(), facing.yRot(), facing.xRot(), true)) {
			return false;
		}
		e.resetFallDistance();
		e.setDeltaMovement(Vec3.ZERO);
		e.hurtMarked = true; // send the zero velocity to the client too
		return true;
	}

	/**
	 * {@code target} if {@code e} fits there standing, else the nearest spot where it fits standing.
	 * Players can also crawl: if no standing spot is near but the target fits a crawling player (the
	 * partner was crawling there), the player is put there crawling. Last resort: the target as is.
	 */
	static Vec3 safeSpot(Entity e, ServerLevel level, Vec3 target) {
		EntityDimensions standing = e.getDimensions(e instanceof Player ? Pose.STANDING : e.getPose());
		Vec3 spot = search(e, level, target, standing);
		if (spot != null) {
			return spot;
		}
		if (e instanceof Player) {
			EntityDimensions crawling = e.getDimensions(Pose.SWIMMING);
			spot = search(e, level, target, crawling);
			if (spot != null) {
				// Crawl right away: the pose would only be fixed at the end of the next tick, and until
				// then the standing head would be inside the block above (suffocation damage).
				e.setPose(Pose.SWIMMING);
				return spot;
			}
		}
		DamagePlayerSwap.LOGGER.warn("No free spot found for {} near {}; using the target as is", e.getName().getString(), target);
		return target;
	}

	private static Vec3 search(Entity e, ServerLevel level, Vec3 target, EntityDimensions dims) {
		if (fits(e, level, target, dims)) {
			return target;
		}
		BlockPos base = BlockPos.containing(target);
		for (int[] o : SafeSpotSearch.OFFSETS) {
			Vec3 spot = new Vec3(base.getX() + 0.5 + o[0], base.getY() + o[1], base.getZ() + 0.5 + o[2]);
			if (fits(e, level, spot, dims)) {
				return spot;
			}
		}
		return null;
	}

	private static boolean fits(Entity e, ServerLevel level, Vec3 pos, EntityDimensions dims) {
		// Blocks, the world border and hard entities (boats, shulkers); not other players or mobs.
		return level.noCollision(e, dims.makeBoundingBox(pos));
	}
}
