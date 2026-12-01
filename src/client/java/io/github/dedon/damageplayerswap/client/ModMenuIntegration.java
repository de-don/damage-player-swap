package io.github.dedon.damageplayerswap.client;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/**
 * Mod Menu entrypoint: the "Config" button in the mod list. Only loaded by Mod Menu, so only when it is
 * installed (Mod Menu itself is client only).
 *
 * <p>The screen is drawn by Cloth Config, a separate optional mod. Without a usable Cloth (not installed, or
 * a build for an older Minecraft that would crash this one, see {@link DamagePlayerSwapClient#clothProblem})
 * this returns Mod Menu's own default factory, which Mod Menu recognises and then shows no "Config" button,
 * and {@link ClothConfigScreen} is never touched, so no Cloth class is loaded (that would throw
 * {@code NoClassDefFoundError}). The method reference below is resolved only when this line runs.
 */
public class ModMenuIntegration implements ModMenuApi {
	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		if (DamagePlayerSwapClient.clothProblem() != null) {
			return ModMenuApi.super.getModConfigScreenFactory();
		}
		return parent -> {
			net.minecraft.client.gui.screens.Screen screen = DamagePlayerSwapClient.createScreen(parent);
			return screen != null ? screen : parent;
		};
	}
}
