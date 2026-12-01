package io.github.dedon.damageplayerswap;

/**
 * Whether the installed Cloth Config build can run the settings screen on this Minecraft. No Minecraft
 * classes, so it is unit-tested; the client part passes in the facts.
 *
 * <p>Cloth Config builds are numbered after the Minecraft version they are made for (26.1.154 is for 26.1.x)
 * and its 26.1 builds call {@code Minecraft.setScreen(Screen)} when the screen closes or saves (checked in
 * the bytecode of 26.1.154: {@code AbstractConfigScreen.quit}, {@code QuitSaveConsumer}). Minecraft 26.2
 * removed that method (it moved to {@code Gui.setScreen}), while Cloth 26.1 still declares
 * {@code "minecraft": ">=26.1-"}, so the loader accepts it there and the game would crash with
 * {@code NoSuchMethodError} on Esc or Save. In that case the screen is not opened at all.
 */
public final class ClothCompatibility {
	/** Cloth builds below this are made for 26.1 and need {@code Minecraft.setScreen}. */
	static final int[] FIRST_WITHOUT_SET_SCREEN = {26, 2};

	private ClothCompatibility() {
	}

	/**
	 * @param clothVersion          the installed Cloth Config version (from its fabric.mod.json)
	 * @param minecraftHasSetScreen whether {@code Minecraft.setScreen(Screen)} exists in this game
	 * @return false when the screen would crash the game on closing, true otherwise. A version that does
	 *         not start with two numbers is not judged (true): only the known bad builds are refused.
	 */
	public static boolean usable(String clothVersion, boolean minecraftHasSetScreen) {
		if (minecraftHasSetScreen) {
			return true;
		}
		int[] majorMinor = majorMinor(clothVersion);
		if (majorMinor == null) {
			return true;
		}
		if (majorMinor[0] != FIRST_WITHOUT_SET_SCREEN[0]) {
			return majorMinor[0] > FIRST_WITHOUT_SET_SCREEN[0];
		}
		return majorMinor[1] >= FIRST_WITHOUT_SET_SCREEN[1];
	}

	/** The first two dot-separated numbers of {@code version}, or null. */
	static int[] majorMinor(String version) {
		if (version == null) {
			return null;
		}
		String[] parts = version.trim().split("[.+-]", 3);
		if (parts.length < 2) {
			return null;
		}
		try {
			return new int[] {Integer.parseInt(parts[0]), Integer.parseInt(parts[1])};
		} catch (NumberFormatException e) {
			return null;
		}
	}
}
