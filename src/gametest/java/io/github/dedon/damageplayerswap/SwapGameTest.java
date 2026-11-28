package io.github.dedon.damageplayerswap;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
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
		ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
			SwapService service = ROUTES.get(entity.getUUID());
			return service == null || service.allowDamage(entity, source, amount);
		});
	}

	/** One test's world: its players, its settings, its service. */
	private static final class Setup {
		final GameTestHelper helper;
		final List<ServerPlayer> players = new ArrayList<>();
		final AtomicReference<SwapConfig> config = new AtomicReference<>(SwapConfig.DEFAULTS);
		final SwapService service = new SwapService(config::get, server -> players, new Random(7));

		Setup(GameTestHelper helper) {
			this.helper = helper;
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
				keepFacing, d.chatMessages(), false);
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
		helper.assertTrue(a.fallDistance == 0 && b.fallDistance == 0, "fall distance not reset");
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
	public void ignoredDamageTypeDoesNotSwap(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		s.player(5.5, 2, 5.5, 0, 0);
		// The tag file loaded (one bad entry would make the whole tag fail to load).
		List<String> problems = s.service.damageTypeFilter().problems(SwapConfig.DEFAULTS, s.level().registryAccess());
		helper.assertTrue(problems.isEmpty(), "default list has problems: " + problems);

		helper.assertTrue(s.hit(a, s.level().damageSources().drown()).isEmpty(), "drowning swapped");
		helper.assertTrue(s.hit(a, s.level().damageSources().inWall()).isEmpty(), "suffocation swapped");
		helper.assertTrue(!s.service.hasCooldownEntry(a.getUUID()), "ignored damage used up the cooldown");
		helper.assertTrue(s.hit(a, s.level().damageSources().fall()).size() == 1, "fall damage should swap");

		s.config(with(0, false, true, List.of()));
		helper.assertTrue(s.hit(a, s.level().damageSources().drown()).size() == 1, "with [] drowning should swap");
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
	public void noFallDamageWhenSwappedIntoTheAir(GameTestHelper helper) {
		Setup s = new Setup(helper);
		s.config(with(0, false, true, SwapConfig.DEFAULT_IGNORED_DAMAGE_TYPES));
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		// b hangs in the air (flying, gliding, mid-jump): nothing under it.
		ServerPlayer b = s.player(5.5, 5, 5.5, 0, 0);
		helper.setBlock(new BlockPos(5, 4, 5), Blocks.AIR);
		helper.setBlock(new BlockPos(5, 3, 5), Blocks.AIR);
		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "no swap");
		helper.assertTrue(!a.onGround(), "a should be in the air after the swap");
		helper.assertTrue(s.service.isFallProtected(a.getUUID()), "a is not protected from the fall");

		float health = a.getHealth();
		boolean hurt = a.hurtServer(s.level(), s.level().damageSources().fall(), 6.0F);
		helper.assertTrue(!hurt && a.getHealth() == health, "the landing after the swap hurt");
		helper.assertTrue(s.service.processPending(s.server()).isEmpty(), "the cancelled fall caused a swap");
		helper.assertTrue(!s.service.isFallProtected(a.getUUID()), "the landing should use the protection up");
		s.finish();
	}

	@GameTest
	public void fallProtectionEndsOnLanding(GameTestHelper helper) {
		Setup s = new Setup(helper);
		ServerPlayer a = s.player(1.5, 2, 1.5, 0, 0);
		s.player(5.5, 5, 5.5, 0, 0);
		helper.setBlock(new BlockPos(5, 4, 5), Blocks.AIR);
		helper.setBlock(new BlockPos(5, 3, 5), Blocks.AIR);
		helper.assertTrue(s.hit(a, s.generic()).size() == 1, "no swap");
		helper.runAfterDelay(2, () -> {
			s.service.updateFallProtection(s.server());
			helper.assertTrue(s.service.isFallProtected(a.getUUID()), "protection ended while still in the air");
			a.setOnGround(true);
			s.service.updateFallProtection(s.server());
			helper.assertTrue(!s.service.isFallProtected(a.getUUID()), "protection did not end on landing");
			float health = a.getHealth();
			a.hurtServer(s.level(), s.level().damageSources().fall(), 2.0F);
			helper.assertTrue(a.getHealth() < health, "a later real fall must hurt");
			s.finish();
		});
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
}
