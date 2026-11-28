package io.github.dedon.damageplayerswap;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Set;

/**
 * Swaps the places of two entities, both within the same call (so in the same tick): each goes to where
 * the other stood, dimension included. Then: fall distance and velocity reset, nobody keeps riding or
 * carrying anything, and each keeps its own view direction ({@code keepFacing}) or takes the other's.
 *
 * <p>No damage may come from the swap itself: the target is where the other one stood, but the two
 * may differ in size (or the other was crouching or crawling through a gap), so the pose is adapted, and
 * if the target would put this entity inside blocks in any pose, the nearest free spot from
 * {@link SafeSpotSearch} is used instead. Fall damage after landing is handled by {@link SwapService}.
 */
final class EntitySwapper {
	/** Where an entity was right before the swap. */
	private record Spot(ServerLevel level, Vec3 pos, float yRot, float xRot) {
		static Spot of(Entity e) {
			return new Spot((ServerLevel) e.level(), e.position(), e.getYRot(), e.getXRot());
		}
	}

	/** Where an entity goes, and the pose it must take there (null: leave the pose to vanilla). */
	private record Target(Vec3 pos, Pose pose) {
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

		Target targetA = safeSpot(a, spotB.level(), spotB.pos());
		Target targetB = safeSpot(b, spotA.level(), spotA.pos());

		if (!moveTo(a, spotB.level(), targetA.pos(), keepFacing ? spotA : spotB)) {
			return false;
		}
		if (!moveTo(b, spotA.level(), targetB.pos(), keepFacing ? spotB : spotA)) {
			// Half a swap is worse than none: put a back. Nothing else was changed yet (poses are set only
			// below); only the dismount stays, which is harmless.
			moveTo(a, spotA.level(), spotA.pos(), spotA);
			return false;
		}
		settle(a, targetA);
		settle(b, targetB);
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
		VelocitySync.mark(e); // send the zero velocity to the client too
		return true;
	}

	/** After both teleports went through: the pose the target needs, and an "on ground" that fits the new spot. */
	private static void settle(Entity e, Target target) {
		if (target.pose() != null) {
			// Crouch/crawl right away: vanilla would fix the pose only in the next tick, and until then the
			// standing head would be inside the block above (suffocation damage).
			e.setPose(target.pose());
		}
		// The server's onGround still describes the old spot, and the client's movement packets are ignored
		// until it confirms the teleport. Fall protection (SwapService) ends when the player is on the
		// ground, so it must not see a stale "true" while the player hangs in the air.
		e.setOnGround(!e.level().noCollision(e, e.getBoundingBox().move(0, -0.05, 0)));
	}

	/**
	 * Where {@code e} goes when the other one stood at {@code target}. First the target itself, standing,
	 * then (players only) crouching, then crawling: the partner stood, crouched or crawled exactly there.
	 * Only if the target is inside blocks in every pose (the two differ in size), the nearest free spot
	 * from {@link SafeSpotSearch} that has no lava, fire or other harmful block in or under it. Last resort:
	 * the target as is.
	 */
	static Target safeSpot(Entity e, ServerLevel level, Vec3 target) {
		List<Pose> poses = e instanceof Player ? PLAYER_POSES : List.of(e.getPose());
		for (Pose pose : poses) {
			if (fits(e, level, target, e.getDimensions(pose))) {
				return new Target(target, poseToSet(e, pose));
			}
		}
		BlockPos base = BlockPos.containing(target);
		for (Pose pose : poses) {
			EntityDimensions dims = e.getDimensions(pose);
			for (int[] o : SafeSpotSearch.OFFSETS) {
				Vec3 spot = new Vec3(base.getX() + 0.5 + o[0], base.getY() + o[1], base.getZ() + 0.5 + o[2]);
				if (fits(e, level, spot, dims) && !harmful(level, dims.makeBoundingBox(spot))) {
					return new Target(spot, poseToSet(e, pose));
				}
			}
		}
		DamagePlayerSwap.LOGGER.warn("No free spot found for {} near {}; using the target as is", e.getName().getString(), target);
		return new Target(target, null);
	}

	private static final List<Pose> PLAYER_POSES = List.of(Pose.STANDING, Pose.CROUCHING, Pose.SWIMMING);

	private static Pose poseToSet(Entity e, Pose pose) {
		// Standing (or a non-player's own pose) needs nothing; vanilla keeps or fixes it.
		return e instanceof Player && pose != Pose.STANDING ? pose : null;
	}

	private static boolean fits(Entity e, ServerLevel level, Vec3 pos, EntityDimensions dims) {
		// Blocks, the world border and hard entities (boats, shulkers); not other players or mobs.
		return level.noCollision(e, dims.makeBoundingBox(pos));
	}

	/** Lava, fire or a block that hurts on touch in the box or in the block layer under it. */
	private static boolean harmful(ServerLevel level, AABB box) {
		return level.getBlockStatesIfLoaded(box.expandTowards(0, -1, 0)).anyMatch(state ->
				state.getFluidState().is(FluidTags.LAVA)
						|| state.is(BlockTags.FIRE)
						|| state.is(BlockTags.CAMPFIRES)
						|| state.is(Blocks.MAGMA_BLOCK)
						|| state.is(Blocks.CACTUS)
						|| state.is(Blocks.SWEET_BERRY_BUSH)
						|| state.is(Blocks.WITHER_ROSE)
						|| state.is(Blocks.POWDER_SNOW));
	}
}
