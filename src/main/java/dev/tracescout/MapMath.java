package dev.tracescout;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns markers on a map into world coordinates.
 *
 * <p>The client is never told where a map is: its copy of the map has no centre. But a map's markers are placed
 * relative to that centre, and some markers are at spots the game already knows exactly: the green marker of the item
 * frame the map hangs in (the game is drawing that frame), or your own marker on a map in your hand. One such marker
 * gives the centre to within half a map pixel. Vanilla map centres also always sit on a fixed grid (that is why map
 * walls tile), so that estimate snaps to the exact centre. From there every other marker, such as a banner a player
 * marked, becomes a world position, accurate to about a quarter of a map pixel (a block at 1:1, 4 blocks at the most
 * zoomed-out level). Maps have no height, so only X and Z are known.
 *
 * <p>If no marker can anchor a map, or the anchors do not agree with the grid (a map made by a plugin, a map from
 * another dimension), nothing is worked out: the map is skipped, never guessed.
 *
 * <p>No Minecraft classes are used here, so it can be tested on its own.
 */
public final class MapMath {
	private MapMath() {}

	/** Blocks per map pixel at this scale (0 to 4). */
	public static int blocksPerPixel(int scale) {
		return 1 << Math.max(0, Math.min(4, scale));
	}

	/** The centre of the vanilla map that covers this coordinate at this scale (maps are laid on a fixed grid). */
	public static int gridCentre(double world, int scale) {
		int size = 128 * blocksPerPixel(scale);
		int cell = (int) Math.floor((world + 64.0) / size);
		return cell * size + size / 2 - 64;
	}

	/**
	 * The marker byte vanilla stores for a world coordinate on a map with this centre (as the game does it: half-pixel
	 * steps, truncated towards zero). Returns {@code Integer.MIN_VALUE} when the spot is off the map.
	 */
	public static int encode(double world, int centre, int scale) {
		float f = (float) (world - centre) / blocksPerPixel(scale);
		if (f < -63.0F || f > 63.0F) return Integer.MIN_VALUE;
		return (byte) ((int) (f * 2.0F + 0.5F));
	}

	/**
	 * Where a marker byte says something is, in map pixels from the centre, as the middle of the range that byte
	 * stands for. Vanilla truncates towards zero, so negative bytes stand for a range half a step further out.
	 */
	public static double pixelOffset(int b) {
		if (b > 0) return b / 2.0;
		if (b < 0) return (b - 1) / 2.0;
		return -0.25; // 0 covers -0.75 to +0.25 pixels
	}

	/** World coordinate of a marker on a map with a known centre. */
	public static double decode(int b, int centre, int scale) {
		return centre + pixelOffset(b) * blocksPerPixel(scale);
	}

	/** Largest error of {@link #decode}, in blocks. */
	public static double maxError(int scale) {
		return 0.5 * blocksPerPixel(scale);
	}

	/**
	 * The map centre (on one axis) implied by a marker byte {@code b} for something known to be at {@code world}, or
	 * {@code Integer.MIN_VALUE} if no grid centre fits.
	 */
	public static int centreFrom(double world, int b, int scale) {
		double estimate = world - pixelOffset(b) * blocksPerPixel(scale);
		int snapped = gridCentre(estimate, scale);
		return Math.abs(estimate - snapped) <= maxError(scale) + 1.0 ? snapped : Integer.MIN_VALUE;
	}

	/** Something the game knows the exact position of (a frame, you), and a marker byte pair that may stand for it. */
	public record Ref(double x, double z) {}

	public record Mark(int bx, int bz) {}

	/** A solved map centre and how many anchors agree on it. */
	public record Centre(int x, int z, int support) {}

	/**
	 * Finds the map's centre from known positions and the anchor markers on the map. Which marker belongs to which
	 * frame is not known, so every pairing is tried; a wrong pairing almost never lands on the grid, and the centre
	 * most pairings agree on wins. Returns null if no pairing fits the grid, or two different centres fit equally well.
	 */
	public static Centre solve(List<Ref> refs, List<Mark> anchors, int scale) {
		List<Centre> votes = new ArrayList<>();
		for (Ref r : refs) {
			for (Mark m : anchors) {
				int cx = centreFrom(r.x(), m.bx(), scale), cz = centreFrom(r.z(), m.bz(), scale);
				if (cx == Integer.MIN_VALUE || cz == Integer.MIN_VALUE) continue;
				boolean found = false;
				for (int i = 0; i < votes.size(); i++) {
					Centre c = votes.get(i);
					if (c.x() == cx && c.z() == cz) {
						votes.set(i, new Centre(cx, cz, c.support() + 1));
						found = true;
						break;
					}
				}
				if (!found) votes.add(new Centre(cx, cz, 1));
			}
		}
		Centre best = null;
		boolean tie = false;
		for (Centre c : votes) {
			if (best == null || c.support() > best.support()) {
				best = c;
				tie = false;
			} else if (c.support() == best.support()) {
				tie = true;
			}
		}
		return tie ? null : best;
	}

	/** True for marker types a player sets on purpose by clicking a banner with the map. */
	public static boolean isBannerType(String typeId) {
		if (typeId == null) return false;
		String t = typeId.startsWith("minecraft:") ? typeId.substring(10) : typeId;
		return t.startsWith("banner_") || t.equals("banner");
	}

	/** The green marker of an item frame holding a copy of this map. */
	public static boolean isFrameType(String typeId) {
		return typeId != null && (typeId.equals("minecraft:frame") || typeId.equals("frame"));
	}

	/** A player's own marker (not the off-map ones, whose position is clamped to the edge). */
	public static boolean isPlayerType(String typeId) {
		return typeId != null && (typeId.equals("minecraft:player") || typeId.equals("player"));
	}
}
