package dev.tracescout;

/**
 * A small open-addressing map from long keys to int values (no boxing), for hot loops that look up thousands of
 * packed coordinates. Values must be 0 or more; {@link #get} returns -1 when a key is absent. No Minecraft classes.
 */
final class LongIntHash {
	private long[] keys;
	private int[] vals;
	private int mask, size;

	LongIntHash(int expected) {
		long want = expected <= 0 ? 16L : Math.min(1L << 30, Math.max(16L, (long) expected * 2L));
		int cap = 16;
		while (cap < want && cap < (1 << 30)) cap <<= 1;
		keys = new long[cap];
		vals = new int[cap];
		java.util.Arrays.fill(vals, -1);
		mask = cap - 1;
	}

	private int slot(long k) {
		long h = k * 0x9E3779B97F4A7C15L;
		return (int) (h ^ (h >>> 32)) & mask;
	}

	int get(long k) {
		for (int s = slot(k); ; s = (s + 1) & mask) {
			if (vals[s] < 0) return -1;
			if (keys[s] == k) return vals[s];
		}
	}

	void put(long k, int v) {
		if (v < 0) throw new IllegalArgumentException("value must be >= 0: " + v);
		if ((size + 1) * 2 > keys.length) grow();
		for (int s = slot(k); ; s = (s + 1) & mask) {
			if (vals[s] < 0) {
				keys[s] = k;
				vals[s] = v;
				size++;
				return;
			}
			if (keys[s] == k) {
				vals[s] = v;
				return;
			}
		}
	}

	private void grow() {
		long[] ok = keys;
		int[] ov = vals;
		keys = new long[ok.length * 2];
		vals = new int[ok.length * 2];
		java.util.Arrays.fill(vals, -1);
		mask = keys.length - 1;
		size = 0;
		for (int i = 0; i < ok.length; i++) if (ov[i] >= 0) put(ok[i], ov[i]);
	}
}
