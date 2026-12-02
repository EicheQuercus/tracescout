package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextMatchTest {
	@Test
	void wholeWordsOnly() {
		assertTrue(TextMatch.containsWord("my base here", "base"));
		assertTrue(TextMatch.containsWord("mines", "mine"));
		assertTrue(TextMatch.containsWord("keep out!", "keep out"));
		assertFalse(TextMatch.containsWord("baseball", "base"));
		assertFalse(TextMatch.containsWord("determine", "mine"));
		assertFalse(TextMatch.containsWord("minecraft", "mine"));
		assertFalse(TextMatch.containsWord("anything", ""));
	}
}
