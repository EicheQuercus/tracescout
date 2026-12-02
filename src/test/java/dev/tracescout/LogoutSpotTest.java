package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LogoutSpotTest {
	@Test
	void aVisiblePlayerIsStillTracked() {
		assertEquals(0, Tracker.logoutDecision(5_000, 1_000, 1_500, true));
	}

	@Test
	void aPlayerSeenLongEnoughLeavesASpot() {
		assertEquals(1, Tracker.logoutDecision(3_000, 1_000, 1_500, false));
	}

	@Test
	void aBarelySeenPlayerLeavesNoSpot() {
		assertEquals(2, Tracker.logoutDecision(2_999, 1_000, 1_500, false));
	}

	@Test
	void aLongGonePlayerIsOnlyForgotten() {
		assertEquals(2, Tracker.logoutDecision(90_000, 1_000, 400_001, false));
	}

	@Test
	void vanishedPlayerStillInTabListIsKeptBrieflyThenForgotten() {
		// RemoveEntities arrived before PlayerInfoRemove: keep tracking during the 5s grace window
		assertEquals(0, Tracker.logoutDecision(5_000, 10_000, 11_000, false, true));
		// Once PlayerInfoRemove arrives, record the logout spot
		assertEquals(1, Tracker.logoutDecision(5_000, 10_000, 11_500, false, false));
		// Still online after grace window -> walked out of render range, forget without logging out
		assertEquals(2, Tracker.logoutDecision(5_000, 10_000, 16_000, false, true));
	}
}
