package io.github.dedon.damageplayerswap.client;

import io.github.dedon.damageplayerswap.ConfigAccess;
import io.github.dedon.damageplayerswap.ConfigScreenTexts;
import io.github.dedon.damageplayerswap.DamageTypeToggles;
import io.github.dedon.damageplayerswap.SwapConfig;

import me.shedaniel.clothconfig2.api.AbstractConfigListEntry;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import me.shedaniel.clothconfig2.gui.entries.BooleanListEntry;
import me.shedaniel.clothconfig2.gui.entries.SubCategoryListEntry;
import me.shedaniel.clothconfig2.impl.builders.SubCategoryBuilder;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Cloth Config settings screen: one entry per config key ({@link ConfigScreenTexts#SETTINGS}), editing
 * {@code config/damageplayerswap.json} of this game.
 *
 * <p>Links against Cloth Config, so it is only loaded after a check that a usable Cloth is installed
 * ({@link ModMenuIntegration}, {@link DamagePlayerSwapClient#clothProblem}).
 *
 * <p>Saving writes the file and applies it ({@link ConfigAccess#save}): in a single player world (or a LAN
 * world this game hosts) on the running server, like {@code /dps reload}. On someone else's server the
 * screen says that the server's own config counts; saving there only changes this game's file.
 *
 * <p>The saved values are read from the entries themselves ({@code getValue()}) when Cloth runs the saving
 * runnable, so nothing depends on the order in which Cloth calls save consumers and the saving runnable
 * (the player's Cloth build may differ from the one this was compiled against).
 *
 * <p>{@code ignoredDamageTypes} is a collapsed section with one switch per common damage type
 * ({@link DamageTypeToggles}): on = that damage causes a swap. The file keeps its list of ids and tags;
 * entries no switch stands for (tags, other mods' ids, the void) are saved back unchanged.
 */
final class ClothConfigScreen {
	private ClothConfigScreen() {
	}

	static Screen create(Screen parent) {
		SwapConfig current = ConfigAccess.current();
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
		Map<String, AbstractConfigListEntry<?>> entries = new LinkedHashMap<>();
		Map<String, BooleanListEntry> damageTypes = new LinkedHashMap<>();
		for (String setting : ConfigScreenTexts.SETTINGS) {
			AbstractConfigListEntry<?> built = entryFor(entry, setting, current, damageTypes);
			entries.put(setting, built);
			category.addEntry(built);
		}
		// The list is re-read when saving, not taken from the screen's opening: a /dps reload or a hand edit in
		// between would otherwise be overwritten for the entries no switch stands for.
		builder.setSavingRunnable(() -> save(toConfig(entries, ConfigAccess.current().ignoredDamageTypes(),
				damageTypes)));
		return builder.build();
	}

	/** One entry per config key; a key without an entry here fails as soon as the screen opens. */
	private static AbstractConfigListEntry<?> entryFor(ConfigEntryBuilder entry, String setting, SwapConfig c,
			Map<String, BooleanListEntry> damageTypes) {
		SwapConfig d = SwapConfig.DEFAULTS;
		return switch (setting) {
			case "enabled" -> toggle(entry, setting, c.enabled(), d.enabled());
			case "ignoredDamageTypes" -> damageTypeSection(entry, c.ignoredDamageTypes(), damageTypes);
			case "cooldownTicks" -> entry.startIntField(label(setting), c.cooldownTicks())
					.setDefaultValue(d.cooldownTicks())
					.setMin(0)
					.setTooltip(tooltip(setting))
					.build();
			case "sameDimensionOnly" -> toggle(entry, setting, c.sameDimensionOnly(), d.sameDimensionOnly());
			case "mobFallback" -> toggle(entry, setting, c.mobFallback(), d.mobFallback());
			case "mobSearchRadius" -> entry.startIntField(label(setting), c.mobSearchRadius())
					.setDefaultValue(d.mobSearchRadius())
					.setMin(SwapConfig.MIN_MOB_SEARCH_RADIUS)
					.setMax(SwapConfig.MAX_MOB_SEARCH_RADIUS)
					.setTooltip(tooltip(setting))
					.build();
			case "safeMobSpotCheck" -> toggle(entry, setting, c.safeMobSpotCheck(), d.safeMobSpotCheck());
			case "keepFacing" -> toggle(entry, setting, c.keepFacing(), d.keepFacing());
			case "chatMessages" -> toggle(entry, setting, c.chatMessages(), d.chatMessages());
			case "chatBroadcast" -> toggle(entry, setting, c.chatBroadcast(), d.chatBroadcast());
			case "logging" -> toggle(entry, setting, c.logging(), d.logging());
			default -> throw new IllegalStateException("No settings screen entry for config key " + setting);
		};
	}

	/**
	 * The collapsed section of damage type switches. Each switch goes into {@code switches} (id -> entry) for
	 * the save. The void is shown as a locked row (always ignored), not as a switch: Cloth's enable
	 * {@code Requirement} (checked on every tick) plus {@code setEditable(false)} keep its button inactive.
	 */
	private static SubCategoryListEntry damageTypeSection(ConfigEntryBuilder entry, List<String> ignored,
			Map<String, BooleanListEntry> switches) {
		SubCategoryBuilder section = entry.startSubCategory(label("ignoredDamageTypes"))
				.setTooltip(tooltip("ignoredDamageTypes"))
				.setExpanded(false);
		section.add(entry.startTextDescription(
				Component.translatable(ConfigScreenTexts.DAMAGE_TYPES_HINT).withStyle(ChatFormatting.GRAY)).build());
		for (Map.Entry<String, Boolean> type : DamageTypeToggles.swapStates(ignored).entrySet()) {
			BooleanListEntry toggle = entry.startBooleanToggle(
							Component.translatable(ConfigScreenTexts.damageType(type.getKey())), type.getValue())
					.setDefaultValue(true)
					.setTooltip(Component.translatable(ConfigScreenTexts.DAMAGE_TYPE_TOOLTIP))
					.build();
			switches.put(type.getKey(), toggle);
			section.add(toggle);
		}
		BooleanListEntry voidRow = entry.startBooleanToggle(
						Component.translatable(ConfigScreenTexts.damageType(DamageTypeToggles.VOID)), false)
				.setDefaultValue(false)
				.setYesNoTextSupplier(value -> Component.translatable(ConfigScreenTexts.VOID_STATE)
						.withStyle(ChatFormatting.GRAY))
				.setTooltip(Component.translatable(ConfigScreenTexts.VOID_TOOLTIP))
				.setRequirement(() -> false)
				.build();
		voidRow.setEditable(false);
		section.add(voidRow);
		List<String> others = DamageTypeToggles.otherEntries(ignored);
		if (!others.isEmpty()) {
			section.add(entry.startTextDescription(Component.translatable(ConfigScreenTexts.OTHER_ENTRIES,
					String.join(", ", others)).withStyle(ChatFormatting.GRAY)).build());
		}
		List<String> tags = DamageTypeToggles.coveringTags(ignored);
		if (!tags.isEmpty()) {
			section.add(entry.startTextDescription(Component.translatable(ConfigScreenTexts.TAGS_WARNING,
					String.join(", ", tags)).withStyle(ChatFormatting.YELLOW)).build());
		}
		return section.build();
	}

	/** The values on the screen right now (Cloth only runs the saving runnable when every entry is valid). */
	private static SwapConfig toConfig(Map<String, AbstractConfigListEntry<?>> e, List<String> ignoredNow,
			Map<String, BooleanListEntry> damageTypes) {
		Map<String, Boolean> swaps = new LinkedHashMap<>();
		damageTypes.forEach((id, toggle) -> swaps.put(id, toggle.getValue()));
		return new SwapConfig(bool(e, "enabled"), DamageTypeToggles.apply(ignoredNow, swaps),
				integer(e, "cooldownTicks"),
				bool(e, "sameDimensionOnly"), bool(e, "mobFallback"), integer(e, "mobSearchRadius"),
				bool(e, "safeMobSpotCheck"), bool(e, "keepFacing"), bool(e, "chatMessages"),
				bool(e, "chatBroadcast"), bool(e, "logging"));
	}

	private static boolean bool(Map<String, AbstractConfigListEntry<?>> e, String setting) {
		return (Boolean) e.get(setting).getValue();
	}

	private static int integer(Map<String, AbstractConfigListEntry<?>> e, String setting) {
		return (Integer) e.get(setting).getValue();
	}

	private static AbstractConfigListEntry<?> toggle(ConfigEntryBuilder entry, String setting, boolean value,
			boolean fallback) {
		return entry.startBooleanToggle(label(setting), value)
				.setDefaultValue(fallback)
				.setTooltip(tooltip(setting))
				.build();
	}

	private static Component label(String setting) {
		return Component.translatable(ConfigScreenTexts.label(setting));
	}

	private static Component tooltip(String setting) {
		return Component.translatable(ConfigScreenTexts.tooltip(setting));
	}

	/**
	 * Writes and applies. A failure, or warnings about the saved values (an unknown damage type, ...), are
	 * shown in the chat if a world is open; the details are in the log.
	 */
	private static void save(SwapConfig config) {
		Minecraft minecraft = Minecraft.getInstance();
		// The single player (or LAN host) server of this game, null otherwise.
		String error = ConfigAccess.save(config, minecraft.getSingleplayerServer(),
				warnings -> minecraft.execute(() -> tell(minecraft,
						Component.translatable(ConfigScreenTexts.SAVED_WITH_WARNINGS, warnings)
								.withStyle(ChatFormatting.YELLOW))));
		if (error != null) {
			tell(minecraft, Component.translatable(ConfigScreenTexts.SAVE_FAILED, error).withStyle(ChatFormatting.RED));
		}
	}

	private static void tell(Minecraft minecraft, Component message) {
		if (minecraft.player != null) {
			minecraft.player.sendSystemMessage(message);
		}
	}

	/** Connected to a server that is not this game's own (a dedicated server, or a LAN world as a guest). */
	private static boolean onRemoteServer() {
		Minecraft minecraft = Minecraft.getInstance();
		return minecraft.getConnection() != null && minecraft.getSingleplayerServer() == null;
	}
}
