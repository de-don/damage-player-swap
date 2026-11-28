package io.github.dedon.damageplayerswap;

import net.fabricmc.fabric.api.entity.FakePlayer;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

/**
 * Turns player damage into swaps. A hit is only noted in {@link #onDamaged} (from Fabric's
 * {@code ServerLivingEntityEvents.AFTER_DAMAGE}); the swaps are done at the end of the same server tick in
 * {@link #processPending}, outside of any entity or packet processing, so teleporting (even to another
 * dimension) never happens while the server is iterating its entities. Server thread only.
 *
 * <p>"Same tick": hits during entity ticking are swapped at the end of that tick. Melee hits arrive with
 * packets, which the server handles between two ticks; those are swapped at the end of the next tick
 * (at most 50 ms later), and their cooldown counts from that tick.
 *
 * <p>No recursion: hits that arrive while swaps are being done are ignored, and a player (or mob) takes
 * part in at most one swap per tick (as the damaged one or as the partner).
 *
 * <p>Mob fallback: a damaged player with no eligible player partner swaps with a random living non-player
 * entity within {@code mobSearchRadius} blocks in their own level ({@link MobPicker}); entity types in
 * {@link #NEVER_SWAP} are never picked. Mobs are tried in random order, and only a mob whose spot is safe
 * for the player (and where neither would be stuck in blocks, see {@link EntitySwapper#planWithMob}) is
 * swapped with; if none is, nothing happens.
 */
final class SwapService {
	/** Entity types the mob fallback never picks: bosses and living entities that are not creatures. */
	static final TagKey<EntityType<?>> NEVER_SWAP =
			TagKey.create(Registries.ENTITY_TYPE, Identifier.fromNamespaceAndPath(DamagePlayerSwap.MOD_ID, "never_swap"));

	/** One done swap, for tests. {@code partner} is another player, or a mob for the mob fallback. */
	record Swap(ServerPlayer player, LivingEntity partner) {
		boolean withMob() {
			return !(partner instanceof ServerPlayer);
		}
	}

	private final Supplier<SwapConfig> config;
	private final Function<MinecraftServer, List<ServerPlayer>> onlinePlayers;
	private final RandomGenerator random;
	private final DamageTypeFilter damageTypeFilter = new DamageTypeFilter();
	private final SwapCooldown<UUID> cooldown = new SwapCooldown<>();
	// Damaged players waiting for the end of the tick, in hit order; one entry per player.
	private final Map<UUID, ServerPlayer> pending = new LinkedHashMap<>();
	private boolean swapping = false;
	// /dps pause, and the gametests; never saved, cleared when the server stops.
	private boolean paused = false;
	// Swapped players and mobs that may be falling where the partner was in the air.
	private final FallProtection<UUID> fallProtection = new FallProtection<>();
	// The protected mobs themselves (players are looked up in the player list).
	private final Map<UUID, LivingEntity> protectedMobs = new HashMap<>();
	// Which entities the mob fallback may see at all. Gametests only: tests run side by side in one level.
	private Predicate<Entity> mobFilter = e -> true;
	// Called inside the swap (while hits are ignored), after each done swap. Gametests only for now.
	private Consumer<Swap> swapObserver = swap -> { };

	/**
	 * @param config        the current settings, read on every hit
	 * @param onlinePlayers the possible partners (the server's player list in game)
	 * @param random        picks the partner
	 */
	SwapService(Supplier<SwapConfig> config, Function<MinecraftServer, List<ServerPlayer>> onlinePlayers,
	            RandomGenerator random) {
		this.config = config;
		this.onlinePlayers = onlinePlayers;
		this.random = random;
	}

	/**
	 * Notes a hit. Signature of Fabric's {@code AfterDamage}: it runs at the very end of
	 * {@code LivingEntity.hurtServer}, after the hit was applied and, if it was lethal, after
	 * {@code die()}; it does not run for hits that were cancelled or did nothing (invulnerable, already dead).
	 */
	void onDamaged(LivingEntity entity, DamageSource source, float baseDamageTaken, float damageTaken, boolean blocked) {
		if (swapping) return; // something during a swap hurt someone: no swap from a swap
		// Fabric fake players are machines (block breakers, ...), not players taking damage.
		if (!(entity instanceof ServerPlayer player) || player instanceof FakePlayer) return;
		SwapConfig cfg = config.get();
		if (!cfg.enabled() || paused) return;
		// Fully blocked by a shield, or reduced to nothing by armor/resistance: no damage taken.
		if (blocked || damageTaken <= 0.0F) return;
		// The hit killed the player (health <= 0 now). A totem of undying has already set health back to 1
		// at this point, so a player saved by a totem counts as alive and is swapped.
		if (player.isDeadOrDying() || player.isRemoved()) return;
		if (player.isSpectator()) return;
		// Checked before the cooldown so ignored damage doesn't use it up.
		if (damageTypeFilter.ignores(source, cfg)) return;
		long now = player.level().getServer().getTickCount();
		if (!cooldown.isReady(player.getUUID(), now, cfg.cooldownTicks())) return;
		pending.putIfAbsent(player.getUUID(), player);
	}

	/**
	 * Signature of Fabric's {@code AllowDamage}: cancels the fall damage of a player or mob that was swapped
	 * into the air and has not landed since. The swap itself must not cause damage; the landing would.
	 */
	boolean allowDamage(LivingEntity entity, DamageSource source, float amount) {
		if (!fallProtection.isEmpty() && source.is(DamageTypeTags.IS_FALL) && fallProtection.consumeFall(entity.getUUID())) {
			return false;
		}
		return true;
	}

	/** {@code END_SERVER_TICK}: this tick's swaps, then the fall protections of players who have landed. */
	List<Swap> endTick(MinecraftServer server) {
		List<Swap> done = processPending(server);
		updateFallProtection(server);
		return done;
	}

	void updateFallProtection(MinecraftServer server) {
		if (fallProtection.isEmpty()) {
			// A protection used up by allowDamage leaves its mob here; drop it too.
			protectedMobs.clear();
			return;
		}
		Map<UUID, ServerPlayer> online = new HashMap<>();
		for (ServerPlayer p : onlinePlayers.apply(server)) {
			online.put(p.getUUID(), p);
		}
		fallProtection.update(server.getTickCount(), id -> {
			LivingEntity e = online.containsKey(id) ? online.get(id) : protectedMobs.get(id);
			// A mob that changed dimension (portal) is a new entity; the old one is removed.
			if (e == null || e.isRemoved() || e.isDeadOrDying() || e.isSpectator()) {
				return FallProtection.State.GONE;
			}
			// Everything that ends a fall in vanilla (fall distance is reset or no fall damage follows).
			boolean settled = e.onGround() || e.isInWater() || e.isInLava() || e.onClimbable() || e.isPassenger()
					|| (e instanceof Player p && p.getAbilities().flying);
			return settled ? FallProtection.State.SETTLED : FallProtection.State.AIRBORNE;
		});
		protectedMobs.keySet().removeIf(id -> !fallProtection.isProtected(id));
	}

	/** Does the swaps for this tick's hits (from {@link #endTick}). */
	List<Swap> processPending(MinecraftServer server) {
		if (pending.isEmpty()) {
			return List.of();
		}
		List<ServerPlayer> damaged = new ArrayList<>(pending.values());
		pending.clear();
		SwapConfig cfg = config.get();
		if (!cfg.enabled() || paused) {
			return List.of();
		}

		List<Swap> done = new ArrayList<>();
		Set<String> swappedThisTick = new HashSet<>();
		List<PartnerPicker.Candidate<ServerPlayer>> candidates = new ArrayList<>();
		for (ServerPlayer p : onlinePlayers.apply(server)) {
			if (!(p instanceof FakePlayer)) {
				candidates.add(new PartnerPicker.Candidate<>(p, p.getUUID().toString(), dimension(p),
						!p.isDeadOrDying() && !p.isRemoved(), p.isSpectator()));
			}
		}

		swapping = true;
		try {
			for (ServerPlayer player : damaged) {
				String id = player.getUUID().toString();
				// Died later in the same tick, left, or already moved by an earlier swap of this tick.
				if (swappedThisTick.contains(id) || player.isDeadOrDying() || player.isRemoved() || player.isSpectator()) {
					continue;
				}
				// Candidates are a snapshot from the start; partners swapped since are excluded by id.
				Optional<ServerPlayer> partner = PartnerPicker.pick(id, dimension(player), candidates, swappedThisTick,
						cfg.sameDimensionOnly(), random);
				LivingEntity other = null;
				EntitySwapper.Plan mobPlan = null;
				if (partner.isPresent()) {
					other = partner.get();
				} else if (cfg.mobFallback()) {
					// No eligible player (alone, all spectators, all elsewhere with sameDimensionOnly, or all
					// already swapped this tick): a random mob nearby, in the player's own level, whose spot
					// is safe for the player.
					mobPlan = planMobSwap(player, swappedThisTick, cfg);
					if (mobPlan != null) {
						other = (LivingEntity) mobPlan.b();
					}
				}
				if (other == null || other.isRemoved() || other.isDeadOrDying()) {
					continue; // nobody to swap with
				}
				String from = describe(player);
				String to = describe(other);
				boolean swapped = mobPlan != null ? EntitySwapper.swap(mobPlan, cfg.keepFacing())
						: EntitySwapper.swap(player, other, cfg.keepFacing());
				if (!swapped) {
					DamagePlayerSwap.LOGGER.warn("Swap of {} and {} failed: a teleport was refused", from, to);
					continue;
				}
				long now = server.getTickCount();
				swappedThisTick.add(id);
				swappedThisTick.add(other.getUUID().toString());
				cooldown.markSwapped(player.getUUID(), now);
				fallProtection.protect(player.getUUID(), now);
				fallProtection.protect(other.getUUID(), now);
				Swap swap = new Swap(player, other);
				if (swap.withMob()) {
					protectedMobs.put(other.getUUID(), other);
				}
				done.add(swap);
				swapObserver.accept(swap);
				if (cfg.logging()) {
					DamagePlayerSwap.LOGGER.info(swap.withMob() ? "Swapped {} with the mob {} (no player to swap with)"
							: "Swapped {} with {}", from, to);
				}
				if (cfg.chatMessages()) {
					tell(swap);
				}
			}
		} finally {
			swapping = false;
		}
		return done;
	}

	/**
	 * At most this many mobs are checked for a safe swap per damaged player; each check looks at blocks
	 * down to the bottom of the world in the worst case.
	 */
	static final int MAX_MOB_TRIES = 16;

	/**
	 * A swap with a random {@link MobPicker eligible} living non-player entity within {@code mobSearchRadius}
	 * blocks of the player, in the player's level, that is {@link EntitySwapper#planWithMob safe}; mobs are
	 * tried in random order. Null if there is none. Only loaded entities are seen.
	 */
	private EntitySwapper.Plan planMobSwap(ServerPlayer player, Set<String> excluded, SwapConfig cfg) {
		List<LivingEntity> mobs = mobsInRandomOrder(player, excluded, cfg.mobSearchRadius());
		for (LivingEntity mob : mobs) {
			EntitySwapper.Plan plan = EntitySwapper.planWithMob(player, mob);
			if (plan != null) {
				return plan;
			}
		}
		if (!mobs.isEmpty() && cfg.logging()) {
			DamagePlayerSwap.LOGGER.info("No swap for {}: no spot of the {} mob(s) tried nearby is safe",
					describe(player), mobs.size());
		}
		return null;
	}

	private List<LivingEntity> mobsInRandomOrder(ServerPlayer player, Set<String> excluded, int radius) {
		ServerLevel level = player.level();
		Vec3 center = player.position();
		// The box only narrows the lookup to the nearby entity sections; MobPicker cuts it to a sphere.
		AABB box = new AABB(center, center).inflate(radius);
		Entity root = player.getRootVehicle();
		List<MobPicker.Candidate<LivingEntity>> candidates = new ArrayList<>();
		// Players (including Fabric fake players) are never mobs; other mods' player-like entities that are
		// not Player subclasses count as mobs.
		for (LivingEntity e : level.getEntities(EntityTypeTest.forClass(LivingEntity.class), box,
				e -> !(e instanceof Player) && mobFilter.test(e))) {
			candidates.add(new MobPicker.Candidate<>(e, e.getUUID().toString(), e.distanceToSqr(center),
					e.isAlive() && !e.isDeadOrDying(), BuiltInRegistries.ENTITY_TYPE.wrapAsHolder(e.getType()).is(NEVER_SWAP),
					e.getRootVehicle() == root));
		}
		return MobPicker.inRandomOrder(candidates, excluded, radius, MAX_MOB_TRIES, random);
	}

	/** {@code chatMessages}: the damaged player, and a player partner, are told what happened. */
	private static void tell(Swap swap) {
		if (swap.partner() instanceof ServerPlayer partner) {
			swap.player().sendSystemMessage(Messages.SWAP_PLAYER.with(partner.getDisplayName()));
			partner.sendSystemMessage(Messages.SWAP_PARTNER.with(swap.player().getDisplayName()));
		} else {
			swap.player().sendSystemMessage(Messages.SWAP_MOB.with(swap.partner().getDisplayName()));
		}
	}

	private static String dimension(Entity e) {
		return e.level().dimension().identifier().toString();
	}

	private static String describe(Entity e) {
		String name = e instanceof Player p ? p.getScoreboardName()
				: e.getName().getString() + " [" + BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()) + "]";
		return String.format(Locale.ROOT, "%s (%s %.1f %.1f %.1f)", name, dimension(e), e.getX(), e.getY(), e.getZ());
	}

	/**
	 * For {@code /dps status}: players in play (alive, not spectators, in any dimension; the asking operator
	 * included, they can be swapped too) of all online players.
	 */
	record PlayerCount(int eligible, int online) {
	}

	PlayerCount countPlayers(MinecraftServer server) {
		int eligible = 0;
		int online = 0;
		for (ServerPlayer p : onlinePlayers.apply(server)) {
			if (p instanceof FakePlayer) {
				continue;
			}
			online++;
			if (!p.isDeadOrDying() && !p.isRemoved() && !p.isSpectator()) {
				eligible++;
			}
		}
		return new PlayerCount(eligible, online);
	}

	DamageTypeFilter damageTypeFilter() {
		return damageTypeFilter;
	}

	void setPaused(boolean paused) {
		this.paused = paused;
	}

	boolean isPaused() {
		return paused;
	}

	/** Whether {@code player} would have their next fall damage cancelled. For gametests. */
	boolean isFallProtected(UUID player) {
		return fallProtection.isProtected(player);
	}

	/** Limits what the mob fallback may pick. For gametests: other tests' mobs stand in the same level. */
	void setMobFilter(Predicate<Entity> filter) {
		this.mobFilter = filter;
	}

	/** Called after each swap, while hits are still ignored. For gametests (the "no recursion" test). */
	void setSwapObserver(Consumer<Swap> observer) {
		this.swapObserver = observer;
	}

	/** Whether {@code player} is on cooldown bookkeeping (caused a swap). For gametests. */
	boolean hasCooldownEntry(UUID player) {
		return cooldown.has(player);
	}

	/** A player left: forget their cooldown and any hit not yet handled. */
	void forget(UUID player) {
		cooldown.forget(player);
		pending.remove(player);
		fallProtection.forget(player);
	}

	/** Server start/stop: nothing carries over to the next world. */
	void reset() {
		cooldown.clear();
		pending.clear();
		fallProtection.clear();
		protectedMobs.clear();
		swapping = false;
	}

	/**
	 * Server stopped: also ends a pause ({@code /dps pause} is not saved, so in single player it must not
	 * survive leaving the world). Not done on start: the gametests pause the mod's service before that.
	 */
	void stopped() {
		reset();
		paused = false;
	}
}
