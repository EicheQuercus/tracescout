package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PresenceTest {
	@Test
	void cardinalPoints() {
		assertEquals("N", Tracker.compass(0));
		assertEquals("E", Tracker.compass(90));
		assertEquals("S", Tracker.compass(180));
		assertEquals("W", Tracker.compass(270));
	}

	@Test
	void intercardinalPoints() {
		assertEquals("NE", Tracker.compass(45));
		assertEquals("SE", Tracker.compass(135));
		assertEquals("SW", Tracker.compass(225));
		assertEquals("NW", Tracker.compass(315));
	}

	@Test
	void sixteenPointBoundaries() {
		// 22.5° steps land exactly on the 16 named points
		assertEquals("NNE", Tracker.compass(22.5));
		assertEquals("ENE", Tracker.compass(67.5));
		assertEquals("ESE", Tracker.compass(112.5));
		assertEquals("SSE", Tracker.compass(157.5));
		assertEquals("SSW", Tracker.compass(202.5));
		assertEquals("WSW", Tracker.compass(247.5));
		assertEquals("WNW", Tracker.compass(292.5));
		assertEquals("NNW", Tracker.compass(337.5));
	}

	@Test
	void wrapsAround() {
		assertEquals("N", Tracker.compass(360));
		assertEquals("W", Tracker.compass(-90));
		assertEquals("E", Tracker.compass(450));
	}
}
