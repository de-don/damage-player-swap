package io.github.dedon.damageplayerswap.client;

import io.github.dedon.damageplayerswap.ConfigScreenTexts;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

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

	private static void openSettings(Minecraft client) {
		// ClothConfigScreen is referenced only after this check, so without Cloth none of its classes load.
		if (!FabricLoader.getInstance().isModLoaded(CLOTH_CONFIG_ID)) {
			if (client.player != null) {
				client.player.sendSystemMessage(Component.translatable(ConfigScreenTexts.NO_CLOTH));
			}
			return;
		}
		// A key press only gets here with no screen open, so closing the settings returns to the game.
		ScreenOpener.open(client, ClothConfigScreen.create(null));
	}
}
