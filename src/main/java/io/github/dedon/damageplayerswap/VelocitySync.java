package io.github.dedon.damageplayerswap;

import net.minecraft.world.entity.Entity;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

/**
 * Sets the entity flag "send my velocity to the clients this tick". The public field is
 * {@code Entity.hurtMarked} in 26.1-26.2 and was renamed to {@code Entity.syncVelocity} in 26.3, so it is
 * found by name at runtime (Minecraft 26.x is not obfuscated) instead of compiled against one version.
 */
final class VelocitySync {
	private static final VarHandle FLAG = find();

	private VelocitySync() {
	}

	private static VarHandle find() {
		for (String name : new String[] {"syncVelocity", "hurtMarked"}) {
			try {
				return MethodHandles.publicLookup().findVarHandle(Entity.class, name, boolean.class);
			} catch (NoSuchFieldException | IllegalAccessException ignored) {
				// try the next name
			}
		}
		DamagePlayerSwap.LOGGER.warn("Entity has neither syncVelocity nor hurtMarked; the zero velocity after a swap "
				+ "is only sent with the teleport itself");
		return null;
	}

	/** Whether the field was found (for the gametests). */
	static boolean available() {
		return FLAG != null;
	}

	/** Makes the server send {@code e}'s velocity to the clients (no-op if the field was not found). */
	static void mark(Entity e) {
		if (FLAG != null) {
			FLAG.set(e, true);
		}
	}
}
