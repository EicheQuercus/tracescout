package dev.tracescout;

/** Small text helpers with no Minecraft dependency. */
public final class TextMatch {
	private TextMatch() {}

	/** Whole-word match (an optional plural "s" is allowed), so "mine" does not match "determine" but matches "mines". */
	public static boolean containsWord(String text, String word) {
		if (word.isEmpty()) return false;
		int from = 0;
		while (true) {
			int i = text.indexOf(word, from);
			if (i < 0) return false;
			int end = i + word.length();
			boolean startOk = i == 0 || !isWordChar(text.charAt(i - 1));
			boolean endOk = end >= text.length() || !isWordChar(text.charAt(end))
				|| (text.charAt(end) == 's' && (end + 1 >= text.length() || !isWordChar(text.charAt(end + 1))));
			if (startOk && endOk) return true;
			from = i + 1;
		}
	}

	private static boolean isWordChar(char c) {
		return Character.isLetterOrDigit(c) || c == '_';
	}
}
