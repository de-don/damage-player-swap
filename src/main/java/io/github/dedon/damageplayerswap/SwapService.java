package io.github.dedon.damageplayerswap;

import net.fabricmc.fabric.api.entity.FakePlayer;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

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
 * <p>No recursion: hits that arrive while swaps are being done are ignored, and a player takes part in
 * at most one swap per tick (as the damaged one or as the partner).
 */
final class SwapService {
	/** One done swap, for logging and tests. */
	record Swap(ServerPlayer player, ServerPlayer partner) {
	}

	private final Supplier<SwapConfig> config;
	private final Function<MinecraftServer, List<ServerPlayer>> onlinePlayers;
	private final RandomGenerator random;
	private final DamageTypeFilter damageTypeFilter = new DamageTypeFilter();
	private final SwapCooldown<UUID> cooldown = new SwapCooldown<>();
	// Damaged players waiting for the end of the tick, in hit order; one entry per player.
	private final Map<UUID, ServerPlayer> pending = new LinkedHashMap<>();
	private boolean swapping = false;
	// For /dps pause (a later step) and the gametests; never saved, cleared when the server stops.
	private boolean paused = false;
	// Swapped players that may be falling where the partner was in the air.
	private final FallProtection<UUID> fallProtection = new FallProtection<>();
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
	 * Signature of Fabric's {@code AllowDamage}: cancels the fall damage of a player who was swapped into
	 * the air and has not landed since. The swap itself must not cause damage; the landing would.
	 */
	boolean allowDamage(LivingEntity entity, DamageSource source, float amount) {
		if (entity instanceof ServerPlayer player && source.is(DamageTypeTags.IS_FALL)
				&& fallProtection.consumeFall(player.getUUID())) {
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
			return;
		}
		Map<UUID, ServerPlayer> online = new HashMap<>();
		for (ServerPlayer p : onlinePlayers.apply(server)) {
			online.put(p.getUUID(), p);
		}
		fallProtection.update(server.getTickCount(), id -> {
			ServerPlayer p = online.get(id);
			if (p == null || p.isRemoved() || p.isDeadOrDying() || p.isSpectator()) {
				return FallProtection.State.GONE;
			}
			// Everything that ends a fall in vanilla (fall distance is reset or no fall damage follows).
			boolean settled = p.onGround() || p.isInWater() || p.isInLava() || p.onClimbable() || p.isPassenger()
					|| p.getAbilities().flying;
			return settled ? FallProtection.State.SETTLED : FallProtection.State.AIRBORNE;
		});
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
				if (partner.isEmpty() || partner.get().isRemoved() || partner.get().isDeadOrDying()) {
					continue; // nobody to swap with (the mob fallback comes in a later step)
				}
				ServerPlayer other = partner.get();
				String from = describe(player);
				String to = describe(other);
				if (!EntitySwapper.swap(player, other, cfg.keepFacing())) {
					DamagePlayerSwap.LOGGER.warn("Swap of {} and {} failed: a teleport was refused", from, to);
					continue;
				}
				swappedThisTick.add(id);
				swappedThisTick.add(other.getUUID().toString());
				cooldown.markSwapped(player.getUUID(), server.getTickCount());
				fallProtection.protect(player.getUUID(), server.getTickCount());
				fallProtection.protect(other.getUUID(), server.getTickCount());
				Swap swap = new Swap(player, other);
				done.add(swap);
				swapObserver.accept(swap);
				if (cfg.logging()) {
					DamagePlayerSwap.LOGGER.info("Swapped {} with {}", from, to);
				}
			}
		} finally {
			swapping = false;
		}
		return done;
	}

	private static String dimension(ServerPlayer p) {
		return p.level().dimension().identifier().toString();
	}

	private static String describe(ServerPlayer p) {
		return String.format(Locale.ROOT, "%s (%s %.1f %.1f %.1f)", p.getScoreboardName(), dimension(p), p.getX(), p.getY(), p.getZ());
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
