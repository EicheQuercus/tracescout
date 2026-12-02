package dev.tracescout;

/** A 64-bit fingerprint built up from numbers, to tell whether the inputs of a costly step changed. */
final class Fp {
	private Fp() {}

	static long start(long... parts) {
		long h = 0x2545F4914F6CDD1DL;
		for (long p : parts) h = mix(h, p);
		return h;
	}

	static long mix(long h, long v) {
		h ^= v + 0x9E3779B97F4A7C15L + (h << 6) + (h >>> 2);
		h *= 0xBF58476D1CE4E5B9L;
		return h ^ (h >>> 31);
	}

	static long signal(long h, Tracker.Signal s) {
		h = mix(h, s.pos().asLong());
		h = mix(h, s.type().hashCode());
		return mix(h, Double.doubleToLongBits(s.weight()));
	}
}
