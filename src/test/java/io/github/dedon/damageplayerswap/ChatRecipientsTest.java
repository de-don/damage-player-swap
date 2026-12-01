package io.github.dedon.damageplayerswap;

import io.github.dedon.damageplayerswap.ChatRecipients.Line;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatRecipientsTest {
	private static final List<String> ONLINE = List.of("a", "b", "c", "d");

	private static Map<String, Line> expect(Object... pairs) {
		Map<String, Line> out = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			out.put((String) pairs[i], (Line) pairs[i + 1]);
		}
		return out;
	}

	@Test
	void onlyTheSwappedPlayersByDefault() {
		assertEquals(expect("a", Line.DAMAGED, "b", Line.PARTNER), ChatRecipients.of("a", "b", ONLINE, true, false));
	}

	@Test
	void mobSwapTellsOnlyTheDamagedPlayer() {
		assertEquals(expect("a", Line.DAMAGED), ChatRecipients.of("a", null, ONLINE, true, false));
	}

	@Test
	void nothingWhenBothAreOff() {
		assertTrue(ChatRecipients.of("a", "b", ONLINE, false, false).isEmpty());
		assertTrue(ChatRecipients.of("a", null, ONLINE, false, false).isEmpty());
	}

	@Test
	void broadcastReachesEveryoneTheSwappedOnesWithTheirOwnLine() {
		assertEquals(expect("a", Line.DAMAGED, "b", Line.PARTNER, "c", Line.BROADCAST, "d", Line.BROADCAST),
				ChatRecipients.of("a", "b", ONLINE, true, true));
		assertEquals(expect("a", Line.DAMAGED, "b", Line.BROADCAST, "c", Line.BROADCAST, "d", Line.BROADCAST),
				ChatRecipients.of("a", null, ONLINE, true, true));
	}

	@Test
	void broadcastWithoutChatMessagesGivesEveryoneTheBroadcastLine() {
		assertEquals(expect("a", Line.BROADCAST, "b", Line.BROADCAST, "c", Line.BROADCAST, "d", Line.BROADCAST),
				ChatRecipients.of("a", "b", ONLINE, false, true));
		assertEquals(expect("a", Line.BROADCAST, "b", Line.BROADCAST, "c", Line.BROADCAST, "d", Line.BROADCAST),
				ChatRecipients.of("a", null, ONLINE, false, true));
	}

	@Test
	void swappedPlayersMissingFromTheListAreStillTold() {
		assertEquals(expect("a", Line.DAMAGED, "b", Line.PARTNER, "c", Line.BROADCAST),
				ChatRecipients.of("a", "b", List.of("c"), true, true));
		assertEquals(expect("a", Line.BROADCAST, "b", Line.BROADCAST),
				ChatRecipients.of("a", "b", List.of(), false, true));
	}

	@Test
	void duplicatesInTheListGetOneLine() {
		Map<String, Line> lines = ChatRecipients.of("a", "b", List.of("c", "c", "a", "b"), true, true);
		assertEquals(expect("a", Line.DAMAGED, "b", Line.PARTNER, "c", Line.BROADCAST), lines);
	}

	@Test
	void statusLineFollowsBothSettings() {
		SwapConfig d = SwapConfig.DEFAULTS;
		assertEquals(Messages.STATUS_CHAT_SWAPPED, DpsCommand.chatStatus(d));
		assertEquals(Messages.STATUS_CHAT_EVERYONE, DpsCommand.chatStatus(with(d, true, true)));
		assertEquals(Messages.STATUS_CHAT_EVERYONE, DpsCommand.chatStatus(with(d, false, true)));
		assertEquals(Messages.STATUS_CHAT_OFF, DpsCommand.chatStatus(with(d, false, false)));
	}

	private static SwapConfig with(SwapConfig d, boolean chatMessages, boolean chatBroadcast) {
		return new SwapConfig(d.enabled(), d.ignoredDamageTypes(), d.cooldownTicks(), d.sameDimensionOnly(),
				d.mobFallback(), d.mobSearchRadius(), d.safeMobSpotCheck(), d.keepFacing(), chatMessages, chatBroadcast,
				d.logging());
	}
}
