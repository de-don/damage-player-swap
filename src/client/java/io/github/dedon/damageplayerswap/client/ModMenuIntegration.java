package io.github.dedon.damageplayerswap.client;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

import net.fabricmc.loader.api.FabricLoader;

/**
 * Mod Menu entrypoint: the "Config" button in the mod list. Only loaded by Mod Menu, so only when it is
 * installed (Mod Menu itself is client only).
 *
 * <p>The screen is drawn by Cloth Config, a separate optional mod. Without Cloth this returns Mod Menu's own
 * default factory, which Mod Menu recognises and then shows no "Config" button, and {@link ClothConfigScreen}
 * is never touched, so no Cloth class is loaded (that would throw {@code NoClassDefFoundError}). The method
 * reference below is resolved only when this line runs.
 */
public class ModMenuIntegration implements ModMenuApi {
	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		if (!FabricLoader.getInstance().isModLoaded(DamagePlayerSwapClient.CLOTH_CONFIG_ID)) {
			return ModMenuApi.super.getModConfigScreenFactory();
		}
		return ClothConfigScreen::create;
	}
}
