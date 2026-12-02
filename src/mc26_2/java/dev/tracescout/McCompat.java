package dev.tracescout;

import com.mojang.blaze3d.platform.InputConstants;

/** Minecraft 26.2 specifics. The 26.3 twin lives in src/mc26_3. */
final class McCompat {
	static final InputConstants.Type KEY_TYPE = InputConstants.Type.KEYSYM;
	static final String MC_TAG = "26.2";
	static final boolean HAS_ABANDONED_CAMP = false;
	static final int EXPECTED_SEED_SETS = 19;

	private McCompat() {}
}
