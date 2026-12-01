package io.github.dedon.damageplayerswap;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Who is told about one swap, and with which line. No Minecraft classes, so it is unit-tested.
 *
 * <ul>
 *   <li>{@code chatMessages} true: the damaged player gets {@link Line#DAMAGED}, a player partner
 *       {@link Line#PARTNER} (their own wording, as in 0.1.0).</li>
 *   <li>{@code chatBroadcast} true: every other online player gets {@link Line#BROADCAST} ("A took damage
 *       and swapped places with B"), whatever {@code chatMessages} says. With {@code chatMessages} false
 *       the swapped players get the broadcast line too: they are players on the server.</li>
 *   <li>Each player gets at most one line per swap: the swapped players' own line replaces the broadcast,
 *       it is never sent on top of it.</li>
 * </ul>
 */
final class ChatRecipients {
	/** The line a player gets. */
	enum Line {
		/** "You took damage and swapped places with X" (X a player or a mob). */
		DAMAGED,
		/** "X took damage and swapped places with you". */
		PARTNER,
		/** "X took damage and swapped places with Y", for everybody else. */
		BROADCAST
	}

	private ChatRecipients() {
	}

	/**
	 * @param damaged       the player who took damage
	 * @param playerPartner the partner if it is a player, null for a mob
	 * @param online        every player on the server (the swapped ones may be in it or not)
	 * @return each player to tell with their line, in order: damaged, partner, then the others as listed
	 */
	static <P> Map<P, Line> of(P damaged, P playerPartner, List<P> online, boolean chatMessages, boolean chatBroadcast) {
		Map<P, Line> out = new LinkedHashMap<>();
		if (chatMessages) {
			out.put(damaged, Line.DAMAGED);
			if (playerPartner != null) {
				out.put(playerPartner, Line.PARTNER);
			}
		}
		if (chatBroadcast) {
			if (!chatMessages) {
				out.put(damaged, Line.BROADCAST);
				if (playerPartner != null) {
					out.put(playerPartner, Line.BROADCAST);
				}
			}
			for (P p : online) {
				out.putIfAbsent(p, Line.BROADCAST);
			}
		}
		return out;
	}
}
