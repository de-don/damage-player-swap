package io.github.dedon.damageplayerswap;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.List;

/**
 * Every text the server sends (swap messages and {@code /dps} replies), as translation keys with an
 * English fallback. The mod is server-side: a vanilla client has no {@code lang/*.json} of this mod and
 * shows the fallback; a client that has the mod installed shows its own language.
 *
 * <p>The fallbacks must match {@code en_us.json}; {@code MessagesTest} checks that, and that
 * {@code ru_ru.json} has every key with the same number of arguments.
 */
final class Messages {
	private Messages() {
	}

	/** One translatable message. Arguments are {@link Component}s, strings or numbers. */
	record Msg(String key, String fallback) {
		MutableComponent with(Object... args) {
			return Component.translatableWithFallback(key, fallback, args);
		}
	}

	private static final String P = DamagePlayerSwap.MOD_ID + ".";

	// --- Swaps (chatMessages): the swapped players ----------------------------------------------------------------------
	static final Msg SWAP_PLAYER = new Msg(P + "swap.player", "You took damage and swapped places with %s.");
	static final Msg SWAP_PARTNER = new Msg(P + "swap.partner", "%s took damage and swapped places with you.");
	static final Msg SWAP_MOB = new Msg(P + "swap.mob", "You took damage and swapped places with %s (no other player to swap with).");
	// --- Swaps (chatBroadcast): everybody else -----------------------------------------------------
	static final Msg SWAP_BROADCAST = new Msg(P + "swap.broadcast", "%s took damage and swapped places with %s.");
	static final Msg SWAP_BROADCAST_MOB = new Msg(P + "swap.broadcast_mob",
			"%s took damage and swapped places with a creature nearby: %s.");

	// --- /dps (permission level 2) -----------------------------------------------------------------
	static final Msg STATUS_ON = new Msg(P + "command.status.on", "Swapping on damage: on.");
	static final Msg STATUS_DISABLED = new Msg(P + "command.status.disabled",
			"Swapping on damage: off (\"enabled\": false in the config).");
	static final Msg STATUS_PAUSED = new Msg(P + "command.status.paused",
			"Swapping on damage: PAUSED until /dps resume or the server stops.");
	static final Msg STATUS_PLAYERS = new Msg(P + "command.status.players",
			"Players in play (alive, not spectating, all dimensions): %s of %s online. Cooldown: %s ticks per player.");
	static final Msg STATUS_SAME_DIMENSION = new Msg(P + "command.status.same_dimension",
			"Only players in the same dimension are swapped with each other (the count above is for all dimensions).");
	static final Msg STATUS_MOBS_ON = new Msg(P + "command.status.mobs_on",
			"Mob fallback: on, mobs within %s blocks.");
	static final Msg STATUS_MOBS_OFF = new Msg(P + "command.status.mobs_off", "Mob fallback: off.");
	static final Msg STATUS_CHAT_EVERYONE = new Msg(P + "command.status.chat_everyone",
			"Chat messages about swaps: to every player on the server.");
	static final Msg STATUS_CHAT_SWAPPED = new Msg(P + "command.status.chat_swapped",
			"Chat messages about swaps: only to the swapped players.");
	static final Msg STATUS_CHAT_OFF = new Msg(P + "command.status.chat_off", "Chat messages about swaps: off.");

	static final Msg PAUSE_DONE = new Msg(P + "command.pause.done",
			"Swapping on damage paused (until /dps resume or the server stops).");
	static final Msg PAUSE_ALREADY = new Msg(P + "command.pause.already", "Already paused.");
	static final Msg RESUME_DONE = new Msg(P + "command.resume.done", "Swapping on damage resumed.");
	static final Msg RESUME_ALREADY = new Msg(P + "command.resume.already", "Not paused.");

	static final Msg RELOAD_DONE = new Msg(P + "command.reload.done", "Config reloaded.");
	static final Msg RELOAD_WARNINGS = new Msg(P + "command.reload.warnings",
			"Config reloaded with %s warning(s); see the server log.");
	static final Msg RELOAD_FAILED = new Msg(P + "command.reload.failed",
			"Config NOT reloaded, the current settings are kept: %s");

	/** All of the above, for the test that compares them with the language files. */
	static final List<Msg> ALL = List.of(
			SWAP_PLAYER, SWAP_PARTNER, SWAP_MOB, SWAP_BROADCAST, SWAP_BROADCAST_MOB,
			STATUS_ON, STATUS_DISABLED, STATUS_PAUSED, STATUS_PLAYERS, STATUS_SAME_DIMENSION,
			STATUS_MOBS_ON, STATUS_MOBS_OFF, STATUS_CHAT_EVERYONE, STATUS_CHAT_SWAPPED, STATUS_CHAT_OFF,
			PAUSE_DONE, PAUSE_ALREADY, RESUME_DONE, RESUME_ALREADY,
			RELOAD_DONE, RELOAD_WARNINGS, RELOAD_FAILED);
}
