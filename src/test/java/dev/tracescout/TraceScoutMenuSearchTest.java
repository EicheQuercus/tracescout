package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks ranked search matching in the full settings screen. */
class TraceScoutMenuSearchTest {
	@Test
	void exactLabelMatchRanksFirst() {
		int exact = TraceScoutMenu.searchRank("Confidence needed", "Minimum confidence % to show an area.", "Scoring", "Confidence needed");
		int prefix = TraceScoutMenu.searchRank("Confidence badge", "Show a colored confidence bar.", "Display", "Confidence");
		int descOnly = TraceScoutMenu.searchRank("Ping at", "Minimum confidence needed to notify you.", "Display", "Confidence needed");
		assertEquals(0, exact);
		assertEquals(1, prefix);
		assertEquals(3, descOnly);
		assertTrue(exact < prefix && prefix < descOnly);
	}

	@Test
	void multiWordAndPunctuationVariantsMatchLabels() {
		assertEquals(2, TraceScoutMenu.searchRank("3D sighting distance", "Measure in 3D.", "Detection", "sighting 3d"));
		assertEquals(1, TraceScoutMenu.searchRank("Off-thread deep scans", "Run deep scans off-thread.", "Performance", "offthread"));
		assertEquals(1, TraceScoutMenu.searchRank("Off-thread deep scans", "Run deep scans off-thread.", "Performance", "off thread"));
		assertEquals(-1, TraceScoutMenu.searchRank("Scan radius", "How many chunks around you.", "Detection", "zzzzzz"));
	}
}
