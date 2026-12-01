package io.github.dedon.damageplayerswap;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Swaps of mock players. Gametests run in parallel and share one server player list, so every test drives
 * its own {@link SwapService} whose possible partners are only that test's players, and the mod's own
 * service is paused (it would otherwise swap these mock players with other tests' ones).
 */
public class SwapGameTest {
	/** Real hits (AFTER_DAMAGE) of a test's players go to that test's service. */
	private static final Map<UUID, SwapService> ROUTES = new ConcurrentHashMap<>();

	static {
		DamagePlayerSwap.service().setPaused(true);
		ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
			SwapService service = ROUTES.get(entity.getUUID());
			if (service != null) {
				service.onDamaged(entity, source, base, taken, blocked);
			}
		});
	}

	/** One test's world: its players, its settings, its service. */
	private static final class Setup {
		final GameTestHelper helper;
		final List<ServerPlayer> players = new ArrayList<>();
		final List<Entity> mobs = new ArrayList<>();
		final AtomicReference<SwapConfig> config = new AtomicReference<>(SwapConfig.DEFAULTS);
		final SwapService service = new SwapService(config::get, server -> players, new Random(7));

		Setup(GameTestHelper helper) {
			this.helper = helper;
			// The mob fallback searches the real level, where other tests run side by side: only this
			// test's own mobs count.
			service.setMobFilter(mobs::contains);
		}

		/** A mob of vanilla type {@code id} at a test-relative position, without AI or gravity, so it stays. */
		LivingEntity mob(String id, double x, double y, double z) {
			Entity e = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace(id))
					.create(level(), EntitySpawnReason.COMMAND);
			helper.assertTrue(e instanceof LivingEntity, id + " is not a living entity");
			if (e instanceof Mob m) {
				m.setNoAi(true);
			}
			e.setNoGravity(true);
			BlockPos feet = BlockPos.containing(x, y, z);
			helper.setBlock(feet, Blocks.AIR);
			helper.setBlock(feet.above(), Blocks.AIR);
			Vec3 pos = helper.absoluteVec(new Vec3(x, y, z));
			e.snapTo(pos.x, pos.y, pos.z, 0, 0);
			helper.assertTrue(level().addFreshEntity(e), id + " was not added");
			mobs.add(e);
			// Its hits go to this test's service too (they never swap: only players are swapped on damage).
			ROUTES.put(e.getUUID(), service);
			return (LivingEntity) e;
		}

		ServerLevel level() {
			return helper.getLevel();
		}

		MinecraftServer server() {
			return level().getServer();
		}

		/** A survival mock player at a test-relative position, with two blocks of air for it. */
		ServerPlayer player(double x, double y, double z, float yRot, float xRot) {
			BlockPos feet = BlockPos.containing(x, y, z);
			helper.setBlock(feet, Blocks.AIR);
			helper.setBlock(feet.above(), Blocks.AIR);
			Vec3 pos = helper.absoluteVec(new Vec3(x, y, z));
			return add(level(), pos, yRot, xRot);
		}

		// makeMockServerPlayerInLevel: deprecated for removal, but still in 26.1-26.3 and the only ready-made
		// ServerPlayer that is in the player list and has a connection.
		@SuppressWarnings("removal")
		ServerPlayer add(ServerLevel level, Vec3 pos, float yRot, float xRot) {
			ServerPlayer p = helper.makeMockServerPlayerInLevel();
			p.setGameMode(GameType.SURVIVAL);
			// A mock client never says it has loaded the world, and until then players take no damage.
			p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			p.setNoGravity(true);
			if (level != p.level()) {
				p.teleportTo(level, pos.x, pos.y, pos.z, Set.of(), yRot, xRot, true);
			}
			p.snapTo(pos.x, pos.y, pos.z, yRot, xRot);
			players.add(p);
			ROUTES.put(p.getUUID(), service);
			return p;
		}

		DamageSource generic() {
			return level().damageSources().generic();
		}

		/** A hit as AFTER_DAMAGE reports it, then the end of the tick. */
		List<SwapService.Swap> hit(ServerPlayer p, DamageSource source) {
			service.onDamaged(p, source, 1.0F, 1.0F, false);
			return service.processPending(server());
		}

		void config(SwapConfig c) {
			config.set(c);
		}

		void finish() {
			for (Entity e : mobs) {
				ROUTES.remove(e.getUUID());
				e.discard();
			}
			for (ServerPlayer p : players) {
				ROUTES.remove(p.getUUID());
				server().getPlayerList().remove(p);
			}
			helper.succeed();
		}
	}

	private static SwapConfig with(int cooldown, boolean sameDimensionOnly, boolean keepFacing, List<String> ignored) {
		SwapConfig d = SwapConfig.DEFAULTS;
		return new SwapConfig(true, ignored, cooldown, sameDimensionOnly, d.mobFallback(), d.mobSearchRadius(),
				d.safeMobSpotCheck(), keepFacing, d.chatMessages(), d.chatBroadcast(), false);
	}

	/** Mob fallback settings with the default {@code safeMobSpotCheck} (off). */
	private static SwapConfig mobs(boolean mobFallback, int radius, boolean sameDimensionOnly) {
		return mobs(mobFallback, radius, sameDimensionOnly, SwapConfig.DEFAULTS.safeMobSpotCheck());
	}

	private static SwapConfig mobs(boolean mobFallback, int radius, boolean sameDimensionOnly, boolean safeMobSpotCheck) {
		SwapConfig d = SwapConfig.DEFAULTS;
		return new SwapConfig(true, d.ignoredDamageTypes(), 0, sameDimensionOnly, mobFallback, radius,
				safeMobSpotCheck, d.keepFacing(), true, false, true);
	}

	/** Mob fallback with {@code safeMobSpotCheck} on. */
	private static SwapConfig checkedMobs() {
		return mobs(true, 16, false, true);
	}

	private static void assertAt(GameTestHelper h, Entity e, Vec3 expected, String what) {
		h.assertTrue(e.position().distanceTo(expected) < 1.0E-4, what + " is at " + e.position() + ", expected " + expected);
	}

	@GameTest
	public void swapsTwoPlayersKeepingFacing(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 10, 5);
		ServerPlayer b = s.player(5.5, 2, 5.5, 90, -20);
		Vec3 posA = a.position();
		Vec3 posB = b.position();
		a.fallDistance = 12;
		b.fallDistance = 7;
		a.setDeltaMovement(0.5, -1.0, 0.25);

		List<SwapService.Swap> swaps = s.hit(a, s.generic());

		helper.assertTrue(swaps.size() == 1, "expected one swap, got " + swaps.size());
		assertAt(helper, a, posB, "a");
		assertAt(helper, b, posA, "b");
		helper.assertTrue(a.getYRot() == 10 && a.getXRot() == 5, "a lost its facing: " + a.getYRot() + "/" + a.getXRot());
		helper.assertTrue(b.getYRot() == 90 && b.getXRot() == -20, "b lost its facing: " + b.getYRot() + "/" + b.getXRot());
		// No fall protection: each keeps its own fall distance, a landing hurts as usual.
		helper.assertTrue(a.fallDistance == 12 && b.fallDistance == 7, "fall distance changed: " + a.fallDistance + "/" + b.fallDistance);
		helper.assertTrue(a.getDeltaMovement().equals(Vec3.ZERO), "velocity not reset: " + a.getDeltaMovement());
		helper.assertTrue(VelocitySync.available(), "neither Entity.syncVelocity nor Entity.hurtMarked found");
		helper.assertTrue(s.service.hasCooldownEntry(a.getUUID()) && !s.service.hasCooldownEntry(b.getUUID()),
				"only the damaged player goes on cooldown");
		s.finish();
	}

	@GameTest
	public void facingIsSwappedWhenKeepFacingIsOff(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(with(0, false, false, SwapConfig.DEFAULT_IGNORED_DAMAGE_TYPES));
		ServerPlayer a = s.player(1.5, 2, 1.5, 10, 5);
		ServerPlayer b = s.player(5.5, 2, 5.5, 90, -20);
		s.hit(a, s.generic());
		helper.assertTrue(a.getYRot() == 90 && a.getXRot() == -20, "a should look like b did: " + a.getYRot() + "/" + a.getXRot());
		helper.assertTrue(b.getYRot() == 10 && b.getXRot() == 5, "b should look like a did: " + b.getYRot() + "/" + b.getXRot());
		s.finish();
	}

	@GameTest
	public void realHitThroughAfterDamageSwaps(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		Vec3 posB = b.position();
		boolean hurt = a.hurtServer(s.level(), s.generic(), 2.0F);
		helper.assertTrue(hurt && a.getHealth() < a.getMaxHealth(), "the mock player took no damage");
		List<SwapService.Swap> swaps = s.service.processPending(s.server());
		helper.assertTrue(swaps.size() == 1, "AFTER_DAMAGE did not lead to a swap");
		assertAt(helper, a, posB, "a");
		s.finish();
	}

	@GameTest
	public void lethalHitDoesNotSwap(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		Vec3 posA = a.position();
		Vec3 posB = b.position();
		a.hurtServer(s.level(), s.generic(), 1000.0F);
		helper.assertTrue(a.isDeadOrDying(), "the hit should have killed a");
		helper.assertTrue(s.service.processPending(s.server()).isEmpty(), "a dead player was swapped");
		assertAt(helper, a, posA, "a");
		assertAt(helper, b, posB, "b");
		s.finish();
	}

	/**
	 * A lethal hit of {@code source} through the real {@code hurtServer} (so through AFTER_DAMAGE): the player
	 * dies, and nobody is swapped or moved. The player is brought back to life before the end of the tick:
	 * {@code processPending} skips dead players too, so only this shows that the hit was never noted
	 * ({@code onDamaged}'s death rule).
	 */
	private static void assertLethalDoesNotSwap(Setup s, ServerPlayer a, ServerPlayer b, Runnable hit, String what) {
		Vec3 posA = a.position();
		Vec3 posB = b.position();
		hit.run();
		s.helper.assertTrue(a.isDeadOrDying(), what + " should have killed a");
		a.setHealth(a.getMaxHealth());
		s.helper.assertTrue(!a.isDeadOrDying() && !a.isRemoved(), "a could not be brought back for the check");
		s.helper.assertTrue(s.service.processPending(s.server()).isEmpty(), "a player killed by " + what + " was swapped");
		s.helper.assertTrue(!s.service.hasCooldownEntry(a.getUUID()), "a lethal " + what + " was counted");
		assertAt(s.helper, a, posA, "a");
		assertAt(s.helper, b, posB, "b");
	}

	@GameTest
	public void deathByAMeleeHitDoesNotSwap(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		LivingEntity zombie = s.mob("zombie", 3.5, 2, 1.5);
		// The same source a zombie's melee attack uses; first a hit that does not kill: that swaps.
		helper.assertTrue(a.hurtServer(s.level(), s.level().damageSources().mobAttack(zombie), 2.0F), "the hit missed");
		helper.assertTrue(s.service.processPending(s.server()).size() == 1, "a survived melee hit should swap");
		assertLethalDoesNotSwap(s, b, a,
				() -> b.hurtServer(s.level(), s.level().damageSources().mobAttack(zombie), 1000.0F), "a melee hit");
		s.finish();
	}

	@GameTest
	public void deathByFallingDoesNotSwap(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		// Vanilla's landing: 3 blocks are free, 40 blocks are 37 damage, more than 20 health.
		assertLethalDoesNotSwap(s, a, b,
				() -> a.causeFallDamage(40.0, 1.0F, s.level().damageSources().fall()), "a fall");
		s.finish();
	}

	@GameTest
	public void deathByCactusAtLowHealthDoesNotSwap(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		// A cactus does 1 damage per touch: at full health it swaps, at 1 health it kills.
		helper.assertTrue(a.hurtServer(s.level(), s.level().damageSources().cactus(), 1.0F), "the cactus missed");
		helper.assertTrue(s.service.processPending(s.server()).size() == 1, "a survived cactus hit should swap");
		b.setHealth(1.0F);
		assertLethalDoesNotSwap(s, b, a,
				() -> b.hurtServer(s.level(), s.level().damageSources().cactus(), 1.0F), "a cactus");
		s.finish();
	}

	@GameTest
	public void totemOfUndyingSurvivesAndSwaps(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		Vec3 posB = b.position();
		a.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
		a.hurtServer(s.level(), s.generic(), 1000.0F);
		helper.assertTrue(!a.isDeadOrDying() && a.getHealth() > 0, "the totem did not save a");
		helper.assertTrue(a.getMainHandItem().isEmpty(), "the totem was not used up");
		List<SwapService.Swap> swaps = s.service.processPending(s.server());
		helper.assertTrue(swaps.size() == 1 && swaps.get(0).player() == a, "a player saved by a totem should swap, got " + swaps);
		assertAt(helper, a, posB, "a");
		s.finish();
	}

	@GameTest
	public void deadPlayersAreNeitherSwappedNorPartners(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		b.setHealth(0);
		helper.assertTrue(s.hit(a, s.generic()).isEmpty(), "swapped with a dead partner");
		b.setHealth(20);
		a.setHealth(0);
		helper.assertTrue(s.hit(a, s.generic()).isEmpty(), "a dead player was swapped");
		s.finish();
	}

	// No spectator gametest: the mock player overrides gameMode() to always say CREATIVE, and
	// Player.isSpectator() is gameMode() == SPECTATOR, so a mock can't be a spectator. The rule itself is
	// covered by PartnerPickerTest; the game side only passes ServerPlayer.isSpectator() through.

	@GameTest
	public void cooldownBlocksTheNextSwap(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(with(100, false, true, SwapConfig.DEFAULT_IGNORED_DAMAGE_TYPES));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		s.player(5.5, 2, 5.5, 0, 0);
		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "first hit should swap");
		helper.assertTrue(s.hit(a, s.generic()).isEmpty(), "second hit within the cooldown swapped");
		s.config(with(0, false, true, SwapConfig.DEFAULT_IGNORED_DAMAGE_TYPES));
		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "cooldown 0 should not block");
		s.finish();
	}

	@GameTest
	public void onlyTheVoidIsIgnoredByDefault(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		s.player(5.5, 2, 5.5, 0, 0);
		// The tag file loaded (one bad entry would make the whole tag fail to load).
		List<String> problems = s.service.damageTypeFilter().problems(SwapConfig.DEFAULTS, s.level().registryAccess());
		helper.assertTrue(problems.isEmpty(), "default list has problems: " + problems);

		var sources = s.level().damageSources();
		helper.assertTrue(s.hit(a, sources.fellOutOfWorld()).isEmpty(), "the void swapped");
		helper.assertTrue(!s.service.hasCooldownEntry(a.getUUID()), "ignored damage used up the cooldown");
		// No cooldown from here on, so every hit below can swap.
		s.config(with(0, false, true, SwapConfig.DEFAULT_IGNORED_DAMAGE_TYPES));
		for (DamageSource source : List.of(sources.fall(), sources.drown(), sources.inWall(), sources.onFire(),
				sources.cactus(), sources.generic())) {
			helper.assertTrue(s.hit(a, source).size() == 1, source.getMsgId() + " should swap");
		}

		s.config(with(0, false, true, List.of("minecraft:drown")));
		helper.assertTrue(s.hit(a, sources.drown()).isEmpty(), "a configured ignored type swapped");
		helper.assertTrue(s.hit(a, sources.fellOutOfWorld()).size() == 1, "with the void not listed it should swap");
		s.finish();
	}

	@GameTest
	public void disabledDoesNothing(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(SwapConfig.DEFAULTS.withEnabled(false));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		s.player(5.5, 2, 5.5, 0, 0);
		helper.assertTrue(s.hit(a, s.generic()).isEmpty(), "swapped while disabled");
		s.finish();
	}

	@GameTest
	public void swapsAcrossDimensionsUnlessSameDimensionOnly(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerLevel nether = s.server().getLevel(Level.NETHER);
		helper.assertTrue(nether != null, "no nether");
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		// Above the nether roof: open air.
		Vec3 netherPos = new Vec3(0.5, 200, 0.5);
		ServerPlayer b = s.add(nether, netherPos, 0, 0);
		helper.assertTrue(b.level() == nether, "b did not get to the nether");
		Vec3 posA = a.position();

		s.config(with(0, true, true, SwapConfig.DEFAULT_IGNORED_DAMAGE_TYPES));
		helper.assertTrue(s.hit(a, s.generic()).isEmpty(), "swapped across dimensions with sameDimensionOnly");

		s.config(with(0, false, true, SwapConfig.DEFAULT_IGNORED_DAMAGE_TYPES));
		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "cross-dimension swap did not happen");
		helper.assertTrue(a.level() == nether && b.level() == s.level(), "dimensions not swapped");
		assertAt(helper, a, netherPos, "a");
		assertAt(helper, b, posA, "b");
		s.finish();
	}

	@GameTest
	public void targetInsideBlocksMovesToAFreeSpot(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		// b's spot gets filled with stone (b is "inside a block"); a must not land in it.
		helper.setBlock(new BlockPos(5, 2, 5), Blocks.STONE);
		helper.setBlock(new BlockPos(5, 3, 5), Blocks.STONE);
		Vec3 posB = b.position();
		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "no swap");
		helper.assertTrue(s.level().noCollision(a, a.getBoundingBox()), "a ended up inside blocks at " + a.position());
		helper.assertTrue(a.position().distanceTo(posB) < 4, "a was moved too far: " + a.position());
		s.finish();
	}

	@GameTest
	public void playersAreDismounted(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		Entity cart = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace("minecart"))
				.create(s.level(), EntitySpawnReason.COMMAND);
		helper.assertTrue(cart != null, "no minecart");
		Vec3 cartPos = a.position();
		cart.snapTo(cartPos.x, cartPos.y, cartPos.z, 0, 0);
		cart.setNoGravity(true);
		s.level().addFreshEntity(cart);
		helper.assertTrue(a.startRiding(cart), "could not mount");

		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "no swap");
		helper.assertTrue(a.getVehicle() == null && !cart.isVehicle(), "a still rides the cart");
		helper.assertTrue(cart.position().distanceTo(cartPos) < 1.0E-4, "the cart was moved");
		helper.assertTrue(b.getVehicle() == null, "b got into the cart");
		cart.discard();
		s.finish();
	}

	@GameTest
	public void onePlayerTakesPartInOneSwapPerTick(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(with(0, false, true, SwapConfig.DEFAULT_IGNORED_DAMAGE_TYPES));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		Vec3 posA = a.position();
		Vec3 posB = b.position();
		// Both hit in the same tick (an explosion): one swap, not a swap and a swap back.
		s.service.onDamaged(a, s.generic(), 1, 1, false);
		s.service.onDamaged(b, s.generic(), 1, 1, false);
		s.service.onDamaged(a, s.generic(), 1, 1, false);
		List<SwapService.Swap> swaps = s.service.processPending(s.server());
		helper.assertTrue(swaps.size() == 1, "expected one swap, got " + swaps.size());
		assertAt(helper, a, posB, "a");
		assertAt(helper, b, posA, "b");
		// Nothing left over for the next tick.
		helper.assertTrue(s.service.processPending(s.server()).isEmpty(), "a hit was carried over");
		s.finish();
	}

	@GameTest
	public void aloneNobodyIsSwapped(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		Vec3 posA = a.position();
		helper.assertTrue(s.hit(a, s.generic()).isEmpty(), "swapped with nobody");
		assertAt(helper, a, posA, "a");
		s.finish();
	}

	@GameTest
	public void fallDamageAfterASwapIsNotPrevented(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(with(0, false, true, SwapConfig.DEFAULT_IGNORED_DAMAGE_TYPES));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		// b hangs in the air (flying, gliding, mid-jump): nothing under it.
		ServerPlayer b = s.player(5.5, 5, 5.5, 0, 0);
		helper.setBlock(new BlockPos(5, 4, 5), Blocks.AIR);
		helper.setBlock(new BlockPos(5, 3, 5), Blocks.AIR);
		a.fallDistance = 10;
		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "no swap");
		helper.assertTrue(!a.onGround(), "a should be in the air after the swap");
		helper.assertTrue(a.fallDistance == 10, "the swap changed the fall distance: " + a.fallDistance);

		// The landing, through vanilla's fall damage: it hurts, and (fall is not ignored) swaps again.
		float health = a.getHealth();
		boolean hurt = a.causeFallDamage(a.fallDistance, 1.0F, s.level().damageSources().fall());
		helper.assertTrue(hurt && a.getHealth() < health, "the landing after the swap did not hurt");
		helper.assertTrue(s.service.processPending(s.server()).size() == 1, "the fall damage did not swap");
		s.finish();
	}

	@GameTest
	public void hitDuringASwapIsIgnored(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(with(0, false, true, SwapConfig.DEFAULT_IGNORED_DAMAGE_TYPES));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		Vec3 posA = a.position();
		boolean[] hurt = new boolean[1];
		// A real hit while the swap runs (as a teleport side effect would be), through AFTER_DAMAGE.
		s.service.setSwapObserver(swap -> hurt[0] = swap.partner().hurtServer(s.level(), s.generic(), 1.0F));
		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "no swap");
		helper.assertTrue(hurt[0] && b.getHealth() < b.getMaxHealth(), "the hit during the swap did not land");
		helper.assertTrue(s.service.processPending(s.server()).isEmpty(), "the hit during the swap caused a swap");
		helper.assertTrue(!s.service.hasCooldownEntry(b.getUUID()), "the hit during the swap was counted");
		assertAt(helper, b, posA, "b");
		s.finish();
	}

	@GameTest
	public void hitDuringAMobSwapIsIgnored(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(mobs(true, 16, false));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		LivingEntity cow = s.mob("cow", 5.5, 2, 5.5);
		Vec3 posA = a.position();
		Vec3 posCow = cow.position();
		boolean[] hurt = new boolean[1];
		// The swapped player itself is hit for real while the mob swap runs: that must not swap it back.
		s.service.setSwapObserver(swap -> hurt[0] = swap.player().hurtServer(s.level(), s.generic(), 1.0F));
		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "no mob swap");
		helper.assertTrue(hurt[0] && a.getHealth() < a.getMaxHealth(), "the hit during the mob swap did not land");
		helper.assertTrue(s.service.processPending(s.server()).isEmpty(), "the hit during the mob swap caused a swap");
		assertAt(helper, a, posCow, "a");
		assertAt(helper, cow, posA, "the cow");
		s.finish();
	}

	@GameTest
	public void leavingPlayerIsForgotten(GameTestHelper helper) {
		// What DISCONNECT does (DamagePlayerSwap registers it to call forget): no cooldown and no pending
		// hit of the player who left survive.
		Setup s = new Setup(helper);
		s.config(with(1000, false, true, SwapConfig.DEFAULT_IGNORED_DAMAGE_TYPES));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "no swap");
		helper.assertTrue(s.service.hasCooldownEntry(a.getUUID()), "a is not on cooldown");
		s.service.onDamaged(b, s.generic(), 1.0F, 1.0F, false); // b's hit, not handled yet
		s.service.forget(a.getUUID());
		s.service.forget(b.getUUID());
		helper.assertTrue(!s.service.hasCooldownEntry(a.getUUID()), "a's cooldown survived leaving");
		helper.assertTrue(s.service.processPending(s.server()).isEmpty(), "b's pending hit survived leaving");
		s.finish();
	}

	@GameTest
	public void crouchesWhereThePartnerCrouched(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		// A top slab at head height: 1.5 blocks of room, enough crouching, not standing.
		helper.setBlock(new BlockPos(5, 3, 5), Blocks.SMOOTH_STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP));
		Vec3 posB = b.position();
		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "no swap");
		assertAt(helper, a, posB, "a");
		helper.assertTrue(a.getPose() == Pose.CROUCHING, "a should crouch, pose " + a.getPose());
		s.finish();
	}

	@GameTest
	public void crawlsWhereThePartnerCrawled(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		// A one block gap: only crawling fits.
		helper.setBlock(new BlockPos(5, 3, 5), Blocks.STONE);
		Vec3 posB = b.position();
		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "no swap");
		assertAt(helper, a, posB, "a");
		helper.assertTrue(a.getPose() == Pose.SWIMMING, "a should crawl, pose " + a.getPose());
		helper.assertTrue(s.level().noCollision(a, a.getBoundingBox()), "a is inside blocks");
		s.finish();
	}

	@GameTest
	public void pauseEndsWhenTheServerStops(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.service.setPaused(true);
		s.service.reset();
		helper.assertTrue(s.service.isPaused(), "a server start must not end a pause");
		s.service.stopped();
		helper.assertTrue(!s.service.isPaused(), "the pause survived the server stop");
		s.finish();
	}

	// --- Mob fallback --------------------------------------------------------------------------------

	@GameTest
	public void aloneSwapsWithANearbyMob(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(mobs(true, 16, false));
		ServerPlayer a = s.player(1.5, 2, 1.5, 10, 5);
		LivingEntity cow = s.mob("cow", 5.5, 2, 5.5);
		Vec3 posA = a.position();
		Vec3 posCow = cow.position();
		float cowYaw = cow.getYRot();

		List<SwapService.Swap> swaps = s.hit(a, s.generic());

		helper.assertTrue(swaps.size() == 1 && swaps.get(0).withMob() && swaps.get(0).partner() == cow,
				"expected one swap with the cow, got " + swaps);
		assertAt(helper, a, posCow, "a");
		assertAt(helper, cow, posA, "the cow");
		helper.assertTrue(a.getYRot() == 10 && a.getXRot() == 5, "a lost its facing");
		helper.assertTrue(cow.getYRot() == cowYaw, "the cow lost its facing");
		helper.assertTrue(s.service.hasCooldownEntry(a.getUUID()), "a mob swap must use up the cooldown");
		s.finish();
	}

	@GameTest
	public void mobSpotIsNotCheckedByDefault(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(mobs(true, 16, false));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		// Stands on lava (a strider on the lava sea): with safeMobSpotCheck off it is a partner like any other.
		LivingEntity onLava = s.mob("cow", 5.5, 2, 5.5);
		helper.setBlock(new BlockPos(5, 1, 5), Blocks.LAVA);
		Vec3 posA = a.position();
		Vec3 posMob = onLava.position();
		List<SwapService.Swap> swaps = s.hit(a, s.generic());
		helper.assertTrue(swaps.size() == 1 && swaps.get(0).partner() == onLava,
				"expected the swap with the cow on lava, got " + swaps);
		assertAt(helper, a, posMob, "a");
		assertAt(helper, onLava, posA, "the cow");
		s.finish();
	}

	@GameTest
	public void aPlayerPartnerIsPreferredOverMobs(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(mobs(true, 16, false));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 1.5, 0, 0);
		s.mob("cow", 5.5, 2, 5.5);
		List<SwapService.Swap> swaps = s.hit(a, s.generic());
		helper.assertTrue(swaps.size() == 1 && swaps.get(0).partner() == b, "expected a swap with b, got " + swaps);
		s.finish();
	}

	@GameTest
	public void noMobSwapWhenMobFallbackIsOff(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(mobs(false, 16, false));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		LivingEntity cow = s.mob("cow", 5.5, 2, 5.5);
		Vec3 posCow = cow.position();
		helper.assertTrue(s.hit(a, s.generic()).isEmpty(), "swapped with a mob although mobFallback is off");
		assertAt(helper, cow, posCow, "the cow");
		s.finish();
	}

	@GameTest
	public void mobsOutsideTheRadiusAreNotPicked(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(mobs(true, 3, false));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		// 4 blocks away along x and along z: about 5.7 blocks.
		s.mob("cow", 5.5, 2, 5.5);
		helper.assertTrue(s.hit(a, s.generic()).isEmpty(), "swapped with a mob outside mobSearchRadius");
		s.config(mobs(true, 6, false));
		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "the mob within the radius was not picked");
		s.finish();
	}

	@GameTest
	public void neverSwapEntitiesAreNotPicked(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(mobs(true, 16, false));
		// The tag loaded and holds the bosses (the entity types are checked by id, nothing is spawned).
		for (String id : List.of("ender_dragon", "wither", "armor_stand", "mannequin")) {
			var type = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace(id));
			helper.assertTrue(BuiltInRegistries.ENTITY_TYPE.wrapAsHolder(type).is(SwapService.NEVER_SWAP),
					"minecraft:" + id + " is not in #damageplayerswap:never_swap");
		}
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		LivingEntity stand = s.mob("armor_stand", 5.5, 2, 5.5);
		Vec3 posStand = stand.position();
		helper.assertTrue(s.hit(a, s.generic()).isEmpty(), "swapped with an armor stand");
		assertAt(helper, stand, posStand, "the armor stand");

		LivingEntity cow = s.mob("cow", 5.5, 2, 1.5);
		List<SwapService.Swap> swaps = s.hit(a, s.generic());
		helper.assertTrue(swaps.size() == 1 && swaps.get(0).partner() == cow, "expected a swap with the cow, got " + swaps);
		s.finish();
	}

	@GameTest
	public void deadMobsAndTheOwnMountAreNotPicked(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(mobs(true, 16, false));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		LivingEntity dead = s.mob("cow", 5.5, 2, 5.5);
		dead.setHealth(0);
		LivingEntity horse = s.mob("horse", 1.5, 2, 1.5);
		helper.assertTrue(a.startRiding(horse, true, true), "could not mount the horse");
		helper.assertTrue(s.hit(a, s.generic()).isEmpty(), "swapped with a dead mob or the own horse");
		s.finish();
	}

	@GameTest
	public void sameDimensionOnlyFallsBackToAMob(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerLevel nether = s.server().getLevel(Level.NETHER);
		helper.assertTrue(nether != null, "no nether");
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		s.add(nether, new Vec3(0.5, 200, 0.5), 0, 0);
		LivingEntity cow = s.mob("cow", 5.5, 2, 5.5);
		s.config(mobs(true, 16, true));
		List<SwapService.Swap> swaps = s.hit(a, s.generic());
		helper.assertTrue(swaps.size() == 1 && swaps.get(0).partner() == cow,
				"the only other player is in another dimension: expected the cow, got " + swaps);
		helper.assertTrue(a.level() == s.level(), "a left its dimension");
		s.finish();
	}

	@GameTest
	public void aPlayerLeftWithoutPartnerThisTickTakesAMob(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(mobs(true, 16, false));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 1.5, 0, 0);
		ServerPlayer c = s.player(1.5, 2, 5.5, 0, 0);
		LivingEntity cow = s.mob("cow", 5.5, 2, 5.5);
		// All three hit in one tick (an explosion): two of them swap, the third finds every other player
		// already swapped this tick and takes the cow.
		s.service.onDamaged(a, s.generic(), 1, 1, false);
		s.service.onDamaged(b, s.generic(), 1, 1, false);
		s.service.onDamaged(c, s.generic(), 1, 1, false);
		List<SwapService.Swap> swaps = s.service.processPending(s.server());
		helper.assertTrue(swaps.size() == 2, "expected two swaps, got " + swaps);
		helper.assertTrue(!swaps.get(0).withMob() && swaps.get(1).withMob() && swaps.get(1).partner() == cow,
				"expected a player swap, then a swap with the cow: " + swaps);
		s.finish();
	}

	@GameTest
	public void mobsWithAnUnsafeSpotAreSkippedWithTheCheck(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(checkedMobs());
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		// Stands on lava (a strider on the lava sea).
		LivingEntity onLava = s.mob("cow", 5.5, 2, 5.5);
		helper.setBlock(new BlockPos(5, 1, 5), Blocks.LAVA);
		// Hangs in the air high above lava (a ghast over the lava sea): the fall would end in it.
		LivingEntity aboveLava = s.mob("cow", 5.5, 6, 1.5);
		for (int y = 2; y <= 5; y++) {
			helper.setBlock(new BlockPos(5, y, 1), Blocks.AIR);
		}
		helper.setBlock(new BlockPos(5, 1, 1), Blocks.LAVA);
		// Under water at the player's eye height (a fish or a squid in deep water).
		LivingEntity underWater = s.mob("cow", 1.5, 2, 5.5);
		helper.setBlock(new BlockPos(1, 2, 5), Blocks.WATER);
		helper.setBlock(new BlockPos(1, 3, 5), Blocks.WATER);
		Vec3 posA = a.position();
		helper.assertTrue(s.hit(a, s.generic()).isEmpty(), "swapped onto lava, above lava or under water");
		assertAt(helper, a, posA, "a");

		LivingEntity safe = s.mob("cow", 3.5, 2, 3.5);
		Vec3 posSafe = safe.position();
		List<SwapService.Swap> swaps = s.hit(a, s.generic());
		helper.assertTrue(swaps.size() == 1 && swaps.get(0).partner() == safe,
				"expected the swap with the safe cow, got " + swaps);
		assertAt(helper, a, posSafe, "a");
		helper.assertTrue(!onLava.position().equals(posA) && !aboveLava.position().equals(posA)
				&& !underWater.position().equals(posA), "an unsafe mob was moved");
		s.finish();
	}

	/**
	 * The player in a 1x2 hole in a block of stone, an iron golem nearby: the golem fits nowhere near the hole,
	 * so it is never swapped in (it would suffocate). Then a cow, which fits into the hole, is taken instead.
	 */
	private static void assertNoMobIsSwappedIntoBlocks(GameTestHelper helper, SwapConfig config) {
		Setup s = new Setup(helper);
		s.config(config);
		for (int x = 1; x <= 5; x++) {
			for (int y = 1; y <= 6; y++) {
				for (int z = 1; z <= 5; z++) {
					helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
				}
			}
		}
		ServerPlayer a = s.player(3.5, 3, 3.5, 0, 0);
		LivingEntity golem = s.mob("iron_golem", 7, 2, 7);
		Vec3 posA = a.position();
		Vec3 posGolem = golem.position();
		helper.assertTrue(s.hit(a, s.generic()).isEmpty(), "the golem was swapped into the stone");
		assertAt(helper, a, posA, "a");
		assertAt(helper, golem, posGolem, "the golem");

		// With a mob that fits, the golem is skipped and that one is taken (whatever the random order).
		LivingEntity cow = s.mob("cow", 7.5, 2, 3.5);
		Vec3 posCow = cow.position();
		List<SwapService.Swap> swaps = s.hit(a, s.generic());
		helper.assertTrue(swaps.size() == 1 && swaps.get(0).partner() == cow, "expected the swap with the cow, got " + swaps);
		assertAt(helper, a, posCow, "a");
		assertAt(helper, cow, posA, "the cow");
		assertAt(helper, golem, posGolem, "the golem");
		s.finish();
	}

	@GameTest
	public void noMobSwapWhenTheMobWouldBeStuckInBlocks(GameTestHelper helper) {
		// The default (safeMobSpotCheck off): the mob's spot is not checked, but nobody is put inside blocks.
		helper.assertTrue(!SwapConfig.DEFAULTS.safeMobSpotCheck(), "safeMobSpotCheck should be off by default");
		assertNoMobIsSwappedIntoBlocks(helper, mobs(true, 16, false));
	}

	@GameTest
	public void noMobSwapWhenTheMobWouldBeStuckInBlocksWithTheCheck(GameTestHelper helper) {
		assertNoMobIsSwappedIntoBlocks(helper, checkedMobs());
	}

	@GameTest
	public void playerTakesTheShulkersOwnSpot(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(mobs(true, 16, false));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		LivingEntity shulker = s.mob("shulker", 5.5, 2, 5.5);
		Vec3 posShulker = shulker.position();
		List<SwapService.Swap> swaps = s.hit(a, s.generic());
		helper.assertTrue(swaps.size() == 1 && swaps.get(0).partner() == shulker, "expected a swap with the shulker, got " + swaps);
		assertAt(helper, a, posShulker, "a");
		s.finish();
	}

	// --- Chat messages (chatMessages, chatBroadcast) --------------------------------------------------

	/** sameDimensionOnly on: the {@link #bystander} in the nether is never a partner. */
	private static SwapConfig chat(boolean chatMessages, boolean chatBroadcast) {
		SwapConfig d = SwapConfig.DEFAULTS;
		return new SwapConfig(true, d.ignoredDamageTypes(), 0, true, true, 16, false, d.keepFacing(),
				chatMessages, chatBroadcast, false);
	}

	/** From now on records every chat line the test's service sends: player, then translation keys in order. */
	private static Map<ServerPlayer, List<TranslatableContents>> recordChat(Setup s) {
		Map<ServerPlayer, List<TranslatableContents>> got = new LinkedHashMap<>();
		s.service.setMessenger((p, text) -> {
			s.helper.assertTrue(text.getContents() instanceof TranslatableContents, "not translatable: " + text);
			got.computeIfAbsent(p, k -> new ArrayList<>()).add((TranslatableContents) text.getContents());
		});
		return got;
	}

	private static void assertLines(GameTestHelper helper, Map<ServerPlayer, List<TranslatableContents>> got,
			ServerPlayer p, String who, String... keys) {
		List<String> actual = new ArrayList<>();
		got.getOrDefault(p, List.of()).forEach(t -> actual.add(t.getKey()));
		List<String> expected = new ArrayList<>();
		for (String key : keys) {
			expected.add(DamagePlayerSwap.MOD_ID + "." + key);
		}
		helper.assertTrue(actual.equals(expected), who + " got " + actual + ", expected " + expected);
	}

	/**
	 * A player who is online but, with {@link #chat}'s sameDimensionOnly, never a partner: in the nether,
	 * above its roof. (A mock player can't be a spectator, see above.)
	 */
	private static ServerPlayer bystander(Setup s) {
		ServerLevel nether = s.server().getLevel(Level.NETHER);
		s.helper.assertTrue(nether != null, "no nether");
		ServerPlayer p = s.add(nether, new Vec3(0.5, 200, 0.5), 0, 0);
		s.helper.assertTrue(p.level() == nether, "the bystander did not get to the nether");
		return p;
	}

	@GameTest
	public void broadcastTellsEveryPlayerExactlyOnce(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(chat(true, true));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		ServerPlayer c = bystander(s);
		Map<ServerPlayer, List<TranslatableContents>> got = recordChat(s);
		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "no swap");
		// The swapped players get their own line instead of the broadcast, never both.
		assertLines(helper, got, a, "a", "swap.player");
		assertLines(helper, got, b, "b", "swap.partner");
		assertLines(helper, got, c, "the bystander", "swap.broadcast");
		helper.assertTrue(got.size() == 3, "lines went to " + got.size() + " players");
		Object[] args = got.get(c).get(0).getArgs();
		helper.assertTrue(args.length == 2 && args[0] instanceof Component && args[1] instanceof Component,
				"the broadcast should name both players");
		s.finish();
	}

	@GameTest
	public void broadcastWithoutChatMessagesGivesEveryoneOneBroadcastLine(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(chat(false, true));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		ServerPlayer c = bystander(s);
		Map<ServerPlayer, List<TranslatableContents>> got = recordChat(s);
		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "no swap");
		assertLines(helper, got, a, "a", "swap.broadcast");
		assertLines(helper, got, b, "b", "swap.broadcast");
		assertLines(helper, got, c, "the bystander", "swap.broadcast");
		s.finish();
	}

	@GameTest
	public void withoutBroadcastBystandersAreNotTold(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(chat(true, false));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		ServerPlayer c = bystander(s);
		Map<ServerPlayer, List<TranslatableContents>> got = recordChat(s);
		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "no swap");
		assertLines(helper, got, a, "a", "swap.player");
		assertLines(helper, got, b, "b", "swap.partner");
		assertLines(helper, got, c, "the bystander");

		// Both off: nobody is told.
		got.clear();
		s.config(chat(false, false));
		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "no second swap");
		helper.assertTrue(got.isEmpty(), "with both settings off somebody was told: " + got.keySet().size());
		s.finish();
	}

	@GameTest
	public void broadcastOfAMobSwapNamesTheMob(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(chat(true, true));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer c = bystander(s);
		LivingEntity pig = s.mob("pig", 5.5, 2, 5.5);
		Map<ServerPlayer, List<TranslatableContents>> got = recordChat(s);
		List<SwapService.Swap> swaps = s.hit(a, s.generic());
		helper.assertTrue(swaps.size() == 1 && swaps.get(0).partner() == pig, "expected a swap with the pig, got " + swaps);
		assertLines(helper, got, a, "a", "swap.mob");
		assertLines(helper, got, c, "the bystander", "swap.broadcast_mob");
		Object[] args = got.get(c).get(0).getArgs();
		helper.assertTrue(args.length == 2 && args[1] instanceof Component name
						&& name.getString().equals(pig.getDisplayName().getString()),
				"the broadcast should name the mob");
		helper.assertTrue(got.size() == 2, "lines went to " + got.size() + " players");
		s.finish();
	}

	// --- /dps ----------------------------------------------------------------------------------------

	@GameTest
	public void commandsArePermissionLevelTwo(GameTestHelper helper) {
		Setup s = new Setup(helper);
		CommandDispatcher<CommandSourceStack> real = s.server().getCommands().getDispatcher();
		helper.assertTrue(real.getRoot().getChild("dps") != null && real.getRoot().getChild("damageplayerswap") != null,
				"the mod's commands are not registered");
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		helper.assertTrue(!real.getRoot().getChild("dps").canUse(a.createCommandSourceStack()),
				"a player without operator rights may use /dps");
		helper.assertTrue(real.getRoot().getChild("dps").canUse(s.server().createCommandSourceStack()),
				"the server console may not use /dps");
		CommandSourceStack console = s.server().createCommandSourceStack();
		for (String name : List.of("dps", "damageplayerswap")) {
			helper.assertTrue(real.getRoot().getChild(name).canUse(console.withPermission(LevelBasedPermissionSet.GAMEMASTER)),
					"permission level 2 may not use /" + name);
			helper.assertTrue(!real.getRoot().getChild(name).canUse(console.withPermission(LevelBasedPermissionSet.MODERATOR)),
					"permission level 1 may use /" + name);
		}
		s.finish();
	}

	@GameTest
	public void realReloadOfABrokenFileKeepsTheSettings(GameTestHelper helper) {
		Setup s = new Setup(helper);
		Path path = DamagePlayerSwap.configPath();
		try {
			byte[] saved = Files.exists(path) ? Files.readAllBytes(path) : null;
			SwapConfig before = DamagePlayerSwap.config();
			try {
				Files.createDirectories(path.getParent());
				Files.writeString(path, "{ \"enabled\": false, broken");
				DpsCommand.ReloadResult result = DamagePlayerSwap.reloadConfig(s.server());
				helper.assertTrue(result.error() != null, "a broken file was accepted");
				helper.assertTrue(DamagePlayerSwap.config() == before, "a broken file changed the settings");
				helper.assertTrue(Files.readString(path).equals("{ \"enabled\": false, broken"), "the broken file was rewritten");
			} finally {
				if (saved != null) {
					Files.write(path, saved);
				} else {
					Files.deleteIfExists(path);
				}
			}
		} catch (IOException e) {
			helper.fail("config file: " + e);
		}
		s.finish();
	}

	@GameTest
	public void realReloadReadsChatBroadcast(GameTestHelper helper) {
		Setup s = new Setup(helper);
		Path path = DamagePlayerSwap.configPath();
		try {
			byte[] saved = Files.exists(path) ? Files.readAllBytes(path) : null;
			try {
				Files.createDirectories(path.getParent());
				Files.writeString(path, "{\"configVersion\": 1, \"chatBroadcast\": true}");
				DpsCommand.ReloadResult result = DamagePlayerSwap.reloadConfig(s.server());
				helper.assertTrue(result.error() == null, "reload failed: " + result.error());
				helper.assertTrue(DamagePlayerSwap.config().chatBroadcast(), "chatBroadcast was not read");
				helper.assertTrue(DpsCommand.chatStatus(DamagePlayerSwap.config()) == Messages.STATUS_CHAT_EVERYONE,
						"the status line ignores chatBroadcast");
				helper.assertTrue(Files.readString(path).contains("\"_help_chatBroadcast\""), "the file was not completed");
			} finally {
				if (saved != null) {
					Files.write(path, saved);
				} else {
					Files.deleteIfExists(path);
				}
				// The mod's own settings back to the file's (the mod's service is paused in the gametests anyway).
				DamagePlayerSwap.reloadConfig(s.server());
			}
		} catch (IOException e) {
			helper.fail("config file: " + e);
		}
		s.finish();
	}

	@GameTest
	public void pauseResumeStatusAndReload(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.player(1.5, 2, 1.5, 0, 0);
		String[] reloadError = {null};
		int[] reloads = {0};
		// The test's own service behind the command: /dps on the real dispatcher would pause the mod's
		// own service, which the other tests rely on being paused.
		CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
		DpsCommand.register(dispatcher, new DpsCommand.Target(s.service, s.config::get, server -> {
			reloads[0]++;
			return new DpsCommand.ReloadResult(reloadError[0], 0);
		}));
		CommandSourceStack op = s.server().createCommandSourceStack().withSuppressedOutput();
		try {
			helper.assertTrue(dispatcher.execute("dps status", op) == 1, "status should say swaps are on");
			helper.assertTrue(dispatcher.execute("dps", op) == 1 && dispatcher.execute("damageplayerswap", op) == 1,
					"a bare /dps should show the status");
			helper.assertTrue(dispatcher.execute("dps pause", op) == 1 && s.service.isPaused(), "pause did not pause");
			helper.assertTrue(dispatcher.execute("dps pause", op) == 0, "a second pause should fail");
			helper.assertTrue(dispatcher.execute("dps status", op) == 0, "status should say paused");
			helper.assertTrue(dispatcher.execute("damageplayerswap resume", op) == 1 && !s.service.isPaused(),
					"resume did not resume");
			helper.assertTrue(dispatcher.execute("dps resume", op) == 0, "a second resume should fail");

			helper.assertTrue(dispatcher.execute("dps reload", op) == 1 && reloads[0] == 1, "reload failed");
			reloadError[0] = "broken file";
			helper.assertTrue(dispatcher.execute("dps reload", op) == 0 && reloads[0] == 2, "a failed reload succeeded");

			s.service.setPaused(true);
			s.service.stopped();
			helper.assertTrue(!s.service.isPaused(), "the pause was kept after the server stopped");
		} catch (CommandSyntaxException e) {
			helper.fail("command failed: " + e.getMessage());
		}
		s.finish();
	}

	/** Moves {@code p} (no gravity) to {@code below} blocks under the lowest block height of its level. */
	private static Vec3 putBelowWorld(ServerPlayer p, double below) {
		Vec3 pos = new Vec3(p.getX(), p.level().getMinY() - below, p.getZ());
		p.snapTo(pos.x, pos.y, pos.z, p.getYRot(), p.getXRot());
		return pos;
	}

	@GameTest
	public void playerBelowTheWorldIsNotSwapped(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		LivingEntity cow = s.mob("cow", 3.5, 2, 3.5);
		Vec3 posB = b.position();
		// Not deep enough for vanilla's own void kill (64 blocks under the bottom), and a generic hit, so the
		// void damage type rule plays no part.
		Vec3 posA = putBelowWorld(a, 5);
		helper.assertTrue(s.hit(a, s.generic()).isEmpty(), "a player below the world was swapped with a player");
		helper.assertTrue(!s.service.hasCooldownEntry(a.getUUID()), "the hit below the world used up the cooldown");
		// No player partner, and a mob (no gravity) right next to a in the air down there: without the rule
		// the mob fallback would swap with it (nobody would be stuck in blocks).
		s.config(mobs(true, 16, false));
		s.players.remove(b);
		cow.snapTo(posA.x + 2, posA.y, posA.z, 0, 0);
		Vec3 posCow = cow.position();
		helper.assertTrue(s.hit(a, s.generic()).isEmpty(), "a player below the world was swapped with a mob");
		s.players.add(b);
		assertAt(helper, a, posA, "a");
		assertAt(helper, b, posB, "b");
		assertAt(helper, cow, posCow, "the cow");
		s.finish();
	}

	@GameTest
	public void playerFallenBelowTheWorldBeforeTheSwapIsNotSwapped(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		ServerPlayer b = s.player(5.5, 2, 5.5, 0, 0);
		Vec3 posB = b.position();
		// The hit is noted in the world (a melee hit, a tick before its swap); then a falls out of it.
		s.service.onDamaged(a, s.generic(), 1.0F, 1.0F, false);
		Vec3 posA = putBelowWorld(a, 0.5);
		helper.assertTrue(s.service.processPending(s.server()).isEmpty(), "a player fallen below the world was swapped");
		assertAt(helper, a, posA, "a");
		assertAt(helper, b, posB, "b");
		s.finish();
	}

	/** Every damage type of the settings screen's switches (and the void row) exists in this version. */
	@GameTest
	public void settingsScreenDamageTypesExist(GameTestHelper helper) {
		var registry = helper.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.DAMAGE_TYPE);
		for (String id : DamageTypeToggles.shown()) {
			helper.assertTrue(registry.containsKey(Identifier.parse(id)), "unknown damage type " + id);
		}
		helper.succeed();
	}
}
