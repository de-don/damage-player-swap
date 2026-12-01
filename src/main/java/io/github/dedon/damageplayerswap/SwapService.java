package io.github.dedon.damageplayerswap;

import net.fabricmc.fabric.api.entity.FakePlayer;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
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
 * {@link #NEVER_SWAP} (bosses) are never picked. Mobs are tried in random order, and a mob where the player
 * or the mob would be stuck in blocks (no free spot nearby, {@link EntitySwapper#planWithMob}) is skipped.
 * By default the mob's spot is not checked otherwise: lava or the void there are the player's problem. With
 * {@code safeMobSpotCheck} on, only a mob whose spot is also safe for the player is swapped with. If no mob
 * fits, nothing happens.
 *
 * <p>No fall protection: fall distance is kept through a swap, so a landing after it hurts as usual.
 *
 * <p>Below the world: a player whose feet are below the lowest block height of their level
 * ({@link WorldBottom}) is not swapped, neither with a player nor with a mob, so nobody is put into the void.
 * Checked when the hit is noted and again at the swap.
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
	// Which entities the mob fallback may see at all. Gametests only: tests run side by side in one level.
	private Predicate<Entity> mobFilter = e -> true;
	// Called inside the swap (while hits are ignored), after each done swap. Gametests only for now.
	private Consumer<Swap> swapObserver = swap -> { };
	// Sends one chat line to one player. Gametests replace it to see who is told what.
	private BiConsumer<ServerPlayer, Component> messenger = ServerPlayer::sendSystemMessage;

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
		// Falling into the void: a swap would put the partner there.
		if (belowWorld(player)) return;
		// Checked before the cooldown so ignored damage doesn't use it up.
		if (damageTypeFilter.ignores(source, cfg)) return;
		long now = player.level().getServer().getTickCount();
		if (!cooldown.isReady(player.getUUID(), now, cfg.cooldownTicks())) return;
		pending.putIfAbsent(player.getUUID(), player);
	}

	/** {@code END_SERVER_TICK}: this tick's swaps. */
	List<Swap> endTick(MinecraftServer server) {
		return processPending(server);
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
				// Fell below the world since the hit (melee hits are noted a tick earlier).
				if (belowWorld(player)) {
					if (cfg.logging()) {
						DamagePlayerSwap.LOGGER.info("No swap for {}: below the bottom of the world", describe(player));
					}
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
					// already swapped this tick): a random mob nearby, in the player's own level, that neither
					// would be stuck in blocks with (with safeMobSpotCheck: also safe for the player).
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
				Swap swap = new Swap(player, other);
				done.add(swap);
				swapObserver.accept(swap);
				if (cfg.logging()) {
					DamagePlayerSwap.LOGGER.info(swap.withMob() ? "Swapped {} with the mob {} (no player to swap with)"
							: "Swapped {} with {}", from, to);
				}
				if (cfg.chatMessages() || cfg.chatBroadcast()) {
					tell(swap, server, cfg);
				}
			}
		} finally {
			swapping = false;
		}
		return done;
	}

	/**
	 * At most this many mobs are tried per damaged player; with {@code safeMobSpotCheck} each check looks at
	 * blocks down to the bottom of the world in the worst case.
	 */
	static final int MAX_MOB_TRIES = 16;

	/**
	 * A swap with a random {@link MobPicker eligible} living non-player entity within {@code mobSearchRadius}
	 * blocks of the player, in the player's level, that {@link EntitySwapper#planWithMob fits} (neither stuck
	 * in blocks; with {@code safeMobSpotCheck} also safe for the player); mobs are tried in random order.
	 * Null if there is none. Only loaded entities are seen.
	 */
	private EntitySwapper.Plan planMobSwap(ServerPlayer player, Set<String> excluded, SwapConfig cfg) {
		List<LivingEntity> mobs = mobsInRandomOrder(player, excluded, cfg.mobSearchRadius(), MAX_MOB_TRIES);
		for (LivingEntity mob : mobs) {
			EntitySwapper.Plan plan = EntitySwapper.planWithMob(player, mob, cfg.safeMobSpotCheck());
			if (plan != null) {
				return plan;
			}
		}
		if (!mobs.isEmpty() && cfg.logging()) {
			DamagePlayerSwap.LOGGER.info(cfg.safeMobSpotCheck()
							? "No swap for {}: no spot of the {} mob(s) tried nearby is safe"
							: "No swap for {}: each of the {} mob(s) tried nearby would be stuck in blocks",
					describe(player), mobs.size());
		}
		return null;
	}

	/** Up to {@code max} eligible mobs near {@code player}, in random order (only loaded entities are seen). */
	private List<LivingEntity> mobsInRandomOrder(ServerPlayer player, Set<String> excluded, int radius, int max) {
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
		return MobPicker.inRandomOrder(candidates, excluded, radius, max, random);
	}

	/**
	 * {@code chatMessages}: the damaged player, and a player partner, are told what happened.
	 * {@code chatBroadcast}: every player on the server is told; nobody gets two lines ({@link ChatRecipients}).
	 * Sent to each player directly, not with {@code PlayerList.broadcastSystemMessage}, which would also
	 * copy every line into the server log (the log is {@code logging}'s job).
	 */
	private void tell(Swap swap, MinecraftServer server, SwapConfig cfg) {
		ServerPlayer player = swap.player();
		ServerPlayer playerPartner = swap.partner() instanceof ServerPlayer p ? p : null;
		List<ServerPlayer> online = new ArrayList<>();
		if (cfg.chatBroadcast()) {
			for (ServerPlayer p : onlinePlayers.apply(server)) {
				if (!(p instanceof FakePlayer)) {
					online.add(p);
				}
			}
		}
		Map<ServerPlayer, ChatRecipients.Line> lines =
				ChatRecipients.of(player, playerPartner, online, cfg.chatMessages(), cfg.chatBroadcast());
		for (Map.Entry<ServerPlayer, ChatRecipients.Line> e : lines.entrySet()) {
			Component partnerName = playerPartner != null ? playerPartner.getDisplayName() : swap.partner().getDisplayName();
			Component text = switch (e.getValue()) {
				case DAMAGED -> playerPartner != null ? Messages.SWAP_PLAYER.with(player.getDisplayName(), partnerName)
						: Messages.SWAP_MOB.with(player.getDisplayName(), partnerName);
				case PARTNER -> Messages.SWAP_PARTNER.with(player.getDisplayName(), partnerName);
				case BROADCAST -> playerPartner != null
						? Messages.SWAP_BROADCAST.with(player.getDisplayName(), partnerName)
						: Messages.SWAP_BROADCAST_MOB.with(player.getDisplayName(), partnerName);
			};
			messenger.accept(e.getKey(), text);
		}
	}

	/** {@link WorldBottom}: feet below the lowest block height of the player's level. */
	private static boolean belowWorld(ServerPlayer player) {
		return WorldBottom.isBelow(player.getY(), player.level().getMinY());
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

	/** Limits what the mob fallback may pick. For gametests: other tests' mobs stand in the same level. */
	void setMobFilter(Predicate<Entity> filter) {
		this.mobFilter = filter;
	}

	/** Called after each swap, while hits are still ignored. For gametests (the "no recursion" test). */
	void setSwapObserver(Consumer<Swap> observer) {
		this.swapObserver = observer;
	}

	/** Replaces how chat lines are sent. For gametests: who is told what about a swap. */
	void setMessenger(BiConsumer<ServerPlayer, Component> messenger) {
		this.messenger = messenger;
	}

	/** Whether {@code player} is on cooldown bookkeeping (caused a swap). For gametests. */
	boolean hasCooldownEntry(UUID player) {
		return cooldown.has(player);
	}

	/** A player left: forget their cooldown and any hit not yet handled. */
	void forget(UUID player) {
		cooldown.forget(player);
		pending.remove(player);
	}

	/** Server start/stop: nothing carries over to the next world. */
	void reset() {
		cooldown.clear();
		pending.clear();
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
