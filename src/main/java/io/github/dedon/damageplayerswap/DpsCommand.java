package io.github.dedon.damageplayerswap;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;

import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The {@code /damageplayerswap} command, alias {@code /dps}. Operators only (permission level 2, like
 * {@code /tp}); there is nothing for other players, so the whole command is hidden from them.
 * <ul>
 *     <li>{@code /dps status} (or just {@code /dps}): enabled/paused, players in play, cooldown, mob fallback,
 *         who gets chat messages about swaps.</li>
 *     <li>{@code /dps pause}, {@code /dps resume}: stop/restart swaps. Not saved: a pause ends when the
 *         server stops.</li>
 *     <li>{@code /dps reload}: re-read the config file. A file that can't be used keeps the current settings.</li>
 * </ul>
 * Every reply is translatable with an English fallback ({@link Messages}).
 */
final class DpsCommand {
	/** Outcome of a reload: {@code error} null means the new settings are in use. */
	record ReloadResult(String error, int warnings) {
	}

	/**
	 * What the command works on: the mod's own service and config in game; a test's own in the gametests.
	 *
	 * @param reload reads the config file again and applies it (if usable)
	 */
	record Target(SwapService service, Supplier<SwapConfig> config, Function<MinecraftServer, ReloadResult> reload) {
	}

	private DpsCommand() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher, Target target) {
		LiteralCommandNode<CommandSourceStack> root = dispatcher.register(Commands.literal("damageplayerswap")
				.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
				// Bare /damageplayerswap: the status, rather than "Unknown or incomplete command".
				.executes(ctx -> status(ctx, target))
				.then(Commands.literal("status").executes(ctx -> status(ctx, target)))
				.then(Commands.literal("pause").executes(ctx -> pause(ctx, target, true)))
				.then(Commands.literal("resume").executes(ctx -> pause(ctx, target, false)))
				.then(Commands.literal("reload").executes(ctx -> reload(ctx, target))));
		dispatcher.register(Commands.literal("dps")
				.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
				// A redirect node's own command runs when nothing follows it (bare /dps).
				.executes(ctx -> status(ctx, target))
				.redirect(root));
	}

	private static int status(CommandContext<CommandSourceStack> ctx, Target target) {
		CommandSourceStack source = ctx.getSource();
		SwapConfig cfg = target.config().get();
		SwapService.PlayerCount players = target.service().countPlayers(source.getServer());
		Messages.Msg state = !cfg.enabled() ? Messages.STATUS_DISABLED
				: target.service().isPaused() ? Messages.STATUS_PAUSED : Messages.STATUS_ON;
		source.sendSuccess(state::with, false);
		source.sendSuccess(() -> Messages.STATUS_PLAYERS.with(players.eligible(), players.online(), cfg.cooldownTicks()), false);
		if (cfg.sameDimensionOnly()) {
			source.sendSuccess(Messages.STATUS_SAME_DIMENSION::with, false);
		}
		source.sendSuccess(() -> cfg.mobFallback() ? Messages.STATUS_MOBS_ON.with(cfg.mobSearchRadius())
				: Messages.STATUS_MOBS_OFF.with(), false);
		source.sendSuccess(chatStatus(cfg)::with, false);
		// 1 = swaps can happen now (for /execute store success).
		return cfg.enabled() && !target.service().isPaused() ? 1 : 0;
	}

	/** The status line about chat messages: {@code chatBroadcast} reaches everyone, whatever {@code chatMessages} says. */
	static Messages.Msg chatStatus(SwapConfig cfg) {
		if (cfg.chatBroadcast()) {
			return Messages.STATUS_CHAT_EVERYONE;
		}
		return cfg.chatMessages() ? Messages.STATUS_CHAT_SWAPPED : Messages.STATUS_CHAT_OFF;
	}

	private static int pause(CommandContext<CommandSourceStack> ctx, Target target, boolean pause) {
		CommandSourceStack source = ctx.getSource();
		if (target.service().isPaused() == pause) {
			source.sendFailure((pause ? Messages.PAUSE_ALREADY : Messages.RESUME_ALREADY).with());
			return 0;
		}
		target.service().setPaused(pause);
		// Broadcast to the other operators and the server log, like vanilla admin commands.
		source.sendSuccess((pause ? Messages.PAUSE_DONE : Messages.RESUME_DONE)::with, true);
		return 1;
	}

	private static int reload(CommandContext<CommandSourceStack> ctx, Target target) {
		CommandSourceStack source = ctx.getSource();
		ReloadResult result = target.reload().apply(source.getServer());
		if (result.error() != null) {
			source.sendFailure(Messages.RELOAD_FAILED.with(result.error()));
			return 0;
		}
		source.sendSuccess(() -> result.warnings() == 0 ? Messages.RELOAD_DONE.with()
				: Messages.RELOAD_WARNINGS.with(result.warnings()), true);
		return 1;
	}
}
