package dev.tracescout;

import com.mojang.blaze3d.platform.InputConstants;

/** Minecraft 26.3 specifics. The 26.2 twin lives in src/mc26_2. */
final class McCompat {
	static final InputConstants.Type KEY_TYPE = InputConstants.Type.KEYBOARD;
	static final String MC_TAG = "26.3";
	static final boolean HAS_ABANDONED_CAMP = true;
	static final int EXPECTED_SEED_SETS = 20;

	private McCompat() {}
}
