package io.github.dedon.damageplayerswap.client;

import io.github.dedon.damageplayerswap.ClothCompatibility;
import io.github.dedon.damageplayerswap.ConfigScreenTexts;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.Optional;

/**
 * The optional client part: a key binding that opens the settings screen, for players without Mod Menu.
 * Unbound by default (no clash with anything); set it in Options, Controls, "Damage Player Swap settings".
 * The swaps themselves need nothing on the client.
 */
public class DamagePlayerSwapClient implements ClientModInitializer {
	/** Cloth Config's mod id (its fabric.mod.json, 26.1.154). */
	static final String CLOTH_CONFIG_ID = "cloth-config";

	private static final KeyMapping OPEN_SETTINGS_KEY = new KeyMapping(
			ConfigScreenTexts.KEY_OPEN,
			-1, // unbound
			KeyMapping.Category.MISC);

	@Override
	public void onInitializeClient() {
		KeyMappingHelper.registerKeyMapping(OPEN_SETTINGS_KEY);
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (OPEN_SETTINGS_KEY.consumeClick()) {
				openSettings(client);
			}
		});
	}

	/**
	 * Why the settings screen can't be shown, or null if it can: Cloth Config is not installed, or the
	 * installed build is made for an older Minecraft and would crash this one when the screen closes
	 * ({@link ClothCompatibility}). Touches no Cloth class.
	 */
	static Component clothProblem() {
		Optional<ModContainer> cloth = FabricLoader.getInstance().getModContainer(CLOTH_CONFIG_ID);
		if (cloth.isEmpty()) {
			return Component.translatable(ConfigScreenTexts.NO_CLOTH);
		}
		String version = cloth.get().getMetadata().getVersion().getFriendlyString();
		if (!ClothCompatibility.usable(version, minecraftHasSetScreen())) {
			return Component.translatable(ConfigScreenTexts.OLD_CLOTH, version);
		}
		return null;
	}

	/** {@code Minecraft.setScreen(Screen)}: up to 26.1.2 (see {@link ScreenOpener}), what Cloth 26.1 calls. */
	private static boolean minecraftHasSetScreen() {
		try {
			Minecraft.class.getMethod("setScreen", Screen.class);
			return true;
		} catch (NoSuchMethodException e) {
			return false;
		}
	}

	private static void openSettings(Minecraft client) {
		// ClothConfigScreen is referenced only after this check, so without Cloth none of its classes load.
		Component problem = clothProblem();
		if (problem != null) {
			if (client.player != null) {
				client.player.sendSystemMessage(problem);
			}
			return;
		}
		// A key press only gets here with no screen open, so closing the settings returns to the game.
		Screen screen = createScreen(null);
		if (screen != null) {
			ScreenOpener.open(client, screen);
		}
	}

	/**
	 * The settings screen, or null if the installed Cloth Config lacks the API this was built against (a
	 * {@link LinkageError} such as {@code NoSuchMethodError}); the chat says so.
	 */
	static Screen createScreen(Screen parent) {
		try {
			return ClothConfigScreen.create(parent);
		} catch (LinkageError e) {
			System.err.println("[damageplayerswap] The installed Cloth Config does not fit the settings screen: " + e);
			Minecraft client = Minecraft.getInstance();
			if (client.player != null) {
				client.player.sendSystemMessage(Component.translatable(ConfigScreenTexts.CLOTH_MISMATCH));
			}
			return null;
		}
	}
}
