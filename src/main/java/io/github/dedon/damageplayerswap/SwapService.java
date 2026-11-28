package io.github.dedon.damageplayerswap;

import net.fabricmc.fabric.api.entity.FakePlayer;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

/**
 * Turns player damage into swaps. A hit is only noted in {@link #onDamaged} (from Fabric's
 * {@code ServerLivingEntityEvents.AFTER_DAMAGE}); the swaps are done at the end of the same server tick in
 * {@link #processPending}, outside of any entity or packet processing, so teleporting (even to another
 * dimension) never happens while the server is iterating its entities. Server thread only.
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
	// For /dps pause (a later step) and the gametests; never saved.
	private boolean paused = false;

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

	/** Does the swaps for this tick's hits (registered as {@code END_SERVER_TICK}). */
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
				done.add(new Swap(player, other));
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
}
