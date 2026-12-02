package dev.tracescout;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Learns from your "real base" and "false alarm" marks. Each signal type gets a multiplier (1.0 to start). Marking an
 * area nudges the multiplier of every type in it, by that type's share of the area's points: types that keep turning
 * up in false alarms count less on this server, types in real bases count more. Kept per server.
 *
 * <p>No Minecraft classes are used here, so it can be tested on its own.
 */
public final class Learning {
	public static final double MIN = 0.3, MAX = 2.0;
	/** Biggest change one mark can make to a type that makes up the whole area. */
	public static final double UP = 0.2, DOWN = 0.3;

	private final Map<String, Double> factors = new LinkedHashMap<>();
	private int marks = 0;
	private boolean dirty = false;

	public double factor(String type) {
		Double f = factors.get(type);
		return f == null ? 1.0 : f;
	}

	/** Applies one mark to an area made of these signal types (type -> points). */
	public void mark(Map<String, Double> typePoints, boolean real) {
		double total = 0;
		for (double v : typePoints.values()) total += Math.max(0, v);
		if (total <= 0) return;
		for (Map.Entry<String, Double> e : typePoints.entrySet()) {
			double share = Math.max(0, e.getValue()) / total;
			if (share <= 0) continue;
			double f = factor(e.getKey());
			f = real ? Math.min(MAX, f * (1 + UP * share)) : Math.max(MIN, f * (1 - DOWN * share));
			factors.put(e.getKey(), Math.round(f * 1000.0) / 1000.0);
		}
		marks++;
		dirty = true;
	}

	public int marks() {
		return marks;
	}

	/** Types whose multiplier is no longer 1.0. */
	public int changedTypes() {
		int n = 0;
		for (double f : factors.values()) if (Math.abs(f - 1.0) > 0.001) n++;
		return n;
	}

	public Map<String, Double> factors() {
		return factors;
	}

	public void reset() {
		factors.clear();
		marks = 0;
		dirty = true;
	}

	public boolean dirty() {
		return dirty;
	}

	public void clean() {
		dirty = false;
	}

	/** What is saved: the multipliers and the number of marks. */
	public static final class Data {
		public Map<String, Double> factors = new LinkedHashMap<>();
		public int marks;
	}

	public Data toData() {
		Data d = new Data();
		d.factors.putAll(factors);
		d.marks = marks;
		return d;
	}

	public void load(Data d) {
		factors.clear();
		marks = 0;
		dirty = false;
		if (d == null) return;
		if (d.factors != null) {
			for (Map.Entry<String, Double> e : d.factors.entrySet()) {
				Double v = e.getValue();
				if (e.getKey() != null && v != null && !v.isNaN()) factors.put(e.getKey(), Math.max(MIN, Math.min(MAX, v)));
			}
		}
		marks = Math.max(0, d.marks);
	}
}
