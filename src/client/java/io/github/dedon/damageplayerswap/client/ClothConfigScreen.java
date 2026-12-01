package io.github.dedon.damageplayerswap.client;

import io.github.dedon.damageplayerswap.ConfigAccess;
import io.github.dedon.damageplayerswap.ConfigScreenTexts;
import io.github.dedon.damageplayerswap.SwapConfig;

import me.shedaniel.clothconfig2.api.AbstractConfigListEntry;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The Cloth Config settings screen: one entry per config key ({@link ConfigScreenTexts#SETTINGS}), editing
 * {@code config/damageplayerswap.json} of this game.
 *
 * <p>Links against Cloth Config, so it is only loaded after a check that Cloth is installed
 * ({@link ModMenuIntegration}, {@link DamagePlayerSwapClient}).
 *
 * <p>Saving writes the file and applies it ({@link ConfigAccess#save}): in a single player world (or a LAN
 * world this game hosts) on the running server, like {@code /dps reload}. On someone else's server the
 * screen says that the server's own config counts; saving there only changes this game's file.
 */
final class ClothConfigScreen {
	private ClothConfigScreen() {
	}

	/** The values on the screen; Cloth calls every entry's save consumer, then the saving runnable. */
	private static final class Values {
		boolean enabled;
		List<String> ignoredDamageTypes;
		int cooldownTicks;
		boolean sameDimensionOnly;
		boolean mobFallback;
		int mobSearchRadius;
		boolean safeMobSpotCheck;
		boolean keepFacing;
		boolean chatMessages;
		boolean chatBroadcast;
		boolean logging;

		Values(SwapConfig c) {
			enabled = c.enabled();
			ignoredDamageTypes = c.ignoredDamageTypes();
			cooldownTicks = c.cooldownTicks();
			sameDimensionOnly = c.sameDimensionOnly();
			mobFallback = c.mobFallback();
			mobSearchRadius = c.mobSearchRadius();
			safeMobSpotCheck = c.safeMobSpotCheck();
			keepFacing = c.keepFacing();
			chatMessages = c.chatMessages();
			chatBroadcast = c.chatBroadcast();
			logging = c.logging();
		}

		SwapConfig toConfig() {
			return new SwapConfig(enabled, ignoredDamageTypes, cooldownTicks, sameDimensionOnly, mobFallback,
					mobSearchRadius, safeMobSpotCheck, keepFacing, chatMessages, chatBroadcast, logging);
		}
	}

	static Screen create(Screen parent) {
		SwapConfig current = ConfigAccess.current();
		Values values = new Values(current);
		ConfigBuilder builder = ConfigBuilder.create()
				.setParentScreen(parent)
				.setTitle(Component.translatable(ConfigScreenTexts.TITLE));
		ConfigEntryBuilder entry = builder.entryBuilder();
		ConfigCategory category = builder.getOrCreateCategory(Component.translatable(ConfigScreenTexts.CATEGORY));

		if (onRemoteServer()) {
			category.addEntry(entry.startTextDescription(
					Component.translatable(ConfigScreenTexts.REMOTE).withStyle(ChatFormatting.YELLOW)).build());
		}
		category.addEntry(entry.startTextDescription(
				Component.translatable(ConfigScreenTexts.ABOUT).withStyle(ChatFormatting.GRAY)).build());
		for (String setting : ConfigScreenTexts.SETTINGS) {
			category.addEntry(entryFor(entry, setting, values));
		}
		builder.setSavingRunnable(() -> save(values.toConfig()));
		return builder.build();
	}

	/** One entry per config key; a key without an entry here fails as soon as the screen opens. */
	private static AbstractConfigListEntry<?> entryFor(ConfigEntryBuilder entry, String setting, Values v) {
		SwapConfig d = SwapConfig.DEFAULTS;
		return switch (setting) {
			case "enabled" -> toggle(entry, setting, v.enabled, d.enabled(), x -> v.enabled = x);
			case "ignoredDamageTypes" -> entry.startStrList(label(setting), new ArrayList<>(v.ignoredDamageTypes))
					.setDefaultValue(new ArrayList<>(d.ignoredDamageTypes()))
					.setTooltip(tooltip(setting))
					.setSaveConsumer(x -> v.ignoredDamageTypes = List.copyOf(x))
					.build();
			case "cooldownTicks" -> entry.startIntField(label(setting), v.cooldownTicks)
					.setDefaultValue(d.cooldownTicks())
					.setMin(0)
					.setTooltip(tooltip(setting))
					.setSaveConsumer(x -> v.cooldownTicks = x)
					.build();
			case "sameDimensionOnly" -> toggle(entry, setting, v.sameDimensionOnly, d.sameDimensionOnly(), x -> v.sameDimensionOnly = x);
			case "mobFallback" -> toggle(entry, setting, v.mobFallback, d.mobFallback(), x -> v.mobFallback = x);
			case "mobSearchRadius" -> entry.startIntField(label(setting), v.mobSearchRadius)
					.setDefaultValue(d.mobSearchRadius())
					.setMin(SwapConfig.MIN_MOB_SEARCH_RADIUS)
					.setMax(SwapConfig.MAX_MOB_SEARCH_RADIUS)
					.setTooltip(tooltip(setting))
					.setSaveConsumer(x -> v.mobSearchRadius = x)
					.build();
			case "safeMobSpotCheck" -> toggle(entry, setting, v.safeMobSpotCheck, d.safeMobSpotCheck(), x -> v.safeMobSpotCheck = x);
			case "keepFacing" -> toggle(entry, setting, v.keepFacing, d.keepFacing(), x -> v.keepFacing = x);
			case "chatMessages" -> toggle(entry, setting, v.chatMessages, d.chatMessages(), x -> v.chatMessages = x);
			case "chatBroadcast" -> toggle(entry, setting, v.chatBroadcast, d.chatBroadcast(), x -> v.chatBroadcast = x);
			case "logging" -> toggle(entry, setting, v.logging, d.logging(), x -> v.logging = x);
			default -> throw new IllegalStateException("No settings screen entry for config key " + setting);
		};
	}

	private static AbstractConfigListEntry<?> toggle(ConfigEntryBuilder entry, String setting, boolean value,
			boolean fallback, Consumer<Boolean> save) {
		return entry.startBooleanToggle(label(setting), value)
				.setDefaultValue(fallback)
				.setTooltip(tooltip(setting))
				.setSaveConsumer(save)
				.build();
	}

	private static Component label(String setting) {
		return Component.translatable(ConfigScreenTexts.label(setting));
	}

	private static Component tooltip(String setting) {
		return Component.translatable(ConfigScreenTexts.tooltip(setting));
	}

	/** Writes and applies; a failure (also in the log) is shown in the chat if a world is open. */
	private static void save(SwapConfig config) {
		Minecraft minecraft = Minecraft.getInstance();
		// The single player (or LAN host) server of this game, null otherwise.
		String error = ConfigAccess.save(config, minecraft.getSingleplayerServer());
		if (error != null && minecraft.player != null) {
			minecraft.player.sendSystemMessage(
					Component.translatable(ConfigScreenTexts.SAVE_FAILED, error).withStyle(ChatFormatting.RED));
		}
	}

	/** Connected to a server that is not this game's own (a dedicated server, or a LAN world as a guest). */
	private static boolean onRemoteServer() {
		Minecraft minecraft = Minecraft.getInstance();
		return minecraft.getConnection() != null && minecraft.getSingleplayerServer() == null;
	}
}
