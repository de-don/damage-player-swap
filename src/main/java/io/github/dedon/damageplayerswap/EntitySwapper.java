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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Set;

/**
 * Swaps the places of two entities, both within the same call (so in the same tick): each goes to where
 * the other stood, dimension included. Then: velocity reset (fall distance is kept, so a fall after the
 * swap hurts as usual), nobody keeps riding or carrying anything, and each keeps its own view direction
 * ({@code keepFacing}) or takes the other's.
 *
 * <p>No damage may come from the swap itself, except fall damage: the target is where the other one
 * stood, but the two may differ in size (or the other was crouching or crawling through a gap), so the
 * pose is adapted, and if the target would put this entity inside blocks in any pose, the nearest free
 * spot from {@link SafeSpotSearch} is used instead. Fall damage is not prevented: the fall distance is
 * kept, so an entity that was falling lands hurt on the other's spot, also when that spot is on the
 * ground (vanilla rules, the owner's choice).
 *
 * <p>Two players are always swapped this way. A swap with a mob is {@link #planWithMob planned} first and
 * refused if either of them would be stuck inside blocks, and (only with the setting
 * {@code safeMobSpotCheck}) if the mob's spot is not safe for the player; the caller then tries another
 * mob.
 */
final class EntitySwapper {
	/** Where an entity was right before the swap. */
	private record Spot(ServerLevel level, Vec3 pos, float yRot, float xRot) {
		static Spot of(Entity e) {
			return new Spot((ServerLevel) e.level(), e.position(), e.getYRot(), e.getXRot());
		}
	}

	/**
	 * Where an entity goes, the pose to set there (null: leave the pose to vanilla) and its size in the pose
	 * it fits in.
	 */
	private record Target(Vec3 pos, Pose pose, EntityDimensions dims) {
	}

	/** A worked-out swap of {@code a} and {@code b}, from {@link #planWithMob}. */
	record Plan(Entity a, Entity b, Spot spotA, Spot spotB, Target targetA, Target targetB) {
	}

	private EntitySwapper() {
	}

	/**
	 * Swaps two players {@code a} and {@code b}. Returns false (and leaves both where they were) if a
	 * teleport failed.
	 */
	static boolean swap(Entity a, Entity b, boolean keepFacing) {
		Spot spotA = Spot.of(a);
		Spot spotB = Spot.of(b);

		// A vehicle or passenger would be dragged along (or left behind) and break the swap.
		dismount(a);
		dismount(b);

		Target targetA = safeSpot(a, b, spotB.level(), spotB.pos(), false);
		Target targetB = safeSpot(b, a, spotA.level(), spotA.pos(), false);
		return move(new Plan(a, b, spotA, spotB, targetA, targetB), keepFacing);
	}

	/** Does a swap from {@link #planWithMob}. Returns false (both stay) if a teleport failed. */
	static boolean swap(Plan plan, boolean keepFacing) {
		dismount(plan.a());
		dismount(plan.b());
		return move(plan, keepFacing);
	}

	/**
	 * Plans the swap of a damaged player with a mob, changing nothing. Null if the player would be inside
	 * blocks at the mob's spot, or the mob at the player's spot, in every pose and on every nearby fallback
	 * spot: unlike two players (same size), a mob can be much bigger than the gap the player stood in, and
	 * the mob fallback then tries another mob instead of suffocating this one. That is always checked
	 * ("no suffocation from the swap itself").
	 *
	 * <p>With {@code checkSpot} ({@code safeMobSpotCheck}) also null if the mob's spot is not safe for the
	 * player: in or above lava, fire or another harmful block (also further down, where a fall from the
	 * mob's spot would end), above the void, or with the eyes under water. A mob at the player's spot is
	 * never checked for hazards: the player was just hurt there, and passing that on is what the mod does.
	 */
	static Plan planWithMob(Player player, Entity mob, boolean checkSpot) {
		Spot spotP = Spot.of(player);
		Spot spotM = Spot.of(mob);
		Target targetP = safeSpot(player, mob, spotM.level(), spotM.pos(), true);
		if (targetP == null || (checkSpot && !safeForPlayer(spotM.level(), targetP))) {
			return null;
		}
		Target targetM = safeSpot(mob, player, spotP.level(), spotP.pos(), true);
		if (targetM == null) {
			return null;
		}
		return new Plan(player, mob, spotP, spotM, targetP, targetM);
	}

	private static boolean move(Plan plan, boolean keepFacing) {
		Entity a = plan.a();
		Entity b = plan.b();
		Spot spotA = plan.spotA();
		Spot spotB = plan.spotB();
		if (!moveTo(a, spotB.level(), plan.targetA().pos(), keepFacing ? spotA : spotB)) {
			return false;
		}
		if (!moveTo(b, spotA.level(), plan.targetB().pos(), keepFacing ? spotB : spotA)) {
			// Half a swap is worse than none: put a back. Nothing else was changed yet (poses are set only
			// below); only the dismount stays, which is harmless.
			moveTo(a, spotA.level(), spotA.pos(), spotA);
			return false;
		}
		settle(a, plan.targetA());
		settle(b, plan.targetB());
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
		// Fall distance is deliberately kept (vanilla teleports keep it too): no fall protection.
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
		// until it confirms the teleport: make it describe the new one.
		e.setOnGround(!e.level().noCollision(e, e.getBoundingBox().move(0, -0.05, 0)));
	}

	/**
	 * Where {@code e} goes when {@code partner} stood at {@code target}. First the target itself, standing,
	 * then (players only) crouching, then crawling: the partner stood, crouched or crawled exactly there.
	 * Only if the target is inside blocks in every pose (the two differ in size), the nearest free spot
	 * from {@link SafeSpotSearch} that has no lava, fire or other harmful block in or under it. If there is
	 * none: null when {@code strict} (every mob swap), else the target as is (last resort for two players,
	 * who have the same size, so it practically never happens).
	 */
	private static Target safeSpot(Entity e, Entity partner, ServerLevel level, Vec3 target, boolean strict) {
		List<Pose> poses = e instanceof Player ? PLAYER_POSES : List.of(e.getPose());
		for (Pose pose : poses) {
			EntityDimensions dims = e.getDimensions(pose);
			if (fits(e, partner, level, target, dims)) {
				return new Target(target, poseToSet(e, pose), dims);
			}
		}
		BlockPos base = BlockPos.containing(target);
		for (Pose pose : poses) {
			EntityDimensions dims = e.getDimensions(pose);
			for (int[] o : SafeSpotSearch.OFFSETS) {
				Vec3 spot = new Vec3(base.getX() + 0.5 + o[0], base.getY() + o[1], base.getZ() + 0.5 + o[2]);
				if (fits(e, partner, level, spot, dims) && !harmful(level, dims.makeBoundingBox(spot))) {
					return new Target(spot, poseToSet(e, pose), dims);
				}
			}
		}
		if (strict) {
			return null;
		}
		DamagePlayerSwap.LOGGER.warn("No free spot found for {} near {}; using the target as is", e.getName().getString(), target);
		return new Target(target, null, e.getDimensions(e.getPose()));
	}

	private static final List<Pose> PLAYER_POSES = List.of(Pose.STANDING, Pose.CROUCHING, Pose.SWIMMING);

	private static Pose poseToSet(Entity e, Pose pose) {
		// Standing (or a non-player's own pose) needs nothing; vanilla keeps or fixes it.
		return e instanceof Player && pose != Pose.STANDING ? pose : null;
	}

	/**
	 * Free of blocks, the world border and hard entities (boats, shulkers; not players or mobs), except the
	 * partner: it leaves the spot in the same swap, so a shulker's own spot counts as free.
	 */
	private static boolean fits(Entity e, Entity partner, ServerLevel level, Vec3 pos, EntityDimensions dims) {
		AABB box = dims.makeBoundingBox(pos);
		if (level.noCollision(e, box)) {
			return true;
		}
		// Same parts as CollisionGetter.noCollision(Entity, AABB, false), with the entity part leaving out
		// the partner (Level.getEntityCollisions: non-spectators e can collide with, box grown by 1e-7).
		return level.noBlockCollision(e, box) && level.noBorderCollision(e, box)
				&& level.getEntities(e, box.inflate(1.0E-7),
						o -> o != partner && !o.isSpectator() && e.canCollideWith(o)).isEmpty();
	}

	/** Lava, fire or a block that hurts on touch in the box or in the block layer under it. */
	private static boolean harmful(ServerLevel level, AABB box) {
		return level.getBlockStatesIfLoaded(box.expandTowards(0, -1, 0)).anyMatch(EntitySwapper::hurts);
	}

	private static boolean hurts(BlockState state) {
		return state.getFluidState().is(FluidTags.LAVA)
				|| state.is(BlockTags.FIRE)
				|| state.is(BlockTags.CAMPFIRES)
				|| state.is(Blocks.MAGMA_BLOCK)
				|| state.is(Blocks.CACTUS)
				|| state.is(Blocks.SWEET_BERRY_BUSH)
				|| state.is(Blocks.WITHER_ROSE)
				|| state.is(Blocks.POWDER_SNOW);
	}

	/**
	 * The mob's spot for the player (mob swaps only): nothing harmful in or right under the box, the eyes not
	 * in water (drowning only swaps the player away again after the cooldown), and if the
	 * spot is in the air (a ghast, a flying parrot, a strider's lava sea), the fall ends on something solid
	 * or in water, not in lava, fire or the void. Fall damage itself is not prevented.
	 */
	private static boolean safeForPlayer(ServerLevel level, Target target) {
		AABB box = target.dims().makeBoundingBox(target.pos());
		if (harmful(level, box)) {
			return false;
		}
		BlockPos eyes = BlockPos.containing(target.pos().x, target.pos().y + target.dims().eyeHeight(), target.pos().z);
		if (!level.isLoaded(eyes) || level.getFluidState(eyes).is(FluidTags.WATER)) {
			return false;
		}
		return landsSafely(level, box);
	}

	/** Goes down the columns under the box to the first layer that stops a fall; false if that is harmful. */
	private static boolean landsSafely(ServerLevel level, AABB box) {
		int minX = (int) Math.floor(box.minX);
		int maxX = (int) Math.floor(box.maxX - 1.0E-7);
		int minZ = (int) Math.floor(box.minZ);
		int maxZ = (int) Math.floor(box.maxZ - 1.0E-7);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int y = (int) Math.floor(box.minY); y >= level.getMinY(); y--) {
			boolean stops = false;
			for (int x = minX; x <= maxX; x++) {
				for (int z = minZ; z <= maxZ; z++) {
					pos.set(x, y, z);
					if (!level.isLoaded(pos)) {
						return false; // unknown ground: not safe
					}
					BlockState state = level.getBlockState(pos);
					if (hurts(state)) {
						return false;
					}
					if (!state.getFluidState().isEmpty() || !state.getCollisionShape(level, pos).isEmpty()) {
						stops = true;
					}
				}
			}
			if (stops) {
				return true;
			}
		}
		return false; // nothing down to the bottom of the world: the void
	}
}
